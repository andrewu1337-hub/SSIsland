package app.ssisland;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Настройки острова. Меняются в приложении и сразу применяются к острову. */
final class Prefs {

    // размер и место (dp)
    static final String WIDTH = "width";          // ширина в обычном виде
    static final String HEIGHT = "height";        // 0 — по камере
    static final String OFF_X = "offX";
    static final String OFF_Y = "offY";
    // что показывать
    static final String MEDIA = "media";
    static final String REAL_WAVES = "realWaves";
    static final String NOTIF = "notif";
    static final String NOTIF_TEXT = "notifText";
    static final String NOTIF_LOCK_TEXT = "notifLockText";
    static final String CHARGE = "charge";
    static final String LOW = "low";
    static final String CALLS = "calls";
    static final String TIMERS = "timers";
    static final String NAV = "nav";
    static final String DOWNLOADS = "downloads";
    // поведение
    static final String TAP = "tap";              // open | next | play
    static final String LONG = "long";            // app | prev | open
    static final String SWIPE = "swipe";          // свайп влево/вправо — трек назад/вперёд
    static final String IDLE = "idle";            // пустая «таблетка», когда ничего нет
    static final String HIDE_LAND = "hideLand";
    static final String LOCKSCREEN = "lock";
    static final String HAPTICS = "haptics";
    static final String POPUP_SEC = "popupSec";
    static final String BLOCKED = "blocked";      // приложения без всплывающих уведомлений
    static final String RECENT = "recent";        // кто недавно присылал уведомления

    private static SharedPreferences sp;

    private Prefs() {
    }

    static void init(Context c) {
        if (sp == null) sp = c.getApplicationContext().getSharedPreferences("ssisland", Context.MODE_PRIVATE);
    }

    static SharedPreferences sp() {
        return sp;
    }

    static boolean on(String k) {
        return sp.getBoolean(k, defBool(k));
    }

    static int num(String k) {
        return sp.getInt(k, defInt(k));
    }

    static String str(String k) {
        return sp.getString(k, defStr(k));
    }

    static boolean defBool(String k) {
        switch (k) {
            case IDLE:
            case NOTIF_LOCK_TEXT:
                return false;
            default:
                return true;
        }
    }

    static int defInt(String k) {
        switch (k) {
            case WIDTH:
                return 196;
            case POPUP_SEC:
                return 4;
            default:
                return 0;
        }
    }

    static String defStr(String k) {
        switch (k) {
            case TAP:
                return "open";
            case LONG:
                return "app";
            default:
                return "";
        }
    }

    static void put(String k, boolean v) {
        sp.edit().putBoolean(k, v).apply();
    }

    static void put(String k, int v) {
        sp.edit().putInt(k, v).apply();
    }

    static void put(String k, long v) {
        sp.edit().putLong(k, v).apply();
    }

    static void put(String k, String v) {
        sp.edit().putString(k, v).apply();
    }

    static Set<String> set(String k) {
        return new HashSet<>(sp.getStringSet(k, new HashSet<>()));
    }

    static void putSet(String k, Set<String> v) {
        sp.edit().putStringSet(k, new HashSet<>(v)).apply();
    }

    static void resetSize() {
        sp.edit().remove(WIDTH).remove(HEIGHT).remove(OFF_X).remove(OFF_Y).apply();
    }

    static String appName() {
        return "SSIsland";
    }
}
