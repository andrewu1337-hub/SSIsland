package app.ssisland;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Общий вид: цвета, шрифты, карточки, кнопки, поля ввода, форматы чисел и дат. */
final class Ui {

    static final int BG = 0xFF0B0B0D;
    static final int CARD = 0xFF17171A;
    static final int CARD2 = 0xFF242428;
    static final int LINE = 0x1AFFFFFF;
    static final int TEXT = 0xFFF2F3F5;
    static final int TEXT2 = 0xFF9BA0AB;
    static final int TEXT3 = 0xFF6B707B;
    static final int ACCENT = 0xFF7C5CFF;
    static final int GREEN = 0xFF30D158;
    static final int RED = 0xFFFF453A;
    static final int ORANGE = 0xFFFF9F0A;

    static final Locale RU = Locale.forLanguageTag("ru-RU");

    private Ui() {
    }

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    // ------------------------------------------------------------ рисунки

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    static GradientDrawable stroke(int fill, int stroke, int strokePx, float radiusPx) {
        GradientDrawable g = round(fill, radiusPx);
        g.setStroke(strokePx, stroke);
        return g;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    /** Нажатие «волной» поверх фона. */
    static Drawable ripple(Drawable content, float radiusPx) {
        return new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), content, round(0xFFFFFFFF, radiusPx));
    }

    static void clickable(View v, float radiusPx, int bg) {
        v.setBackground(ripple(round(bg, radiusPx), radiusPx));
        v.setClickable(true);
        v.setFocusable(true);
    }

    /** Смешать цвет a с b: k = 0 — только a, 1 — только b. */
    static int mix(int a, int b, float k) {
        float r = Color.red(a) + (Color.red(b) - Color.red(a)) * k;
        float g = Color.green(a) + (Color.green(b) - Color.green(a)) * k;
        float bl = Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k;
        return Color.rgb(Math.round(r), Math.round(g), Math.round(bl));
    }

    static int alpha(int color, int a) {
        return (color & 0x00FFFFFF) | (a << 24);
    }

    // ------------------------------------------------------------ виды

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setIncludeFontPadding(true);
        return t;
    }

    /** Цифры одинаковой ширины — таймер не «прыгает». */
    static TextView number(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color, true);
        t.setFontFeatureSettings("tnum");
        t.setLetterSpacing(-0.02f);
        return t;
    }

    static TextView label(Context c, String s) {
        TextView t = text(c, s, 13, TEXT2, false);
        t.setLetterSpacing(0.02f);
        return t;
    }

    static LinearLayout vbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = vbox(c);
        l.setBackground(round(CARD, dp(c, 22)));
        int p = dp(c, 18);
        l.setPadding(p, p, p, p);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    /** Карточка во всю ширину с отступом снизу. */
    static void addCard(LinearLayout parent, View card) {
        LinearLayout.LayoutParams p = lp(-1, -2);
        p.bottomMargin = dp(parent.getContext(), 12);
        parent.addView(card, p);
    }

    static View space(Context c, int dp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dp)));
        return v;
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(LINE);
        LinearLayout.LayoutParams p = lp(-1, Math.max(1, dp(c, 0.7f)));
        v.setLayoutParams(p);
        return v;
    }

    static ImageView icon(Context c, int res, int tint, int sizeDp) {
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(tint));
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return i;
    }

    /** Кружок цвета деятельности. */
    static View dot(Context c, int color, int sizeDp) {
        View v = new View(c);
        v.setBackground(oval(color));
        LinearLayout.LayoutParams p = lp(dp(c, sizeDp), dp(c, sizeDp));
        v.setLayoutParams(p);
        return v;
    }

    /** Большая кнопка: значок + текст по центру. */
    static LinearLayout bigButton(Context c, String s, int iconRes, int bg, int fg) {
        LinearLayout b = hbox(c);
        b.setGravity(Gravity.CENTER);
        clickable(b, dp(c, 18), bg);
        if (iconRes != 0) {
            ImageView i = icon(c, iconRes, fg, 22);
            b.addView(i);
            b.addView(space(c, 0), lp(dp(c, 10), 1));
        }
        TextView t = text(c, s, 17, fg, true);
        b.addView(t);
        b.setMinimumHeight(dp(c, 58));
        return b;
    }

    /** Небольшая кнопка-«таблетка». */
    static TextView pill(Context c, String s, int bg, int fg) {
        TextView t = text(c, s, 14, fg, true);
        t.setGravity(Gravity.CENTER);
        int h = dp(c, 16);
        t.setPadding(h, dp(c, 9), h, dp(c, 9));
        clickable(t, dp(c, 20), bg);
        return t;
    }

    /** Значок-кнопка (настройки, стрелки). */
    static ImageView iconButton(Context c, int res, int tint) {
        ImageView i = new ImageView(c);
        i.setImageResource(res);
        i.setImageTintList(ColorStateList.valueOf(tint));
        int p = dp(c, 10);
        i.setPadding(p, p, p, p);
        i.setBackground(ripple(oval(0x00000000), dp(c, 22)));
        i.setClickable(true);
        i.setFocusable(true);
        i.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        return i;
    }

    static EditText input(Context c, String hint, boolean decimal) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(TEXT3);
        e.setTextColor(TEXT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        e.setSingleLine(true);
        e.setBackground(round(CARD2, dp(c, 14)));
        int h = dp(c, 14);
        e.setPadding(h, dp(c, 12), h, dp(c, 12));
        if (decimal) {
            e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            e.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
        } else {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        }
        return e;
    }

    /** Подпись + поле, как в форме. */
    static LinearLayout field(Context c, String title, View input) {
        LinearLayout l = vbox(c);
        TextView t = label(c, title);
        t.setPadding(dp(c, 4), 0, 0, dp(c, 6));
        l.addView(t);
        l.addView(input, lp(-1, -2));
        return l;
    }

    static AlertDialog.Builder dialog(Activity a) {
        return new AlertDialog.Builder(a, R.style.Theme_SSIsland_Dialog);
    }

    /** Отступы внутри своего окна диалога. */
    static LinearLayout dialogBox(Context c) {
        LinearLayout box = vbox(c);
        int p = dp(c, 22);
        box.setPadding(p, dp(c, 6), p, dp(c, 6));
        return box;
    }

    static void margins(View v, int l, int t, int r, int b) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) p).setMargins(l, t, r, b);
            v.setLayoutParams(p);
        }
    }

    // ------------------------------------------------------------ числа и даты

    /** 6,8 — с запятой, как привычно. */
    static String num(double v, int digits) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "—";
        return String.format(RU, "%,." + digits + "f", v);
    }

    /** Убрать лишние нули: 12,50 → 12,5; 12,00 → 12. */
    static String numShort(double v, int digits) {
        String s = num(v, digits);
        if (s.indexOf(',') < 0) return s;
        s = s.replaceAll("0+$", "");
        if (s.endsWith(",")) s = s.substring(0, s.length() - 1);
        return s;
    }

    static String money(double v, String cur) {
        return num(v, 2) + " " + cur;
    }

    /** Число из поля: «6,8», «6.8», « 1 200 » → 6.8 / 1200; пусто или ошибка — NaN. */
    static double parse(EditText e) {
        String s = e.getText().toString().replace(' ', ' ').replace(" ", "").replace(',', '.').trim();
        if (s.isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    static String date(long t, String pattern) {
        return new SimpleDateFormat(pattern, RU).format(new Date(t));
    }

    static String cap(String s) {
        if (s == null || s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase(RU) + s.substring(1);
    }
}
