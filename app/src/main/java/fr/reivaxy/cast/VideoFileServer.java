package fr.reivaxy.cast;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.util.Log;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;

public class VideoFileServer extends NanoHTTPD {

    private static final String TAG = "VideoFileServer";

    private final Context context;
    private volatile Uri videoUri;

    public VideoFileServer(Context context, int port) {
        super(port);
        this.context = context.getApplicationContext();
    }

    public void setVideoUri(Uri uri) {
        this.videoUri = uri;
    }

    @Override
    public Response serve(IHTTPSession session) {
        // A health request distinguishes an unreachable server from a file/decoder problem.
        if ("/health".equals(session.getUri())) {
            return newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "Cast video server is running");
        }
        Log.d(TAG, "HTTP " + session.getMethod() + " from " + session.getRemoteIpAddress()
                + "; video request=" + "/video".equals(session.getUri()));
        if (videoUri == null || !"/video".equals(session.getUri())) {
            return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "Not found");
        }

        AssetFileDescriptor afd = null;
        try {
            afd = context.getContentResolver().openAssetFileDescriptor(videoUri, "r");
            if (afd == null) {
                return newFixedLengthResponse(Response.Status.NOT_FOUND, MIME_PLAINTEXT, "File not available");
            }

            long fileSize = afd.getLength();
            long fileStartOffset = afd.getStartOffset();

            String mimeType = context.getContentResolver().getType(videoUri);
            if (mimeType == null) mimeType = "video/mp4";

            Map<String, String> headers = session.getHeaders();
            String rangeHeader = headers.get("range");

            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                String rangeSpec = rangeHeader.substring(6);
                String[] parts = rangeSpec.split("-", 2);
                long rangeStart = Long.parseLong(parts[0].trim());
                long rangeEnd = (parts.length > 1 && !parts[1].trim().isEmpty())
                        ? Long.parseLong(parts[1].trim())
                        : fileSize - 1;
                if (rangeEnd >= fileSize) rangeEnd = fileSize - 1;
                long contentLength = rangeEnd - rangeStart + 1;

                FileInputStream fis = new FileInputStream(afd.getFileDescriptor());
                skipFully(fis, fileStartOffset + rangeStart);

                Response response = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mimeType, fis, contentLength);
                response.addHeader("Content-Range", "bytes " + rangeStart + "-" + rangeEnd + "/" + fileSize);
                response.addHeader("Accept-Ranges", "bytes");
                response.addHeader("Content-Length", String.valueOf(contentLength));
                return response;
            } else {
                FileInputStream fis = new FileInputStream(afd.getFileDescriptor());
                skipFully(fis, fileStartOffset);

                Response response = newFixedLengthResponse(Response.Status.OK, mimeType, fis, fileSize);
                response.addHeader("Accept-Ranges", "bytes");
                response.addHeader("Content-Length", String.valueOf(fileSize));
                return response;
            }
        } catch (IOException e) {
            Log.e(TAG, "Error serving video", e);
            if (afd != null) {
                try { afd.close(); } catch (IOException ignored) {}
            }
            return newFixedLengthResponse(Response.Status.INTERNAL_ERROR, MIME_PLAINTEXT, "Error: " + e.getMessage());
        }
    }

    private void skipFully(FileInputStream fis, long bytes) throws IOException {
        long remaining = bytes;
        while (remaining > 0) {
            long skipped = fis.skip(remaining);
            if (skipped <= 0) break;
            remaining -= skipped;
        }
    }
}
