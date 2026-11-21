package app.ssisland;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Настройки SSIsland: включение, размер и место острова, нажатия, что показывать. */
public final class MainActivity extends Activity {

    private static final int REQ_MIC = 51;
    private ScrollView scroll;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Prefs.init(this);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        setContentView(scroll);
        handleDemo(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleDemo(i);
    }

    /** Пример по команде (для проверки сборки): am start -n app.ssisland/.MainActivity --es demo media */
    private void handleDemo(Intent i) {
        String d = i == null ? null : i.getStringExtra("demo");
        if (d == null) return;
        i.removeExtra("demo");
        moveTaskToBack(true);
        Hub.MAIN.postDelayed(() -> {
            if (Hub.island != null) Hub.island.demo(d);
        }, 600);
    }

    @Override
    protected void onResume() {
        super.onResume();
        int y = scroll.getScrollY();
        build();
        scroll.post(() -> scroll.scrollTo(0, y));
        Updater.onResume(this);
        Updater.autoCheck(this);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == REQ_MIC) build();
    }

    // ------------------------------------------------------------ состояние

    private boolean islandOn() {
        if (IslandService.running()) return true;
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName() + "/");
    }

    private boolean listenerOn() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(getPackageName() + "/");
    }

    // ------------------------------------------------------------ экран

    private void build() {
        LinearLayout col = Ui.vbox(this);
        int p = Ui.dp(this, 16);
        col.setPadding(p, Ui.dp(this, 22), p, Ui.dp(this, 32));
        boolean a = islandOn();
        boolean l = listenerOn();
        boolean m = Waves.permitted(this);

        TextView t = Ui.text(this, "SSIsland", 30, Ui.TEXT, true);
        col.addView(t);
        TextView sub = Ui.text(this, a && l ? "● Остров работает поверх всех приложений" : "Включите два разрешения ниже — и остров появится",
                14, a && l ? Ui.GREEN : Ui.TEXT2, false);
        sub.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 16));
        col.addView(sub);

        // включение
        LinearLayout perm = Ui.card(this);
        perm.addView(section("Включение"));
        perm.addView(permRow("Остров поверх всех приложений", "Спец. возможности → Установленные приложения → SSIsland", a,
                "Включить", v -> openAccessibility()));
        perm.addView(permRow("Музыка, уведомления, звонки", "Доступ к уведомлениям → SSIsland", l, "Включить", v -> openListener()));
        perm.addView(permRow("Волны по настоящему звуку", "Android называет это «Микрофон», но записи нет — SSIsland только слушает, что играет телефон",
                m, "Разрешить", v -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC)));
        if (!a || !l) {
            TextView hint = Ui.text(this, "Переключатель серый и написано «Ограниченная настройка»? Нажмите «О приложении» → ⋮ вверху справа → "
                    + "«Разрешить ограниченные настройки», потом включите снова.", 13, Ui.TEXT2, false);
            hint.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 8));
            perm.addView(hint);
            TextView info = Ui.pill(this, "О приложении", Ui.CARD2, Ui.TEXT);
            info.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()))));
            perm.addView(info, wrap());
        }
        Ui.addCard(col, perm);

        // попробовать
        LinearLayout demo = Ui.card(this);
        demo.addView(section("Попробовать"));
        LinearLayout row = Ui.hbox(this);
        String[][] ds = {{"media", "Музыка"}, {"notif", "Уведомление"}, {"charge", "Зарядка"}};
        for (String[] d : ds) {
            TextView b = Ui.pill(this, d[1], Ui.alpha(Ui.ACCENT, 0x33), Ui.TEXT);
            b.setOnClickListener(v -> {
                if (Hub.island == null) {
                    Toast.makeText(this, "Сначала включите «Остров поверх всех приложений»", Toast.LENGTH_LONG).show();
                    return;
                }
                Hub.island.demo(d[0]);
            });
            LinearLayout.LayoutParams lp = Ui.lp(0, -2, 1f);
            lp.rightMargin = Ui.dp(this, 8);
            row.addView(b, lp);
        }
        demo.addView(row);
        Ui.addCard(col, demo);

        // размер и место
        LinearLayout size = Ui.card(this);
        size.addView(section("Размер и место"));
        size.addView(slider("Ширина", Prefs.WIDTH, 120, 320, v -> v + " dp"));
        size.addView(slider("Высота", Prefs.HEIGHT, 0, 52, v -> v < 24 ? "по камере" : v + " dp"));
        size.addView(slider("Сдвиг вниз", Prefs.OFF_Y, -12, 30, v -> (v > 0 ? "+" : "") + v + " dp"));
        size.addView(slider("Сдвиг вбок", Prefs.OFF_X, -90, 90, v -> (v > 0 ? "+" : "") + v + " dp"));
        TextView reset = Ui.pill(this, "Как было", Ui.CARD2, Ui.TEXT);
        reset.setOnClickListener(v -> {
            Prefs.resetSize();
            build();
        });
        size.addView(reset, wrap());
        Ui.addCard(col, size);

        // нажатия
        LinearLayout taps = Ui.card(this);
        taps.addView(section("Нажатия, когда играет музыка"));
        taps.addView(choice("Нажатие", Prefs.TAP, new String[][]{{"open", "Плеер"}, {"next", "След. трек"}, {"play", "Пауза"}}));
        taps.addView(choice("Долгое нажатие", Prefs.LONG, new String[][]{{"app", "Приложение"}, {"prev", "Пред. трек"}, {"open", "Плеер"}}));
        taps.addView(toggle("Свайп влево / вправо", "Следующий / предыдущий трек", Prefs.SWIPE));
        TextView th = Ui.text(this, "Свайп вниз по острову всегда открывает плеер, вверх — закрывает.", 12.5f, Ui.TEXT3, false);
        th.setPadding(0, Ui.dp(this, 6), 0, 0);
        taps.addView(th);
        Ui.addCard(col, taps);

        // что показывать
        LinearLayout show = Ui.card(this);
        show.addView(section("Что показывать"));
        show.addView(toggle("Музыка", "Обложка и волны, по нажатию — плеер", Prefs.MEDIA));
        show.addView(toggle("Волны по звуку", m ? "Танцуют под настоящую музыку" : "Нужно разрешение выше — пока просто в такт", Prefs.REAL_WAVES));
        show.addView(toggle("Уведомления", "Новое сообщение коротко выезжает из острова", Prefs.NOTIF));
        show.addView(toggle("Текст уведомлений", "Иначе — только от кого", Prefs.NOTIF_TEXT));
        show.addView(toggle("Текст на заблокированном экране", "Выключено — видно только «Новое уведомление»", Prefs.NOTIF_LOCK_TEXT));
        show.addView(toggle("Зарядка", "Анимация и процент при подключении", Prefs.CHARGE));
        show.addView(toggle("Низкий заряд", "Предупредит на 20% и 10%", Prefs.LOW));
        show.addView(toggle("Звонки", "Входящий и идущий звонок с кнопками", Prefs.CALLS));
        show.addView(toggle("Таймеры и смена SSTime", "Таймер, секундомер, запись — и идущая смена из SSTime", Prefs.TIMERS));
        show.addView(toggle("Навигация", "Следующий поворот из Google Карт", Prefs.NAV));
        show.addView(toggle("Загрузки", "Ход скачивания файлов", Prefs.DOWNLOADS));
        Ui.addCard(col, show);

        // поведение
        LinearLayout beh = Ui.card(this);
        beh.addView(section("Поведение"));
        beh.addView(toggle("Прятать в горизонтальном режиме", "Видео и игры на весь экран", Prefs.HIDE_LAND));
        beh.addView(toggle("На экране блокировки", "Музыка и зарядка видны и там", Prefs.LOCKSCREEN));
        beh.addView(toggle("Вибрация при нажатии", null, Prefs.HAPTICS));
        beh.addView(toggle("Остров, когда ничего нет", "Чёрная «таблетка» вокруг камеры всегда", Prefs.IDLE));
        beh.addView(slider("Уведомление видно", Prefs.POPUP_SEC, 2, 8, v -> v + " с"));
        Ui.addCard(col, beh);

        // кто не всплывает
        LinearLayout bl = Ui.card(this);
        bl.addView(section("Не показывать уведомления от"));
        List<String> recent = new ArrayList<>(Prefs.set(Prefs.RECENT));
        Set<String> blocked = Prefs.set(Prefs.BLOCKED);
        for (String pk : blocked) if (!recent.contains(pk)) recent.add(pk);
        PackageManager pm = getPackageManager();
        List<String[]> apps = new ArrayList<>();
        for (String pk : recent) {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pk, 0);
                apps.add(new String[]{pk, pm.getApplicationLabel(ai).toString()});
            } catch (Exception ignored) {
                // приложение удалено
            }
        }
        Collections.sort(apps, (x, y) -> x[1].compareToIgnoreCase(y[1]));
        if (apps.isEmpty()) {
            bl.addView(Ui.text(this, "Здесь появятся приложения, которые присылали уведомления. Выключите ненужные.", 13, Ui.TEXT2, false));
        }
        for (String[] ap : apps) bl.addView(appRow(ap[0], ap[1], !blocked.contains(ap[0])));
        Ui.addCard(col, bl);

        // о приложении
        LinearLayout about = Ui.card(this);
        about.addView(section("О приложении"));
        about.addView(Ui.text(this, "SSIsland · сборка " + Updater.currentBuild(this), 15, Ui.TEXT, false));
        TextView upd = Ui.pill(this, "Проверить обновления", Ui.CARD2, Ui.TEXT);
        upd.setOnClickListener(v -> Updater.check(this));
        LinearLayout.LayoutParams ul = wrap();
        ul.topMargin = Ui.dp(this, 10);
        about.addView(upd, ul);
        Ui.addCard(col, about);

        scroll.removeAllViews();
        scroll.addView(col);
    }

    private LinearLayout.LayoutParams wrap() {
        LinearLayout.LayoutParams lp = Ui.lp(-2, -2);
        lp.topMargin = Ui.dp(this, 6);
        return lp;
    }

    private TextView section(String s) {
        TextView t = Ui.text(this, s, 17, Ui.TEXT, true);
        t.setPadding(0, 0, 0, Ui.dp(this, 10));
        return t;
    }

    private View permRow(String title, String sub, boolean ok, String button, View.OnClickListener click) {
        LinearLayout r = Ui.hbox(this);
        r.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 8));
        LinearLayout t = Ui.vbox(this);
        t.addView(Ui.text(this, title, 15.5f, Ui.TEXT, false));
        TextView s = Ui.text(this, sub, 12.5f, Ui.TEXT2, false);
        t.addView(s);
        r.addView(t, Ui.lp(0, -2, 1f));
        if (ok) {
            TextView v = Ui.text(this, "✓", 20, Ui.GREEN, true);
            v.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
            r.addView(v);
        } else {
            TextView b = Ui.pill(this, button, Ui.ACCENT, 0xFFFFFFFF);
            b.setOnClickListener(click);
            LinearLayout.LayoutParams lp = Ui.lp(-2, -2);
            lp.leftMargin = Ui.dp(this, 10);
            r.addView(b, lp);
        }
        return r;
    }

    private View toggle(String title, String sub, String key) {
        LinearLayout r = Ui.hbox(this);
        r.setPadding(0, Ui.dp(this, 7), 0, Ui.dp(this, 7));
        LinearLayout t = Ui.vbox(this);
        t.addView(Ui.text(this, title, 15.5f, Ui.TEXT, false));
        if (sub != null) t.addView(Ui.text(this, sub, 12.5f, Ui.TEXT2, false));
        r.addView(t, Ui.lp(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(Prefs.on(key));
        sw.setOnCheckedChangeListener((v, on) -> Prefs.put(key, on));
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        return r;
    }

    interface Fmt {
        String of(int v);
    }

    private View slider(String title, String key, int min, int max, Fmt fmt) {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 4));
        LinearLayout head = Ui.hbox(this);
        head.addView(Ui.text(this, title, 15.5f, Ui.TEXT, false), Ui.lp(0, -2, 1f));
        int cur = Math.max(min, Math.min(max, Prefs.num(key)));
        TextView val = Ui.number(this, fmt.of(cur), 14, Ui.TEXT2);
        head.addView(val);
        box.addView(head);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(cur - min);
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        sb.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int prog, boolean user) {
                int v = prog + min;
                if (Prefs.HEIGHT.equals(key) && v > 0 && v < 24) v = 0;
                val.setText(fmt.of(v));
                if (user) Prefs.put(key, v); // остров меняется сразу — видно, как он ляжет вокруг камеры
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
            }
        });
        box.addView(sb, Ui.lp(-1, -2));
        return box;
    }

    private View choice(String title, String key, String[][] options) {
        LinearLayout box = Ui.vbox(this);
        box.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 8));
        box.addView(Ui.text(this, title, 15.5f, Ui.TEXT, false));
        LinearLayout seg = Ui.hbox(this);
        seg.setBackground(Ui.round(Ui.CARD2, Ui.dp(this, 14)));
        int pp = Ui.dp(this, 3);
        seg.setPadding(pp, pp, pp, pp);
        String cur = Prefs.str(key);
        for (String[] o : options) {
            boolean on = o[0].equals(cur);
            TextView b = Ui.text(this, o[1], 13.5f, on ? 0xFFFFFFFF : Ui.TEXT2, on);
            b.setGravity(Gravity.CENTER);
            b.setSingleLine(true);
            b.setEllipsize(TextUtils.TruncateAt.END);
            b.setPadding(Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9));
            if (on) b.setBackground(Ui.round(Ui.ACCENT, Ui.dp(this, 11)));
            b.setOnClickListener(v -> {
                Prefs.put(key, o[0]);
                build();
            });
            seg.addView(b, Ui.lp(0, -2, 1f));
        }
        LinearLayout.LayoutParams lp = Ui.lp(-1, -2);
        lp.topMargin = Ui.dp(this, 8);
        box.addView(seg, lp);
        return box;
    }

    private View appRow(String pkg, String label, boolean allowed) {
        LinearLayout r = Ui.hbox(this);
        r.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));
        ImageView ic = new ImageView(this);
        try {
            ic.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
        } catch (Exception ignored) {
            // без значка
        }
        r.addView(ic, Ui.lp(Ui.dp(this, 32), Ui.dp(this, 32)));
        TextView t = Ui.text(this, label, 15, Ui.TEXT, false);
        t.setPadding(Ui.dp(this, 12), 0, 0, 0);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(t, Ui.lp(0, -2, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(allowed);
        sw.setOnCheckedChangeListener((v, on) -> {
            Set<String> b = Prefs.set(Prefs.BLOCKED);
            if (on) b.remove(pkg);
            else b.add(pkg);
            Prefs.putSet(Prefs.BLOCKED, b);
        });
        r.addView(sw);
        return r;
    }

    // ------------------------------------------------------------ системные настройки

    private void openAccessibility() {
        Toast.makeText(this, "Найдите SSIsland в списке и включите", Toast.LENGTH_LONG).show();
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        }
    }

    private void openListener() {
        try {
            Intent i = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
            i.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    new ComponentName(this, Listener.class).flattenToString());
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            } catch (Exception e2) {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            }
        }
    }
}
