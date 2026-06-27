package fr.reivaxy.cast;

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
    private static final int DLNA_HTTP_PORT = 8008; // must match DlnaHttpServer.PORT in Castee
    private static final int DISCOVERY_TIMEOUT_MS = 3000;

    public interface Callback {
        void onDiscoveryComplete(List<UPnPRenderer> renderers);
    }

    /**
     * Runs SSDP discovery for UPnP/DLNA MediaRenderer devices on a background thread.
     * The callback is invoked on the same background thread; callers should marshal
     * results to the main thread (e.g. via Handler.post).
     */
    public static void discover(Callback callback) {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> callback.onDiscoveryComplete(doDiscover()));
    }

    private static List<UPnPRenderer> doDiscover() {
        // Collect unique LOCATION URLs from SSDP responses
        Map<String, Void> locations = new LinkedHashMap<>();

        String searchMessage =
                "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 3\r\n" +
                "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n";

        // Bind the socket to the local WiFi IPv4 address so the M-SEARCH multicast
        // packet is sent through WiFi. An unbound DatagramSocket lets the OS pick
        // the outbound interface, which is often cellular on phones with mobile data.
        InetAddress localAddr = getLocalIpv4Address();
        try (DatagramSocket socket = (localAddr != null)
                ? new DatagramSocket(new InetSocketAddress(localAddr, 0))
                : new DatagramSocket()) {
            socket.setSoTimeout(DISCOVERY_TIMEOUT_MS);

            byte[] data = searchMessage.getBytes(StandardCharsets.UTF_8);
            InetAddress group = InetAddress.getByName(SSDP_ADDRESS);
            socket.send(new DatagramPacket(data, data.length, group, SSDP_PORT));

            byte[] buf = new byte[4096];
            long deadline = System.currentTimeMillis() + DISCOVERY_TIMEOUT_MS;
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket pkt = new DatagramPacket(buf, buf.length);
                try {
                    socket.receive(pkt);
                    String response = new String(pkt.getData(), 0, pkt.getLength(), StandardCharsets.UTF_8);
                    String location = extractHeader(response, "LOCATION");
                    if (location != null) locations.put(location, null);
                } catch (Exception e) {
                    break; // socket timeout or error — stop receiving
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "SSDP discovery failed", e);
        }

        // If SSDP found nothing (multicast often blocked by router AP-isolation),
        // fall back to a direct unicast TCP scan of the local /24 subnet.
        if (locations.isEmpty() && localAddr != null) {
            Log.d(TAG, "SSDP returned nothing — falling back to subnet scan on port " + DLNA_HTTP_PORT);
            subnetScan(localAddr, DLNA_HTTP_PORT, locations);
        }

        List<UPnPRenderer> renderers = new ArrayList<>();
        for (String location : locations.keySet()) {
            try {
                UPnPRenderer renderer = fetchDeviceDescription(location);
                if (renderer != null) renderers.add(renderer);
            } catch (Exception e) {
                Log.w(TAG, "Failed to fetch device description: " + location, e);
            }
        }
        return renderers;
    }

    /**
     * Scans every host in the local /24 subnet for a DLNA HTTP server on {@code port}.
     * Uses 50 parallel threads with a 300 ms per-host TCP timeout, so the full scan
     * finishes in roughly 2 s.  Results are added directly into {@code out}.
     */
    private static void subnetScan(InetAddress localAddr, int port, Map<String, Void> out) {
        byte[] base = localAddr.getAddress();
        int ownLast = base[3] & 0xFF;
        Map<String, Void> sync = Collections.synchronizedMap(out);

        ExecutorService pool = Executors.newFixedThreadPool(50);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 1; i <= 254; i++) {
            if (i == ownLast) continue;
            final int last = i;
            futures.add(pool.submit(() -> {
                String ip = (base[0] & 0xFF) + "." + (base[1] & 0xFF) + "."
                          + (base[2] & 0xFF) + "." + last;
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(ip, port), 300);
                    // Port responded — this host has a DLNA HTTP server
                    sync.put("http://" + ip + ":" + port + "/device-desc.xml", null);
                    Log.d(TAG, "Subnet scan found DLNA device at " + ip);
                } catch (Exception ignored) {}
            }));
        }
        pool.shutdown();
        try { pool.awaitTermination(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    /** Returns the first non-loopback IPv4 address found on an active interface (WiFi). */
    private static InetAddress getLocalIpv4Address() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return null;
            while (ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback()) continue;
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr;
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "getLocalIpv4Address: " + e.getMessage());
        }
        return null;
    }

    private static String extractHeader(String response, String name) {
        String lower = response.toLowerCase();
        String key = name.toLowerCase() + ":";
        int idx = lower.indexOf(key);
        if (idx < 0) return null;
        int start = idx + key.length();
        int end = response.indexOf('\n', start);
        return response.substring(start, end < 0 ? response.length() : end).trim();
    }

    private static UPnPRenderer fetchDeviceDescription(String locationUrl) throws Exception {
        URL url = new URL(locationUrl);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(3000);
        conn.setReadTimeout(3000);

        String xml;
        try (InputStream is = conn.getInputStream()) {
            xml = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }

        String friendlyName = extractXmlTag(xml, "friendlyName");
        if (friendlyName == null) friendlyName = url.getHost();

        String controlPath = findAvTransportControlUrl(xml);
        if (controlPath == null) return null; // device has no AVTransport service

        // Build absolute control URL from the device's base URL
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

    /** Walks through <service> blocks looking for AVTransport. */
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

    /**
     * Sends the video URL to a UPnP/DLNA renderer via AVTransport SOAP commands
     * (SetAVTransportURI + Play). Runs on a background thread.
     */
    public static void sendToRenderer(UPnPRenderer renderer, String videoUrl) {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            try {
                doSend(renderer.controlUrl, videoUrl);
            } catch (Exception e) {
                Log.e(TAG, "Failed to send to renderer " + renderer.friendlyName, e);
            }
        });
    }

    private static void doSend(String controlUrl, String videoUrl) throws Exception {
        // 1. SetAVTransportURI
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

        // 2. Play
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
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        conn.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"");
        conn.setRequestProperty("SOAPAction", "\"" + soapAction + "\"");
        conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));
        conn.getOutputStream().write(bytes);
        int code = conn.getResponseCode();
        Log.d(TAG, "SOAP [" + soapAction + "] -> HTTP " + code);
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
