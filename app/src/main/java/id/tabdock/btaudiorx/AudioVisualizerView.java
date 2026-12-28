package id.tabdock.btaudiorx;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.media.audiofx.Visualizer;
import android.view.View;

public final class AudioVisualizerView extends View {

    private static final int BAR_COUNT = 22;
    private final float[] levels = new float[BAR_COUNT];
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private Visualizer visualizer;
    private boolean active = false;
    private int lastHeight = 0;

    public AudioVisualizerView(Context context) {
        super(context);
    }

    public boolean startCapture() {
        if (active && visualizer != null) return true;
        stopCapture();
        try {
            visualizer = new Visualizer(0);
            int[] range = Visualizer.getCaptureSizeRange();
            int captureSize = Math.min(1024, Math.max(range[0], Math.min(512, range[1])));
            visualizer.setCaptureSize(captureSize);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer v, byte[] waveform, int samplingRate) {}

                @Override
                public void onFftDataCapture(Visualizer v, byte[] fft, int samplingRate) {
                    if (fft == null || fft.length < 4) return;
                    int bins = fft.length / 2;
                    for (int i = 0; i < BAR_COUNT; i++) {
                        double startFrac = Math.pow((double) i / BAR_COUNT, 1.7);
                        double endFrac = Math.pow((double) (i + 1) / BAR_COUNT, 1.7);
                        int startBin = Math.max(1, (int) (startFrac * (bins - 1)));
                        int endBin = Math.max(startBin + 1, Math.min(bins, (int) (endFrac * (bins - 1)) + 1));
                        double maxMag = 0;
                        for (int b = startBin; b < endBin; b++) {
                            int idx = b * 2;
                            if (idx + 1 >= fft.length) break;
                            double mag = Math.hypot(fft[idx], fft[idx + 1]);
                            if (mag > maxMag) maxMag = mag;
                        }
                        float db = (float) (20.0 * Math.log10(maxMag + 1.0));
                        float norm = Math.max(0.06f, Math.min(1.0f, (db - 4f) / 36f));
                        levels[i] = (norm > levels[i])
                                ? (levels[i] * 0.35f + norm * 0.65f)
                                : (levels[i] * 0.72f + norm * 0.28f);
                    }
                    postInvalidate();
                }
            }, Math.min(Visualizer.getMaxCaptureRate(), 20000), false, true);
            visualizer.setEnabled(true);
            active = true;
            return true;
        } catch (Throwable e) {
            stopCapture();
            return false;
        }
    }

    public void stopCapture() {
        active = false;
        if (visualizer != null) {
            try { visualizer.setEnabled(false); } catch (Throwable ignored) {}
            try { visualizer.release(); } catch (Throwable ignored) {}
            visualizer = null;
        }
        for (int i = 0; i < BAR_COUNT; i++) levels[i] = 0.06f;
        postInvalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopCapture();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (h != lastHeight) {
            lastHeight = h;
            barPaint.setShader(new LinearGradient(
                    0, h, 0, 0,
                    new int[]{Color.parseColor("#38BDF8"), Color.parseColor("#10B981"), Color.parseColor("#F59E0B")},
                    new float[]{0f, 0.65f, 1f},
                    Shader.TileMode.CLAMP
            ));
        }

        float gap = Math.max(2f, w * 0.015f);
        float barW = (w - gap * (BAR_COUNT - 1)) / BAR_COUNT;
        float radius = barW / 2f;
        for (int i = 0; i < BAR_COUNT; i++) {
            float barH = Math.max(barW, levels[i] * h);
            float left = i * (barW + gap);
            barRect.set(left, h - barH, left + barW, h);
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }
    }
}
