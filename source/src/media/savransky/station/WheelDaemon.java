package media.savransky.station;

import java.io.File;
import java.io.FileInputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.HashSet;
import java.util.Set;

/**
 * Системная служба «колесо громкости». Запускается от root через app_process при загрузке приставки.
 * Читает боковое колесо мыши (REL_HWHEEL) прямо из /dev/input и передаёт его в Media Station
 * (127.0.0.1:47123), а та меняет громкость и показывает свою шкалу поверх любого приложения.
 * События не перехватываются — приложения получают мышь как обычно.
 */
public final class WheelDaemon {
    static final int PORT = 47123;
    private static final Set<String> watched = new HashSet<String>();
    private static DatagramSocket sock;
    private static volatile long press = 0;
    private static volatile boolean fwdDown = false;
    private static volatile long pressB = 0;
    private static volatile boolean backDown = false;
    private static volatile boolean voiceSent = false;

    private static void send(InetAddress lo, String msg) {
        try {
            byte[] b = msg.getBytes("UTF-8");
            sock.send(new DatagramPacket(b, b.length, lo, PORT));
        } catch (Exception ignored) { }
    }

    static final int CMD_PORT = 47125, MIC_PORT = 47124;
    private static volatile Process cap;
    private static long ticks = 0;
    private static volatile long micUntil = 0;

    /** Микрофон платы напрямую (tinycap, карта 1): 48 кГц стерео → 16 кГц моно, кусками по 100 мс в приложение. */
    private static synchronized void micStart() {
        micUntil = System.currentTimeMillis() + 30000;
        if (cap != null) return;
        boostMic();
        try {
            File fifo = new File("/data/local/tmp/msmic.fifo");
            fifo.delete();
            Runtime.getRuntime().exec(new String[]{"mkfifo", "-m", "600", fifo.getPath()}).waitFor();
            final Process p = Runtime.getRuntime().exec(new String[]{"tinycap", fifo.getPath(), "-D", "1", "-d", "0", "-c", "2", "-r", "48000", "-b", "16"});
            cap = p;
            final FileInputStream in = new FileInputStream(fifo);
            Thread t = new Thread(new Runnable() { public void run() { pump(p, in); } }, "mic");
            t.setDaemon(true);
            t.start();
        } catch (Throwable e) {
            System.out.println("mswheel: mic failed " + e);
            cap = null;
        }
    }

    /** Предусилитель микрофона платы на максимум (по умолчанию стоит 0 — слышно только вплотную). */
    private static void boostMic() {
        try { Runtime.getRuntime().exec(new String[]{"tinymix", "-D", "1", "ALC Capture Switch", "ALC ON"}).waitFor(); } catch (Throwable ignored) { }   // автоуровень
        for (String ctl : new String[]{"ADCL PGA Volume", "ADCR PGA Volume", "ALC Capture Max Gain", "ALC Capture Target Level"}) {
            try {
                Process q = Runtime.getRuntime().exec(new String[]{"tinymix", "-D", "1", ctl});
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(q.getInputStream()));
                String line, all = "";
                while ((line = r.readLine()) != null) all += line;
                q.waitFor();
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("->\\s*(\\d+)").matcher(all);
                String max = m.find() ? m.group(1) : (ctl.startsWith("ALC") ? "7" : "31");
                Runtime.getRuntime().exec(new String[]{"tinymix", "-D", "1", ctl, max}).waitFor();
                System.out.println("mswheel: " + ctl + " = " + max);
            } catch (Throwable e) { System.out.println("mswheel: boost " + e); }
        }
    }

    private static void sh(String cmd) {
        try { Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd}).waitFor(); } catch (Throwable e) { System.out.println("mswheel: sh " + e); }
    }

    /** Состояние HDMI-выхода: connected / disconnected / ? (у многих телевизоров при выключении пропадает). */
    private static String hdmi() {
        File[] fs = new File("/sys/class/drm").listFiles();
        if (fs != null) for (File f : fs) {
            if (!f.getName().contains("HDMI")) continue;
            try {
                java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(new File(f, "status")));
                String v = r.readLine(); r.close();
                if (v != null) return v.trim();
            } catch (Throwable ignored) { }
        }
        return "?";
    }

    private static volatile long lastInput = System.currentTimeMillis();

    private static synchronized void micStop() {
        Process p = cap;
        cap = null;
        if (p != null) {
            try { Runtime.getRuntime().exec(new String[]{"kill", "-2", String.valueOf(pid(p))}).waitFor(); } catch (Throwable ignored) { }
            p.destroy();
        }
    }

    private static int pid(Process p) {
        try { java.lang.reflect.Field f = p.getClass().getDeclaredField("pid"); f.setAccessible(true); return f.getInt(p); } catch (Throwable e) { return -1; }
    }

    private static void pump(Process p, FileInputStream in) {
        try {
            InetAddress lo = InetAddress.getByName("127.0.0.1");
            byte[] hdr = new byte[44];
            int got = 0;
            while (got < 44) { int r = in.read(hdr, got, 44 - got); if (r < 0) return; got += r; }
            byte[] raw = new byte[19200];                  // 100 мс: 4800 кадров × 2 канала × 2 байта
            byte[] out = new byte[3200];                   // 1600 отсчётов 16 кГц
            while (cap == p) {
                int n = 0;
                while (n < raw.length) { int r = in.read(raw, n, raw.length - n); if (r < 0) return; n += r; }
                for (int i = 0; i < 1600; i++) {
                    int sum = 0;
                    for (int k = 0; k < 3; k++) {
                        int o = (i * 3 + k) * 4;
                        int l = (short) ((raw[o] & 0xff) | (raw[o + 1] << 8));
                        int rr = (short) ((raw[o + 2] & 0xff) | (raw[o + 3] << 8));
                        sum += Math.abs(l) > Math.abs(rr) ? l : rr;      // берём канал с микрофоном
                    }
                    int v = sum / 3;
                    out[2 * i] = (byte) v;
                    out[2 * i + 1] = (byte) (v >> 8);
                }
                try { sock.send(new DatagramPacket(out, out.length, lo, MIC_PORT)); } catch (Exception ignored) { }
                if (System.currentTimeMillis() > micUntil) { micStop(); return; }   // страховка: не дольше 30 с
            }
        } catch (Throwable ignored) {
        } finally {
            try { in.close(); } catch (Throwable ignored) { }
        }
    }

    public static void main(String[] args) throws Exception {
        sock = new DatagramSocket();
        Thread cmd = new Thread(new Runnable() { public void run() {
            try {
                DatagramSocket cs = new DatagramSocket(CMD_PORT, InetAddress.getByName("127.0.0.1"));
                byte[] b = new byte[512];
                while (true) {
                    final DatagramPacket p = new DatagramPacket(b, b.length);
                    cs.receive(p);
                    String c = new String(p.getData(), 0, p.getLength(), "UTF-8");
                    final java.net.SocketAddress from = p.getSocketAddress();
                    final DatagramSocket replyVia = cs;
                    if (c.equals("perf?") || c.equals("procs?") || c.equals("remote?") || c.equals("edid?") || c.equals("diag?")) {           // запрос с ответом — отвечаем тому, кто спросил
                        final String what = c;
                        new Thread(new Runnable() { public void run() {
                            try {
                                byte[] r = ("perf?".equals(what) ? SysTune.state() : "remote?".equals(what) ? "{\"port\":" + Remote.port + ",\"paired\":" + Remote.paired() + "}" : "edid?".equals(what) ? SysTune.edid() : "diag?".equals(what) ? SysTune.diag() : SysTune.procs()).getBytes("UTF-8");
                                if (r.length > 60000) r = java.util.Arrays.copyOf(r, 60000);
                                replyVia.send(new DatagramPacket(r, r.length, from));
                            } catch (Throwable ignored) { }
                        } }, "reply").start();
                        continue;
                    }
                    if (c.startsWith("perf:")) { SysTune.apply(c.substring(5)); continue; }
                    if (c.startsWith("anim:")) { SysTune.anim(c.substring(5)); continue; }
                    if (c.startsWith("kill:")) { SysTune.kill(c.substring(5)); continue; }
                    if (c.startsWith("ime:")) { SysTune.ime(c.substring(4)); continue; }
                    if (c.equals("compile")) { SysTune.compile(); continue; }
                    if (c.equals("trim")) { SysTune.trim(); continue; }
                    if (c.equals("imefix")) { SysTune.imeFix(); continue; }
                    if (c.startsWith("key:")) { Inject.key(c.substring(4)); continue; }
                    if (c.equals("rforget")) { Remote.forget(); continue; }
                    if (c.startsWith("hdmi:")) { SysTune.hdmiAttr(c.substring(5)); continue; }
                    if (c.startsWith("dmode:")) { SysTune.displayMode(c.substring(6)); continue; }
                    if (c.startsWith("hwo:")) { SysTune.hwOverlays("1".equals(c.substring(4))); continue; }
                    if (c.equals("mic1")) micStart(); else if (c.equals("mic0")) micStop();
                    else if (c.equals("sleep")) sh("input keyevent 223");
                    else if (c.equals("reboot")) sh("svc power reboot || reboot");
                    else if (c.equals("shutdown")) sh("svc power shutdown || reboot -p");
                    else if (c.equals("cec1")) sh("settings put global hdmi_control_enabled 1; cmd hdmi_control cec_setting set hdmi_cec_enabled 1; cmd hdmi_control cec_setting set power_state_change_on_active_source_lost standby_now; settings put global hdmi_control_auto_device_off_enabled 1");
                    else if (c.equals("cec0")) sh("cmd hdmi_control cec_setting set power_state_change_on_active_source_lost none; settings put global hdmi_control_auto_device_off_enabled 0");
                }
            } catch (Throwable e) { System.out.println("mswheel: cmd " + e); }
        } }, "cmd");
        cmd.setDaemon(true);
        cmd.start();
        try { SysTune.restore(); } catch (Throwable ignored) { }
        try { Remote.start(); } catch (Throwable e) { System.out.println("mswheel: remote " + e); }   // пульт в телефоне   // выбранный режим производительности
        boostMic();                         // микрофон платы слышно с дивана — и для Android тоже
        System.out.println("mswheel: started");
        while (true) {
            File[] fs = new File("/dev/input").listFiles();
            if (fs != null) for (final File f : fs) {
                if (!f.getName().startsWith("event")) continue;
                synchronized (watched) {
                    if (watched.contains(f.getPath())) continue;
                    watched.add(f.getPath());
                }
                Thread t = new Thread(new Runnable() { public void run() { watch(f); } }, "w-" + f.getName());
                t.setDaemon(true);
                t.start();
            }
            String cp = System.getenv("CLASSPATH");
            if (cp != null && !new File(cp).exists()) {   // Media Station обновилась — перезапускаемся с новым кодом
                System.out.println("mswheel: app updated, restarting");
                System.exit(0);
            }
            send(InetAddress.getByName("127.0.0.1"), "ping:" + (System.currentTimeMillis() - lastInput) / 1000 + ":" + hdmi());   // «я жива» + простой + HDMI
            if (++ticks % 10 == 0 && cap == null) boostMic();  // Android может сбросить усиление — возвращаем раз в 30 с
            Thread.sleep(3000);                 // мышь могла переподключиться по Bluetooth — ищем новые устройства
        }
    }

    private static void watch(File f) {
        byte[] ev = new byte[24];               // struct input_event (64 бит): time 16, type 2, code 2, value 4
        try {
            FileInputStream in = new FileInputStream(f);
            InetAddress lo = InetAddress.getByName("127.0.0.1");
            while (true) {
                int n = 0;
                while (n < 24) {
                    int r = in.read(ev, n, 24 - n);
                    if (r < 0) throw new Exception("eof");
                    n += r;
                }
                int type = (ev[16] & 0xff) | (ev[17] & 0xff) << 8;
                if (type != 0) lastInput = System.currentTimeMillis();
                int code = (ev[18] & 0xff) | (ev[19] & 0xff) << 8;
                int val = (ev[20] & 0xff) | (ev[21] & 0xff) << 8 | (ev[22] & 0xff) << 16 | ev[23] << 24;
                if (type == 2 && code == 6 && val != 0) {          // EV_REL / REL_HWHEEL
                    send(lo, "h" + val);
                } else if (type == 1 && (code == 0x116 || code == 0x113)) {   // BTN_BACK / BTN_SIDE — кнопка 8
                    if (val == 1) {
                        final long id = ++pressB;
                        final InetAddress l = lo;
                        backDown = true;
                        Thread t = new Thread(new Runnable() { public void run() {
                            try { Thread.sleep(500); } catch (InterruptedException ignored) { }
                            if (pressB == id && backDown) { voiceSent = true; send(l, "voice"); }  // держат полсекунды — голос
                        } });
                        t.setDaemon(true);
                        t.start();
                    } else if (val == 0) {
                        if (backDown && voiceSent) send(lo, "voiceup");   // отпустили после голоса — фраза закончена
                        backDown = false;
                        voiceSent = false;
                        pressB++;
                    }
                } else if (type == 1 && (code == 0x115 || code == 0x114)) {   // BTN_FORWARD / BTN_EXTRA — кнопка 7
                    if (val == 1) {
                        final long id = ++press;
                        final InetAddress l = lo;
                        Thread t = new Thread(new Runnable() { public void run() {
                            try { Thread.sleep(450); } catch (InterruptedException ignored) { }
                            if (press == id && fwdDown) send(l, "home");   // держат дольше полсекунды — домой
                        } });
                        t.setDaemon(true);
                        fwdDown = true;
                        t.start();
                    } else if (val == 0) {
                        fwdDown = false;
                        press++;
                    }
                }
            }
        } catch (Throwable t) {
            // устройство отключилось — отпускаем, при следующем поиске подхватим заново
        } finally {
            synchronized (watched) { watched.remove(f.getPath()); }
        }
    }
}
