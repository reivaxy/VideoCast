package fr.reivaxy.cast;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.util.Log;

import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.HttpURLConnection;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;

public class UPnPDiscovery {

    private static final String TAG = "UPnPDiscovery";
    private static final String SSDP_ADDRESS = "239.255.255.250";
    private static final int SSDP_PORT = 1900;
    private static final int DLNA_HTTP_PORT = 8008; 
    private static final int DISCOVERY_TIMEOUT_MS = 5000;

    public interface Callback {
        void onDiscoveryComplete(List<UPnPRenderer> renderers);
    }

    public static void discover(Context context, Callback callback) {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            try {
                callback.onDiscoveryComplete(doDiscover(context));
            } finally {
                executor.shutdown();
            }
        });
    }

    public static void discover(Callback callback) {
        discover(null, callback);
    }

    private static List<UPnPRenderer> doDiscover(Context context) {
        Map<String, Void> locations = new LinkedHashMap<>();

        WifiManager.MulticastLock lock = null;
        if (context != null) {
            WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                lock = wifi.createMulticastLock("UPnPDiscoveryLock");
                lock.setReferenceCounted(true);
                lock.acquire();
                Log.d(TAG, "Multicast lock acquired");
            }
        }

        try {
            InetAddress localAddr = getLocalIpv4Address();
            Log.d(TAG, "Local IP: " + (localAddr != null ? localAddr.getHostAddress() : "null"));

            String[] searchTargets = {
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "upnp:rootdevice",
                    "ssdp:all"
            };

            try (DatagramSocket socket = (localAddr != null)
                    ? new DatagramSocket(new InetSocketAddress(localAddr, 0))
                    : new DatagramSocket()) {
                socket.setSoTimeout(1000);

                InetAddress group = InetAddress.getByName(SSDP_ADDRESS);
                
                for (String st : searchTargets) {
                    String searchMessage =
                            "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: " + SSDP_ADDRESS + ":" + SSDP_PORT + "\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 3\r\n" +
                            "ST: " + st + "\r\n\r\n";
                    byte[] data = searchMessage.getBytes(StandardCharsets.UTF_8);
                    socket.send(new DatagramPacket(data, data.length, group, SSDP_PORT));
                    Log.d(TAG, "Sent M-SEARCH for " + st);
                }

                byte[] buf = new byte[8192];
                long deadline = System.currentTimeMillis() + DISCOVERY_TIMEOUT_MS;
                while (System.currentTimeMillis() < deadline) {
                    DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                    try {
                        socket.receive(pkt);
                        String response = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                        String location = extractHeader(response, "LOCATION");
                        if (location != null) {
                            locations.put(location, null);
                            Log.d(TAG, "Found location: " + location);
                        }
                    } catch (SocketTimeoutException e) {
                        // continue
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "SSDP discovery failed", e);
            }

            if (locations.isEmpty() && localAddr != null) {
                Log.d(TAG, "SSDP empty, trying subnet scan...");
                subnetScan(localAddr, DLNA_HTTP_PORT, locations);
            }
        } finally {
            if (lock != null && lock.isHeld()) {
                lock.release();
                Log.d(TAG, "Multicast lock released");
            }
        }

        List<UPnPRenderer> renderers = new ArrayList<>();
        for (String location : locations.keySet()) {
            try {
                UPnPRenderer renderer = fetchDeviceDescription(location);
                if (renderer != null) {
                    renderers.add(renderer);
                    Log.d(TAG, "Discovered device: " + renderer.friendlyName + " at " + location);
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to fetch description from " + location + ": " + e.getMessage());
            }
        }
        return renderers;
    }

    private static void subnetScan(InetAddress localAddr, int port, Map<String, Void> out) {
        byte[] base = localAddr.getAddress();
        int ownLast = base[3] & 0xFF;
        Map<String, Void> sync = Collections.synchronizedMap(out);

        ExecutorService pool = Executors.newFixedThreadPool(50);
        for (int i = 1; i <= 254; i++) {
            if (i == ownLast) continue;
            final int last = i;
            pool.submit(() -> {
                String ip = (base[0] & 0xFF) + "." + (base[1] & 0xFF) + "."
                          + (base[2] & 0xFF) + "." + last;
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(ip, port), 200);
                    sync.put("http://" + ip + ":" + port + "/device-desc.xml", null);
                } catch (Exception ignored) {}
            });
        }
        pool.shutdown();
        try { pool.awaitTermination(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    private static InetAddress getLocalIpv4Address() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr;
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error getting local IP", e);
        }
        return null;
    }

    private static String extractHeader(String response, String name) {
        String[] lines = response.split("\r\n");
        String prefix = name.toLowerCase() + ":";
        for (String line : lines) {
            if (line.toLowerCase().startsWith(prefix)) {
                return line.substring(prefix.length()).trim();
            }
        }
        return null;
    }

    private static UPnPRenderer fetchDeviceDescription(String locationUrl) throws Exception {
        URL url = new URL(locationUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(2000);
        conn.setReadTimeout(2000);

        String xml;
        try (InputStream is = conn.getInputStream()) {
            xml = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        String friendlyName = extractXmlTag(xml, "friendlyName");
        if (friendlyName == null) friendlyName = url.getHost();

        String controlPath = findAvTransportControlUrl(xml);
        if (controlPath == null) {
            Log.d(TAG, "No AVTransport found for " + friendlyName);
            return null;
        }

        int port = url.getPort();
        String base = url.getProtocol() + "://" + url.getHost() + (port > 0 ? ":" + port : "");
        String controlUrl = controlPath.startsWith("http") ? controlPath
                : base + (controlPath.startsWith("/") ? controlPath : "/" + controlPath);

        return new UPnPRenderer(friendlyName, controlUrl);
    }

    private static String extractXmlTag(String xml, String tag) {
        String open = "<" + tag + ">";
        String close = "</" + tag + ">";
        int start = xml.indexOf(open);
        if (start < 0) return null;
        start += open.length();
        int end = xml.indexOf(close, start);
        return end < 0 ? null : xml.substring(start, end).trim();
    }

    private static String findAvTransportControlUrl(String xml) {
        int pos = 0;
        while (true) {
            int svcStart = xml.indexOf("<service>", pos);
            if (svcStart < 0) break;
            int svcEnd = xml.indexOf("</service>", svcStart);
            if (svcEnd < 0) break;
            String block = xml.substring(svcStart, svcEnd + 10);
            pos = svcEnd + 10;
            if (block.contains("AVTransport")) {
                return extractXmlTag(block, "controlURL");
            }
        }
        return null;
    }

    public static void sendToRenderer(UPnPRenderer renderer, String videoUrl) {
        sendToRenderer(renderer, videoUrl, error -> { });
    }

    public interface CastResultCallback {
        void onResult(String error);
    }

    public static void sendToRenderer(UPnPRenderer renderer, String videoUrl, CastResultCallback callback) {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            try {
                doSend(renderer.controlUrl, videoUrl);
                callback.onResult(null);
            } catch (Exception e) {
                Log.e(TAG, "Failed to send to renderer " + renderer.friendlyName, e);
                callback.onResult("Receiver rejected or could not receive the playback request. Check the receiver and network.");
            } finally {
                executor.shutdown();
            }
        });
    }

    private static void doSend(String controlUrl, String videoUrl) throws Exception {
        String setUri =
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"" +
                " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                "<s:Body>" +
                "<u:SetAVTransportURI xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
                "<InstanceID>0</InstanceID>" +
                "<CurrentURI>" + escapeXml(videoUrl) + "</CurrentURI>" +
                "<CurrentURIMetaData></CurrentURIMetaData>" +
                "</u:SetAVTransportURI>" +
                "</s:Body></s:Envelope>";
        sendSoap(controlUrl, "urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI", setUri);

        Thread.sleep(300);

        String play =
                "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"" +
                " s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">" +
                "<s:Body>" +
                "<u:Play xmlns:u=\"urn:schemas-upnp-org:service:AVTransport:1\">" +
                "<InstanceID>0</InstanceID>" +
                "<Speed>1</Speed>" +
                "</u:Play>" +
                "</s:Body></s:Envelope>";
        sendSoap(controlUrl, "urn:schemas-upnp-org:service:AVTransport:1#Play", play);
    }

    private static void sendSoap(String controlUrl, String soapAction, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        URL url = new URL(controlUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
            conn.setRequestProperty("SOAPAction", "\"" + soapAction + "\"");
            conn.setFixedLengthStreamingMode(bytes.length);
            try (java.io.OutputStream output = conn.getOutputStream()) {
                output.write(bytes);
            }
            int code = conn.getResponseCode();
            Log.d(TAG, "SOAP [" + soapAction + "] -> HTTP " + code);
            if (code < 200 || code >= 300) {
                throw new java.io.IOException("Receiver returned HTTP " + code);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
