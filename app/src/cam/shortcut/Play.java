package cam.shortcut;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.List;

/**
 * Stops the player through its own service, then opens the stream again.
 * A plain broadcast does not reach that service, and opening the video
 * activity on top of a live picture leaves a black surface.
 */
public final class Play {
    static final String VLC = "org.videolan.vlc";
    static final String PLAYER = "org.videolan.vlc.gui.video.VideoPlayerActivity";
    static final String SERVICE = "org.videolan.vlc.PlaybackService";
    static final String STOP = "org.videolan.vlc.remote.Stop";
    static final long RESTART_MS = 2000L;

    static final Object GATE = new Object();
    static boolean busy;

    private Play() {
    }

    static void begin(final Context context, final Runnable done) {
        final String url = Open.streamUrl();
        if (url == null) {
            if (done != null) {
                done.run();
            }
            return;
        }
        synchronized (GATE) {
            if (busy) {
                if (done != null) {
                    done.run();
                }
                return;
            }
            busy = true;
        }
        final boolean running = vlcRunning(context);
        if (running) {
            Intent stop = new Intent(STOP);
            stop.setClassName(VLC, SERVICE);
            try {
                context.startService(stop);
                Log.i(Open.TAG, "vlc-stop");
            } catch (RuntimeException ex) {
                Log.i(Open.TAG, "vlc-stop-failed");
            }
        }
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    context.startService(new Intent(context, Hold.class));
                    Intent play = new Intent(Intent.ACTION_VIEW);
                    play.setClassName(VLC, PLAYER);
                    play.setData(Uri.parse(url));
                    play.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(play);
                    Log.i(Open.TAG, "vlc-start");
                } catch (RuntimeException ex) {
                    Log.i(Open.TAG, "vlc-missing");
                } finally {
                    synchronized (GATE) {
                        busy = false;
                    }
                    if (done != null) {
                        done.run();
                    }
                }
            }
        }, running ? RESTART_MS : 0L);
    }

    private static boolean vlcRunning(Context context) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        if (procs != null) {
            for (int p = 0; p < procs.size(); p++) {
                String[] pkgs = procs.get(p).pkgList;
                if (pkgs == null) {
                    continue;
                }
                for (int i = 0; i < pkgs.length; i++) {
                    if (VLC.equals(pkgs[i])) {
                        return true;
                    }
                }
            }
        }
        List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(20);
        if (tasks != null) {
            for (int t = 0; t < tasks.size(); t++) {
                ActivityManager.RunningTaskInfo task = tasks.get(t);
                if (task.topActivity != null && VLC.equals(task.topActivity.getPackageName())) {
                    return true;
                }
                if (task.baseActivity != null && VLC.equals(task.baseActivity.getPackageName())) {
                    return true;
                }
            }
        }
        return false;
    }
}
