package cam.shortcut;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.view.WindowManager;
import android.widget.FrameLayout;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

public class Open extends Activity {
    static final String TAG = "cam.shortcut";
    // The encoded picture is sideways. A quarter turn clockwise makes it upright.
    static final int PICTURE_ROTATION = 90;

    private MediaPlayer player;
    private Surface surface;
    private int playGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
                        | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                        | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startService(new Intent(this, Listen.class));
        if (streamUrl() == null) {
            finish();
            return;
        }
        installShortcutOnce();
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km.isKeyguardLocked() || km.inKeyguardRestrictedInputMode()) {
            // The external player has no lock-screen flag, so a PIN stays
            // in front of it. Draw the stream in this window instead.
            playInPlace(streamUrl());
            return;
        }
        Play.begin(this, new Runnable() {
            @Override
            public void run() {
                finish();
            }
        });
    }

    @Override
    protected void onDestroy() {
        playGeneration++;
        releasePlayer();
        super.onDestroy();
    }

    private void playInPlace(final String url) {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(0xFF000000);
        final TextureView video = new TextureView(this);
        video.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
                startPlayback(video, texture, url);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
                playGeneration++;
                releasePlayer();
                return true;
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture texture) {
            }
        });
        frame.addView(video, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(frame);
        Intent hold = new Intent(this, Hold.class);
        hold.putExtra("watch", getPackageName());
        startService(hold);
        Intent stop = new Intent(Play.STOP);
        stop.setClassName(Play.VLC, Play.SERVICE);
        try {
            startService(stop);
            Log.i(TAG, "vlc-stop");
        } catch (RuntimeException ex) {
            Log.i(TAG, "vlc-stop-failed");
        }
    }

    private void startPlayback(final TextureView video, SurfaceTexture texture, final String url) {
        releasePlayer();
        final int generation = ++playGeneration;
        surface = new Surface(texture);
        final MediaPlayer mp = new MediaPlayer();
        player = mp;
        mp.setSurface(surface);
        mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer prepared) {
                if (generation != playGeneration) {
                    return;
                }
                orient(video, prepared.getVideoWidth(), prepared.getVideoHeight());
                Log.i(TAG, "player-ready");
                prepared.start();
            }
        });
        mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
            @Override
            public void onVideoSizeChanged(MediaPlayer changed, int width, int height) {
                if (generation != playGeneration) {
                    return;
                }
                orient(video, width, height);
            }
        });
        mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer failed, int what, int extra) {
                Log.i(TAG, "player-error");
                return true;
            }
        });
        // The previous player still owns the decoder for a moment after it is told to stop.
        new Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                if (generation != playGeneration) {
                    return;
                }
                try {
                    mp.setDataSource(Open.this, Uri.parse(url));
                    mp.prepareAsync();
                } catch (Exception ex) {
                    Log.i(TAG, "player-error");
                }
            }
        }, 1500L);
    }

    private void orient(final TextureView video, final int videoWidth, final int videoHeight) {
        video.post(new Runnable() {
            @Override
            public void run() {
                int viewWidth = video.getWidth();
                int viewHeight = video.getHeight();
                if (viewWidth <= 0 || viewHeight <= 0 || videoWidth <= 0 || videoHeight <= 0) {
                    return;
                }
                int rotatedWidth = videoHeight;
                int rotatedHeight = videoWidth;
                float scale = Math.min(viewWidth / (float) rotatedWidth,
                        viewHeight / (float) rotatedHeight);
                float displayWidth = rotatedWidth * scale;
                float displayHeight = rotatedHeight * scale;
                float centerX = viewWidth / 2f;
                float centerY = viewHeight / 2f;
                Matrix matrix = new Matrix();
                matrix.setScale(displayHeight / viewWidth, displayWidth / viewHeight, centerX, centerY);
                matrix.postRotate(PICTURE_ROTATION, centerX, centerY);
                video.setTransform(matrix);
            }
        });
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
    }

    static String streamUrl() {
        File f = new File(Environment.getExternalStorageDirectory(), "camera/stream.txt");
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String line = r.readLine();
            if (line != null) {
                line = line.trim();
                if (line.length() > 0 && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1).trim();
                }
                if (line.startsWith("rtsp://")) {
                    Log.i(TAG, "stream-file");
                    return line;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (Exception ignored) {
                }
            }
        }
        Log.i(TAG, "stream-missing");
        return null;
    }

    private void installShortcutOnce() {
        SharedPreferences prefs = getSharedPreferences("cam", MODE_PRIVATE);
        if (prefs.getBoolean("shortcut", false)) {
            return;
        }
        Intent launch = new Intent(this, Open.class);
        launch.setAction(Intent.ACTION_MAIN);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Intent add = new Intent("com.android.launcher.action.INSTALL_SHORTCUT");
        add.putExtra(Intent.EXTRA_SHORTCUT_INTENT, launch);
        add.putExtra(Intent.EXTRA_SHORTCUT_NAME, "Camera");
        add.putExtra("duplicate", false);
        sendBroadcast(add);
        prefs.edit().putBoolean("shortcut", true).apply();
    }
}
