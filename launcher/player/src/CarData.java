package local.moto.player;

import android.os.SystemClock;

/** Latest telemetry from the ESP32 trip computer. Written by the USB / BLE threads, read by the UI. */
final class CarData {
    static final int DOOR_FL = 0x80, DOOR_FR = 0x40, DOOR_RL = 0x20, DOOR_RR = 0x10, DOOR_TRUNK = 0x08;
    private static final long STALE_MS = 2500;

    volatile long rxAt;                 // elapsedRealtime of the last valid line, 0 = never
    volatile boolean live;              // the ESP32 sees CAN frames from the car
    volatile int speed, rpm, cool, volt10, gas, flow10 = -1, doors, left10, dtc = -1, arrows, lights;
    volatile boolean locked, brake, reverse, mil;

    // The lamps blink faster than the 4 Hz telemetry samples them: hold each bit for a moment so nothing flickers.
    private volatile long seenL, seenR, seenSide, seenHigh;

    private boolean held(long at, long ms) { return valid() && at != 0 && SystemClock.elapsedRealtime() - at < ms; }

    boolean arrowL() { return held(seenL, 1000); }
    boolean arrowR() { return held(seenR, 1000); }
    boolean sideLight() { return held(seenSide, 900); }
    boolean highBeam() { return held(seenHigh, 600); }
    boolean handbrake() { return valid() && (lights & 0x10) != 0; }

    /** The ESP32 is talking to us (it may still have no CAN). */
    boolean linked() { return rxAt != 0 && SystemClock.elapsedRealtime() - rxAt < STALE_MS; }

    /** The ESP32 is talking to us and the car data is fresh. */
    boolean valid() { return linked() && live; }

    /** Parses "$T,...*XX"; ignores anything before the last "$T," (log noise). Returns false on a bad line. */
    synchronized boolean parse(String line) {
        int s = line.lastIndexOf("$T,");
        if (s < 0) return false;
        int star = line.indexOf('*', s);
        if (star < 0 || star + 3 > line.length()) return false;
        int x = 0;
        for (int i = s + 1; i < star; i++) x ^= line.charAt(i);
        int want;
        try { want = Integer.parseInt(line.substring(star + 1, star + 3), 16); }
        catch (NumberFormatException e) { return false; }
        if (x != want) return false;
        String[] f = line.substring(s + 1, star).split(",");   // T + 14 fields
        if (f.length < 15) return false;
        try {
            boolean l = Integer.parseInt(f[1]) != 0;
            int sp = Integer.parseInt(f[2]), rp = Integer.parseInt(f[3]), co = Integer.parseInt(f[4]),
                    vo = Integer.parseInt(f[5]), ga = Integer.parseInt(f[6]), fl = Integer.parseInt(f[7]),
                    dr = Integer.parseInt(f[8]), lk = Integer.parseInt(f[9]), br = Integer.parseInt(f[10]),
                    rv = Integer.parseInt(f[11]), le = Integer.parseInt(f[12]), dt = Integer.parseInt(f[13]),
                    mi = Integer.parseInt(f[14]);
            int ar = 0, li = 0;
            if (f.length >= 17) { ar = Integer.parseInt(f[15]); li = Integer.parseInt(f[16]); }
            arrows = ar; lights = li;
            long at = SystemClock.elapsedRealtime();
            if ((ar & 0x20) != 0) seenL = at;
            if ((ar & 0x40) != 0) seenR = at;
            if ((li & 0x80) != 0) seenSide = at;
            if ((li & 0x40) != 0) seenHigh = at;
            speed = sp; rpm = rp; cool = co; volt10 = vo; gas = ga; flow10 = fl; doors = dr;
            locked = lk != 0; brake = br != 0; reverse = rv != 0; left10 = le; dtc = dt; mil = mi != 0;
            live = l;
            rxAt = SystemClock.elapsedRealtime();
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
