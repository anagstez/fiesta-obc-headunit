package local.moto.player;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import java.nio.charset.StandardCharsets;

/**
 * Reads the ESP32 trip-computer telemetry ("$T,..." lines, 115200 8N1) over USB host.
 * Supports the CP210x bridge (UART0) and the native USB-Serial/JTAG (CDC-ACM) of the ESP32-S3.
 * DTR/RTS are kept de-asserted: toggling them would reset the board.
 */
final class ObcLink {
    private static final String ACTION_PERM = "local.moto.player.USB_PERMISSION";
    private static final int VID_SILABS = 0x10C4, VID_ESPRESSIF = 0x303A;

    private final Context ctx;
    private final UsbManager um;
    private final CarData car;
    private volatile String status = "USB: ESP32 не підключено";
    private volatile Thread reader;

    ObcLink(Context c, CarData data) {
        ctx = c.getApplicationContext();
        um = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
        car = data;
    }

    String status() { return status; }

    /** An ESP32 is plugged in over USB. */
    boolean present() {
        for (UsbDevice d : um.getDeviceList().values()) if (supported(d)) return true;
        return false;
    }

    void start() {
        IntentFilter f = new IntentFilter();
        f.addAction(ACTION_PERM);
        f.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        f.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        ctx.registerReceiver(receiver, f);
        scan();
    }

    void shutdown() {
        try { ctx.unregisterReceiver(receiver); } catch (Exception ignored) { }
        closeReader();
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(a)) {
                UsbDevice d = i.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                if (d != null && supported(d)) { closeReader(); status = "USB: ESP32 не підключено"; }
            } else {
                scan();
            }
        }
    };

    static boolean supported(UsbDevice d) {
        return d.getVendorId() == VID_SILABS || d.getVendorId() == VID_ESPRESSIF;
    }

    /** Opens the first supported device, asking for permission if needed. */
    void scan() {
        if (reader != null) return;
        for (UsbDevice d : um.getDeviceList().values()) {
            if (!supported(d)) continue;
            if (um.hasPermission(d)) {
                open(d);
            } else {
                status = "USB: потрібен дозвіл";
                PendingIntent pi = PendingIntent.getBroadcast(ctx, 0, new Intent(ACTION_PERM), 0);
                um.requestPermission(d, pi);
            }
            return;
        }
        status = "USB: ESP32 не підключено";
    }

    private void closeReader() {
        Thread t = reader;
        reader = null;
        if (t != null) t.interrupt();
    }

    private void open(final UsbDevice dev) {
        Thread t = new Thread(() -> run(dev), "obc-usb");
        reader = t;
        t.setDaemon(true);
        t.start();
    }

    private void run(UsbDevice dev) {
        UsbDeviceConnection conn = um.openDevice(dev);
        if (conn == null) { status = "USB: не вдалося відкрити"; endRun(); return; }
        UsbInterface dataIf = null, ctrlIf = null;
        UsbEndpoint in = null;
        boolean cp210x = dev.getVendorId() == VID_SILABS;
        for (int i = 0; i < dev.getInterfaceCount(); i++) {
            UsbInterface u = dev.getInterface(i);
            if (u.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) ctrlIf = u;
            boolean candidate = cp210x ? i == 0 : u.getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA;
            if (!candidate) continue;
            for (int e = 0; e < u.getEndpointCount(); e++) {
                UsbEndpoint ep = u.getEndpoint(e);
                if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.getDirection() == UsbConstants.USB_DIR_IN) in = ep;
            }
            if (in != null) { dataIf = u; break; }
        }
        if (dataIf == null || !conn.claimInterface(dataIf, true)) {
            status = "USB: немає послідовного інтерфейсу";
            conn.close(); endRun(); return;
        }
        if (ctrlIf != null) conn.claimInterface(ctrlIf, true);

        if (cp210x) {
            conn.controlTransfer(0x41, 0x00, 1, 0, null, 0, 500);                         // IFC_ENABLE
            conn.controlTransfer(0x41, 0x1E, 0, 0, new byte[]{0x00, (byte) 0xC2, 0x01, 0x00}, 4, 500); // baud 115200
            conn.controlTransfer(0x41, 0x03, 0x0800, 0, null, 0, 500);                    // 8N1
            conn.controlTransfer(0x41, 0x07, 0x0300, 0, null, 0, 500);                    // DTR=0, RTS=0 (no board reset)
        } else {
            conn.controlTransfer(0x21, 0x20, 0, ctrlIf == null ? 0 : ctrlIf.getId(),
                    new byte[]{0x00, (byte) 0xC2, 0x01, 0x00, 0x00, 0x00, 0x08}, 7, 500);   // 115200 8N1
            conn.controlTransfer(0x21, 0x22, 0, ctrlIf == null ? 0 : ctrlIf.getId(), null, 0, 500); // DTR=0, RTS=0
        }
        status = "USB: підключено, чекаю дані";

        byte[] buf = new byte[512];
        StringBuilder line = new StringBuilder();
        int quiet = 0;
        while (reader == Thread.currentThread()) {
            int n = conn.bulkTransfer(in, buf, buf.length, 250);
            if (n > 0) {
                quiet = 0;
                String s = new String(buf, 0, n, StandardCharsets.ISO_8859_1);
                for (int i = 0; i < s.length(); i++) {
                    char ch = s.charAt(i);
                    if (ch == '\n') {
                        if (line.length() > 0 && car.parse(line.toString())) status = "USB: дані йдуть";
                        line.setLength(0);
                    } else if (ch != '\r' && line.length() < 400) {
                        line.append(ch);
                    }
                }
            } else if (n < 0 && ++quiet > 40 && !um.getDeviceList().containsValue(dev)) {
                break;                                                                    // unplugged
            }
        }
        conn.releaseInterface(dataIf);
        conn.close();
        endRun();
    }

    private void endRun() { if (reader == Thread.currentThread()) reader = null; }
}
