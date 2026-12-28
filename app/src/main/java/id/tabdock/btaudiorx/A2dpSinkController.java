package id.tabdock.btaudiorx;

import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Controls Android's native Bluetooth A2DP Sink service (com.android.bluetooth/.a2dpsink.A2dpSinkService)
 * on rooted Samsung devices using a single persistent `su` shell.
 */
public final class A2dpSinkController {

    public static final String PREFS = "btaudiorx_prefs";
    public static final String KEY_ENABLED = "sink_enabled";
    public static final String KEY_AUTO_BOOT = "auto_boot";
    public static final String KEY_CONNECTED = "sink_connected";
    public static final String KEY_PLAYING = "sink_playing";
    public static final String KEY_DEVICE_NAME = "sink_device_name";

    public static final String ACTION_STATE_CHANGED = "id.tabdock.btaudiorx.STATE_CHANGED";
    public static final String ACTION_A2DP_SINK_CONN = "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED";
    public static final String ACTION_A2DP_SINK_PLAY = "android.bluetooth.a2dp-sink.profile.action.PLAYING_STATE_CHANGED";
    public static final String SHARED_STATE_PATH = "/data/local/tmp/btaudiorx_state.json";

    private static final String CMD_START_SINK =
            "am startservice -n com.android.bluetooth/.a2dpsink.A2dpSinkService "
            + "--es action com.android.bluetooth.btservice.action.STATE_CHANGED "
            + "--ei com.android.bluetooth.btservice.extra.ACTION 1";
    private static final String CMD_STOP_SINK =
            "am stopservice -n com.android.bluetooth/.a2dpsink.A2dpSinkService";

    private static final Object SU_LOCK = new Object();
    private static Process suProcess;
    private static BufferedWriter suIn;
    private static BufferedReader suOut;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean isRootAvailable() {
        String[] paths = {"/sbin/su", "/su/bin/su", "/system/xbin/su", "/system/bin/su"};
        for (String p : paths) {
            if (new File(p).exists()) return true;
        }
        return false;
    }

    public static boolean isAutoBoot(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_BOOT, true);
    }

    public static void setAutoBoot(Context ctx, boolean auto) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_BOOT, auto).apply();
    }

    public static boolean isSavedEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_ENABLED, false);
    }

    public static boolean isConnected(Context ctx) {
        return prefs(ctx).getBoolean(KEY_CONNECTED, false);
    }

    public static boolean isPlaying(Context ctx) {
        return prefs(ctx).getBoolean(KEY_PLAYING, false);
    }

    public static String getConnectedDeviceName(Context ctx) {
        return prefs(ctx).getString(KEY_DEVICE_NAME, "");
    }

    private static boolean ensureSu() {
        if (suProcess != null && suIn != null && suOut != null) {
            try {
                suProcess.exitValue();
                closeSu();
            } catch (IllegalThreadStateException alive) {
                return true;
            }
        }
        try {
            suProcess = Runtime.getRuntime().exec("su");
            suIn = new BufferedWriter(new OutputStreamWriter(suProcess.getOutputStream()));
            suOut = new BufferedReader(new InputStreamReader(suProcess.getInputStream()));
            return true;
        } catch (Throwable e) {
            closeSu();
            return false;
        }
    }

    private static void closeSu() {
        try { if (suIn != null) suIn.close(); } catch (Throwable ignored) {}
        try { if (suOut != null) suOut.close(); } catch (Throwable ignored) {}
        try { if (suProcess != null) suProcess.destroy(); } catch (Throwable ignored) {}
        suIn = null;
        suOut = null;
        suProcess = null;
    }

    public static String runSu(String cmd) {
        if (!isRootAvailable()) return null;
        synchronized (SU_LOCK) {
            if (!ensureSu()) return null;
            String marker = "__BTRX_END_" + System.nanoTime() + "__";
            try {
                suIn.write(cmd);
                suIn.write("\necho " + marker + "\n");
                suIn.flush();
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = suOut.readLine()) != null) {
                    if (line.equals(marker)) return sb.toString().trim();
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(line);
                }
                closeSu();
                return null;
            } catch (Throwable e) {
                closeSu();
                return null;
            }
        }
    }

    public static boolean isSinkActiveInSystem() {
        String out = runSu("dumpsys bluetooth_manager | grep -c 'Profile: A2dpSinkService'");
        if (out == null) return false;
        try {
            return Integer.parseInt(out.trim()) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    public interface Callback {
        void onDone(boolean active);
    }

    public static void setReceiverEnabledAsync(final Context ctx, final boolean enable, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        EXEC.execute(() -> {
            if (enable) {
                BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
                if (ba != null && !ba.isEnabled()) {
                    try { ba.enable(); } catch (Throwable ignored) {}
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
                }
                runSu(CMD_START_SINK);
                try { Thread.sleep(400); } catch (InterruptedException ignored) {}
                boolean active = isSinkActiveInSystem();
                prefs(app).edit().putBoolean(KEY_ENABLED, active).apply();
                exportStateSync(app);
                broadcastChange(app);
                if (cb != null) cb.onDone(active);
            } else {
                runSu(CMD_STOP_SINK);
                try { Thread.sleep(300); } catch (InterruptedException ignored) {}
                boolean active = isSinkActiveInSystem();
                prefs(app).edit()
                        .putBoolean(KEY_ENABLED, active)
                        .putBoolean(KEY_CONNECTED, false)
                        .putBoolean(KEY_PLAYING, false)
                        .putString(KEY_DEVICE_NAME, "")
                        .apply();
                exportStateSync(app);
                broadcastChange(app);
                if (cb != null) cb.onDone(active);
            }
        });
    }

    public static void updateConnectionState(Context ctx, boolean connected, String deviceName) {
        SharedPreferences.Editor ed = prefs(ctx).edit().putBoolean(KEY_CONNECTED, connected);
        if (connected) {
            if (deviceName != null && !deviceName.isEmpty()) ed.putString(KEY_DEVICE_NAME, deviceName);
        } else {
            ed.putBoolean(KEY_PLAYING, false);
            ed.putString(KEY_DEVICE_NAME, "");
        }
        ed.apply();
        exportStateAsync(ctx);
        broadcastChange(ctx);
    }

    public static void updatePlayingState(Context ctx, boolean playing, String deviceName) {
        SharedPreferences.Editor ed = prefs(ctx).edit().putBoolean(KEY_PLAYING, playing);
        if (playing) ed.putBoolean(KEY_CONNECTED, true);
        if (deviceName != null && !deviceName.isEmpty()) ed.putString(KEY_DEVICE_NAME, deviceName);
        ed.apply();
        exportStateAsync(ctx);
        broadcastChange(ctx);
    }

    public static void exportStateAsync(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        EXEC.execute(() -> exportStateSync(app));
    }

    private static void exportStateSync(Context ctx) {
        SharedPreferences sp = prefs(ctx);
        boolean en = sp.getBoolean(KEY_ENABLED, false);
        boolean conn = sp.getBoolean(KEY_CONNECTED, false);
        boolean play = sp.getBoolean(KEY_PLAYING, false);
        String dev = sp.getString(KEY_DEVICE_NAME, "").replace("\"", "'").replace("'", "");
        String json = String.format(Locale.US,
                "{\"enabled\":%b,\"connected\":%b,\"playing\":%b,\"device\":\"%s\",\"ts\":%d}",
                en, conn, play, dev, System.currentTimeMillis());
        runSu("printf '%s' '" + json + "' > " + SHARED_STATE_PATH + " && chmod 644 " + SHARED_STATE_PATH);
    }

    private static void broadcastChange(Context ctx) {
        try {
            Intent i = new Intent(ACTION_STATE_CHANGED);
            i.setPackage(ctx.getPackageName());
            ctx.sendBroadcast(i);
        } catch (Throwable ignored) {}
    }
}
