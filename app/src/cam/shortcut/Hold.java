package cam.shortcut;

import android.app.ActivityManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;

import java.util.List;

public class Hold extends Service {
    private static final String VLC = "org.videolan.vlc";
    private static final long TICK_MS = 1000L;
    private static final long GIVE_UP_MS = 20000L;

    private PowerManager.WakeLock lock;
    private Handler handler;
    private boolean seenVlc;
    private long startedAt;

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            boolean onTop = vlcOnTop();
            if (onTop) {
                seenVlc = true;
            }
            long elapsed = android.os.SystemClock.elapsedRealtime() - startedAt;
            if (seenVlc && !onTop) {
                stopSelf();
                return;
            }
            if (!seenVlc && elapsed > GIVE_UP_MS) {
                stopSelf();
                return;
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (lock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            lock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE,
                    "cam:screen");
            lock.setReferenceCounted(false);
            lock.acquire();
            startedAt = android.os.SystemClock.elapsedRealtime();
            handler = new Handler();
            handler.postDelayed(watch, TICK_MS);
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (handler != null) {
            handler.removeCallbacks(watch);
        }
        if (lock != null && lock.isHeld()) {
            lock.release();
        }
        lock = null;
        super.onDestroy();
    }

    private boolean vlcOnTop() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
        if (tasks == null || tasks.isEmpty()) {
            return false;
        }
        ComponentName top = tasks.get(0).topActivity;
        return top != null && VLC.equals(top.getPackageName());
    }
}
