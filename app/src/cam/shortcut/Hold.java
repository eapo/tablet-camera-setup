package cam.shortcut;

import android.app.ActivityManager;
import android.app.KeyguardManager;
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
    private KeyguardManager.KeyguardLock guard;
    private boolean guardOff;
    private Handler handler;
    private boolean seenVlc;
    private long startedAt;
    private String watchPkg = VLC;

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            boolean onTop = watchedOnTop();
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
        if (guard == null) {
            KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
            guard = km.newKeyguardLock("cam:keyguard");
        }
        // disableKeyguard is counted. Call it once until the screen lock is released.
        if (!guardOff) {
            guard.disableKeyguard();
            guardOff = true;
        }
        if (lock == null) {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            lock = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                            | PowerManager.ACQUIRE_CAUSES_WAKEUP
                            | PowerManager.ON_AFTER_RELEASE,
                    "cam:screen");
            lock.setReferenceCounted(false);
            handler = new Handler();
            handler.postDelayed(watch, TICK_MS);
        } else if (lock.isHeld()) {
            // The power button can turn the screen off while this lock is
            // held. Wakeup only happens on a new acquire.
            lock.release();
        }
        lock.acquire();
        if (intent != null) {
            String watch = intent.getStringExtra("watch");
            if (watch != null && watch.length() > 0) {
                watchPkg = watch;
            }
        }
        // A new open restarts the picture. Forget the previous sighting so
        // the gap while it restarts does not release the screen.
        seenVlc = false;
        startedAt = android.os.SystemClock.elapsedRealtime();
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
        if (guardOff && guard != null) {
            guard.reenableKeyguard();
            guardOff = false;
        }
        super.onDestroy();
    }

    private boolean watchedOnTop() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
        if (tasks == null || tasks.isEmpty()) {
            return false;
        }
        ComponentName top = tasks.get(0).topActivity;
        return top != null && watchPkg.equals(top.getPackageName());
    }
}
