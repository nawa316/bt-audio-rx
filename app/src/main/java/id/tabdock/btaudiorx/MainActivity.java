package id.tabdock.btaudiorx;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private Switch swReceiver, swAutoBoot, swAutoMute;
    private Button btnDisconnect;
    private TextView tvStatusPill, tvBtInfo, tvConnectedDev;
    private AudioVisualizerView visualizerView;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean updatingSwitch = false;
    private boolean registered = false;

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshStatusAsync();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        refreshStatusAsync();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!registered) {
            IntentFilter f = new IntentFilter(A2dpSinkController.ACTION_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateReceiver, f, RECEIVER_NOT_EXPORTED);
            else registerReceiver(stateReceiver, f);
            registered = true;
        }
        refreshStatusAsync();
        AudioPriorityService.syncState(this);
        if (A2dpSinkController.isSavedEnabled(this)) {
            A2dpSinkController.connectBondedSinkAsync(this, null);
        }
        if (visualizerView != null) visualizerView.startCapture();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (registered) {
            try { unregisterReceiver(stateReceiver); } catch (Throwable ignored) {}
            registered = false;
        }
        if (visualizerView != null) visualizerView.stopCapture();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        buildUi();
        refreshStatusAsync();
        AudioPriorityService.syncState(this);
        if (A2dpSinkController.isSavedEnabled(this)) {
            A2dpSinkController.connectBondedSinkAsync(this, null);
        }
        if (visualizerView != null) visualizerView.startCapture();
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable cardBg(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable cardBorder(int color, int radiusDp, int stroke) {
        GradientDrawable d = cardBg(color, radiusDp);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private void buildUi() {
        boolean isLand = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#070D19"));
        scroll.setFillViewport(true);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(18), dp(16), dp(18), dp(20));

        TextView title = new TextView(this);
        title.setText("BT Audio Rx — Bluetooth Speaker Mode");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(19);
        title.setTypeface(null, Typeface.BOLD);
        outer.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Jadikan tablet ini penerima audio Bluetooth (A2DP Sink) agar suara dari HP/PC lain keluar di speaker tablet & menggerakkan Equalizer.");
        subtitle.setTextColor(Color.parseColor("#94A3B8"));
        subtitle.setTextSize(12);
        subtitle.setPadding(0, dp(4), 0, dp(14));
        outer.addView(subtitle);

        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(isLand ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);

        // LEFT CARD: Main ON/OFF Switch + Status
        LinearLayout mainCard = new LinearLayout(this);
        mainCard.setOrientation(LinearLayout.VERTICAL);
        mainCard.setBackground(cardBorder(Color.parseColor("#0F172A"), 16, Color.parseColor("#1E293B")));
        mainCard.setPadding(dp(16), dp(16), dp(16), dp(16));

        LinearLayout swRow = new LinearLayout(this);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        swRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView swLabel = new TextView(this);
        swLabel.setText("Bluetooth Audio Receiver");
        swLabel.setTextColor(Color.WHITE);
        swLabel.setTextSize(17);
        swLabel.setTypeface(null, Typeface.BOLD);
        swRow.addView(swLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        swReceiver = new Switch(this);
        swReceiver.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSwitch) return;
            tvStatusPill.setText(isChecked ? "Mengaktifkan A2DP Sink..." : "Mematikan A2DP Sink...");
            A2dpSinkController.setReceiverEnabledAsync(this, isChecked, active -> ui.post(() -> {
                Toast.makeText(this, active
                        ? "BT Audio Receiver AKTIF! Hubungkan perangkat lain via Bluetooth."
                        : "BT Audio Receiver MATI.", Toast.LENGTH_SHORT).show();
                refreshStatusAsync();
            }));
        });
        swRow.addView(swReceiver);
        mainCard.addView(swRow);

        tvStatusPill = new TextView(this);
        tvStatusPill.setText("Memeriksa status...");
        tvStatusPill.setTextColor(Color.parseColor("#0B1220"));
        tvStatusPill.setTextSize(13);
        tvStatusPill.setTypeface(null, Typeface.BOLD);
        tvStatusPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        tvStatusPill.setBackground(cardBg(Color.parseColor("#64748B"), 20));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.topMargin = dp(10);
        mainCard.addView(tvStatusPill, pLp);

        tvBtInfo = new TextView(this);
        tvBtInfo.setTextColor(Color.parseColor("#CBD5E1"));
        tvBtInfo.setTextSize(13);
        tvBtInfo.setPadding(0, dp(12), 0, dp(4));
        mainCard.addView(tvBtInfo);

        tvConnectedDev = new TextView(this);
        tvConnectedDev.setTextColor(Color.parseColor("#94A3B8"));
        tvConnectedDev.setTextSize(12);
        mainCard.addView(tvConnectedDev);

        LinearLayout bootRow = new LinearLayout(this);
        bootRow.setOrientation(LinearLayout.HORIZONTAL);
        bootRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brLp.topMargin = dp(14);

        TextView bootLbl = new TextView(this);
        bootLbl.setText("Aktif otomatis saat boot");
        bootLbl.setTextColor(Color.parseColor("#E2E8F0"));
        bootLbl.setTextSize(14);
        bootRow.addView(bootLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        swAutoBoot = new Switch(this);
        swAutoBoot.setChecked(A2dpSinkController.isAutoBoot(this));
        swAutoBoot.setOnCheckedChangeListener((b, c) -> A2dpSinkController.setAutoBoot(this, c));
        bootRow.addView(swAutoBoot);
        mainCard.addView(bootRow, brLp);

        LinearLayout muteRow = new LinearLayout(this);
        muteRow.setOrientation(LinearLayout.HORIZONTAL);
        muteRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams mrLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mrLp.topMargin = dp(10);

        TextView muteLbl = new TextView(this);
        muteLbl.setText("Auto-Mute BT saat audio lokal aktif (Zoom/Media)");
        muteLbl.setTextColor(Color.parseColor("#E2E8F0"));
        muteLbl.setTextSize(13);
        muteRow.addView(muteLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        swAutoMute = new Switch(this);
        swAutoMute.setChecked(A2dpSinkController.isAutoMuteLocal(this));
        swAutoMute.setOnCheckedChangeListener((b, c) -> A2dpSinkController.setAutoMuteLocal(this, c));
        muteRow.addView(swAutoMute);
        mainCard.addView(muteRow, mrLp);

        // RIGHT CARD: Live FFT Visualizer + Pairing Actions
        LinearLayout rightCard = new LinearLayout(this);
        rightCard.setOrientation(LinearLayout.VERTICAL);
        rightCard.setBackground(cardBorder(Color.parseColor("#0F172A"), 16, Color.parseColor("#1E293B")));
        rightCard.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView vizTitle = new TextView(this);
        vizTitle.setText("Live Audio Equalizer (Real FFT)");
        vizTitle.setTextColor(Color.parseColor("#10B981"));
        vizTitle.setTextSize(14);
        vizTitle.setTypeface(null, Typeface.BOLD);
        rightCard.addView(vizTitle);

        visualizerView = new AudioVisualizerView(this);
        LinearLayout.LayoutParams vLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(74));
        vLp.topMargin = dp(10);
        vLp.bottomMargin = dp(14);
        rightCard.addView(visualizerView, vLp);

        btnDisconnect = new Button(this);
        btnDisconnect.setText("Putuskan Perangkat (Ganti Device)");
        btnDisconnect.setAllCaps(false);
        btnDisconnect.setTextColor(Color.WHITE);
        btnDisconnect.setBackground(cardBg(Color.parseColor("#DC2626"), 10));
        btnDisconnect.setOnClickListener(v -> {
            btnDisconnect.setEnabled(false);
            btnDisconnect.setText("Memutuskan...");
            A2dpSinkController.disconnectAllSinkAsync(this, () -> ui.post(() -> {
                Toast.makeText(this, "Perangkat diputus. Silakan hubungkan perangkat lain!", Toast.LENGTH_SHORT).show();
                refreshStatusAsync();
            }));
        });
        LinearLayout.LayoutParams dcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        dcLp.bottomMargin = dp(8);
        rightCard.addView(btnDisconnect, dcLp);

        Button btnDiscoverable = new Button(this);
        btnDiscoverable.setText("Buat Tablet Terlihat (Pairing 300 dtk)");
        btnDiscoverable.setAllCaps(false);
        btnDiscoverable.setTextColor(Color.parseColor("#0B1220"));
        btnDiscoverable.setBackground(cardBg(Color.parseColor("#38BDF8"), 10));
        btnDiscoverable.setOnClickListener(v -> {
            try {
                Intent i = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
                i.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
                startActivity(i);
            } catch (Throwable t) {
                Toast.makeText(this, "Gagal membuka mode terlihat Bluetooth", Toast.LENGTH_SHORT).show();
            }
        });
        rightCard.addView(btnDiscoverable, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));

        Button btnBtSettings = new Button(this);
        btnBtSettings.setText("Buka Pengaturan Bluetooth");
        btnBtSettings.setAllCaps(false);
        btnBtSettings.setTextColor(Color.WHITE);
        btnBtSettings.setBackground(cardBg(Color.parseColor("#1E293B"), 10));
        btnBtSettings.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Throwable ignored) {}
        });
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        bsLp.topMargin = dp(8);
        rightCard.addView(btnBtSettings, bsLp);

        if (isLand) {
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lLp.rightMargin = dp(8);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            rLp.leftMargin = dp(8);
            cols.addView(mainCard, lLp);
            cols.addView(rightCard, rLp);
        } else {
            cols.addView(mainCard, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.topMargin = dp(12);
            cols.addView(rightCard, rLp);
        }

        outer.addView(cols);
        scroll.addView(outer);
        setContentView(scroll);
    }

    private void refreshStatusAsync() {
        new Thread(() -> {
            boolean active = A2dpSinkController.isSinkActiveInSystem();
            boolean conn = A2dpSinkController.isConnected(this);
            boolean play = A2dpSinkController.isPlaying(this);
            boolean muted = A2dpSinkController.isMutedByLocal(this);
            String dev = A2dpSinkController.getConnectedDeviceName(this);
            BluetoothAdapter ba = BluetoothAdapter.getDefaultAdapter();
            String localName = (ba != null && ba.getName() != null) ? ba.getName() : "Galaxy Tab A";
            boolean btOn = ba != null && ba.isEnabled();

            ui.post(() -> {
                updatingSwitch = true;
                swReceiver.setChecked(active);
                updatingSwitch = false;

                if (active && conn && muted) {
                    tvStatusPill.setText("DIBISUKAN SEMENTARA — Audio Lokal Aktif");
                    tvStatusPill.setBackground(cardBg(Color.parseColor("#F59E0B"), 20));
                    tvStatusPill.setTextColor(Color.parseColor("#0B1220"));
                } else if (active && play) {
                    tvStatusPill.setText("MEMUTAR AUDIO" + (!dev.isEmpty() ? (" • " + dev) : ""));
                    tvStatusPill.setBackground(cardBg(Color.parseColor("#10B981"), 20));
                    tvStatusPill.setTextColor(Color.parseColor("#0B1220"));
                } else if (active && conn) {
                    tvStatusPill.setText("TERHUBUNG" + (!dev.isEmpty() ? (" • " + dev) : ""));
                    tvStatusPill.setBackground(cardBg(Color.parseColor("#38BDF8"), 20));
                    tvStatusPill.setTextColor(Color.parseColor("#0B1220"));
                } else if (active) {
                    tvStatusPill.setText("AKTIF — Siap Terima Audio (A2DP Sink)");
                    tvStatusPill.setBackground(cardBg(Color.parseColor("#10B981"), 20));
                    tvStatusPill.setTextColor(Color.parseColor("#0B1220"));
                } else {
                    tvStatusPill.setText("MATI (Mode Normal)");
                    tvStatusPill.setBackground(cardBg(Color.parseColor("#334155"), 20));
                    tvStatusPill.setTextColor(Color.WHITE);
                }

                if (btnDisconnect != null) {
                    if (active && conn) {
                        btnDisconnect.setEnabled(true);
                        btnDisconnect.setText("Putuskan" + (!dev.isEmpty() ? (" (" + dev + ")") : " Perangkat"));
                        btnDisconnect.setBackground(cardBg(Color.parseColor("#DC2626"), 10));
                        btnDisconnect.setTextColor(Color.WHITE);
                    } else {
                        btnDisconnect.setEnabled(false);
                        btnDisconnect.setText("Tidak Ada Perangkat Terhubung");
                        btnDisconnect.setBackground(cardBg(Color.parseColor("#1E293B"), 10));
                        btnDisconnect.setTextColor(Color.parseColor("#64748B"));
                    }
                }

                tvBtInfo.setText("Nama Bluetooth Tablet: " + localName + "  (" + (btOn ? "BT ON" : "BT OFF") + ")");
                tvConnectedDev.setText(active
                        ? "Di HP/PC lain: buka Bluetooth → hubungkan ke \"" + localName + "\" (Audio Media)."
                        : "Nyalakan switch di atas agar tablet bisa menerima suara dari perangkat lain via Bluetooth.");
            });
        }).start();
    }
}
