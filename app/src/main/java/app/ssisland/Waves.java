package app.ssisland;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.audiofx.Visualizer;
import android.os.SystemClock;

/**
 * «Танцующие волны». По настоящему звуку: анализатор Android (Visualizer) слушает то, что играет телефон —
 * микрофон при этом не используется, но Android всё равно требует разрешение «Микрофон».
 * Нет разрешения или плеер не отдаёт звук анализатору — волны просто двигаются в такт.
 */
final class Waves {

    static final int BANDS = 6;
    // границы полос, Гц: бас, низ середины, середина, верх середины, присутствие, «воздух»
    private static final float[] EDGES = {45, 140, 400, 1000, 2500, 6000, 14000};

    private final Context ctx;
    private Visualizer vis;
    private final float[] target = new float[BANDS];
    private final float[] level = new float[BANDS];
    private volatile long lastSound;
    private volatile long started;
    private float agc = 4f;
    private long lastFrame;
    private boolean playing;

    Waves(Context c) {
        ctx = c.getApplicationContext();
    }

    /** Включить анализ только когда музыка играет и остров виден — бережём батарею. */
    void update(boolean playing, boolean visible) {
        this.playing = playing;
        if (playing && visible && Prefs.on(Prefs.REAL_WAVES)) start();
        else stop();
    }

    boolean real() {
        return vis != null && SystemClock.elapsedRealtime() - lastSound < 1500;
    }

    static boolean permitted(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void start() {
        if (vis != null || !permitted(ctx)) return;
        try {
            Visualizer v = new Visualizer(0);
            int[] range = Visualizer.getCaptureSizeRange();
            int size = Math.max(range[0], Math.min(range[1], 512));
            v.setCaptureSize(size);
            v.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED);
            v.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer visualizer, byte[] waveform, int samplingRate) {
                }

                @Override
                public void onFftDataCapture(Visualizer visualizer, byte[] fft, int samplingRate) {
                    analyse(fft, samplingRate);
                }
            }, Math.min(Visualizer.getMaxCaptureRate(), 20000), false, true);
            v.setEnabled(true);
            vis = v;
            started = SystemClock.elapsedRealtime();
        } catch (Throwable t) {
            vis = null; // анализатор недоступен — будет анимация
        }
    }

    void stop() {
        if (vis == null) return;
        try {
            vis.setEnabled(false);
            vis.release();
        } catch (Throwable ignored) {
            // уже освобождён
        }
        vis = null;
    }

    private void analyse(byte[] fft, int rateMilliHz) {
        if (fft == null || fft.length < 8) return;
        int n = fft.length / 2;
        float fs = rateMilliHz / 1000f;
        float binHz = fs / fft.length;
        float[] band = new float[BANDS];
        int[] count = new int[BANDS];
        float total = 0;
        for (int k = 1; k < n; k++) {
            float re = fft[2 * k];
            float im = fft[2 * k + 1];
            float mag = (float) Math.sqrt(re * re + im * im);
            float f = k * binHz;
            for (int b = 0; b < BANDS; b++) {
                if (f >= EDGES[b] && f < EDGES[b + 1]) {
                    band[b] += mag;
                    count[b]++;
                    break;
                }
            }
            total += mag;
        }
        if (total < 1f) return; // тишина или плеер не отдаёт звук
        lastSound = SystemClock.elapsedRealtime();
        float mx = 0;
        for (int b = 0; b < BANDS; b++) {
            band[b] = count[b] == 0 ? 0 : (float) Math.log1p(band[b] / count[b]);
            mx = Math.max(mx, band[b]);
        }
        agc = Math.max(agc * 0.985f, Math.max(mx, 1.2f)); // громкость подстраивается сама
        for (int b = 0; b < BANDS; b++) target[b] = Math.min(1f, band[b] / agc);
    }

    /** Высота каждой полосы от 0 до 1 на этот кадр. */
    float[] levels() {
        long now = SystemClock.elapsedRealtime();
        float dt = lastFrame == 0 ? 0.016f : Math.min(0.1f, (now - lastFrame) / 1000f);
        lastFrame = now;
        boolean realNow = real();
        double t = now / 1000.0;
        for (int b = 0; b < BANDS; b++) {
            float want;
            if (!playing) {
                want = 0.12f;
            } else if (realNow) {
                want = 0.12f + 0.88f * target[b];
            } else {
                // в такт: у каждой полосы своя скорость, вместе похоже на музыку
                double a = Math.abs(Math.sin(t * (2.1 + b * 0.73) + b * 1.7)) * 0.6
                        + Math.abs(Math.sin(t * (5.3 - b * 0.41) + b)) * 0.4;
                want = (float) (0.2 + 0.8 * a);
            }
            float k = want > level[b] ? Math.min(1f, dt * 22f) : Math.min(1f, dt * 9f);
            level[b] += (want - level[b]) * k;
        }
        return level;
    }

    /** Анализатор включён, а звука нет уже 3 секунды — значит, плеер его не отдаёт. */
    boolean silentTooLong() {
        return vis != null && playing && SystemClock.elapsedRealtime() - Math.max(lastSound, started) > 3000;
    }
}
