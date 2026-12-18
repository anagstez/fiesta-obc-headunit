import android.media.*;
import android.os.Looper;
import java.lang.reflect.Method;
import java.io.FileOutputStream;

public class ScoTest {
    static final int OUT_SCO = 0x10, IN_SCO = 0x80000008, RATE = 16000;
    static Class<?> sys;

    static void connect(int dev, int state, String addr) throws Exception {
        Method m = sys.getMethod("setDeviceConnectionState", int.class, int.class, String.class, String.class, int.class);
        System.out.println("connect 0x" + Integer.toHexString(dev) + " state=" + state + " -> " + m.invoke(null, dev, state, addr, "sco-test", 0));
    }

    static void mode(int m) throws Exception {
        Method f = sys.getMethod("setPhoneState", int.class, int.class);
        System.out.println("audio mode " + m + " -> " + f.invoke(null, m, 0));
    }

    static void params(String kv) throws Exception {
        sys.getMethod("setParameters", String.class).invoke(null, kv);
    }

    static AudioDeviceInfo find(int flags, int type) throws Exception {
        AudioDeviceInfo[] all = (AudioDeviceInfo[]) AudioManager.class.getMethod("getDevicesStatic", int.class).invoke(null, flags);
        for (AudioDeviceInfo d : all) if (d.getType() == type) return d;
        return null;
    }

    static void play(short[] data, AudioDeviceInfo dev, int usage) throws Exception {
        AudioTrack t = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(usage).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(data.length * 2).setTransferMode(AudioTrack.MODE_STATIC).build();
        t.write(data, 0, data.length);
        if (dev != null) t.setPreferredDevice(dev);
        t.play();
        Thread.sleep(data.length * 1000L / RATE + 300);
        System.out.println("  played to type=" + (t.getRoutedDevice() == null ? "?" : t.getRoutedDevice().getType()));
        t.release();
    }

    public static void main(String[] args) throws Exception {
        Looper.prepareMainLooper();
        sys = Class.forName("android.media.AudioSystem");
        if (args.length == 0 || !args[0].equals("run")) {
            for (AudioDeviceInfo d : (AudioDeviceInfo[]) AudioManager.class.getMethod("getDevicesStatic", int.class).invoke(null, 3))
                System.out.println((d.isSource() ? "in  " : "out ") + "type=" + d.getType());
            System.exit(0);
        }
        String addr = args[1];
        try {
            mode(AudioManager.MODE_NORMAL);
            connect(OUT_SCO, 1, addr);
            connect(IN_SCO, 1, addr);
            params("bt_wbs=" + (args.length > 2 ? args[2] : "on"));
            params("BT_SCO=on");
            Thread.sleep(500);
            AudioDeviceInfo in = find(1, AudioDeviceInfo.TYPE_BLUETOOTH_SCO), out = find(2, AudioDeviceInfo.TYPE_BLUETOOTH_SCO);
            System.out.println("sco in=" + (in != null) + " out=" + (out != null));
            if (in == null || out == null) return;

            System.out.println("BEEPS to far end + RECORDING 6s");
            final AudioDeviceInfo to = out;
            Thread beeps = new Thread(() -> {
                try {
                    short[] tone = new short[RATE * 6];
                    for (int i = 0; i < tone.length; i++) if (i % RATE < RATE / 2) tone[i] = (short) (12000 * Math.sin(2 * Math.PI * 440 * i / RATE));
                    play(tone, to, AudioAttributes.USAGE_MEDIA);
                } catch (Exception e) { System.out.println("beep error " + e); }
            });
            beeps.start();
            AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, RATE * 2);
            System.out.println("  state=" + r.getState() + " preferred=" + r.setPreferredDevice(in));
            r.startRecording();
            short[] rec = new short[RATE * 6];
            for (int s = 0; s < 6; s++) {
                int got = 0, peak = 0;
                while (got < RATE) {
                    int n = r.read(rec, s * RATE + got, RATE - got);
                    if (n <= 0) { System.out.println("  read error " + n); s = 6; break; }
                    got += n;
                }
                for (int i = 0; i < got; i++) peak = Math.max(peak, Math.abs(rec[Math.min(s, 5) * RATE + i]));
                System.out.println("  peak=" + peak + " from type=" + (r.getRoutedDevice() == null ? "?" : r.getRoutedDevice().getType()));
            }
            r.release();

            beeps.join();

            System.out.println("PLAYBACK of the recording on moto speaker");
            play(rec, find(2, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER), AudioAttributes.USAGE_MEDIA);
        } finally {
            params("BT_SCO=off");
            connect(IN_SCO, 0, addr);
            connect(OUT_SCO, 0, addr);
            mode(AudioManager.MODE_IN_CALL);
            System.out.println("done");
            System.exit(0);
        }
    }
}
