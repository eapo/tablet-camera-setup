package cam.shortcut;

import android.app.Service;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.IBinder;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;

public class Listen extends Service {
    static final String TAG = "cam.shortcut";
    static final int PORT = 8766;

    private volatile boolean running;
    private Thread thread;
    private ServerSocket socket;
    private WifiManager.WifiLock wifi;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (thread == null) {
            WifiManager wm = (WifiManager) getSystemService(WIFI_SERVICE);
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL, "cam:wifi");
            wifi.setReferenceCounted(false);
            wifi.acquire();
            running = true;
            thread = new Thread(new Runnable() {
                @Override
                public void run() {
                    serve();
                }
            });
            thread.start();
            Log.i(TAG, "listen-start");
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (socket != null) {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
        if (wifi != null && wifi.isHeld()) {
            wifi.release();
        }
        super.onDestroy();
    }

    private void serve() {
        try {
            ServerSocket server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(PORT));
            socket = server;
            while (running) {
                Socket client = server.accept();
                handle(client);
            }
        } catch (Exception ex) {
            if (running) {
                Log.i(TAG, "listen-error");
            }
        }
    }

    private void handle(Socket client) {
        try {
            client.setSoTimeout(2000);
            BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream()));
            String request = in.readLine();
            boolean ok = allowed(request);
            OutputStream out = client.getOutputStream();
            if (ok) {
                out.write("HTTP/1.0 204 No Content\r\n\r\n".getBytes("US-ASCII"));
                // Open carries the lock-screen flags. Starting the player
                // from here leaves a secure lock in front of the picture.
                Intent open = new Intent(this, Open.class);
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(open);
                Log.i(TAG, "listen-wake");
            } else {
                out.write("HTTP/1.0 404 Not Found\r\n\r\n".getBytes("US-ASCII"));
            }
            out.flush();
        } catch (Exception ignored) {
        } finally {
            try {
                client.close();
            } catch (Exception ignored) {
            }
        }
    }

    private boolean allowed(String request) {
        if (request == null || !request.startsWith("GET ")) {
            return false;
        }
        int end = request.indexOf(' ', 4);
        if (end < 0) {
            return false;
        }
        String path = request.substring(4, end);
        int query = path.indexOf('?');
        if (query >= 0) {
            path = path.substring(0, query);
        }
        String token = readToken();
        if (token.length() == 0 || path.length() < 2 || path.charAt(0) != '/') {
            return false;
        }
        return token.equals(path.substring(1));
    }

    private String readToken() {
        File f = new File(Environment.getExternalStorageDirectory(), "camera/token.txt");
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            String line = r.readLine();
            if (line == null) {
                return "";
            }
            line = line.trim();
            if (line.length() > 0 && line.charAt(0) == '\uFEFF') {
                line = line.substring(1).trim();
            }
            return line;
        } catch (Exception ignored) {
            return "";
        } finally {
            if (r != null) {
                try {
                    r.close();
                } catch (Exception ignored) {
                }
            }
        }
    }
}
