package app.ssisland;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.session.MediaController;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Сам остров: чёрная «таблетка» вокруг камеры, которая плавно растягивается
 * в плеер, уведомление или живую активность. Всё рисуется здесь же, без разметки —
 * так анимация остаётся плавной.
 */
final class IslandView extends View {

    interface Host {
        /** Окно острова: где и какого размера (в точках экрана). */
        void place(int x, int y, int w, int h, boolean touchable, boolean watchOutside);

        void open(Item it);

        void openPopup(Popup p);
    }

    static final int HIDDEN = 0;
    static final int IDLE = 1;
    static final int COMPACT = 2;
    static final int EXPANDED = 3;
    static final int POPUP = 4;

    static final class Scene {
        int state;
        Item item;
        Item second;
        Popup popup;
        final RectF rect = new RectF();
        float radius;
        RectF bubble;
    }

    private final Host host;
    private final float dp;
    private final Waves waves;
    private final GestureDetector gestures;

    // геометрия экрана (в точках экрана)
    private int screenW = 1080;
    private float cx = 540;
    private float top = 20;
    private float h = 90;
    private float compactW = 500;
    private boolean allowed = true;

    private List<Item> items = new ArrayList<>();
    private Popup popup;
    private String expandedKey;

    private Scene from = new Scene();
    private Scene to = new Scene();
    private float progress = 1f;
    private ValueAnimator anim;
    private float pulse;
    private ValueAnimator pulseAnim;
    private int winX;
    private int winY;

    private final Runnable popupEnd = () -> {
        popup = null;
        refresh();
    };

    // кисти
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint art = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final TextPaint titleP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint bodyP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint numP = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF tmp = new RectF();
    private final RectF tmp2 = new RectF();
    private final Matrix matrix = new Matrix();

    // нажатия в раскрытом виде
    private final RectF hitPrev = new RectF();
    private final RectF hitPlay = new RectF();
    private final RectF hitNext = new RectF();
    private final RectF hitBar = new RectF();
    private final RectF hitOpen = new RectF();
    private final List<RectF> hitActions = new ArrayList<>();
    private boolean seeking;
    private float seekFrac;
    private float[] levels = new float[Waves.BANDS];

    IslandView(Context c, Host host) {
        super(c);
        this.host = host;
        dp = c.getResources().getDisplayMetrics().density;
        waves = new Waves(c);
        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        titleP.setTypeface(medium);
        titleP.setColor(0xFFFFFFFF);
        bodyP.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        bodyP.setColor(0xFFA1A1A8);
        numP.setTypeface(medium);
        numP.setFontFeatureSettings("tnum");
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        gestures = new GestureDetector(c, new Gestures());
        gestures.setIsLongpressEnabled(true);
        from.state = HIDDEN;
        to.state = HIDDEN;
    }

    // ------------------------------------------------------------ снаружи

    void setGeometry(int screenW, float cx, float top, float h, float compactW) {
        this.screenW = screenW;
        this.cx = cx;
        this.top = top;
        this.h = h;
        // не шире безопасной полосы над камерой — иначе остров залезает на часы и значки в строке состояния
        this.compactW = Math.max(idleW() * 1.45f, Math.min(compactW, Math.min(screenW - 16 * dp, safeHalf() * 2f)));
        to = target();
        from = copy(to);
        progress = 1f;
        placeWindow(to, to);
        invalidate();
    }

    void setAllowed(boolean a) {
        if (allowed == a) return;
        allowed = a;
        refresh();
    }

    void setItems(List<Item> list) {
        items = list;
        if (expandedKey != null && find(expandedKey) == null) expandedKey = null;
        refresh();
    }

    void popup(Popup p, int seconds) {
        if (!allowed) return;
        popup = p;
        removeCallbacks(popupEnd);
        postDelayed(popupEnd, Math.max(2, seconds) * 1000L);
        refresh();
    }

    void collapse() {
        if (expandedKey == null) return;
        expandedKey = null;
        refresh();
    }

    void release() {
        waves.stop();
        if (anim != null) anim.cancel();
        removeCallbacks(popupEnd);
    }

    /** Раскрыть главное (для примера в настройках и проверки сборки). */
    void expandFirst() {
        if (!items.isEmpty()) expand(items.get(0));
    }

    boolean expanded() {
        return expandedKey != null;
    }

    // ------------------------------------------------------------ сцены

    private Item find(String key) {
        for (Item it : items) if (it.key != null && it.key.equals(key)) return it;
        return null;
    }

    private Scene target() {
        Scene s = new Scene();
        if (!allowed) {
            s.state = HIDDEN;
            pill(s, h * 2.2f);
            return s;
        }
        if (popup != null) {
            s.state = POPUP;
            s.popup = popup;
            float w = Math.min(screenW - 20 * dp, 420 * dp);
            float ph = Math.max(h + 30 * dp, 70 * dp);
            box(s, w, ph, ph / 2f);
            return s;
        }
        Item ex = expandedKey == null ? null : find(expandedKey);
        if (ex != null) {
            s.state = EXPANDED;
            s.item = ex;
            float w = Math.min(screenW - 16 * dp, 440 * dp);
            float eh;
            if (ex.kind == Item.MEDIA) eh = 204 * dp;
            else eh = (ex.actions.isEmpty() ? 104 : 160) * dp + (ex.kind == Item.PROGRESS ? 18 * dp : 0);
            box(s, w, eh, 38 * dp);
            return s;
        }
        if (items.isEmpty()) {
            s.state = Prefs.on(Prefs.IDLE) ? IDLE : HIDDEN;
            pill(s, idleW());
            return s;
        }
        s.state = COMPACT;
        s.item = items.get(0);
        s.second = items.size() > 1 ? items.get(1) : null;
        pill(s, compactW);
        if (s.second != null) {
            float gap = 6 * dp;
            if (s.rect.right + gap + h <= cx + safeHalf()) {
                s.bubble = new RectF(s.rect.right + gap, s.rect.top, s.rect.right + gap + h, s.rect.bottom);
            } else {
                s.second = null; // места нет — второй кружок налез бы на значки: показываем только главное
            }
        }
        return s;
    }

    /** Половина ширины полосы над камерой, где нет часов и значков строки состояния. */
    private float safeHalf() {
        return screenW * 0.215f;
    }

    /** Пустая таблетка — пропорции как у Dynamic Island на iPhone (примерно 3.4 : 1). */
    private float idleW() {
        return Math.min(h * 3.4f, screenW * 0.4f);
    }

    private void pill(Scene s, float w) {
        s.rect.set(cx - w / 2f, top, cx + w / 2f, top + h);
        s.radius = h / 2f;
    }

    private void box(Scene s, float w, float bh, float radius) {
        float c = Math.max(w / 2f + 8 * dp, Math.min(screenW - w / 2f - 8 * dp, cx));
        s.rect.set(c - w / 2f, top, c + w / 2f, top + bh);
        s.radius = Math.min(radius, bh / 2f);
    }

    private static Scene copy(Scene a) {
        Scene s = new Scene();
        s.state = a.state;
        s.item = a.item;
        s.second = a.second;
        s.popup = a.popup;
        s.rect.set(a.rect);
        s.radius = a.radius;
        s.bubble = a.bubble == null ? null : new RectF(a.bubble);
        return s;
    }

    private static boolean sameShape(Scene a, Scene b) {
        if (a.state != b.state || a.popup != b.popup || !a.rect.equals(b.rect)) return false;
        if ((a.bubble == null) != (b.bubble == null)) return false;
        if (a.state == COMPACT || a.state == EXPANDED) {
            if (a.item == null || b.item == null || !TextUtils.equals(a.item.key, b.item.key)) return false;
            if (a.item.kind != b.item.kind) return false;
        }
        String sa = a.second == null ? null : a.second.key;
        String sb = b.second == null ? null : b.second.key;
        return TextUtils.equals(sa, sb);
    }

    void refresh() {
        Scene t = target();
        if (sameShape(t, to)) {
            to.item = t.item;
            to.second = t.second;
            if (progress >= 1f) {
                from.item = t.item;
                from.second = t.second;
            }
        } else {
            go(t);
        }
        Item shown = to.item;
        boolean mediaShown = allowed && shown != null && shown.kind == Item.MEDIA && (to.state == COMPACT || to.state == EXPANDED);
        waves.update(mediaShown && shown.playing, mediaShown);
        invalidate();
    }

    private void go(Scene t) {
        Scene now = copy(to);
        float g = spring(progress);
        lerp(from.rect, to.rect, g, now.rect);
        now.radius = from.radius + (to.radius - from.radius) * g;
        if (progress < 0.5f) {
            now.state = from.state;
            now.item = from.item;
            now.second = from.second;
            now.popup = from.popup;
        }
        from = now;
        to = t;
        progress = 0f;
        if (anim != null) anim.cancel();
        boolean growing = t.rect.width() * t.rect.height() > from.rect.width() * from.rect.height();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(growing ? 560 : 460);
        anim.setInterpolator(null);
        anim.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (progress >= 1f) placeWindow(to, to);
            }
        });
        placeWindow(from, to);
        anim.start();
    }

    /** Лёгкая «пружина»: чуть перелетает и возвращается, как на iPhone. */
    private static float spring(float p) {
        if (p >= 1f) return 1f;
        return (float) (1 - Math.exp(-7 * p) * Math.cos(8 * p));
    }

    private static void lerp(RectF a, RectF b, float t, RectF out) {
        out.set(a.left + (b.left - a.left) * t, a.top + (b.top - a.top) * t,
                a.right + (b.right - a.right) * t, a.bottom + (b.bottom - a.bottom) * t);
    }

    private void placeWindow(Scene a, Scene b) {
        boolean hiddenA = a.state == HIDDEN;
        boolean hiddenB = b.state == HIDDEN;
        if (hiddenA && hiddenB) {
            winX = 0;
            winY = 0;
            host.place(0, 0, 1, 1, false, false);
            return;
        }
        RectF u = new RectF();
        boolean first = true;
        for (Scene s : new Scene[]{a, b}) {
            if (s.state == HIDDEN) continue;
            if (first) u.set(s.rect);
            else u.union(s.rect);
            first = false;
            if (s.bubble != null) u.union(s.bubble);
        }
        // запас на «перелёт» пружины
        float m = 10 * dp;
        u.inset(-m, -m);
        u.top = Math.max(0, u.top);
        winX = (int) Math.floor(u.left);
        winY = (int) Math.floor(u.top);
        boolean steady = a == b;
        boolean touchable = b.state == COMPACT || b.state == EXPANDED || b.state == POPUP;
        host.place(winX, winY, (int) Math.ceil(u.width()), (int) Math.ceil(u.height()), touchable, steady && b.state == EXPANDED);
    }

    // ------------------------------------------------------------ рисование

    @Override
    protected void onDraw(Canvas c) {
        if (from.state == HIDDEN && to.state == HIDDEN) return;
        long nowE = SystemClock.elapsedRealtime();
        float p = progress;
        float g = spring(p);
        RectF r = new RectF();
        lerp(from.rect, to.rect, g, r);
        r.offset(-winX, -winY);
        if (from.state == HIDDEN || to.state == HIDDEN) {
            // появление/исчезновение — из точки у камеры
            float k = to.state == HIDDEN ? 1f - Math.min(1f, p * 1.4f) : g;
            RectF base = to.state == HIDDEN ? from.rect : to.rect;
            float w = base.width() * Math.max(0f, k);
            r.set(base.centerX() - w / 2f - winX, base.top - winY, base.centerX() + w / 2f - winX, base.bottom - winY);
            if (w < 2) return;
        }
        float rad = Math.min(from.radius + (to.radius - from.radius) * g, r.height() / 2f);
        if (pulse != 0) {
            float s = 1f + pulse * 0.06f;
            float pw = r.width() * (s - 1) / 2f;
            float ph = r.height() * (s - 1) / 2f;
            r.inset(-pw, -ph);
        }
        levels = waves.levels();

        fill.setColor(0xFF000000);
        fill.setAlpha(255);
        c.drawRoundRect(r, rad, rad, fill);

        c.save();
        path.reset();
        path.addRoundRect(r, rad, rad, Path.Direction.CW);
        c.clipPath(path);
        float aFrom = 1f - clamp(p / 0.3f);
        float aTo = clamp((p - 0.22f) / 0.5f);
        if (aFrom > 0.01f && from.state != HIDDEN) drawScene(c, from, r, aFrom, nowE);
        if (aTo > 0.01f && to.state != HIDDEN) drawScene(c, to, r, aTo, nowE);
        c.restore();

        drawBubble(c, g, p, nowE);

        boolean live = (anim != null && anim.isRunning()) || needsFrames(to);
        if (live) postInvalidateOnAnimation();
        else if (needsSeconds(to)) postInvalidateDelayed(1000 - System.currentTimeMillis() % 1000 + 10);
    }

    private boolean needsFrames(Scene s) {
        if (s.state != COMPACT && s.state != EXPANDED) return false;
        if (s.item != null && s.item.kind == Item.MEDIA) return true;
        return s.second != null && s.second.kind == Item.MEDIA && s.second.playing;
    }

    private static boolean needsSeconds(Scene s) {
        return s.item != null && (s.item.chrono || s.item.kind == Item.CALL);
    }

    private void drawBubble(Canvas c, float g, float p, long nowE) {
        RectF a = from.bubble;
        RectF b = to.bubble;
        if (a == null && b == null) return;
        RectF r = new RectF();
        if (a != null && b != null) {
            lerp(a, b, g, r);
        } else if (b != null) {
            float k = clamp((p - 0.15f) / 0.6f);
            float s = b.height() * k;
            r.set(b.centerX() - s / 2f, b.centerY() - s / 2f, b.centerX() + s / 2f, b.centerY() + s / 2f);
        } else {
            float k = 1f - clamp(p / 0.4f);
            float s = a.height() * k;
            r.set(a.centerX() - s / 2f, a.centerY() - s / 2f, a.centerX() + s / 2f, a.centerY() + s / 2f);
        }
        if (r.width() < 2) return;
        r.offset(-winX, -winY);
        fill.setColor(0xFF000000);
        c.drawOval(r, fill);
        Item it = b != null ? to.second : from.second;
        if (it == null) return;
        RectF in = new RectF(r);
        in.inset(r.width() * 0.2f, r.height() * 0.2f);
        if (it.kind == Item.MEDIA) drawWaves(c, it, in, 1f);
        else drawLeading(c, it, in, 1f, nowE);
    }

    private void drawScene(Canvas c, Scene s, RectF r, float a, long nowE) {
        switch (s.state) {
            case COMPACT:
                drawCompact(c, s.item, r, a, nowE);
                break;
            case EXPANDED:
                if (s.item != null && s.item.kind == Item.MEDIA) drawPlayer(c, s.item, r, a, nowE, s == to);
                else drawLive(c, s.item, r, a, nowE, s == to);
                break;
            case POPUP:
                drawPopup(c, s.popup, r, a);
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------ обычный вид

    private void drawCompact(Canvas c, Item it, RectF r, float a, long nowE) {
        if (it == null) return;
        float pad = r.height() * 0.16f;
        float sz = r.height() - pad * 2;
        RectF left = new RectF(r.left + pad * 1.35f, r.top + pad, r.left + pad * 1.35f + sz, r.top + pad + sz);
        float rw = sz * 1.7f;
        RectF right = new RectF(r.right - pad * 1.35f - rw, r.top + pad, r.right - pad * 1.35f, r.bottom - pad);
        drawLeading(c, it, left, a, nowE);
        if (it.kind == Item.MEDIA) {
            RectF w = new RectF(right.right - sz * 1.05f, right.top + sz * 0.12f, right.right, right.bottom - sz * 0.12f);
            drawWaves(c, it, w, a);
            return;
        }
        String t = trailing(it);
        if (t.isEmpty()) return;
        numP.setTextSize(Math.max(12 * dp, r.height() * 0.4f));
        numP.setColor(tint(it));
        numP.setAlpha((int) (255 * a));
        numP.setTextAlign(Paint.Align.RIGHT);
        CharSequence e = TextUtils.ellipsize(t, numP, Math.max(rw, r.width() * 0.36f), TextUtils.TruncateAt.END);
        c.drawText(e, 0, e.length(), right.right, r.centerY() - (numP.descent() + numP.ascent()) / 2f, numP);
        numP.setTextAlign(Paint.Align.LEFT);
    }

    /** Цвет текста и значка для живой активности. */
    private static int tint(Item it) {
        switch (it.kind) {
            case Item.CALL:
                return 0xFF30D158;
            case Item.TIMER:
                return it.countDown ? 0xFFFF9F0A : (it.color != 0xFFFFFFFF ? it.color : 0xFFFFFFFF);
            case Item.NAV:
                return 0xFF64D2FF;
            case Item.PROGRESS:
                return 0xFF0A84FF;
            default:
                return it.color;
        }
    }

    private static String trailing(Item it) {
        switch (it.kind) {
            case Item.CALL:
                return it.chrono ? chrono(it) : "Звонок";
            case Item.TIMER:
                return chrono(it);
            case Item.NAV:
                return it.title;
            case Item.PROGRESS:
                return it.progressMax > 0 ? Math.round(100f * it.progress / it.progressMax) + "%" : "";
            default:
                return "";
        }
    }

    static String chrono(Item it) {
        long now = System.currentTimeMillis();
        long ms = it.countDown ? it.when - now : now - it.when;
        long s = Math.max(0, ms / 1000);
        if (s >= 3600) return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** Значок слева: обложка, иконка звонка, значок приложения или кольцо загрузки. */
    private void drawLeading(Canvas c, Item it, RectF box, float a, long nowE) {
        switch (it.kind) {
            case Item.MEDIA:
                if (it.art != null) drawBitmap(c, it.art, box, box.width() * 0.28f, a);
                else drawIcon(c, it.icon, box, a);
                break;
            case Item.CALL:
                fill.setColor(0xFF30D158);
                fill.setAlpha((int) (255 * a));
                c.drawOval(box, fill);
                drawPhone(c, box, 0xFFFFFFFF, a);
                break;
            case Item.PROGRESS: {
                RectF in = new RectF(box);
                in.inset(box.width() * 0.2f, box.height() * 0.2f);
                drawIcon(c, it.icon, in, a);
                stroke.setStrokeWidth(Math.max(2f, box.width() * 0.1f));
                stroke.setColor(0x33FFFFFF);
                stroke.setAlpha((int) (60 * a));
                RectF ring = new RectF(box);
                ring.inset(stroke.getStrokeWidth() / 2f, stroke.getStrokeWidth() / 2f);
                c.drawOval(ring, stroke);
                stroke.setColor(0xFF0A84FF);
                stroke.setAlpha((int) (255 * a));
                float sweep = it.progressMax > 0 ? 360f * it.progress / it.progressMax : 90f;
                float start = it.progressMax > 0 ? -90f : (nowE % 1000) * 0.36f;
                c.drawArc(ring, start, sweep, false, stroke);
                break;
            }
            default:
                if (it.kind == Item.NAV && it.art != null) {
                    drawBitmap(c, it.art, box, box.width() * 0.25f, a);
                } else if (it.small != null) {
                    drawTinted(c, it.small, box, tint(it), a);
                } else {
                    drawIcon(c, it.icon, box, a);
                }
                break;
        }
    }

    private void drawWaves(Canvas c, Item it, RectF box, float a) {
        int n = Waves.BANDS;
        float gap = box.width() / (n * 2.2f - 1.2f);
        float bw = gap * 1.2f;
        float minH = bw;
        int color = it.color == 0 ? 0xFFFFFFFF : it.color;
        fill.setColor(color);
        fill.setAlpha((int) (255 * a));
        for (int i = 0; i < n; i++) {
            float lv = it.playing || it.demo ? levels[i] : 0.12f;
            float bh = minH + (box.height() - minH) * lv;
            float x = box.left + i * (bw + gap);
            tmp.set(x, box.centerY() - bh / 2f, x + bw, box.centerY() + bh / 2f);
            c.drawRoundRect(tmp, bw / 2f, bw / 2f, fill);
        }
    }

    // ------------------------------------------------------------ плеер

    private void drawPlayer(Canvas c, Item it, RectF r, float a, long nowE, boolean live) {
        float P = 18 * dp;
        float A = 60 * dp;
        RectF artBox = new RectF(r.left + P, r.top + P, r.left + P + A, r.top + P + A);
        if (it.art != null) drawBitmap(c, it.art, artBox, 14 * dp, a);
        else {
            fill.setColor(0xFF2C2C2E);
            fill.setAlpha((int) (255 * a));
            c.drawRoundRect(artBox, 14 * dp, 14 * dp, fill);
            RectF ic = new RectF(artBox);
            ic.inset(A * 0.22f, A * 0.22f);
            drawIcon(c, it.icon, ic, a);
        }
        if (it.art != null && it.icon != null) {
            float b = 20 * dp;
            RectF badge = new RectF(artBox.right - b * 0.75f, artBox.bottom - b * 0.75f, artBox.right + b * 0.25f, artBox.bottom + b * 0.25f);
            drawIcon(c, it.icon, badge, a);
        }
        float wavesW = 34 * dp;
        RectF wv = new RectF(r.right - P - wavesW, r.top + P + 16 * dp, r.right - P, r.top + P + 42 * dp);
        drawWaves(c, it, wv, a);

        float tx = artBox.right + 14 * dp;
        float tw = wv.left - 12 * dp - tx;
        titleP.setTextSize(17 * dp);
        titleP.setAlpha((int) (255 * a));
        bodyP.setTextSize(14.5f * dp);
        bodyP.setAlpha((int) (255 * a));
        drawLine(c, it.title.isEmpty() ? "Без названия" : it.title, titleP, tx, r.top + P + 25 * dp, tw);
        drawLine(c, it.text, bodyP, tx, r.top + P + 48 * dp, tw);
        if (live) hitOpen.set(artBox.left, artBox.top, wv.left, artBox.bottom);

        // полоса времени
        float by = artBox.bottom + 22 * dp;
        float bx0 = r.left + P;
        float bx1 = r.right - P;
        long pos = it.livePosition(nowE);
        float frac = it.duration > 0 ? Math.min(1f, (float) pos / it.duration) : 0f;
        if (seeking && live) frac = seekFrac;
        float bh = (seeking && live ? 8 : 6) * dp;
        fill.setColor(0x40FFFFFF);
        fill.setAlpha((int) (64 * a));
        tmp.set(bx0, by - bh / 2f, bx1, by + bh / 2f);
        c.drawRoundRect(tmp, bh / 2f, bh / 2f, fill);
        fill.setColor(0xFFFFFFFF);
        fill.setAlpha((int) (255 * a));
        tmp.set(bx0, by - bh / 2f, bx0 + (bx1 - bx0) * frac, by + bh / 2f);
        if (tmp.width() > 0) c.drawRoundRect(tmp, bh / 2f, bh / 2f, fill);
        if (live) hitBar.set(bx0 - 6 * dp, by - 16 * dp, bx1 + 6 * dp, by + 16 * dp);
        numP.setTextSize(12 * dp);
        numP.setColor(0xFFA1A1A8);
        numP.setAlpha((int) (255 * a));
        long shown = seeking && live ? (long) (seekFrac * it.duration) : pos;
        if (it.duration > 0) {
            c.drawText(clock(shown), bx0, by + 20 * dp, numP);
            numP.setTextAlign(Paint.Align.RIGHT);
            c.drawText("−" + clock(Math.max(0, it.duration - shown)), bx1, by + 20 * dp, numP);
            numP.setTextAlign(Paint.Align.LEFT);
        }

        // кнопки
        float cy = r.bottom - P - 20 * dp;
        float mid = r.centerX();
        float gapB = Math.min(84 * dp, r.width() * 0.22f);
        float s = 26 * dp;
        drawSkip(c, mid - gapB, cy, s * 0.95f, false, a);
        if (it.playing) drawPause(c, mid, cy, s * 1.15f, a);
        else drawPlayGlyph(c, mid, cy, s * 1.15f, a);
        drawSkip(c, mid + gapB, cy, s * 0.95f, true, a);
        if (live) {
            float hs = 30 * dp;
            hitPrev.set(mid - gapB - hs, cy - hs, mid - gapB + hs, cy + hs);
            hitPlay.set(mid - hs, cy - hs, mid + hs, cy + hs);
            hitNext.set(mid + gapB - hs, cy - hs, mid + gapB + hs, cy + hs);
        }
    }

    private static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s >= 3600) return String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    private void drawLine(Canvas c, String s, TextPaint p, float x, float baseline, float w) {
        if (s == null || s.isEmpty() || w <= 0) return;
        CharSequence e = TextUtils.ellipsize(s, p, w, TextUtils.TruncateAt.END);
        c.drawText(e, 0, e.length(), x, baseline, p);
    }

    // ------------------------------------------------------------ живые активности

    private void drawLive(Canvas c, Item it, RectF r, float a, long nowE, boolean live) {
        if (it == null) return;
        float P = 18 * dp;
        float I = 46 * dp;
        RectF ic = new RectF(r.left + P, r.top + P, r.left + P + I, r.top + P + I);
        drawLeading(c, it, ic, a, nowE);
        String big = trailing(it);
        if (it.kind == Item.NAV) big = "";
        numP.setTextSize(30 * dp);
        numP.setColor(tint(it));
        numP.setAlpha((int) (255 * a));
        numP.setTextAlign(Paint.Align.RIGHT);
        float bigW = big.isEmpty() ? 0 : numP.measureText(big);
        if (!big.isEmpty()) c.drawText(big, r.right - P, ic.centerY() - (numP.descent() + numP.ascent()) / 2f, numP);
        numP.setTextAlign(Paint.Align.LEFT);
        float tx = ic.right + 14 * dp;
        float tw = r.right - P - (bigW > 0 ? bigW + 12 * dp : 0) - tx;
        titleP.setTextSize(16.5f * dp);
        titleP.setAlpha((int) (255 * a));
        bodyP.setTextSize(14 * dp);
        bodyP.setAlpha((int) (255 * a));
        String title = it.title.isEmpty() ? label(it) : it.title;
        drawLine(c, title, titleP, tx, ic.top + 19 * dp, tw);
        drawLine(c, it.text, bodyP, tx, ic.top + 40 * dp, tw);
        if (live) hitOpen.set(r.left, r.top, r.right, ic.bottom + 6 * dp);

        float y = ic.bottom + 14 * dp;
        if (it.kind == Item.PROGRESS) {
            float bx0 = r.left + P;
            float bx1 = r.right - P;
            float bh = 6 * dp;
            fill.setColor(0x40FFFFFF);
            fill.setAlpha((int) (64 * a));
            tmp.set(bx0, y, bx1, y + bh);
            c.drawRoundRect(tmp, bh / 2f, bh / 2f, fill);
            fill.setColor(0xFF0A84FF);
            fill.setAlpha((int) (255 * a));
            float frac = it.progressMax > 0 ? (float) it.progress / it.progressMax : 0.3f;
            tmp.set(bx0, y, bx0 + (bx1 - bx0) * frac, y + bh);
            c.drawRoundRect(tmp, bh / 2f, bh / 2f, fill);
            y += 18 * dp;
        }
        if (live) hitActions.clear();
        int n = it.actions.size();
        if (n == 0) return;
        float bx = r.left + P;
        float gap = 10 * dp;
        float bw = (r.width() - P * 2 - gap * (n - 1)) / n;
        float bh = 42 * dp;
        float by = r.bottom - P - bh;
        titleP.setTextSize(14.5f * dp);
        titleP.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < n; i++) {
            Notification.Action act = it.actions.get(i);
            String l = String.valueOf(act.title);
            tmp.set(bx + i * (bw + gap), by, bx + i * (bw + gap) + bw, by + bh);
            fill.setColor(actionColor(l));
            fill.setAlpha((int) (255 * a));
            c.drawRoundRect(tmp, bh / 2f, bh / 2f, fill);
            titleP.setAlpha((int) (255 * a));
            CharSequence e = TextUtils.ellipsize(l, titleP, bw - 16 * dp, TextUtils.TruncateAt.END);
            c.drawText(e, 0, e.length(), tmp.centerX(), tmp.centerY() - (titleP.descent() + titleP.ascent()) / 2f, titleP);
            if (live) hitActions.add(new RectF(tmp));
        }
        titleP.setTextAlign(Paint.Align.LEFT);
    }

    private static int actionColor(String l) {
        String s = l.toLowerCase(Locale.ROOT);
        if (s.contains("отклон") || s.contains("сброс") || s.contains("заверш") || s.contains("decline")
                || s.contains("hang") || s.contains("end call") || s.contains("стоп") || s.contains("закончить")) return 0xFFFF453A;
        if (s.contains("ответ") || s.contains("answer") || s.contains("принять")) return 0xFF30D158;
        return 0xFF2C2C2E;
    }

    private String label(Item it) {
        try {
            return getContext().getPackageManager().getApplicationLabel(getContext().getPackageManager().getApplicationInfo(it.pkg, 0)).toString();
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------ всплывающее

    private void drawPopup(Canvas c, Popup p, RectF r, float a) {
        if (p == null) return;
        float P = 14 * dp;
        float I = r.height() - P * 2;
        RectF ic = new RectF(r.left + P, r.top + P, r.left + P + I, r.top + P + I);
        int color;
        switch (p.kind) {
            case Popup.CHARGE:
            case Popup.LOW:
                color = p.kind == Popup.CHARGE ? 0xFF30D158 : 0xFFFF453A;
                drawBattery(c, ic, p.level, color, a);
                titleP.setTextSize(16 * dp);
                titleP.setAlpha((int) (255 * a));
                c.drawText(p.title, ic.right + 14 * dp, r.centerY() - (titleP.descent() + titleP.ascent()) / 2f, titleP);
                numP.setTextSize(22 * dp);
                numP.setColor(color);
                numP.setAlpha((int) (255 * a));
                numP.setTextAlign(Paint.Align.RIGHT);
                c.drawText(p.level + "%", r.right - P - 6 * dp, r.centerY() - (numP.descent() + numP.ascent()) / 2f, numP);
                numP.setTextAlign(Paint.Align.LEFT);
                return;
            default:
                if (p.picture != null) {
                    drawCircleBitmap(c, p.picture, ic, a);
                    if (p.icon != null) {
                        float b = I * 0.42f;
                        RectF badge = new RectF(ic.right - b * 0.8f, ic.bottom - b * 0.8f, ic.right + b * 0.2f, ic.bottom + b * 0.2f);
                        drawIcon(c, p.icon, badge, a);
                    }
                } else {
                    drawIcon(c, p.icon, ic, a);
                }
                float tx = ic.right + 13 * dp;
                float tw = r.right - P - 6 * dp - tx;
                titleP.setTextSize(15.5f * dp);
                titleP.setAlpha((int) (255 * a));
                bodyP.setTextSize(14 * dp);
                bodyP.setAlpha((int) (255 * a));
                if (p.text == null || p.text.isEmpty()) {
                    drawLine(c, p.title, titleP, tx, r.centerY() - (titleP.descent() + titleP.ascent()) / 2f, tw);
                } else {
                    drawLine(c, p.title, titleP, tx, r.centerY() - 3 * dp, tw);
                    drawLine(c, p.text, bodyP, tx, r.centerY() + 17 * dp, tw);
                }
                break;
        }
    }

    // ------------------------------------------------------------ значки

    private void drawBitmap(Canvas c, Bitmap b, RectF box, float radius, float a) {
        if (b == null || b.isRecycled()) return;
        try {
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            float s = Math.max(box.width() / b.getWidth(), box.height() / b.getHeight());
            matrix.reset();
            matrix.setScale(s, s);
            matrix.postTranslate(box.centerX() - b.getWidth() * s / 2f, box.centerY() - b.getHeight() * s / 2f);
            sh.setLocalMatrix(matrix);
            art.setShader(sh);
            art.setAlpha((int) (255 * a));
            c.drawRoundRect(box, radius, radius, art);
            art.setShader(null);
        } catch (Exception ignored) {
            // картинка недоступна (например, аппаратная) — без неё
        }
    }

    private void drawCircleBitmap(Canvas c, Bitmap b, RectF box, float a) {
        drawBitmap(c, b, box, box.width() / 2f, a);
    }

    private void drawIcon(Canvas c, Drawable d, RectF box, float a) {
        if (d == null) return;
        d.setBounds((int) box.left, (int) box.top, (int) box.right, (int) box.bottom);
        d.setAlpha((int) (255 * a));
        d.draw(c);
        d.setAlpha(255);
    }

    private void drawTinted(Canvas c, Drawable d, RectF box, int color, float a) {
        Drawable m = d.mutate();
        m.setTint(color);
        drawIcon(c, m, box, a);
    }

    private void drawPhone(Canvas c, RectF box, int color, float a) {
        float s = box.width();
        float x = box.left;
        float y = box.top;
        path.reset();
        path.moveTo(x + s * 0.32f, y + s * 0.24f);
        path.cubicTo(x + s * 0.24f, y + s * 0.3f, x + s * 0.24f, y + s * 0.44f, x + s * 0.36f, y + s * 0.6f);
        path.cubicTo(x + s * 0.48f, y + s * 0.74f, x + s * 0.64f, y + s * 0.8f, x + s * 0.72f, y + s * 0.72f);
        stroke.setStrokeWidth(s * 0.13f);
        stroke.setColor(color);
        stroke.setAlpha((int) (255 * a));
        c.drawPath(path, stroke);
    }

    private void drawBattery(Canvas c, RectF box, int level, int color, float a) {
        float w = box.width() * 0.92f;
        float hh = box.height() * 0.5f;
        float x = box.centerX() - w / 2f;
        float y = box.centerY() - hh / 2f;
        stroke.setStrokeWidth(2 * dp);
        stroke.setColor(0xFF8E8E93);
        stroke.setAlpha((int) (255 * a));
        tmp.set(x, y, x + w * 0.9f, y + hh);
        c.drawRoundRect(tmp, hh * 0.28f, hh * 0.28f, stroke);
        fill.setColor(0xFF8E8E93);
        fill.setAlpha((int) (255 * a));
        tmp2.set(x + w * 0.92f, y + hh * 0.3f, x + w, y + hh * 0.7f);
        c.drawRoundRect(tmp2, 2 * dp, 2 * dp, fill);
        float inset = 3.5f * dp;
        fill.setColor(color);
        fill.setAlpha((int) (255 * a));
        float full = w * 0.9f - inset * 2;
        tmp.set(x + inset, y + inset, x + inset + full * Math.max(0.06f, Math.min(1f, level / 100f)), y + hh - inset);
        c.drawRoundRect(tmp, hh * 0.16f, hh * 0.16f, fill);
    }

    private void drawPlayGlyph(Canvas c, float cx, float cy, float s, float a) {
        path.reset();
        path.moveTo(cx - s * 0.38f, cy - s * 0.5f);
        path.lineTo(cx + s * 0.52f, cy);
        path.lineTo(cx - s * 0.38f, cy + s * 0.5f);
        path.close();
        fill.setColor(0xFFFFFFFF);
        fill.setAlpha((int) (255 * a));
        c.drawPath(path, fill);
    }

    private void drawPause(Canvas c, float cx, float cy, float s, float a) {
        fill.setColor(0xFFFFFFFF);
        fill.setAlpha((int) (255 * a));
        float bw = s * 0.28f;
        float bh = s * 0.95f;
        tmp.set(cx - s * 0.34f, cy - bh / 2f, cx - s * 0.34f + bw, cy + bh / 2f);
        c.drawRoundRect(tmp, bw * 0.3f, bw * 0.3f, fill);
        tmp.set(cx + s * 0.34f - bw, cy - bh / 2f, cx + s * 0.34f, cy + bh / 2f);
        c.drawRoundRect(tmp, bw * 0.3f, bw * 0.3f, fill);
    }

    private void drawSkip(Canvas c, float cx, float cy, float s, boolean forward, float a) {
        fill.setColor(0xFFFFFFFF);
        fill.setAlpha((int) (255 * a));
        float d = forward ? 1 : -1;
        for (int i = 0; i < 2; i++) {
            float ox = cx + d * (i == 0 ? -s * 0.24f : s * 0.24f);
            path.reset();
            path.moveTo(ox - d * s * 0.26f, cy - s * 0.36f);
            path.lineTo(ox + d * s * 0.26f, cy);
            path.lineTo(ox - d * s * 0.26f, cy + s * 0.36f);
            path.close();
            c.drawPath(path, fill);
        }
    }

    private static float clamp(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    // ------------------------------------------------------------ нажатия

    private void haptic(int kind) {
        if (Prefs.on(Prefs.HAPTICS)) performHapticFeedback(kind);
    }

    private void bounce() {
        if (pulseAnim != null) pulseAnim.cancel();
        pulseAnim = ValueAnimator.ofFloat(0f, 1f, -0.4f, 0f);
        pulseAnim.setDuration(380);
        pulseAnim.setInterpolator(new DecelerateInterpolator());
        pulseAnim.addUpdateListener(v -> {
            pulse = (float) v.getAnimatedValue();
            invalidate();
        });
        pulseAnim.start();
    }

    private void expand(Item it) {
        if (it == null) return;
        expandedKey = it.key;
        haptic(HapticFeedbackConstants.CONTEXT_CLICK);
        refresh();
    }

    private void media(Item it, String what) {
        if (it == null || it.kind != Item.MEDIA) return;
        MediaController mc = it.controller;
        if (it.demo || mc == null) {
            if ("play".equals(what)) it.playing = !it.playing;
            refresh();
            return;
        }
        MediaController.TransportControls tc = mc.getTransportControls();
        switch (what) {
            case "next":
                tc.skipToNext();
                break;
            case "prev":
                tc.skipToPrevious();
                break;
            case "play":
                if (it.playing) tc.pause();
                else tc.play();
                it.playing = !it.playing; // сразу показываем, плеер подтвердит
                break;
            default:
                break;
        }
        haptic(HapticFeedbackConstants.CLOCK_TICK);
        refresh();
    }

    private boolean inBubble(float x, float y) {
        if (to.bubble == null || to.state != COMPACT) return false;
        RectF b = new RectF(to.bubble);
        b.offset(-winX, -winY);
        b.inset(-4 * dp, -4 * dp);
        return b.contains(x, y);
    }

    private final class Gestures extends GestureDetector.SimpleOnGestureListener {
        @Override
        public boolean onDown(MotionEvent e) {
            return true;
        }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            if (to.state == POPUP) {
                Popup p = popup;
                popup = null;
                removeCallbacks(popupEnd);
                refresh();
                if (p != null) host.openPopup(p);
                return true;
            }
            if (to.state == EXPANDED) {
                RectF card = new RectF(to.rect);
                card.offset(-winX, -winY);
                if (!card.contains(e.getX(), e.getY())) {
                    collapse();
                    return true;
                }
                return tapExpanded(e.getX(), e.getY());
            }
            if (to.state != COMPACT) return false;
            if (inBubble(e.getX(), e.getY())) {
                expand(to.second);
                return true;
            }
            Item it = to.item;
            String act = Prefs.str(Prefs.TAP);
            if (it != null && it.kind == Item.MEDIA && "next".equals(act)) {
                bounce();
                media(it, "next");
            } else if (it != null && it.kind == Item.MEDIA && "play".equals(act)) {
                bounce();
                media(it, "play");
            } else {
                expand(it);
            }
            return true;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            if (to.state != COMPACT || to.item == null) return;
            Item it = to.item;
            String act = Prefs.str(Prefs.LONG);
            haptic(HapticFeedbackConstants.LONG_PRESS);
            if (it.kind == Item.MEDIA && "prev".equals(act)) {
                bounce();
                media(it, "prev");
            } else if ("open".equals(act)) {
                expand(it);
            } else {
                host.open(it);
            }
        }

        @Override
        public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
            if (seeking) return false;
            boolean horizontal = Math.abs(vx) > Math.abs(vy) * 1.3f;
            if (to.state == COMPACT) {
                Item it = to.item;
                if (horizontal && it != null && it.kind == Item.MEDIA && Prefs.on(Prefs.SWIPE)) {
                    bounce();
                    media(it, vx < 0 ? "next" : "prev");
                    return true;
                }
                if (!horizontal && vy > 0) {
                    expand(it);
                    return true;
                }
            } else if (to.state == EXPANDED && !horizontal && vy < 0) {
                collapse();
                return true;
            } else if (to.state == POPUP && !horizontal && vy < 0) {
                popup = null;
                removeCallbacks(popupEnd);
                refresh();
                return true;
            }
            return false;
        }
    }

    private boolean tapExpanded(float x, float y) {
        Item it = to.item;
        if (it == null) return false;
        if (it.kind == Item.MEDIA) {
            if (hitPrev.contains(x, y)) media(it, "prev");
            else if (hitPlay.contains(x, y)) media(it, "play");
            else if (hitNext.contains(x, y)) media(it, "next");
            else if (hitOpen.contains(x, y)) {
                collapse();
                host.open(it);
            }
            return true;
        }
        for (int i = 0; i < hitActions.size() && i < it.actions.size(); i++) {
            if (hitActions.get(i).contains(x, y)) {
                haptic(HapticFeedbackConstants.CONFIRM);
                try {
                    it.actions.get(i).actionIntent.send();
                } catch (Exception ignored) {
                    // действие уже недоступно
                }
                collapse();
                return true;
            }
        }
        if (hitOpen.contains(x, y)) {
            collapse();
            host.open(it);
        }
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
            if (to.state == EXPANDED) collapse();
            return false;
        }
        if (to.state == EXPANDED && to.item != null && to.item.kind == Item.MEDIA && to.item.duration > 0) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (hitBar.contains(e.getX(), e.getY())) {
                        seeking = true;
                        seekFrac = frac(e.getX());
                        invalidate();
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (seeking) {
                        seekFrac = frac(e.getX());
                        invalidate();
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (seeking) {
                        seeking = false;
                        Item it = to.item;
                        long posMs = (long) (seekFrac * it.duration);
                        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                            if (it.controller != null) it.controller.getTransportControls().seekTo(posMs);
                            it.position = posMs;
                            it.positionAt = SystemClock.elapsedRealtime();
                            haptic(HapticFeedbackConstants.CLOCK_TICK);
                        }
                        invalidate();
                        return true;
                    }
                    break;
                default:
                    break;
            }
        }
        return gestures.onTouchEvent(e) || super.onTouchEvent(e);
    }

    private float frac(float x) {
        float x0 = hitBar.left + 6 * dp;
        float x1 = hitBar.right - 6 * dp;
        return clamp((x - x0) / Math.max(1f, x1 - x0));
    }

    /** Цвет для проверки в настройках (пример). */
    static int demoColor() {
        return Color.rgb(255, 138, 92);
    }
}
