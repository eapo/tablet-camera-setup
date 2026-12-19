package cam.shortcut;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

public class Open extends Activity {
    static final String TAG = "cam.shortcut";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String url = streamUrl();
        if (url == null) {
            finish();
            return;
        }
        installShortcutOnce();
        startService(new Intent(this, Hold.class));
        Intent play = new Intent(Intent.ACTION_VIEW);
        play.setClassName("org.videolan.vlc", "org.videolan.vlc.gui.video.VideoPlayerActivity");
        play.setData(Uri.parse(url));
        startActivity(play);
        finish();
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
