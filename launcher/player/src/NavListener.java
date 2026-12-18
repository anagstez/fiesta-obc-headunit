package local.moto.player;

import android.app.Notification;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * Reads the ongoing navigation notification of Organic Maps: title = distance to the turn,
 * text = next street, large icon = turn arrow. Needs "notification access" for this app.
 */
public class NavListener extends NotificationListenerService {
    private static final String SHELL = "com.android.shell", TEST_TAG = "navtest";

    private static boolean accept(StatusBarNotification sbn) {
        String p = sbn.getPackageName();
        if (p.startsWith("app.organicmaps")) return Notification.CATEGORY_NAVIGATION.equals(sbn.getNotification().category);
        return SHELL.equals(p) && TEST_TAG.equals(sbn.getTag());   // test hook: cmd notification post ... navtest "text"
    }

    private void apply(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        Bundle e = n.extras;
        CharSequence t = e.getCharSequence(Notification.EXTRA_TITLE), s = e.getCharSequence(Notification.EXTRA_TEXT);
        Bitmap b = null;
        Icon ic = n.getLargeIcon();
        if (ic != null) {
            Drawable d = ic.loadDrawable(this);
            if (d instanceof BitmapDrawable) b = ((BitmapDrawable) d).getBitmap();
        }
        if (b == null) b = (Bitmap) e.getParcelable(Notification.EXTRA_LARGE_ICON);
        NavState.I.set(t == null ? "" : t.toString().trim(), s == null ? "" : s.toString().trim(), b);
    }

    @Override public void onListenerConnected() {
        try {
            for (StatusBarNotification sbn : getActiveNotifications()) if (accept(sbn)) apply(sbn);
        } catch (Exception ignored) { }
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (!accept(sbn)) return;
        apply(sbn);
        if (SHELL.equals(sbn.getPackageName()) && !NavState.I.active) cancelNotification(sbn.getKey());   // test hook: blank text = clear
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        if (accept(sbn)) NavState.I.clear();
    }
}
