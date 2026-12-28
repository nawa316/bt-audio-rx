package id.tabdock.btaudiorx;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {

    private static final int STATE_PLAYING = 10; // BluetoothA2dpSink.STATE_PLAYING

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String act = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(act)) {
            if (A2dpSinkController.isAutoBoot(context) && A2dpSinkController.isSavedEnabled(context)) {
                A2dpSinkController.setReceiverEnabledAsync(context, true, null);
            }
        } else if (A2dpSinkController.ACTION_A2DP_SINK_CONN.equals(act)) {
            int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, BluetoothProfile.STATE_DISCONNECTED);
            BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            String name = dev != null ? dev.getName() : "";
            boolean connected = (state == BluetoothProfile.STATE_CONNECTED);
            A2dpSinkController.updateConnectionState(context, connected, name);
            if (connected) {
                A2dpSinkController.ensureAudioRoutingAsync(context);
            }
        } else if (A2dpSinkController.ACTION_A2DP_SINK_PLAY.equals(act)) {
            int state = intent.getIntExtra(BluetoothProfile.EXTRA_STATE, 11);
            BluetoothDevice dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            String name = dev != null ? dev.getName() : "";
            boolean playing = (state == STATE_PLAYING);
            A2dpSinkController.updatePlayingState(context, playing, name);
            if (playing) {
                A2dpSinkController.ensureAudioRoutingAsync(context);
            }
        }
    }
}
