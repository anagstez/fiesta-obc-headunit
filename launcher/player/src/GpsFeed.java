package local.moto.player;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.SystemClock;

/**
 * Position for the map. GPS wins; the network (Wi-Fi) position is used while GPS has no fix (indoors, cold start),
 * and the last known position is restored at start so the map never begins on an empty country view.
 */
final class GpsFeed {
    interface Sink { void onFix(Location l); }

    private static final long GPS_FRESH_MS = 10000;

    private final Context ctx;
    private final LocationManager lm;
    private final Sink sink;
    private final SharedPreferences prefs;
    private volatile Location gpsLast;
    private volatile long gpsAt;
    private boolean on;

    private final LocationListener gpsListener = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            gpsLast = l;
            gpsAt = SystemClock.elapsedRealtime();
            accept(l);
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    private final LocationListener netListener = new LocationListener() {
        @Override public void onLocationChanged(Location l) {
            if (SystemClock.elapsedRealtime() - gpsAt > GPS_FRESH_MS) accept(l);   // only while GPS is silent
        }
        @Override public void onStatusChanged(String p, int s, Bundle e) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { }
    };

    GpsFeed(Context c, Sink s) {
        ctx = c;
        lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        sink = s;
        prefs = c.getSharedPreferences("pos", Context.MODE_PRIVATE);
    }

    boolean allowed() { return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED; }

    private void accept(Location l) {
        prefs.edit().putFloat("lat", (float) l.getLatitude()).putFloat("lon", (float) l.getLongitude()).apply();
        sink.onFix(l);
    }

    void start() {
        if (on) return;
        // restore the last position at once, even without permission
        if (prefs.contains("lat")) {
            Location s = new Location("saved");
            s.setLatitude(prefs.getFloat("lat", 0));
            s.setLongitude(prefs.getFloat("lon", 0));
            sink.onFix(s);
        }
        if (!allowed()) return;
        try {
            Location best = null;
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                Location k = lm.getLastKnownLocation(p);
                if (k != null && (best == null || k.getTime() > best.getTime())) best = k;
            }
            if (best != null) accept(best);
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, gpsListener);
            if (lm.getAllProviders().contains(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000, 0, netListener);
            on = true;
        } catch (SecurityException | IllegalArgumentException ignored) { }
    }

    void stop() {
        if (!on) return;
        lm.removeUpdates(gpsListener);
        lm.removeUpdates(netListener);
        on = false;
    }

    /** Speed in km/h from a fresh GPS fix, otherwise -1. */
    int speedKmh() {
        Location l = gpsLast;
        if (l == null || SystemClock.elapsedRealtime() - gpsAt > 4000) return -1;
        return l.hasSpeed() ? Math.round(l.getSpeed() * 3.6f) : -1;
    }
}
