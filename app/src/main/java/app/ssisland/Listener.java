package app.ssisland;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Parcelable;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * «Доступ к уведомлениям»: узнаём, что играет (любой плеер — YouTube Music, Spotify, браузер),
 * и какие сейчас звонки, таймеры, навигация и загрузки. Новые уведомления передаём острову.
 */
public final class Listener extends NotificationListenerService {

    private MediaSessionManager msm;
    private final List<MediaController> controllers = new ArrayList<>();
    private final Set<String> alerted = new HashSet<>();
    private Bitmap lastArt;
    private int lastArtColor = 0xFFFFFFFF;
    private boolean wasPlaying;

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = this::setSessions;

    private final MediaController.Callback mediaCallback = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            refreshMedia();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            refreshMedia();
        }

        @Override
        public void onSessionDestroyed() {
            Hub.MAIN.post(() -> {
                if (msm != null) {
                    try {
                        setSessions(msm.getActiveSessions(component()));
                    } catch (SecurityException e) {
                        setSessions(null);
                    }
                }
            });
        }
    };

    private ComponentName component() {
        return new ComponentName(this, Listener.class);
    }

    @Override
    public void onListenerConnected() {
        Prefs.init(this);
        Hub.listener = this;
        msm = getSystemService(MediaSessionManager.class);
        try {
            msm.addOnActiveSessionsChangedListener(sessions, component(), Hub.MAIN);
            setSessions(msm.getActiveSessions(component()));
        } catch (SecurityException e) {
            // доступ к уведомлениям ещё не выдан до конца
        }
        Hub.live.clear();
        try {
            StatusBarNotification[] all = getActiveNotifications();
            if (all != null) for (StatusBarNotification s : all) consider(s, null, false);
        } catch (Exception e) {
            // список недоступен — подхватим новые
        }
        Hub.changed();
    }

    @Override
    public void onListenerDisconnected() {
        if (msm != null) {
            try {
                msm.removeOnActiveSessionsChangedListener(sessions);
            } catch (Exception ignored) {
                // уже отключено
            }
        }
        setSessions(null);
        Hub.live.clear();
        if (Hub.listener == this) Hub.listener = null;
        Hub.changed();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn, RankingMap map) {
        consider(sbn, map, true);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        alerted.remove(sbn.getKey());
        if (Hub.live.remove(sbn.getKey()) != null) Hub.changed();
    }

    // ------------------------------------------------------------ музыка

    private void setSessions(List<MediaController> list) {
        for (MediaController c : controllers) {
            try {
                c.unregisterCallback(mediaCallback);
            } catch (Exception ignored) {
                // сессия уже закрыта
            }
        }
        controllers.clear();
        if (list != null) {
            for (MediaController c : list) {
                controllers.add(c);
                c.registerCallback(mediaCallback, Hub.MAIN);
            }
        }
        refreshMedia();
    }

    private static boolean isPlaying(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        if (s == null) return false;
        int st = s.getState();
        return st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING
                || st == PlaybackState.STATE_FAST_FORWARDING || st == PlaybackState.STATE_REWINDING;
    }

    void refreshMedia() {
        if (Hub.media != null && Hub.media.demo) return;
        MediaController best = null;
        for (MediaController c : controllers) {
            if (isPlaying(c)) {
                best = c;
                break;
            }
        }
        if (best == null) {
            for (MediaController c : controllers) {
                if (c.getMetadata() != null && c.getPlaybackState() != null) {
                    best = c;
                    break;
                }
            }
        }
        if (best == null || best.getMetadata() == null) {
            if (Hub.media != null) {
                Hub.media = null;
                Hub.changed();
            }
            wasPlaying = false;
            return;
        }
        MediaMetadata md = best.getMetadata();
        PlaybackState ps = best.getPlaybackState();
        Item it = new Item();
        it.kind = Item.MEDIA;
        it.key = "media:" + best.getPackageName();
        it.pkg = best.getPackageName();
        it.controller = best;
        it.title = first(md, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE);
        it.text = first(md, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST,
                MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_ALBUM);
        Bitmap art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        it.art = art;
        if (art != null && art != lastArt) {
            lastArt = art;
            lastArtColor = Colors.accent(art);
        }
        it.color = art != null ? lastArtColor : 0xFFFFFFFF;
        it.duration = Math.max(0, md.getLong(MediaMetadata.METADATA_KEY_DURATION));
        it.playing = isPlaying(best);
        if (ps != null) {
            it.position = ps.getPosition();
            it.positionAt = ps.getLastPositionUpdateTime();
            it.speed = ps.getPlaybackSpeed() == 0 ? 1f : ps.getPlaybackSpeed();
        }
        it.icon = appIcon(it.pkg);
        it.content = best.getSessionActivity();
        long now = SystemClock.elapsedRealtime();
        if (it.playing) it.pausedAt = 0;
        else if (wasPlaying || Hub.media == null || Hub.media.pausedAt == 0) it.pausedAt = now;
        else it.pausedAt = Hub.media.pausedAt;
        wasPlaying = it.playing;
        it.posted = System.currentTimeMillis();
        Hub.media = it;
        Hub.changed();
    }

    private static String first(MediaMetadata md, String... keys) {
        for (String k : keys) {
            CharSequence s = md.getText(k);
            if (s != null && s.toString().trim().length() > 0) return s.toString().trim();
        }
        return "";
    }

    // ------------------------------------------------------------ уведомления

    private void consider(StatusBarNotification sbn, RankingMap map, boolean fresh) {
        if (sbn == null || getPackageName().equals(sbn.getPackageName())) return;
        Notification n = sbn.getNotification();
        if (n == null) return;
        int kind = classify(n);
        String key = sbn.getKey();
        if (kind > 0) {
            Item prev = Hub.live.get(key);
            Item it = liveItem(sbn, n, kind);
            if (prev != null) it.posted = prev.posted;
            Hub.live.put(key, it);
            Hub.changed();
            return;
        }
        if (Hub.live.remove(key) != null) Hub.changed();
        if (fresh) maybePopup(sbn, n, map);
    }

    private static int classify(Notification n) {
        Bundle x = n.extras;
        if (x == null) return 0;
        if (x.containsKey(Notification.EXTRA_MEDIA_SESSION)) return 0; // музыка — из сессий плеера
        String cat = n.category;
        if (Notification.CATEGORY_CALL.equals(cat)) return Item.CALL;
        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0 || (n.flags & Notification.FLAG_FOREGROUND_SERVICE) != 0;
        if (!ongoing) return 0;
        if (Notification.CATEGORY_NAVIGATION.equals(cat)) return Item.NAV;
        if (x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) || Notification.CATEGORY_STOPWATCH.equals(cat)) return Item.TIMER;
        int max = x.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        boolean ind = x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        if (max > 0 || (ind && Notification.CATEGORY_PROGRESS.equals(cat))) return Item.PROGRESS;
        return 0;
    }

    private Item liveItem(StatusBarNotification sbn, Notification n, int kind) {
        Bundle x = n.extras;
        Item it = new Item();
        it.kind = kind;
        it.key = sbn.getKey();
        it.pkg = sbn.getPackageName();
        it.title = text(x, Notification.EXTRA_TITLE);
        it.text = text(x, Notification.EXTRA_TEXT);
        if (it.text.isEmpty()) it.text = text(x, Notification.EXTRA_SUB_TEXT);
        it.when = n.when;
        it.chrono = x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER);
        it.countDown = x.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN);
        it.progress = x.getInt(Notification.EXTRA_PROGRESS, 0);
        it.progressMax = x.getInt(Notification.EXTRA_PROGRESS_MAX, 0);
        it.indeterminate = x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE);
        it.icon = appIcon(it.pkg);
        it.small = loadIcon(n.getSmallIcon());
        Drawable large = loadIcon(n.getLargeIcon());
        if (large != null) it.art = Colors.toBitmap(large, 128);
        it.color = n.color != 0 && n.color != Notification.COLOR_DEFAULT ? (n.color | 0xFF000000) : 0xFFFFFFFF;
        if (kind == Item.CALL) it.color = 0xFF30D158;
        it.content = n.contentIntent;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                if (a != null && a.actionIntent != null && a.title != null && it.actions.size() < 3) it.actions.add(a);
            }
        }
        it.posted = System.currentTimeMillis();
        return it;
    }

    private void maybePopup(StatusBarNotification sbn, Notification n, RankingMap map) {
        if (!Prefs.on(Prefs.NOTIF)) return;
        int f = n.flags;
        if ((f & Notification.FLAG_ONGOING_EVENT) != 0 || (f & Notification.FLAG_FOREGROUND_SERVICE) != 0
                || (f & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        String cat = n.category;
        if (Notification.CATEGORY_TRANSPORT.equals(cat) || Notification.CATEGORY_SERVICE.equals(cat)
                || Notification.CATEGORY_PROGRESS.equals(cat) || Notification.CATEGORY_SYSTEM.equals(cat)
                || Notification.CATEGORY_STATUS.equals(cat)) return;
        String key = sbn.getKey();
        if ((f & Notification.FLAG_ONLY_ALERT_ONCE) != 0 && alerted.contains(key)) return;
        if (map != null) {
            Ranking r = new Ranking();
            if (map.getRanking(key, r)) {
                if (r.getImportance() < NotificationManager.IMPORTANCE_DEFAULT) return; // беззвучные
                if (!r.matchesInterruptionFilter()) return;                             // «Не беспокоить»
                if (r.isSuspended()) return;
            }
        }
        String pkg = sbn.getPackageName();
        rememberRecent(pkg);
        if (Prefs.set(Prefs.BLOCKED).contains(pkg)) return;
        if (pkg.equals(Hub.foreground)) return; // приложение и так на экране
        Bundle x = n.extras;
        String title = text(x, Notification.EXTRA_CONVERSATION_TITLE);
        if (title.isEmpty()) title = text(x, Notification.EXTRA_TITLE);
        String body = lastMessage(x);
        if (body.isEmpty()) body = text(x, Notification.EXTRA_TEXT);
        if (body.isEmpty()) body = text(x, Notification.EXTRA_BIG_TEXT);
        if (title.isEmpty() && body.isEmpty()) return;
        alerted.add(key);
        if (alerted.size() > 300) alerted.clear();

        Popup p = new Popup();
        p.kind = Popup.NOTIF;
        p.key = key;
        p.pkg = pkg;
        p.title = title.isEmpty() ? appLabel(pkg) : title;
        p.text = body;
        p.icon = appIcon(pkg);
        Drawable large = loadIcon(n.getLargeIcon());
        if (large != null) p.picture = Colors.toBitmap(large, 128);
        p.color = n.color != 0 && n.color != Notification.COLOR_DEFAULT ? (n.color | 0xFF000000) : 0xFFFFFFFF;
        p.content = n.contentIntent;
        Hub.popup(p);
    }

    /** Последнее сообщение из переписки (мессенджеры кладут их списком). */
    private static String lastMessage(Bundle x) {
        Parcelable[] ms = x.getParcelableArray(Notification.EXTRA_MESSAGES);
        if (ms == null || ms.length == 0) return "";
        Parcelable last = ms[ms.length - 1];
        if (last instanceof Bundle) {
            CharSequence t = ((Bundle) last).getCharSequence("text");
            return t == null ? "" : t.toString().trim();
        }
        return "";
    }

    private void rememberRecent(String pkg) {
        Set<String> r = Prefs.set(Prefs.RECENT);
        if (r.contains(pkg)) return;
        if (r.size() >= 40) r.clear();
        r.add(pkg);
        Prefs.putSet(Prefs.RECENT, r);
    }

    private static String text(Bundle x, String k) {
        if (x == null) return "";
        CharSequence s = x.getCharSequence(k);
        return s == null ? "" : s.toString().trim();
    }

    private Drawable loadIcon(Icon ic) {
        if (ic == null) return null;
        try {
            return ic.loadDrawable(this);
        } catch (Exception e) {
            return null;
        }
    }

    Drawable appIcon(String pkg) {
        try {
            return getPackageManager().getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private String appLabel(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }
}
