package cam.shortcut;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.VideoView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

public class Open extends Activity {
    static final String TAG = "cam.shortcut";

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

    private void playInPlace(final String url) {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(0xFF000000);
        final VideoView video = new VideoView(this);
        frame.addView(video, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));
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
        new Handler().postDelayed(new Runnable() {
            @Override
            public void run() {
                video.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                    @Override
                    public void onPrepared(MediaPlayer mp) {
                        mp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT);
                        Log.i(TAG, "player-ready");
                        video.start();
                    }
                });
                video.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                    @Override
                    public boolean onError(MediaPlayer mp, int what, int extra) {
                        Log.i(TAG, "player-error");
                        return true;
                    }
                });
                video.setVideoURI(Uri.parse(url));
            }
        }, 1500L);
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
