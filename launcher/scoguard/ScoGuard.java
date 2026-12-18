import android.bluetooth.*;
import android.content.*;
import android.os.*;
import java.lang.reflect.Method;

public class ScoGuard {
    static final String AUDIO = "android.bluetooth.headsetclient.profile.action.AUDIO_STATE_CHANGED";
    static final String CONN = "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED";
    static Object proxy;
    static long t0 = System.currentTimeMillis();

    static void log(String s) { System.out.println(String.format("%6.1fs ", (System.currentTimeMillis() - t0) / 1000.0) + s); }

    static void drop(BluetoothDevice d) {
        try {
            Method m = proxy.getClass().getMethod("disconnectAudio", BluetoothDevice.class);
            log("disconnectAudio -> " + m.invoke(proxy, d));
        } catch (Exception e) { log("disconnectAudio error " + e); }
    }

    public static void main(String[] a) throws Exception {
        Looper.prepareMainLooper();
        Class<?> at = Class.forName("android.app.ActivityThread");
        Object thread = at.getMethod("systemMain").invoke(null);
        final Context ctx = (Context) at.getMethod("getSystemContext").invoke(thread);
        final boolean guard = a.length > 0 && a[0].equals("drop");

        ctx.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                int st = i.getIntExtra("android.bluetooth.profile.extra.STATE", -1);
                int prev = i.getIntExtra("android.bluetooth.profile.extra.PREVIOUS_STATE", -1);
                log(i.getAction().endsWith("AUDIO_STATE_CHANGED") ? "audio state " + prev + " -> " + st : "conn state " + prev + " -> " + st);
                if (guard && i.getAction().equals(AUDIO) && st == 2 && proxy != null) drop(d);
            }
        }, new IntentFilter() {{ addAction(AUDIO); addAction(CONN); }});

        BluetoothAdapter.getDefaultAdapter().getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int p, BluetoothProfile pr) { proxy = pr; log("proxy connected, devices=" + pr.getConnectedDevices().size()); }
            @Override public void onServiceDisconnected(int p) { proxy = null; log("proxy lost"); }
        }, 16);

        new Handler(Looper.getMainLooper()).postDelayed(() -> { log("end"); System.exit(0); }, 300000);
        log(guard ? "mode: DROP audio" : "mode: log only");
        Looper.loop();
    }
}
