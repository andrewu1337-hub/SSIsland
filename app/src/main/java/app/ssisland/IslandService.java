package app.ssisland;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityOptions;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.Surface;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.util.Log;
import android.view.WindowMetrics;
import android.view.accessibility.AccessibilityEvent;

/**
 * «Спец. возможности» нужны только для одного: окно острова такого типа Android показывает
 * над строкой состояния и поверх всех приложений (и на экране блокировки). Содержимое экрана не читается.
 */
public final class IslandService extends AccessibilityService
        implements Hub.Watcher, IslandView.Host, SharedPreferences.OnSharedPreferenceChangeListener {

    private WindowManager wm;
    private IslandView view;
    private WindowManager.LayoutParams lp;
    private boolean added;
    private int battery = -1;
    private boolean charging;
    private int lowShown = 101;
    private boolean screenOn = true;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            onItems(); // трек на паузе со временем уходит из острова
            Hub.MAIN.postDelayed(this, 30_000);
        }
    };

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (a == null) return;
            switch (a) {
                case Intent.ACTION_BATTERY_CHANGED: {
                    int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    if (level >= 0 && scale > 0) battery = Math.round(100f * level / scale);
                    int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
                    if (charging) lowShown = 101;
                    else if (Prefs.on(Prefs.LOW) && battery >= 0) {
                        int mark = battery <= 10 ? 10 : battery <= 20 ? 20 : 101;
                        if (mark < lowShown) {
                            lowShown = mark;
                            battery("Низкий заряд", Popup.LOW);
                        }
                    }
                    break;
                }
                case Intent.ACTION_POWER_CONNECTED:
                    if (Prefs.on(Prefs.CHARGE)) Hub.MAIN.postDelayed(() -> battery("Зарядка", Popup.CHARGE), 400);
                    break;
                case Intent.ACTION_SCREEN_OFF:
                    screenOn = false;
                    shadePanes.clear();
                    updateAllowed();
                    break;
                case Intent.ACTION_SCREEN_ON:
                case Intent.ACTION_USER_PRESENT:
                    screenOn = true;
                    updateAllowed();
                    break;
                default:
                    break;
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        Prefs.init(this);
        wm = getSystemService(WindowManager.class);
        view = new IslandView(this, this);
        lp = new WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("SSIsland");
        try {
            wm.addView(view, lp);
            added = true;
        } catch (Exception e) {
            added = false;
        }
        Hub.island = this;
        Hub.watcher = this;
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(rx, f);
        PowerManager pm = getSystemService(PowerManager.class);
        screenOn = pm == null || pm.isInteractive();
        Prefs.sp().registerOnSharedPreferenceChangeListener(this);
        geometry();
        updateAllowed();
        onItems();
        Hub.MAIN.postDelayed(tick, 30_000);
        if (Hub.listener != null) Hub.listener.refreshMedia();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence p = e.getPackageName();
        if (p == null) return;
        String pkg = p.toString();
        if (pkg.equals("com.android.systemui")) {
            shadeEvent(e);
            return;
        }
        if (!shadePanes.isEmpty()) {
            Log.d(TAG, "app window " + pkg + " → шторка закрыта");
            shadePanes.clear();
            updateAllowed();
        }
        if (pkg.equals(getPackageName())) return;
        Hub.foreground = pkg;
    }

    // ------------------------------------------------------------ шторка уведомлений

    private static final String TAG = "SSIsland";
    /** Открытые панели SystemUI (шторка, быстрые настройки): пока есть хоть одна — остров прячется. */
    private final java.util.HashSet<Integer> shadePanes = new java.util.HashSet<>();

    /**
     * Шторка — «панель» SystemUI: когда её тянут вниз, система присылает событие «панель появилась»,
     * когда она закрылась — «панель пропала». Остров в это время не нужен: он лез на дату в шапке шторки.
     */
    private void shadeEvent(AccessibilityEvent e) {
        int ct = e.getContentChangeTypes();
        if (ct == 0) return; // обычные события SystemUI (громкость и т. п.) шторку не открывают
        int win = e.getWindowId();
        Log.d(TAG, "systemui pane ct=" + ct); // текст событий не пишем: там бывают уведомления
        boolean was = !shadePanes.isEmpty();
        if ((ct & AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_DISAPPEARED) != 0) {
            shadePanes.remove(win);
        } else if ((ct & (AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED
                | AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE)) != 0) {
            shadePanes.add(win);
        } else {
            return;
        }
        if (was != !shadePanes.isEmpty()) {
            Log.d(TAG, shadePanes.isEmpty() ? "шторка закрыта" : "шторка открыта");
            updateAllowed();
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        geometry();
        updateAllowed();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        Hub.MAIN.removeCallbacks(tick);
        try {
            unregisterReceiver(rx);
        } catch (Exception ignored) {
            // уже отписаны
        }
        if (Prefs.sp() != null) Prefs.sp().unregisterOnSharedPreferenceChangeListener(this);
        if (view != null) view.release();
        if (added) {
            try {
                wm.removeView(view);
            } catch (Exception ignored) {
                // окно уже убрано
            }
            added = false;
        }
        if (Hub.watcher == this) Hub.watcher = null;
        if (Hub.island == this) Hub.island = null;
    }

    // ------------------------------------------------------------ место острова

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Центр острова — по камере (вырезу экрана). Размер и сдвиг — из настроек. */
    void geometry() {
        if (view == null) return;
        WindowMetrics m = wm.getCurrentWindowMetrics();
        Rect b = m.getBounds();
        int sw = b.width();
        WindowInsets ins = m.getWindowInsets();
        DisplayCutout cut = ins == null ? null : ins.getDisplayCutout();
        Rect camera = null;
        if (cut != null) {
            Rect t = cut.getBoundingRectTop();
            if (t != null && !t.isEmpty()) camera = t;
        }
        float cx;
        float cy;
        float ch;
        if (camera != null) {
            cx = camera.exactCenterX();
            cy = camera.exactCenterY();
            ch = camera.height();
        } else {
            cx = sw / 2f;
            cy = dp(18);
            ch = dp(22);
        }
        int hp = Prefs.num(Prefs.HEIGHT);
        float h = hp > 0 ? dp(hp) : Math.max(ch + dp(14), dp(34));
        // как на iPhone: таблетка чуть отступает от края экрана и целиком закрывает камеру
        float top = Math.max(dp(5), cy - h / 2f);
        float camTop = cy - ch / 2f - dp(3);
        if (top > camTop) top = Math.max(0, camTop);
        top += dp(Prefs.num(Prefs.OFF_Y));
        cx += dp(Prefs.num(Prefs.OFF_X));
        view.setGeometry(sw, cx, top, h, dp(Prefs.num(Prefs.WIDTH)));
    }

    private void updateAllowed() {
        if (view == null) return;
        boolean ok = screenOn;
        int rot = wm.getDefaultDisplay().getRotation();
        boolean landscape = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270;
        if (landscape && Prefs.on(Prefs.HIDE_LAND)) ok = false;
        KeyguardManager km = getSystemService(KeyguardManager.class);
        boolean lockedNow = km != null && km.isKeyguardLocked();
        if (lockedNow && !Prefs.on(Prefs.LOCKSCREEN)) ok = false;
        // экран блокировки — тоже панель SystemUI; там остров решает своя настройка
        if (!lockedNow && !shadePanes.isEmpty()) {
            ok = false;
            view.collapse();
        }
        Log.d(TAG, "allowed=" + ok + " shade=" + shadePanes.size() + " locked=" + lockedNow);
        view.setAllowed(ok);
    }

    static boolean locked(Context c) {
        KeyguardManager km = c.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    @Override
    public void place(int x, int y, int w, int h, boolean touchable, boolean watchOutside) {
        if (!added) return;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        if (!touchable) flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (watchOutside) flags |= WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH;
        if (lp.x == x && lp.y == y && lp.width == w && lp.height == h && lp.flags == flags) return;
        lp.x = x;
        lp.y = y;
        lp.width = Math.max(1, w);
        lp.height = Math.max(1, h);
        lp.flags = flags;
        try {
            wm.updateViewLayout(view, lp);
        } catch (Exception ignored) {
            // окно пересоздаётся
        }
    }

    // ------------------------------------------------------------ события

    @Override
    public void onItems() {
        if (view != null) view.setItems(Hub.items(SystemClock.elapsedRealtime()));
    }

    @Override
    public void onPopup(Popup p) {
        if (view == null) return;
        if (p.kind == Popup.NOTIF && locked(this) && !Prefs.on(Prefs.NOTIF_LOCK_TEXT)) {
            p.text = "Новое уведомление";
            p.picture = null;
        } else if (p.kind == Popup.NOTIF && !Prefs.on(Prefs.NOTIF_TEXT)) {
            p.text = "";
        }
        view.popup(p, p.kind == Popup.NOTIF ? Prefs.num(Prefs.POPUP_SEC) : 3);
    }

    private void battery(String title, int kind) {
        if (battery < 0) return;
        Popup p = new Popup();
        p.kind = kind;
        p.title = title;
        p.level = battery;
        onPopup(p);
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
        if (key == null) return;
        switch (key) {
            case Prefs.WIDTH:
            case Prefs.HEIGHT:
            case Prefs.OFF_X:
            case Prefs.OFF_Y:
                geometry();
                break;
            case Prefs.HIDE_LAND:
            case Prefs.LOCKSCREEN:
                updateAllowed();
                break;
            case Prefs.RECENT:
            case Prefs.BLOCKED:
                break;
            default:
                onItems();
                break;
        }
    }

    // ------------------------------------------------------------ открыть приложение

    @Override
    public void open(Item it) {
        if (it == null) return;
        if (send(it.content)) return;
        launch(it.pkg);
    }

    @Override
    public void openPopup(Popup p) {
        if (p == null) return;
        if (send(p.content)) return;
        launch(p.pkg);
    }

    private boolean send(PendingIntent pi) {
        if (pi == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                ActivityOptions o = ActivityOptions.makeBasic();
                o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
                Bundle b = o.toBundle();
                pi.send(this, 0, null, null, null, null, b);
            } else {
                pi.send();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void launch(String pkg) {
        if (pkg == null) return;
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) return;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {
            // приложение недоступно
        }
    }

    // ------------------------------------------------------------ примеры из настроек

    void demo(String what) {
        if (view == null) return;
        switch (what) {
            case "media": {
                if (Hub.media != null && !Hub.media.demo) {
                    view.popup(info("Уже играет: " + Hub.media.title, "Нажмите на остров, чтобы открыть плеер"), 3);
                    return;
                }
                Item it = new Item();
                it.kind = Item.MEDIA;
                it.key = "demo";
                it.pkg = getPackageName();
                it.demo = true;
                it.playing = true;
                it.title = "Пример трека";
                it.text = "SSIsland";
                it.duration = 183_000;
                it.position = 42_000;
                it.positionAt = SystemClock.elapsedRealtime();
                it.art = demoArt();
                it.color = Colors.accent(it.art);
                it.icon = getApplicationInfo().loadIcon(getPackageManager());
                Hub.media = it;
                Hub.changed();
                Hub.MAIN.postDelayed(() -> {
                    if (Hub.media == it) {
                        Hub.media = null;
                        Hub.changed();
                        if (Hub.listener != null) Hub.listener.refreshMedia();
                    }
                }, 20_000);
                break;
            }
            case "media-open":
                demo("media");
                Hub.MAIN.postDelayed(() -> {
                    if (view != null) view.expandFirst();
                }, 900);
                break;
            case "notif": {
                Popup p = info("Анна", "Привет! Это пример уведомления в острове 👋");
                view.popup(p, Prefs.num(Prefs.POPUP_SEC));
                break;
            }
            case "charge": {
                Popup p = new Popup();
                p.kind = Popup.CHARGE;
                p.title = "Зарядка";
                p.level = battery < 0 ? 64 : battery;
                view.popup(p, 3);
                break;
            }
            default:
                break;
        }
    }

    private Popup info(String title, String text) {
        Popup p = new Popup();
        p.kind = Popup.INFO;
        p.title = title;
        p.text = text;
        p.pkg = getPackageName();
        p.icon = getApplicationInfo().loadIcon(getPackageManager());
        return p;
    }

    private static Bitmap demoArt() {
        Bitmap b = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 160, 160, 0xFFFF8A5C, 0xFFB03AFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 160, 160, p);
        p.setShader(null);
        p.setColor(0x55FFFFFF);
        c.drawCircle(110, 56, 34, p);
        return b;
    }

    static boolean running() {
        return Hub.island != null;
    }
}
