package fr.reivaxy.cast;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.WindowManager;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ScaleGestureDetector;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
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

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";
    private static final int VIDEO_SERVER_PORT = 8081;
    public static final String EXTRA_OPEN_PICKER = "open_picker";

    private static final long HIDE_CONTROLS_DELAY_MS = 3000;

    private ExoPlayer player;
    private PlayerView playerView;
    private View backgroundCover;
    private FloatingActionButton fabPickVideo;
    private FloatingActionButton fabCam;
    private FloatingActionButton fabCast;
    private ImageButton btnPlayPause;
    private ImageButton btnRewind;
    private ImageButton btnForward;
    private ImageButton btnRestart;
    private LinearLayout controlsOverlay;
    private SeekBar videoSeekBar;
    private ImageButton btnSkipToStart;
    private TextView txtVideoTime;

    private final Handler hideControlsHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideControlsRunnable = () -> controlsOverlay.setVisibility(View.GONE);
    private final Handler seekBarUpdateHandler = new Handler(Looper.getMainLooper());
    private Runnable seekBarUpdateRunnable;
    private boolean seekBarTracking = false;

    private float windowBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
    private float brightnessSwipeStartX = -1;
    private float brightnessSwipeStartY = -1;
    private float brightnessSwipeStartBrightness = -1;
    private boolean isBrightnessSwipe = false;
    private static final int BRIGHTNESS_SWIPE_THRESHOLD_PX = 20;

    private AudioManager audioManager;
    private float volumeSwipeStartX = -1;
    private float volumeSwipeStartY = -1;
    private float volumeSwipeStartVolume = -1;
    private boolean isVolumeSwipe = false;

    private LinearLayout brightnessOverlay;
    private LinearLayout volumeOverlay;
    private TextView txtBrightnessValue;
    private TextView txtVolumeValue;

    private static final float MIN_ZOOM = 1.0f;
    private static final float MAX_ZOOM = 4.0f;
    private float currentZoom = 1.0f;
    private float zoomTranslationX = 0f;
    private float zoomTranslationY = 0f;
    private ScaleGestureDetector scaleGestureDetector;
    private float panStartX = 0f;
    private float panStartY = 0f;
    private float panStartTranslationX = 0f;
    private float panStartTranslationY = 0f;
    private boolean isPanGesture = false;
    private static final int PAN_THRESHOLD_PX = 10;

    private Uri currentVideoUri;
    private VideoFileServer videoServer;
    private CastSession castSession;
    private SessionManager sessionManager;
    private MediaRouter mediaRouter;
    private MediaRouteSelector mediaRouteSelector;

    private final SessionManagerListener<CastSession> sessionManagerListener =
            new SessionManagerListener<CastSession>() {
                @Override public void onSessionStarting(@NonNull CastSession session) {}

                @Override
                public void onSessionStarted(@NonNull CastSession session, @NonNull String sessionId) {
                    castSession = session;
                    if (currentVideoUri != null) startCasting();
                }

                @Override public void onSessionStartFailed(@NonNull CastSession session, int error) {}
                @Override public void onSessionEnding(@NonNull CastSession session) {}

                @Override
                public void onSessionEnded(@NonNull CastSession session, int error) {
                    if (castSession == session) castSession = null;
                }

                @Override public void onSessionResuming(@NonNull CastSession session, @NonNull String sessionId) {}

                @Override
                public void onSessionResumed(@NonNull CastSession session, boolean wasSuspended) {
                    castSession = session;
                    if (currentVideoUri != null) startCasting();
                }

                @Override public void onSessionResumeFailed(@NonNull CastSession session, int error) {}
                @Override public void onSessionSuspended(@NonNull CastSession session, int reason) {}
            };

    private final ActivityResultLauncher<Intent> pickVideoLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(),
            result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        try {
                            getContentResolver().takePersistableUriPermission(
                                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        } catch (SecurityException e) {
                            Log.w(TAG, "Could not take persistable permission", e);
                        }
                        loadVideo(uri);
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_video_player);
        // Never expose the last video frame in the system's Recent Apps snapshot.
        setRecentsScreenshotEnabled(false);
        // Keep local playback and all casting modes awake while this screen is visible.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }

        try {
            int currentBrightness = Settings.System.getInt(
                    getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            if (currentBrightness < 128) {
                windowBrightness = 0.5f;
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = windowBrightness;
                getWindow().setAttributes(lp);
            } else {
                windowBrightness = currentBrightness / 255f;
            }
        } catch (Settings.SettingNotFoundException e) {
            Log.w(TAG, "Could not read screen brightness", e);
        }

        playerView = findViewById(R.id.playerView);
        backgroundCover = findViewById(R.id.backgroundCover);
        fabPickVideo = findViewById(R.id.fabPickVideo);
        fabCam = findViewById(R.id.fabCam);
        fabCast = findViewById(R.id.fabCast);

        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        brightnessOverlay = findViewById(R.id.brightnessOverlay);
        volumeOverlay = findViewById(R.id.volumeOverlay);
        txtBrightnessValue = findViewById(R.id.txtBrightnessValue);
        txtVolumeValue = findViewById(R.id.txtVolumeValue);

        scaleGestureDetector = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector detector) {
                        float scaleFactor = detector.getScaleFactor();
                        float newZoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, currentZoom * scaleFactor));
                        if (newZoom == currentZoom) return true;

                        // Focal point in view coordinates (view center is the pivot for scale transforms)
                        float focusX = detector.getFocusX() - playerView.getWidth() / 2f;
                        float focusY = detector.getFocusY() - playerView.getHeight() / 2f;

                        // Adjust translation so the focal point stays fixed on screen
                        zoomTranslationX = focusX - (focusX - zoomTranslationX) * (newZoom / currentZoom);
                        zoomTranslationY = focusY - (focusY - zoomTranslationY) * (newZoom / currentZoom);

                        // Clamp translation so the video doesn't pan outside its zoomed bounds
                        float maxTx = playerView.getWidth() * (newZoom - 1) / 2f;
                        float maxTy = playerView.getHeight() * (newZoom - 1) / 2f;
                        zoomTranslationX = Math.max(-maxTx, Math.min(maxTx, zoomTranslationX));
                        zoomTranslationY = Math.max(-maxTy, Math.min(maxTy, zoomTranslationY));

                        currentZoom = newZoom;
                        playerView.setScaleX(currentZoom);
                        playerView.setScaleY(currentZoom);
                        playerView.setTranslationX(zoomTranslationX);
                        playerView.setTranslationY(zoomTranslationY);
                        return true;
                    }

                    @Override
                    public void onScaleEnd(ScaleGestureDetector detector) {
                        if (currentZoom <= MIN_ZOOM + 0.05f) {
                            currentZoom = MIN_ZOOM;
                            zoomTranslationX = 0f;
                            zoomTranslationY = 0f;
                            playerView.setScaleX(MIN_ZOOM);
                            playerView.setScaleY(MIN_ZOOM);
                            playerView.setTranslationX(0);
                            playerView.setTranslationY(0);
                        }
                    }
                });

        btnPlayPause = findViewById(R.id.btnPlayPause);
        btnRewind = findViewById(R.id.btnRewind);
        btnForward = findViewById(R.id.btnForward);
        btnRestart = findViewById(R.id.btnRestart);
        controlsOverlay = findViewById(R.id.controlsOverlay);
        videoSeekBar = findViewById(R.id.videoSeekBar);
        btnSkipToStart = findViewById(R.id.btnSkipToStart);
        txtVideoTime = findViewById(R.id.txtVideoTime);

        player = new ExoPlayer.Builder(this).build();
        playerView.setPlayer(player);

        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                btnPlayPause.setImageResource(isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                if (playbackState == Player.STATE_ENDED) {
                    showControlsPermanently();
                }
            }
        });

        fabPickVideo.setOnClickListener(v -> openFilePicker());
        fabCam.setOnClickListener(v -> {
            startActivity(new Intent(this, CamCastActivity.class));
        });
        fabCast.setOnClickListener(v -> showCastDialog());
        btnSkipToStart.setOnClickListener(v -> {
            player.seekTo(0);
            player.play();
        });
        btnRewind.setOnClickListener(v ->
                player.seekTo(Math.max(0, player.getCurrentPosition() - 10_000)));
        btnForward.setOnClickListener(v ->
                player.seekTo(player.getCurrentPosition() + 10_000));
        btnRestart.setOnClickListener(v -> {
            player.seekTo(0);
            player.play();
        });
        btnPlayPause.setOnClickListener(v -> {
            if (player.isPlaying()) player.pause(); else player.play();
        });

        videoSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser && player != null) {
                    long duration = player.getDuration();
                    if (duration > 0) {
                        long newPosition = progress * duration / 1000L;
                        player.seekTo(newPosition);
                        updateTimeLabel(newPosition, duration);
                    }
                }
            }
            @Override
            public void onStartTrackingTouch(SeekBar seekBar) { seekBarTracking = true; }
            @Override
            public void onStopTrackingTouch(SeekBar seekBar) { seekBarTracking = false; }
        });

        seekBarUpdateRunnable = new Runnable() {
            @Override
            public void run() {
                if (player != null && !seekBarTracking) {
                    long duration = player.getDuration();
                    if (duration > 0) {
                        int progress = (int) (player.getCurrentPosition() * 1000L / duration);
                        videoSeekBar.setProgress(progress);
                    }
                    updateTimeLabel(player.getCurrentPosition(), duration);
                }
                seekBarUpdateHandler.postDelayed(this, 500);
            }
        };
        seekBarUpdateHandler.post(seekBarUpdateRunnable);

        showControlsTemporarily();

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

        startVideoServer();

        if (getIntent().getBooleanExtra(EXTRA_OPEN_PICKER, false)) {
            openFilePicker();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        scaleGestureDetector.onTouchEvent(ev);
        if (scaleGestureDetector.isInProgress()) {
            isBrightnessSwipe = false;
            isVolumeSwipe = false;
            isPanGesture = false;
            return true;
        }
        int action = ev.getAction();
        if (action == MotionEvent.ACTION_DOWN) {
            panStartX = ev.getRawX();
            panStartY = ev.getRawY();
            panStartTranslationX = zoomTranslationX;
            panStartTranslationY = zoomTranslationY;
            isPanGesture = false;
            brightnessSwipeStartX = ev.getRawX();
            brightnessSwipeStartY = ev.getRawY();
            brightnessSwipeStartBrightness = windowBrightness >= 0 ? windowBrightness : 0.5f;
            isBrightnessSwipe = false;
            volumeSwipeStartX = ev.getRawX();
            volumeSwipeStartY = ev.getRawY();
            int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            volumeSwipeStartVolume = (float) audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVol;
            isVolumeSwipe = false;
            boolean isVisible = controlsOverlay.getVisibility() == View.VISIBLE;
            boolean onAlwaysVisibleButton = isTouchInsideView(fabPickVideo, ev)
                    || isTouchInsideView(fabCam, ev)
                    || isTouchInsideView(fabCast, ev);
            if (isVisible && player != null && player.isPlaying()
                    && !isTouchInsideView(controlsOverlay, ev)
                    && !onAlwaysVisibleButton) {
                hideControlsHandler.removeCallbacks(hideControlsRunnable);
                controlsOverlay.setVisibility(View.GONE);
                return true;
            } else if (!isVisible && !onAlwaysVisibleButton) {
                showControlsTemporarily();
                return true;
            } else {
                showControlsTemporarily();
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            float dx = Math.abs(ev.getRawX() - brightnessSwipeStartX);
            float dy = Math.abs(ev.getRawY() - brightnessSwipeStartY);
            // Detect pan gesture when zoomed (takes priority over brightness/volume swipes)
            if (currentZoom > MIN_ZOOM + 0.05f && !isBrightnessSwipe && !isVolumeSwipe) {
                float moveDx = Math.abs(ev.getRawX() - panStartX);
                float moveDy = Math.abs(ev.getRawY() - panStartY);
                if (!isPanGesture && (moveDx > PAN_THRESHOLD_PX || moveDy > PAN_THRESHOLD_PX)) {
                    isPanGesture = true;
                }
                if (isPanGesture) {
                    float newTx = panStartTranslationX + (ev.getRawX() - panStartX);
                    float newTy = panStartTranslationY + (ev.getRawY() - panStartY);
                    float maxTx = playerView.getWidth() * (currentZoom - 1) / 2f;
                    float maxTy = playerView.getHeight() * (currentZoom - 1) / 2f;
                    zoomTranslationX = Math.max(-maxTx, Math.min(maxTx, newTx));
                    zoomTranslationY = Math.max(-maxTy, Math.min(maxTy, newTy));
                    playerView.setTranslationX(zoomTranslationX);
                    playerView.setTranslationY(zoomTranslationY);
                    return true;
                }
            }
            if (!isBrightnessSwipe && !isVolumeSwipe && dy > BRIGHTNESS_SWIPE_THRESHOLD_PX && dy > dx * 2) {
                if (brightnessSwipeStartX < playerView.getWidth() / 2f) {
                    isBrightnessSwipe = true;
                } else {
                    isVolumeSwipe = true;
                }
            }
            if (isBrightnessSwipe) {
                float delta = (brightnessSwipeStartY - ev.getRawY()) / playerView.getHeight();
                float newBrightness = Math.max(0f, Math.min(1f, brightnessSwipeStartBrightness + delta));
                setWindowBrightness(newBrightness);
                txtBrightnessValue.setText(Math.round(newBrightness * 100) + "%");
                brightnessOverlay.setVisibility(View.VISIBLE);
                return true;
            } else if (isVolumeSwipe) {
                float delta = (volumeSwipeStartY - ev.getRawY()) / playerView.getHeight();
                int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int newVol = Math.max(0, Math.min(maxVol, Math.round((volumeSwipeStartVolume + delta) * maxVol)));
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0);
                txtVolumeValue.setText(Math.round((float) newVol / maxVol * 100) + "%");
                volumeOverlay.setVisibility(View.VISIBLE);
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (isPanGesture) {
                isPanGesture = false;
                return true;
            }
            if (isBrightnessSwipe || isVolumeSwipe) {
                isBrightnessSwipe = false;
                isVolumeSwipe = false;
                brightnessOverlay.setVisibility(View.GONE);
                volumeOverlay.setVisibility(View.GONE);
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void setWindowBrightness(float brightness) {
        windowBrightness = brightness;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = brightness;
        getWindow().setAttributes(lp);
    }

    private boolean isTouchInsideView(View view, MotionEvent ev) {
        return isInsideViewAt(view, ev.getRawX(), ev.getRawY());
    }

    private boolean isInsideViewAt(View view, float rawX, float rawY) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        return rawX >= location[0] && rawX <= location[0] + view.getWidth()
                && rawY >= location[1] && rawY <= location[1] + view.getHeight();
    }

    private void showControlsTemporarily() {
        controlsOverlay.setVisibility(View.VISIBLE);
        hideControlsHandler.removeCallbacks(hideControlsRunnable);
        if (player != null && player.getPlaybackState() != Player.STATE_ENDED) {
            hideControlsHandler.postDelayed(hideControlsRunnable, HIDE_CONTROLS_DELAY_MS);
        }
    }

    private void showControlsPermanently() {
        hideControlsHandler.removeCallbacks(hideControlsRunnable);
        controlsOverlay.setVisibility(View.VISIBLE);
    }

    private void updateTimeLabel(long positionMs, long durationMs) {
        if (txtVideoTime == null) return;
        if (durationMs <= 0) {
            txtVideoTime.setText("00:00:00");
            return;
        }
        String current = formatHms(positionMs);
        String total = formatHms(durationMs);
        txtVideoTime.setText(current + " / " + total);
    }

    private String formatHms(long timeMs) {
        long totalSeconds = Math.max(0, timeMs / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
    }

    private void openFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("video/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        if (currentVideoUri != null) {
            intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, currentVideoUri);
        }
        // Force the system DocumentsUI, bypassing third-party file managers
        for (String pkg : new String[]{"com.android.documentsui", "com.google.android.documentsui"}) {
            intent.setPackage(pkg);
            if (getPackageManager().resolveActivity(intent, 0) != null) break;
            intent.setPackage(null);
        }
        pickVideoLauncher.launch(intent);
    }

    private void loadVideo(Uri uri) {
        currentVideoUri = uri;
        videoServer.setVideoUri(uri);
        player.setMediaItem(MediaItem.fromUri(uri));
        player.prepare();
        player.play();
    }

    private void startVideoServer() {
        if (videoServer != null && videoServer.isAlive()) return;
        if (videoServer != null) videoServer.stop();
        videoServer = new VideoFileServer(this, VIDEO_SERVER_PORT);
        videoServer.setVideoUri(currentVideoUri);
        try {
            videoServer.start();
            Log.i(TAG, "Video HTTP server listening on all interfaces, port " + VIDEO_SERVER_PORT);
        } catch (IOException e) {
            Log.e(TAG, "Video server start failed", e);
            Toast.makeText(this, "Video server could not start on port " + VIDEO_SERVER_PORT
                    + ". Close other casting apps and try again.", Toast.LENGTH_LONG).show();
        }
    }

    private boolean prepareVideoForCasting() {
        if (currentVideoUri == null) {
            Toast.makeText(this, "Please open a video file first", Toast.LENGTH_SHORT).show();
            return false;
        }
        startVideoServer();
        if (!videoServer.isAlive()) return false;
        videoServer.setVideoUri(currentVideoUri);
        try (android.content.res.AssetFileDescriptor descriptor =
                     getContentResolver().openAssetFileDescriptor(currentVideoUri, "r")) {
            if (descriptor == null) throw new IOException("Video file is unavailable");
        } catch (IOException | SecurityException e) {
            Log.e(TAG, "Selected video is not readable", e);
            Toast.makeText(this, "Cannot read this video. Select the file again.", Toast.LENGTH_LONG).show();
            return false;
        }
        return true;
    }

    private void showCastDialog() {
        if (!prepareVideoForCasting()) return;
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
                                if (!prepareVideoForCasting()) return;
                                String ipAddress = getIpAddress();
                                if (ipAddress != null) {
                                    String videoUrl = "http://" + ipAddress + ":" + VIDEO_SERVER_PORT + "/video";
                                    UPnPDiscovery.sendToRenderer(renderer, videoUrl, error -> runOnUiThread(() ->
                                            Toast.makeText(this, error == null
                                                    ? "Playback requested on " + renderer.friendlyName
                                                    : error, Toast.LENGTH_LONG).show()));
                                } else {
                                    Toast.makeText(this, "Could not determine a Wi-Fi/LAN IP address", Toast.LENGTH_LONG).show();
                                }
                            }
                        })
                        .show();
            });
        });
    }

    private void startCasting() {
        if (castSession == null) return;
        RemoteMediaClient remoteMediaClient = castSession.getRemoteMediaClient();
        if (remoteMediaClient == null) return;
        if (!prepareVideoForCasting()) return;

        String ipAddress = getIpAddress();
        if (ipAddress == null) {
            Toast.makeText(this, "Could not determine IP address", Toast.LENGTH_SHORT).show();
            return;
        }

        String videoUrl = "http://" + ipAddress + ":" + VIDEO_SERVER_PORT + "/video";
        Log.d(TAG, "Casting video URL: " + videoUrl);

        String mimeType = getContentResolver().getType(currentVideoUri);
        if (mimeType == null) mimeType = "video/mp4";

        MediaMetadata metadata = new MediaMetadata(MediaMetadata.MEDIA_TYPE_MOVIE);
        metadata.putString(MediaMetadata.KEY_TITLE, "Local Video");

        MediaInfo mediaInfo = new MediaInfo.Builder(videoUrl)
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(mimeType)
                .setMetadata(metadata)
                .build();

        remoteMediaClient.load(new MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .setCurrentTime(player.getCurrentPosition() / 1000L)
                .build());
    }

    private String getIpAddress() {
        try {
            for (Enumeration<NetworkInterface> en = NetworkInterface.getNetworkInterfaces();
                 en.hasMoreElements(); ) {
                NetworkInterface intf = en.nextElement();
                for (Enumeration<InetAddress> addrs = intf.getInetAddresses();
                     addrs.hasMoreElements(); ) {
                    InetAddress addr = addrs.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (SocketException e) {
            Log.e(TAG, "Error getting IP address", e);
        }
        return null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        playerView.setVisibility(View.VISIBLE);
        backgroundCover.setVisibility(View.GONE);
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
        // Cover controls as well as video, and hide the separate video surface.
        backgroundCover.setVisibility(View.VISIBLE);
        playerView.setVisibility(View.INVISIBLE);
        super.onPause();
        if (sessionManager != null)
            sessionManager.removeSessionManagerListener(sessionManagerListener, CastSession.class);
        if (mediaRouter != null) {
            mediaRouter.removeCallback(new MediaRouter.Callback() {});
        }
        player.pause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        hideControlsHandler.removeCallbacksAndMessages(null);
        seekBarUpdateHandler.removeCallbacksAndMessages(null);
        player.release();
        if (videoServer != null) videoServer.stop();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
