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

    public static void main(String[] args) throws Exception {
        sock = new DatagramSocket();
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
                int code = (ev[18] & 0xff) | (ev[19] & 0xff) << 8;
                int val = (ev[20] & 0xff) | (ev[21] & 0xff) << 8 | (ev[22] & 0xff) << 16 | ev[23] << 24;
                if (type == 2 && code == 6 && val != 0) {          // EV_REL / REL_HWHEEL
                    byte[] b = ("h" + val).getBytes("UTF-8");
                    try { sock.send(new DatagramPacket(b, b.length, lo, PORT)); } catch (Exception ignored) { }
                }
            }
        } catch (Throwable t) {
            // устройство отключилось — отпускаем, при следующем поиске подхватим заново
        } finally {
            synchronized (watched) { watched.remove(f.getPath()); }
        }
    }
}
