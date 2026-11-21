package app.ssisland;

import android.app.Notification;
import android.app.PendingIntent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.media.session.MediaController;

import java.util.ArrayList;
import java.util.List;

/** То, что сейчас живёт в острове: музыка, звонок, навигация, таймер, загрузка. */
final class Item {

    static final int MEDIA = 1;
    static final int CALL = 2;
    static final int NAV = 3;
    static final int TIMER = 4;
    static final int PROGRESS = 5;

    int kind;
    String key;
    String pkg;
    String title = "";
    String text = "";
    Bitmap art;           // обложка или большая картинка уведомления
    Drawable icon;        // значок приложения
    Drawable small;       // маленький значок уведомления
    int color = 0xFFFFFFFF;

    // музыка
    MediaController controller;
    boolean playing;
    long duration;
    long position;
    long positionAt;      // когда плеер сообщил позицию (elapsedRealtime)
    float speed = 1f;
    long pausedAt;
    boolean demo;

    // таймер, звонок
    long when;
    boolean chrono;
    boolean countDown;

    // загрузка
    int progress;
    int progressMax;
    boolean indeterminate;

    PendingIntent content;
    final List<Notification.Action> actions = new ArrayList<>();
    long posted;

    /** Чем больше — тем главнее в острове. */
    int priority() {
        switch (kind) {
            case CALL:
                return 100;
            case NAV:
                return 90;
            case TIMER:
                return countDown ? 70 : 50;
            case MEDIA:
                return playing ? 60 : 20;
            case PROGRESS:
                return 40;
            default:
                return 0;
        }
    }

    /** Текущая позиция трека с учётом того, что он играет. */
    long livePosition(long nowElapsed) {
        if (!playing || positionAt == 0) return Math.max(0, position);
        long p = position + (long) ((nowElapsed - positionAt) * speed);
        return duration > 0 ? Math.min(duration, Math.max(0, p)) : Math.max(0, p);
    }

    boolean sameContent(Item o) {
        return o != null && kind == o.kind && eq(title, o.title) && eq(text, o.text) && playing == o.playing;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
