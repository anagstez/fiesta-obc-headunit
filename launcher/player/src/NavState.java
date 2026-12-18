package local.moto.player;

import android.graphics.Bitmap;
import android.os.SystemClock;

/** Current turn instruction taken from the navigation app's notification. */
final class NavState {
    static final NavState I = new NavState();

    volatile boolean active;
    volatile String dist = "", street = "";
    volatile Bitmap turn;

    private NavState() { }

    void set(String d, String s, Bitmap b) {
        dist = d == null ? "" : d;
        street = s == null ? "" : s;
        turn = b;
        active = !dist.isEmpty() || !street.isEmpty();
    }

    void clear() { active = false; dist = ""; street = ""; turn = null; }
}
