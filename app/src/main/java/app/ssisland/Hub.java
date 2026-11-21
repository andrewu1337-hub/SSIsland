package app.ssisland;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Общая точка между службами: Listener (музыка и уведомления) кладёт сюда, что сейчас происходит,
 * IslandService (сам остров) это показывает. Всё — в главном потоке.
 */
final class Hub {

    interface Watcher {
        void onItems();

        void onPopup(Popup p);
    }

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Сколько показывать трек на паузе, прежде чем убрать его из острова. */
    static final long PAUSED_KEEP = 5 * 60_000L;

    static Watcher watcher;
    static IslandService island;
    static Listener listener;
    static Item media;
    static final Map<String, Item> live = new LinkedHashMap<>();
    /** Приложение на экране (из «Спец. возможностей») — его уведомления не всплывают. */
    static String foreground = "";

    private static boolean pending;

    private Hub() {
    }

    static void changed() {
        if (pending) return;
        pending = true;
        MAIN.post(() -> {
            pending = false;
            if (watcher != null) watcher.onItems();
        });
    }

    static void popup(Popup p) {
        MAIN.post(() -> {
            if (watcher != null) watcher.onPopup(p);
        });
    }

    /** Всё, что сейчас видно в острове, — от главного к второстепенному. */
    static List<Item> items(long now) {
        List<Item> out = new ArrayList<>();
        if (media != null && Prefs.on(Prefs.MEDIA)) {
            if (media.playing || media.demo || now - media.pausedAt < PAUSED_KEEP) out.add(media);
        }
        for (Item it : live.values()) {
            if (it.kind == Item.CALL && !Prefs.on(Prefs.CALLS)) continue;
            if (it.kind == Item.NAV && !Prefs.on(Prefs.NAV)) continue;
            if (it.kind == Item.TIMER && !Prefs.on(Prefs.TIMERS)) continue;
            if (it.kind == Item.PROGRESS && !Prefs.on(Prefs.DOWNLOADS)) continue;
            out.add(it);
        }
        Collections.sort(out, (a, b) -> {
            int d = Integer.compare(b.priority(), a.priority());
            return d != 0 ? d : Long.compare(b.posted, a.posted);
        });
        return out;
    }
}
