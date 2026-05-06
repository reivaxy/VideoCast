package fr.reivaxy.cast;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.util.Log;
import android.util.Size;
import androidx.camera.core.ImageProxy;
import fi.iki.elonen.NanoHTTPD;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

public class MjpegServer extends NanoHTTPD {
    private static final String TAG = "MjpegServer";
    private static final String BOUNDARY = "boundary";
    private static final String MIME_TYPE = "multipart/x-mixed-replace; boundary=" + BOUNDARY;
    
    private byte[] currentFrame;
    private final Object lock = new Object();
    private boolean hasObservers = false;
    private volatile Size targetResolution;

    public void setTargetResolution(Size resolution) {
        targetResolution = resolution;
    }

    public MjpegServer(int port) {
        super(port);
    }

    @Override
    public Response serve(IHTTPSession session) {
        Log.d(TAG, "New connection from Chromecast");
        synchronized (lock) {
            hasObservers = true;
        }
        
        InputStream mjpegStream = new InputStream() {
            private byte[] buffer;
            private int pos;

            @Override
            public int read() throws IOException {
                if (buffer == null || pos >= buffer.length) {
                    if (!fillBuffer()) return -1;
                }
                return buffer[pos++] & 0xFF;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (buffer == null || pos >= buffer.length) {
                    if (!fillBuffer()) return -1;
                }
                int available = buffer.length - pos;
                int toCopy = Math.min(len, available);
                System.arraycopy(buffer, pos, b, off, toCopy);
                pos += toCopy;
                return toCopy;
            }

            private boolean fillBuffer() {
                byte[] frame;
                synchronized (lock) {
                    try {
                        lock.wait(5000); 
                    } catch (InterruptedException e) {
                        return false;
                    }
                    frame = currentFrame;
                    if (frame == null) return false;
                }

                // Standard MJPEG part header
                String header = "--" + BOUNDARY + "\r\n" +
                        "Content-Type: image/jpeg\r\n" +
                        "Content-Length: " + frame.length + "\r\n\r\n";
                byte[] h = header.getBytes();
                byte[] f = "\r\n".getBytes();
                
                buffer = new byte[h.length + frame.length + f.length];
                System.arraycopy(h, 0, buffer, 0, h.length);
                System.arraycopy(frame, 0, buffer, h.length, frame.length);
                System.arraycopy(f, 0, buffer, h.length + frame.length, f.length);
                pos = 0;
                return true;
            }
        };

        Response res = newChunkedResponse(Response.Status.OK, MIME_TYPE, mjpegStream);
        res.addHeader("Cache-Control", "no-cache, no-store, must-revalidate");
        res.addHeader("Connection", "keep-alive");
        return res;
    }

    public void pushFrame(ImageProxy image) {
        try {
            synchronized (lock) {
                if (!hasObservers) {
                    return;
                }
            }

            Bitmap bitmap = image.toBitmap();
            if (bitmap != null) {
                int rotation = image.getImageInfo().getRotationDegrees();
                if (rotation != 0) {
                    Matrix matrix = new Matrix();
                    matrix.postRotate(rotation);
                    Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
                    if (rotated != bitmap) {
                        bitmap.recycle();
                        bitmap = rotated;
                    }
                }

                Size target = targetResolution;
                if (target != null
                        && (bitmap.getWidth() != target.getWidth() || bitmap.getHeight() != target.getHeight())) {
                    Bitmap scaled = Bitmap.createScaledBitmap(
                            bitmap, target.getWidth(), target.getHeight(), true);
                    bitmap.recycle();
                    bitmap = scaled;
                }

                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bitmap.compress(Bitmap.CompressFormat.JPEG, 35, out); // Balanced quality
                byte[] jpeg = out.toByteArray();
                bitmap.recycle();

                synchronized (lock) {
                    currentFrame = jpeg;
                    lock.notifyAll();
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Frame error", e);
        } finally {
            image.close();
        }
    }
}