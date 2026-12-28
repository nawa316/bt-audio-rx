package id.tabdock.btaudiorx;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Set;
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
    public static final String KEY_AUTO_MUTE_LOCAL = "auto_mute_local";
    public static final String KEY_MUTED_BY_LOCAL = "muted_by_local";
    public static final String KEY_CONNECTED = "sink_connected";
    public static final String KEY_PLAYING = "sink_playing";
    public static final String KEY_DEVICE_NAME = "sink_device_name";

    public static final String ACTION_STATE_CHANGED = "id.tabdock.btaudiorx.STATE_CHANGED";
    public static final String ACTION_A2DP_SINK_CONN = "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED";
    public static final String ACTION_A2DP_SINK_PLAY = "android.bluetooth.a2dp-sink.profile.action.PLAYING_STATE_CHANGED";
    public static final String SHARED_STATE_PATH = "/data/local/tmp/btaudiorx_state.json";

    // Bit 2 (1<<2 = 4) disables A2dpService (Source) in Config.isProfileDisabled()
    private static final String CMD_ENABLE_SINK_SETTINGS =
            "settings put global bluetooth_disabled_profiles 4; "
            + "settings put secure bt_svcst_com.android.bluetooth.a2dpsink.A2dpSinkService 1; "
            + "settings put secure bt_svcst_com.android.bluetooth.a2dp.A2dpService 0";
    private static final String CMD_REASSERT_SINK_SVCST =
            "settings put secure bt_svcst_com.android.bluetooth.a2dpsink.A2dpSinkService 1; "
            + "settings put secure bt_svcst_com.android.bluetooth.a2dp.A2dpService 0";
    private static final String CMD_DISABLE_SINK_SETTINGS =
            "settings put global bluetooth_disabled_profiles 0; "
            + "settings put secure bt_svcst_com.android.bluetooth.a2dpsink.A2dpSinkService 0; "
            + "settings put secure bt_svcst_com.android.bluetooth.a2dp.A2dpService 1";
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

    public static boolean isAutoMuteLocal(Context ctx) {
        return prefs(ctx).getBoolean(KEY_AUTO_MUTE_LOCAL, true);
    }

    public static void setAutoMuteLocal(Context ctx, boolean autoMute) {
        prefs(ctx).edit().putBoolean(KEY_AUTO_MUTE_LOCAL, autoMute).apply();
        AudioPriorityService.syncState(ctx);
        broadcastChange(ctx);
    }

    public static boolean isMutedByLocal(Context ctx) {
        return prefs(ctx).getBoolean(KEY_MUTED_BY_LOCAL, false);
    }

    public static void setMutedByLocal(Context ctx, boolean muted) {
        prefs(ctx).edit().putBoolean(KEY_MUTED_BY_LOCAL, muted).apply();
        broadcastChange(ctx);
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

    private static void ensureBluetoothOn(BluetoothAdapter ba) {
        if (ba == null) return;
        try {
            if (ba.getState() != BluetoothAdapter.STATE_ON) {
                ba.enable();
                for (int i = 0; i < 30 && ba.getState() != BluetoothAdapter.STATE_ON; i++) {
                    Thread.sleep(200);
                }
                Thread.sleep(600);
            }
        } catch (Throwable ignored) {}
    }

    private static void cycleBluetooth(BluetoothAdapter ba, boolean enableSink) {
        if (ba == null) return;
        try {
            if (ba.getState() != BluetoothAdapter.STATE_OFF) {
                ba.disable();
                for (int i = 0; i < 35 && ba.getState() != BluetoothAdapter.STATE_OFF; i++) {
                    Thread.sleep(200);
                }
                Thread.sleep(500);
            }
            ba.enable();
            for (int i = 0; i < 35 && ba.getState() != BluetoothAdapter.STATE_ON; i++) {
                if (enableSink && i < 6) {
                    runSu(CMD_REASSERT_SINK_SVCST);
                }
                Thread.sleep(200);
            }
            Thread.sleep(600);
        } catch (Throwable ignored) {}
    }

    public static void setReceiverEnabledAsync(final Context ctx, final boolean enable, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        EXEC.execute(() -> {
            BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
            if (enable) {
                ensureBluetoothOn(ba);
                if (!isSinkActiveInSystem()) {
                    runSu(CMD_ENABLE_SINK_SETTINGS);
                    cycleBluetooth(ba, true);
                    if (!isSinkActiveInSystem()) {
                        runSu(CMD_ENABLE_SINK_SETTINGS + "; " + CMD_START_SINK);
                        try { Thread.sleep(600); } catch (InterruptedException ignored) {}
                    }
                }
                boolean active = isSinkActiveInSystem();
                prefs(app).edit().putBoolean(KEY_ENABLED, active).apply();
                exportStateSync(app);
                broadcastChange(app);
                if (cb != null) cb.onDone(active);
            } else {
                runSu(CMD_DISABLE_SINK_SETTINGS + "; " + CMD_STOP_SINK);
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

    private static void invokeSetSuspend(BluetoothProfile proxy, boolean suspend) {
        try {
            Method m = proxy.getClass().getMethod("processSetSuspend", boolean.class);
            m.invoke(proxy, suspend);
            Log.i("BtAudioRx", "A2dpSink.processSetSuspend(" + suspend + ") via proxy OK");
            return;
        } catch (Throwable ignored) {}
        try {
            java.lang.reflect.Field f = proxy.getClass().getDeclaredField("mService");
            f.setAccessible(true);
            Object svc = f.get(proxy);
            if (svc != null) {
                Method m = svc.getClass().getMethod("processSetSuspend", boolean.class);
                m.invoke(svc, suspend);
                Log.i("BtAudioRx", "A2dpSink.processSetSuspend(" + suspend + ") via mService OK");
            }
        } catch (Throwable e) {
            Log.w("BtAudioRx", "processSetSuspend(" + suspend + ") failed: " + e);
        }
    }

    public static void setSuspendedAsync(final Context ctx, final boolean suspend) {
        final Context app = ctx.getApplicationContext();
        final BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
        if (ba == null || !ba.isEnabled()) return;
        try {
            ba.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    try {
                        invokeSetSuspend(proxy, suspend);
                    } finally {
                        try { ba.closeProfileProxy(profile, proxy); } catch (Throwable ignored) {}
                    }
                }
                @Override
                public void onServiceDisconnected(int profile) {}
            }, 11);
        } catch (Throwable e) {
            Log.w("BtAudioRx", "setSuspendedAsync failed: " + e);
        }
    }

    /**
     * Samsung TouchWiz A2dpSinkStateMachine leaves mA2dpRoutingFromApp=false when an Android
     * phone connects in REMOTE_SUSPEND (mAudioState=1) instead of STOPPED (0).
     * Calling processSetSuspend(false) triggers handler msg 10 -> sets mA2dpRoutingFromApp=true
     * and creates the AudioPatch to headphone/speaker immediately!
     */
    public static void ensureAudioRoutingAsync(final Context ctx) {
        if (isMutedByLocal(ctx)) return;
        setSuspendedAsync(ctx, false);
    }

    public static void disconnectAllSinkAsync(final Context ctx, final Runnable onDone) {
        final Context app = ctx.getApplicationContext();
        final BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
        if (ba == null || !ba.isEnabled()) {
            updateConnectionState(app, false, "");
            if (onDone != null) onDone.run();
            return;
        }
        try {
            ba.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    try {
                        Method mDisconnect = proxy.getClass().getMethod("disconnect", BluetoothDevice.class);
                        java.util.List<BluetoothDevice> connected = proxy.getConnectedDevices();
                        if (connected != null) {
                            for (BluetoothDevice dev : connected) {
                                Object ok = mDisconnect.invoke(proxy, dev);
                                Log.i("BtAudioRx", "A2dpSink.disconnect(" + dev.getName() + ") => " + ok);
                            }
                        }
                    } catch (Throwable e) {
                        Log.w("BtAudioRx", "A2dpSink.disconnect failed: " + e);
                    } finally {
                        try { ba.closeProfileProxy(profile, proxy); } catch (Throwable ignored) {}
                        updateConnectionState(app, false, "");
                        if (onDone != null) onDone.run();
                    }
                }
                @Override
                public void onServiceDisconnected(int profile) {}
            }, 11);
        } catch (Throwable e) {
            Log.w("BtAudioRx", "disconnectAllSinkAsync failed: " + e);
            if (onDone != null) onDone.run();
        }
    }

    public static void connectBondedSinkAsync(final Context ctx, final String targetAddress) {
        final Context app = ctx.getApplicationContext();
        final BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
        if (ba == null || !ba.isEnabled()) return;
        try {
            // BluetoothProfile.A2DP_SINK = 11
            ba.getProfileProxy(app, new BluetoothProfile.ServiceListener() {
                @Override
                public void onServiceConnected(int profile, BluetoothProfile proxy) {
                    try {
                        if (!isMutedByLocal(app)) {
                            invokeSetSuspend(proxy, false);
                        }
                        Method mConnect = proxy.getClass().getMethod("connect", BluetoothDevice.class);
                        Method mIsConnected = BluetoothDevice.class.getMethod("isConnected");
                        Set<BluetoothDevice> bonded = ba.getBondedDevices();
                        if (bonded != null) {
                            for (BluetoothDevice dev : bonded) {
                                boolean match = targetAddress != null && !targetAddress.isEmpty()
                                        ? targetAddress.equalsIgnoreCase(dev.getAddress())
                                        : Boolean.TRUE.equals(mIsConnected.invoke(dev));
                                if (match) {
                                    Object ok = mConnect.invoke(proxy, dev);
                                    Log.i("BtAudioRx", "A2dpSink.connect(" + dev.getName() + " / " + dev.getAddress() + ") => " + ok);
                                }
                            }
                        }
                    } catch (Throwable e) {
                        Log.w("BtAudioRx", "A2dpSink.connect failed: " + e);
                    } finally {
                        try { ba.closeProfileProxy(profile, proxy); } catch (Throwable ignored) {}
                    }
                }
                @Override
                public void onServiceDisconnected(int profile) {}
            }, 11);
        } catch (Throwable e) {
            Log.w("BtAudioRx", "getProfileProxy(A2DP_SINK) failed: " + e);
        }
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
        AudioPriorityService.syncState(ctx);
        exportStateAsync(ctx);
        broadcastChange(ctx);
    }

    public static void updatePlayingState(Context ctx, boolean playing, String deviceName) {
        SharedPreferences.Editor ed = prefs(ctx).edit().putBoolean(KEY_PLAYING, playing);
        if (playing) ed.putBoolean(KEY_CONNECTED, true);
        if (deviceName != null && !deviceName.isEmpty()) ed.putString(KEY_DEVICE_NAME, deviceName);
        ed.apply();
        AudioPriorityService.syncState(ctx);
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
