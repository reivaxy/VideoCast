package fr.reivaxy.cast;

import android.app.AlertDialog;
import android.Manifest;
import android.app.ProgressDialog;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.util.Range;
import android.util.Size;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import androidx.camera.camera2.interop.Camera2CameraControl;
import androidx.camera.camera2.interop.CaptureRequestOptions;
import androidx.camera.camera2.interop.ExperimentalCamera2Interop;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ExposureState;
import androidx.camera.core.ZoomState;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCase;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.MediaStoreOutputOptions;
import androidx.camera.video.PendingRecording;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Observer;
import androidx.mediarouter.media.MediaRouteSelector;
import androidx.mediarouter.media.MediaRouter;

import com.google.android.gms.cast.CastMediaControlIntent;
import com.google.android.gms.cast.MediaInfo;
import com.google.android.gms.cast.MediaLoadRequestData;
import com.google.android.gms.cast.MediaMetadata;
import com.google.android.gms.cast.framework.CastContext;
import com.google.android.gms.cast.framework.CastSession;
import com.google.android.gms.cast.framework.SessionManager;
import com.google.android.gms.cast.framework.SessionManagerListener;
import com.google.android.gms.cast.framework.media.RemoteMediaClient;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.common.util.concurrent.ListenableFuture;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@ExperimentalCamera2Interop
public class CamCastActivity extends AppCompatActivity {

    private static final String TAG = "CamCastActivity";
    private static final int REQUEST_CODE_PERMISSIONS = 10;
    private static final int VIDEO_SERVER_PORT = 8081;
    private static final String[] REQUIRED_PERMISSIONS = new String[]{
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
    };
    private static final int SERVER_PORT = 8080;

    private PreviewView viewFinder;
    private FloatingActionButton fabFlash;
    private FloatingActionButton fabRecord;
    private FloatingActionButton fabVideoFile;
    private FloatingActionButton fabSwitchCamera;
    private FloatingActionButton fabCamCast;
    private Spinner resolutionSpinner;
    private Camera camera;
    private boolean isFlashOn = false;
    private boolean isUsingFrontCamera = false;
    private VideoCapture<Recorder> videoCapture;
    private Recording activeRecording;
    private boolean isRecording = false;
    private SwitchCompat switchAudio;
    private SeekBar zoomSeekBar;
    private SeekBar exposureSeekBar;
    private Spinner whiteBalanceSpinner;
    private float minZoomRatio = 1.0f;
    private float maxZoomRatio = 1.0f;

    private static final String[] WB_LABELS = {
            "Auto", "Daylight", "Cloudy", "Fluorescent", "Incandescent", "Shade", "Twilight"
    };
    private static final int[] WB_MODES = {
            CameraMetadata.CONTROL_AWB_MODE_AUTO,
            CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT,
            CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT,
            CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT,
            CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT,
            CameraMetadata.CONTROL_AWB_MODE_SHADE,
            CameraMetadata.CONTROL_AWB_MODE_TWILIGHT
    };

    private CastSession castSession;
    private SessionManager sessionManager;
    private MediaRouter mediaRouter;
    private MediaRouteSelector mediaRouteSelector;
    private final SessionManagerListener<CastSession> sessionManagerListener = new SessionManagerListenerImpl();

    private MjpegServer mjpegServer;
    private ExecutorService cameraExecutor;
    private ProcessCameraProvider cameraProvider;

    private final Size[] availableResolutions = {
            new Size(1920, 1080),
            new Size(1280, 720),
            new Size(640, 480),
            new Size(320, 240)
    };

    private class SessionManagerListenerImpl implements SessionManagerListener<CastSession> {
        @Override public void onSessionStarting(@NonNull CastSession session) {}
        @Override
        public void onSessionStarted(@NonNull CastSession session, @NonNull String sessionId) {
            castSession = session;
            Log.d(TAG, "Cast session started");
            startCasting();
        }
        @Override public void onSessionStartFailed(@NonNull CastSession session, int error) {
            Log.e(TAG, "Cast session start failed: " + error);
        }
        @Override public void onSessionEnding(@NonNull CastSession session) {}
        @Override
        public void onSessionEnded(@NonNull CastSession session, int error) {
            if (castSession == session) castSession = null;
            Log.d(TAG, "Cast session ended");
        }
        @Override public void onSessionResuming(@NonNull CastSession session, @NonNull String sessionId) {}
        @Override
        public void onSessionResumed(@NonNull CastSession session, boolean wasSuspended) {
            castSession = session;
            Log.d(TAG, "Cast session resumed");
            startCasting();
        }
        @Override public void onSessionResumeFailed(@NonNull CastSession session, int error) {}
        @Override public void onSessionSuspended(@NonNull CastSession session, int reason) {}
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_cam_cast);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        viewFinder = findViewById(R.id.viewFinder);
        fabFlash = findViewById(R.id.fabFlash);
        resolutionSpinner = findViewById(R.id.resolutionSpinner);
        fabRecord = findViewById(R.id.fabRecord);
        fabVideoFile = findViewById(R.id.fabVideoFile);
        fabSwitchCamera = findViewById(R.id.fabSwitchCamera);
        fabCamCast = findViewById(R.id.fabCamCast);
        switchAudio = findViewById(R.id.switchAudio);
        zoomSeekBar = findViewById(R.id.zoomSeekBar);
        exposureSeekBar = findViewById(R.id.exposureSeekBar);
        whiteBalanceSpinner = findViewById(R.id.whiteBalanceSpinner);

        if (!BuildConfig.RECORDING_ENABLED) {
            fabRecord.setVisibility(View.GONE);
            switchAudio.setVisibility(View.GONE);
        }

        setupResolutionSpinner();
        setupZoomSeekBar();
        setupExposureSeekBar();
        setupWhiteBalanceSpinner();

        try {
            CastContext castContext = CastContext.getSharedInstance(this);
            sessionManager = castContext.getSessionManager();
            mediaRouter = MediaRouter.getInstance(this);
            mediaRouteSelector = new MediaRouteSelector.Builder()
                    .addControlCategory(CastMediaControlIntent.categoryForCast(castContext.getCastOptions().getReceiverApplicationId()))
                    .build();
        } catch (Exception e) {
            Log.e(TAG, "Cast SDK init failed", e);
        }

        cameraExecutor = Executors.newSingleThreadExecutor();
        startServer();

        if (allPermissionsGranted()) {
            initCamera();
        } else {
            ActivityCompat.requestPermissions(this, REQUIRED_PERMISSIONS, REQUEST_CODE_PERMISSIONS);
        }

        fabFlash.setOnClickListener(v -> toggleFlash());
        fabRecord.setOnClickListener(v -> toggleRecording());
        fabVideoFile.setOnClickListener(v -> finish());
        fabSwitchCamera.setOnClickListener(v -> switchCamera());
        fabCamCast.setOnClickListener(v -> showCastDialog());
    }

    private void setupResolutionSpinner() {
        List<String> options = new ArrayList<>();
        for (Size size : availableResolutions) {
            options.add(size.getWidth() + "x" + size.getHeight());
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        resolutionSpinner.setAdapter(adapter);
        resolutionSpinner.setSelection(0); // Default to max resolution (1080p)

        resolutionSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (cameraProvider != null) {
                    startCamera(availableResolutions[position]);
                }
            }
            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void startServer() {
        mjpegServer = new MjpegServer(SERVER_PORT);
        try {
            mjpegServer.start();
        } catch (IOException e) {
            Log.e(TAG, "Server start failed", e);
        }
    }

    private void initCamera() {
        Log.d(TAG, "Initializing camera");
        ListenableFuture<ProcessCameraProvider> cameraProviderFuture = ProcessCameraProvider.getInstance(this);
        cameraProviderFuture.addListener(() -> {
            try {
                cameraProvider = cameraProviderFuture.get();
                startCamera(availableResolutions[resolutionSpinner.getSelectedItemPosition()]);
            } catch (ExecutionException | InterruptedException e) {
                Log.e(TAG, "Camera init failed", e);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void startCamera(Size resolution) {
        if (cameraProvider == null) {
            Log.w(TAG, "startCamera: cameraProvider is null");
            return;
        }
        mjpegServer.setTargetResolution(resolution);
        Log.d(TAG, "Starting camera with resolution: " + resolution);

        ResolutionSelector resolutionSelector = new ResolutionSelector.Builder()
                .setResolutionStrategy(new ResolutionStrategy(resolution, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build();

        Preview preview = new Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build();
        preview.setSurfaceProvider(viewFinder.getSurfaceProvider());

        ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build();

        imageAnalysis.setAnalyzer(cameraExecutor, image -> {
            if (mjpegServer != null) {
                mjpegServer.pushFrame(image);
            } else {
                image.close();
            }
        });

        List<UseCase> useCases = new ArrayList<>();
        useCases.add(preview);
        useCases.add(imageAnalysis);

        if (BuildConfig.RECORDING_ENABLED) {
            boolean is4x3 = (resolution.getWidth() * 3 == resolution.getHeight() * 4);
            Quality videoQuality = is4x3 ? Quality.SD : Quality.HIGHEST;
            Recorder recorder = new Recorder.Builder()
                    .setQualitySelector(QualitySelector.from(videoQuality,
                            FallbackStrategy.higherQualityOrLowerThan(videoQuality)))
                    .build();
            videoCapture = VideoCapture.withOutput(recorder);
            useCases.add(videoCapture);
        }

        try {
            cameraProvider.unbindAll();
            CameraSelector cameraSelector = isUsingFrontCamera
                    ? CameraSelector.DEFAULT_FRONT_CAMERA
                    : CameraSelector.DEFAULT_BACK_CAMERA;
            camera = cameraProvider.bindToLifecycle(this, cameraSelector, useCases.toArray(new UseCase[0]));
            
            CameraInfo cameraInfo = camera.getCameraInfo();
            updateZoomUI(cameraInfo);
            updateExposureUI();
            applyWhiteBalance(whiteBalanceSpinner.getSelectedItemPosition());

            if (isFlashOn) camera.getCameraControl().enableTorch(true);
            Log.d(TAG, "Camera bound successfully");
        } catch (Exception e) {
            Log.e(TAG, "Binding failed", e);
            Toast.makeText(this, "Failed to start camera at this resolution", Toast.LENGTH_SHORT).show();
        }
    }

    private void setupZoomSeekBar() {
        zoomSeekBar.setMax(100);
        zoomSeekBar.setProgress(0);
        zoomSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && camera != null && maxZoomRatio > minZoomRatio) {
                    float ratio = minZoomRatio + (maxZoomRatio - minZoomRatio) * (progress / 100.0f);
                    camera.getCameraControl().setZoomRatio(ratio);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private void setupExposureSeekBar() {
        exposureSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && camera != null) {
                    ExposureState state = camera.getCameraInfo().getExposureState();
                    if (state.isExposureCompensationSupported()) {
                        int lower = state.getExposureCompensationRange().getLower();
                        camera.getCameraControl().setExposureCompensationIndex(lower + progress);
                    }
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
    }

    private void setupWhiteBalanceSpinner() {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, WB_LABELS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        whiteBalanceSpinner.setAdapter(adapter);
        whiteBalanceSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                applyWhiteBalance(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
    }

    private void applyWhiteBalance(int position) {
        if (camera == null) return;
        try {
            Camera2CameraControl camera2Control = Camera2CameraControl.from(camera.getCameraControl());
            CaptureRequestOptions options = new CaptureRequestOptions.Builder()
                    .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, WB_MODES[position])
                    .build();
            camera2Control.addCaptureRequestOptions(options);
        } catch (Exception e) {
            Log.e(TAG, "Failed to apply white balance", e);
        }
    }

    private void updateZoomUI(CameraInfo cameraInfo) {
        cameraInfo.getZoomState().observe(this, new Observer<ZoomState>() {
            @Override
            public void onChanged(ZoomState zoomState) {
                minZoomRatio = zoomState.getMinZoomRatio();
                maxZoomRatio = zoomState.getMaxZoomRatio();
                float current = zoomState.getZoomRatio();
                int progress = (maxZoomRatio > minZoomRatio)
                        ? Math.round((current - minZoomRatio) / (maxZoomRatio - minZoomRatio) * 100)
                        : 0;
                zoomSeekBar.setProgress(progress);
                cameraInfo.getZoomState().removeObserver(this);
            }
        });
    }

    private void updateExposureUI() {
        if (camera == null) return;
        ExposureState state = camera.getCameraInfo().getExposureState();
        if (state.isExposureCompensationSupported()) {
            Range<Integer> range = state.getExposureCompensationRange();
            exposureSeekBar.setMax(range.getUpper() - range.getLower());
            exposureSeekBar.setProgress(-range.getLower()); // center = EV 0
            exposureSeekBar.setVisibility(View.VISIBLE);
        } else {
            exposureSeekBar.setVisibility(View.GONE);
        }
    }

    private void toggleRecording() {
        if (!BuildConfig.RECORDING_ENABLED) return;
        if (isRecording) {
            stopRecording();
        } else {
            startRecording();
        }
    }

    private void startRecording() {
        if (videoCapture == null) return;

        String name = "Cast_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Cast");

        MediaStoreOutputOptions outputOptions = new MediaStoreOutputOptions.Builder(
                getContentResolver(), MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                .setContentValues(values)
                .build();

        PendingRecording pending = videoCapture.getOutput()
                .prepareRecording(this, outputOptions);
        if (switchAudio.isChecked()) {
            pending = pending.withAudioEnabled();
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(this), event -> {
            if (event instanceof VideoRecordEvent.Start) {
                isRecording = true;
                fabRecord.setImageResource(R.drawable.ic_stop);
                Toast.makeText(this, "Recording started", Toast.LENGTH_SHORT).show();
            } else if (event instanceof VideoRecordEvent.Finalize) {
                isRecording = false;
                fabRecord.setImageResource(R.drawable.ic_record);
                VideoRecordEvent.Finalize fin = (VideoRecordEvent.Finalize) event;
                if (!fin.hasError()) {
                    Toast.makeText(this, "Video saved to Movies/Cast", Toast.LENGTH_LONG).show();
                } else {
                    Log.e(TAG, "Recording error: " + fin.getError());
                    Toast.makeText(this, "Recording failed", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void stopRecording() {
        if (activeRecording != null) {
            activeRecording.stop();
            activeRecording = null;
        }
    }

    private void switchCamera() {
        isUsingFrontCamera = !isUsingFrontCamera;
        if (isFlashOn) {
            isFlashOn = false;
            fabFlash.setImageResource(R.drawable.ic_flash_off);
        }
        if (cameraProvider != null) {
            startCamera(availableResolutions[resolutionSpinner.getSelectedItemPosition()]);
        }
    }

    private void toggleFlash() {
        if (camera != null && camera.getCameraInfo().hasFlashUnit()) {
            isFlashOn = !isFlashOn;
            camera.getCameraControl().enableTorch(isFlashOn);
            fabFlash.setImageResource(isFlashOn ? R.drawable.ic_flash_on : R.drawable.ic_flash_off);
            Log.d(TAG, "Torch toggled: " + isFlashOn);
        }
    }

    private void showCastDialog() {
        String ipAddress = getIpAddress();
        if (ipAddress == null) {
            Toast.makeText(this, "Could not determine IP address", Toast.LENGTH_SHORT).show();
            return;
        }
        ProgressDialog progressDialog = ProgressDialog.show(this, "", "Searching for devices...", true);

        UPnPDiscovery.discover(renderers -> {
            runOnUiThread(() -> {
                progressDialog.dismiss();
                List<MediaRouter.RouteInfo> routes = new ArrayList<>();
                for (MediaRouter.RouteInfo route : mediaRouter.getRoutes()) {
                    if (route.matchesSelector(mediaRouteSelector)) {
                        routes.add(route);
                    }
                }

                List<String> deviceNames = new ArrayList<>();
                for (MediaRouter.RouteInfo route : routes) {
                    deviceNames.add(route.getName() + " (Chromecast)");
                }
                for (UPnPRenderer renderer : renderers) {
                    deviceNames.add(renderer.friendlyName + " (UPnP/DLNA)");
                }

                if (deviceNames.isEmpty()) {
                    Toast.makeText(this, "No devices found", Toast.LENGTH_SHORT).show();
                    return;
                }
                String streamUrl = "http://" + ipAddress + ":" + SERVER_PORT;

                new AlertDialog.Builder(this)
                        .setTitle("Select Cast Device")
                        .setItems(deviceNames.toArray(new String[0]), (dialog, which) -> {
                            if (which < routes.size()) {
                                MediaRouter.RouteInfo selectedRoute = routes.get(which);
                                mediaRouter.selectRoute(selectedRoute);
                                Toast.makeText(this, "Connecting to " + selectedRoute.getName(), Toast.LENGTH_SHORT).show();
                            } else {
                                int upnpIndex = which - routes.size();
                                UPnPRenderer renderer = renderers.get(upnpIndex);
                                resolutionSpinner.setSelection(1); // Switch to 1280x720
                                UPnPDiscovery.sendToRenderer(renderer, streamUrl);
                                Toast.makeText(this, "Casting to " + renderer.friendlyName, Toast.LENGTH_SHORT).show();

                            }
                        })
                        .show();
            });
        });
    }

    private void startCasting() {
        if (castSession == null) {
            Log.w(TAG, "startCasting: castSession is null");
            return;
        }
        RemoteMediaClient remoteMediaClient = castSession.getRemoteMediaClient();
        if (remoteMediaClient == null) {
            Log.w(TAG, "startCasting: remoteMediaClient is null");
            return;
        }

        String ipAddress = getIpAddress();
        if (ipAddress == null) {
            Toast.makeText(this, "Could not determine phone IP address", Toast.LENGTH_SHORT).show();
            return;
        }

        String streamUrl = "http://" + ipAddress + ":" + SERVER_PORT;
        Log.d(TAG, "Casting stream URL: " + streamUrl);

        MediaMetadata metadata = new MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE);
        metadata.putString(MediaMetadata.KEY_TITLE, "Camera Live Feed");

        MediaInfo mediaInfo = new MediaInfo.Builder(streamUrl)
                .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
                .setContentType("image/jpeg")
                .setMetadata(metadata)
                .build();

        remoteMediaClient.load(new MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .build());
    }

    private String getIpAddress() {
        try {
            for (Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces(); en.hasMoreElements(); ) {
                NetworkInterface intf = en.nextElement();
                for (Enumeration<InetAddress> enumIpAddr = intf.getInetAddresses(); enumIpAddr.hasMoreElements(); ) {
                    InetAddress inetAddress = enumIpAddr.nextElement();
                    if (!inetAddress.isLoopbackAddress() && inetAddress instanceof Inet4Address) {
                        return inetAddress.getHostAddress();
                    }
                }
            }
        } catch (SocketException ex) {
            Log.e(TAG, "Error getting IP address", ex);
        }
        return null;
    }

    private boolean allPermissionsGranted() {
        for (String permission : REQUIRED_PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_CODE_PERMISSIONS) {
            if (allPermissionsGranted()) {
                initCamera();
            } else {
                Toast.makeText(this, "Camera permission is required", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopRecording();
        if (mjpegServer != null) mjpegServer.stop();
        if (cameraExecutor != null) cameraExecutor.shutdown();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sessionManager != null)
            sessionManager.addSessionManagerListener(sessionManagerListener, CastSession.class);
        if (castSession == null && sessionManager != null)
            castSession = sessionManager.getCurrentCastSession();
        if (mediaRouter != null && mediaRouteSelector != null) {
            mediaRouter.addCallback(mediaRouteSelector, new MediaRouter.Callback() {}, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sessionManager != null)
            sessionManager.removeSessionManagerListener(sessionManagerListener, CastSession.class);
        if (mediaRouter != null) {
            mediaRouter.removeCallback(new MediaRouter.Callback() {});
        }
    }
}
