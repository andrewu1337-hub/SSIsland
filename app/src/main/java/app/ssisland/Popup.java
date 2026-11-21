package app.ssisland;

import android.app.PendingIntent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;

/** Короткое сообщение, которое «выезжает» из острова: уведомление, зарядка, низкий заряд. */
final class Popup {

    static final int NOTIF = 1;
    static final int CHARGE = 2;
    static final int LOW = 3;
    static final int INFO = 4;

    int kind;
    String key;
    String pkg;
    String title = "";
    String text = "";
    Bitmap picture;
    Drawable icon;
    int color = 0xFFFFFFFF;
    int level;
    PendingIntent content;
}
