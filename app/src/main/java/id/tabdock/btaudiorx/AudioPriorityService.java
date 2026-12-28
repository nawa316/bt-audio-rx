package id.tabdock.btaudiorx;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * Lightweight audio priority guard:
 * Active ONLY while a Bluetooth A2DP Sink device is connected and Auto-Mute is enabled.
 * Automatically mutes (suspends) incoming Bluetooth audio whenever any local app on the tablet
 * (Zoom, YouTube, media player, alarm, VoIP call) becomes active, then resumes Bluetooth audio
 * once local audio finishes.
 */
public class AudioPriorityService extends Service {

    private static final String TAG = "BtAudioRx";
    private static volatile boolean running = false;

    private AudioManager am;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean hasFocus = false;
    private boolean mutedByLocal = false;
    private int quietChecks = 0;

    private final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        if (!A2dpSinkController.isAutoMuteLocal(this) || !A2dpSinkController.isConnected(this)) {
            return;
        }
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            hasFocus = false;
            muteBtForLocal("focus=" + focusChange);
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            hasFocus = true;
            unmuteBtIfLocalIdle("focus=GAIN");
        }
    };

    private final Runnable monitorRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (!A2dpSinkController.isConnected(AudioPriorityService.this)
                    || !A2dpSinkController.isAutoMuteLocal(AudioPriorityService.this)) {
                unmuteBtIfLocalIdle("disabled/disconnected");
                stopSelf();
                return;
            }
            int mode = am != null ? am.getMode() : AudioManager.MODE_NORMAL;
            boolean inComm = (mode == AudioManager.MODE_IN_COMMUNICATION
                    || mode == AudioManager.MODE_IN_CALL
                    || mode == AudioManager.MODE_RINGTONE);

            if (inComm) {
                quietChecks = 0;
                if (!mutedByLocal) {
                    muteBtForLocal("mode=" + mode);
                }
            } else if (mutedByLocal) {
                // Only check isMusicActive() while BT is suspended so BT audio itself never triggers it
                boolean localActive = (am != null && am.isMusicActive());
                if (localActive) {
                    quietChecks = 0;
                } else {
                    quietChecks++;
                    // Require 2 consecutive quiet checks (~6s) before restoring BT audio
                    if (quietChecks >= 2) {
                        unmuteBtIfLocalIdle("local-idle");
                    }
                }
            } else if (!hasFocus) {
                requestFocusSafe();
            }

            handler.postDelayed(this, 3000L);
        }
    };

    public static void syncState(Context ctx) {
        Context app = ctx.getApplicationContext();
        boolean shouldRun = A2dpSinkController.isConnected(app)
                && A2dpSinkController.isAutoMuteLocal(app);
        if (shouldRun) {
            if (!running) {
                try {
                    app.startService(new Intent(app, AudioPriorityService.class));
                } catch (Throwable ignored) {}
            }
        } else {
            if (running) {
                try {
                    app.stopService(new Intent(app, AudioPriorityService.class));
                } catch (Throwable ignored) {}
            }
            if (A2dpSinkController.isMutedByLocal(app)) {
                A2dpSinkController.setMutedByLocal(app, false);
                if (A2dpSinkController.isConnected(app)) {
                    A2dpSinkController.setSuspendedAsync(app, false);
                }
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        requestFocusSafe();
        handler.postDelayed(monitorRunnable, 3000L);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!A2dpSinkController.isConnected(this) || !A2dpSinkController.isAutoMuteLocal(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!mutedByLocal && !hasFocus) {
            requestFocusSafe();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(monitorRunnable);
        if (mutedByLocal) {
            mutedByLocal = false;
            A2dpSinkController.setMutedByLocal(this, false);
            if (A2dpSinkController.isConnected(this)) {
                A2dpSinkController.setSuspendedAsync(this, false);
            }
        }
        abandonFocusSafe();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void requestFocusSafe() {
        if (am == null) return;
        try {
            int res = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            hasFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        } catch (Throwable ignored) {}
    }

    private void abandonFocusSafe() {
        if (am == null) return;
        try {
            am.abandonAudioFocus(focusListener);
            hasFocus = false;
        } catch (Throwable ignored) {}
    }

    private void muteBtForLocal(String reason) {
        quietChecks = 0;
        if (!mutedByLocal) {
            mutedByLocal = true;
            Log.i(TAG, "Auto-muting BT audio for local audio (" + reason + ")");
            A2dpSinkController.setMutedByLocal(this, true);
            A2dpSinkController.setSuspendedAsync(this, true);
        }
    }

    private void unmuteBtIfLocalIdle(String reason) {
        quietChecks = 0;
        if (mutedByLocal) {
            mutedByLocal = false;
            Log.i(TAG, "Resuming BT audio (" + reason + ")");
            A2dpSinkController.setMutedByLocal(this, false);
            requestFocusSafe();
            if (A2dpSinkController.isConnected(this)) {
                A2dpSinkController.setSuspendedAsync(this, false);
            }
        }
    }
}
