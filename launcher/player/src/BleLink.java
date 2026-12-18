package local.moto.player;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;

/**
 * Reads the same "$T,..." lines as ObcLink, but over BLE (Nordic UART service of the ESP32-S3).
 * Scans until the ESP32 is found, remembers it and then lets Android reconnect to it.
 * All state is touched on the main thread only, except the line buffer (GATT callback thread).
 */
final class BleLink {
    private static final String TAG = "BleLink";
    private static final UUID SERVICE = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID TX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final long TICK_MS = 5000, RESCAN_MS = 60000, SILENT_MS = 20000;

    private final Context ctx;
    private final CarData car;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final StringBuilder line = new StringBuilder();
    private volatile String status = "Bluetooth: шукаю ESP32";
    private volatile long heardAt;
    private BluetoothGatt gatt;
    private boolean connected, scanning, running;
    private long scanAt, connectedAt;

    BleLink(Context c, CarData data) {
        ctx = c.getApplicationContext();
        car = data;
    }

    String status() { return status; }

    void start() {
        running = true;
        main.post(tick);
    }

    void shutdown() {
        running = false;
        main.removeCallbacksAndMessages(null);
        stopScan();
        drop();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            long now = System.currentTimeMillis();
            if (a == null || !a.isEnabled()) {
                status = "Bluetooth вимкнено";
                scanning = false;
                drop();
            } else if (gatt == null) {
                String saved = ctx.getSharedPreferences("ble", 0).getString("addr", null);
                BluetoothDevice known = null;
                if (saved != null) for (BluetoothDevice d : a.getBondedDevices()) if (d.getAddress().equals(saved)) known = d;
                if (known != null) {
                    connect(known, true);
                } else if (!scanning || now - scanAt > RESCAN_MS) {
                    startScan(a);
                }
            } else if (connected && now - Math.max(heardAt, connectedAt) > SILENT_MS) {
                Log.w(TAG, "no data, reconnecting");
                drop();
            }
            main.postDelayed(this, TICK_MS);
        }
    };

    private void startScan(BluetoothAdapter a) {
        stopScan();
        BluetoothLeScanner s = a.getBluetoothLeScanner();
        if (s == null) return;
        ScanFilter f = new ScanFilter.Builder().setServiceUuid(new ParcelUuid(SERVICE)).build();
        ScanSettings set = new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build();
        try {
            s.startScan(Collections.singletonList(f), set, found);
            scanning = true;
            scanAt = System.currentTimeMillis();
            status = "Bluetooth: шукаю ESP32";
        } catch (SecurityException e) {
            status = "Bluetooth: немає дозволу";
        }
    }

    private void stopScan() {
        if (!scanning) return;
        scanning = false;
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        BluetoothLeScanner s = a == null ? null : a.getBluetoothLeScanner();
        if (s != null) s.stopScan(found);
    }

    private final ScanCallback found = new ScanCallback() {
        @Override public void onScanResult(int type, ScanResult r) {
            main.post(() -> {
                if (!running || gatt != null) return;
                stopScan();
                connect(r.getDevice(), false);
            });
        }

        @Override public void onScanFailed(int error) {
            Log.w(TAG, "scan failed " + error);
            main.post(() -> scanning = false);
        }
    };

    private void connect(BluetoothDevice d, boolean auto) {
        Log.i(TAG, "connecting, auto=" + auto);
        status = "Bluetooth: чекаю ESP32";
        connected = false;
        gatt = d.connectGatt(ctx, auto, cb, BluetoothDevice.TRANSPORT_LE);
    }

    private void drop() {
        BluetoothGatt g = gatt;
        gatt = null;
        connected = false;
        if (g != null) { g.disconnect(); g.close(); }
    }

    private final BluetoothGattCallback cb = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g, int st, int state) {
            Log.i(TAG, "state " + state + " status " + st);
            main.post(() -> {
                if (g != gatt) return;
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    connected = true;
                    connectedAt = System.currentTimeMillis();
                    status = "Bluetooth: підключено, чекаю дані";
                    // give the pairing / encryption a moment before talking GATT
                    main.postDelayed(() -> { if (g == gatt && !g.requestMtu(185)) g.discoverServices(); }, 800);
                } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                    drop();                                 // the next tick connects or scans again
                }
            });
        }

        @Override public void onMtuChanged(BluetoothGatt g, int mtu, int st) { g.discoverServices(); }

        @Override public void onServicesDiscovered(BluetoothGatt g, int st) {
            BluetoothGattService s = g.getService(SERVICE);
            BluetoothGattCharacteristic c = s == null ? null : s.getCharacteristic(TX);
            BluetoothGattDescriptor d = c == null ? null : c.getDescriptor(CCCD);
            if (d == null) { Log.w(TAG, "no telemetry service"); return; }
            synchronized (line) { line.setLength(0); }
            g.setCharacteristicNotification(c, true);
            d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            g.writeDescriptor(d);
        }

        @Override public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) {
            byte[] v = c.getValue();
            if (v == null) return;
            synchronized (line) {
                for (char ch : new String(v, StandardCharsets.ISO_8859_1).toCharArray()) {
                    if (ch == '\n') {
                        if (line.length() > 0 && car.parse(line.toString())) {
                            heardAt = System.currentTimeMillis();
                            status = "Bluetooth: дані йдуть";
                            ctx.getSharedPreferences("ble", 0).edit().putString("addr", g.getDevice().getAddress()).apply();
                        }
                        line.setLength(0);
                    } else if (ch != '\r' && line.length() < 400) {
                        line.append(ch);
                    }
                }
            }
        }
    };
}
