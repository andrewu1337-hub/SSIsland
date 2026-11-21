package app.ssisland;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

/** Цвет волн — из обложки трека: самый яркий и насыщенный оттенок. */
final class Colors {

    private Colors() {
    }

    static int accent(Bitmap b) {
        if (b == null || b.isRecycled()) return 0xFFFFFFFF;
        Bitmap s;
        try {
            s = Bitmap.createScaledBitmap(b.getConfig() == Bitmap.Config.HARDWARE ? b.copy(Bitmap.Config.ARGB_8888, false) : b, 24, 24, true);
        } catch (Exception e) {
            return 0xFFFFFFFF;
        }
        float[] hsv = new float[3];
        // корзины по оттенку: побеждает та, где больше ярких насыщенных точек
        float[] weight = new float[12];
        float[][] sum = new float[12][3];
        for (int y = 0; y < s.getHeight(); y++) {
            for (int x = 0; x < s.getWidth(); x++) {
                int c = s.getPixel(x, y);
                if (Color.alpha(c) < 128) continue;
                Color.colorToHSV(c, hsv);
                if (hsv[1] < 0.28f || hsv[2] < 0.32f) continue;
                int bin = Math.min(11, (int) (hsv[0] / 30f));
                float w = hsv[1] * hsv[2];
                weight[bin] += w;
                sum[bin][0] += Color.red(c) * w;
                sum[bin][1] += Color.green(c) * w;
                sum[bin][2] += Color.blue(c) * w;
            }
        }
        int best = -1;
        for (int i = 0; i < 12; i++) if (best < 0 || weight[i] > weight[best]) best = i;
        if (best < 0 || weight[best] < 1.2f) return 0xFFFFFFFF; // обложка серая — белые волны
        int c = Color.rgb((int) (sum[best][0] / weight[best]), (int) (sum[best][1] / weight[best]), (int) (sum[best][2] / weight[best]));
        // ярче, чтобы было видно на чёрном
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.min(1f, Math.max(0.45f, hsv[1]));
        hsv[2] = Math.max(0.85f, hsv[2]);
        return Color.HSVToColor(hsv);
    }

    static Bitmap toBitmap(Drawable d, int size) {
        if (d == null) return null;
        if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) return ((BitmapDrawable) d).getBitmap();
        try {
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            d.setBounds(0, 0, size, size);
            d.draw(c);
            return b;
        } catch (Exception e) {
            return null;
        }
    }
}
