package media.savransky.station;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;

/**
 * Ввод с телефона (внутри системной службы, root).
 * Курсор: события пишутся прямо в подключённую мышь (/dev/input/eventN) — Android двигает свой обычный курсор.
 * Если мыши нет — свой курсор поверх экрана и нажатия «пальцем» в его точке.
 * Кнопки (стрелки, OK, «Назад», «Домой», медиа) — системным вводом клавиш.
 */
final class Inject {
    private static String mouseNode = null;
    private static long mouseAt = 0;
    private static FileOutputStream mouse = null;
    // запасной курсор
    private static int W = 0, H = 0;
    private static float cx = -1, cy = -1;

    private static String findMouse() {
        File[] fs = new File("/sys/class/input").listFiles();
        if (fs == null) return null;
        for (File f : fs) {
            if (!f.getName().startsWith("event")) continue;
            String rel = SysTune.read(new File(f, "device/capabilities/rel"));
            String key = SysTune.read(new File(f, "device/capabilities/key"));
            try {
                String[] r = rel.trim().split(" ");
                long low = Long.parseLong(r[r.length - 1], 16);
                if ((low & 3) != 3) continue;                       // REL_X и REL_Y
                if (key.length() == 0) continue;                      // нужны и кнопки
                return "/dev/input/" + f.getName();
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private static synchronized boolean ev(int[][] evs) {
        long now = System.currentTimeMillis();
        if (mouse == null || now - mouseAt > 10000) {               // мышь могла переподключиться — перепроверяем
            String n = findMouse();
            mouseAt = now;
            if (n == null) { close(); return false; }
            if (!n.equals(mouseNode) || mouse == null) {
                close();
                try { mouse = new FileOutputStream(n); mouseNode = n; } catch (Throwable e) { mouse = null; return false; }
            }
        }
        byte[] b = new byte[24 * evs.length];
        for (int i = 0; i < evs.length; i++) {
            int o = i * 24 + 16;                                      // время (16 байт) — нули, ядро поставит своё
            b[o] = (byte) evs[i][0]; b[o + 1] = (byte) (evs[i][0] >> 8);
            b[o + 2] = (byte) evs[i][1]; b[o + 3] = (byte) (evs[i][1] >> 8);
            int v = evs[i][2];
            b[o + 4] = (byte) v; b[o + 5] = (byte) (v >> 8); b[o + 6] = (byte) (v >> 16); b[o + 7] = (byte) (v >> 24);
        }
        try { mouse.write(b); return true; } catch (Throwable e) { close(); return false; }
    }

    private static void close() {
        try { if (mouse != null) mouse.close(); } catch (Throwable ignored) { }
        mouse = null;
        mouseNode = null;
    }

    private static final int EV_SYN = 0, EV_KEY = 1, EV_REL = 2, REL_X = 0, REL_Y = 1, REL_WHEEL = 8, BTN_LEFT = 0x110, BTN_RIGHT = 0x111;

    static void move(int dx, int dy) {
        dx = Math.max(-400, Math.min(400, dx));
        dy = Math.max(-400, Math.min(400, dy));
        if (ev(new int[][]{{EV_REL, REL_X, dx}, {EV_REL, REL_Y, dy}, {EV_SYN, 0, 0}})) return;
        size();
        if (cx < 0) { cx = W / 2f; cy = H / 2f; }
        cx = Math.max(0, Math.min(W - 1, cx + dx * 1.6f));
        cy = Math.max(0, Math.min(H - 1, cy + dy * 1.6f));
        Remote.toApp("rcur:" + Math.round(cx) + "," + Math.round(cy));
        motion(android.view.MotionEvent.ACTION_HOVER_MOVE, android.view.InputDevice.SOURCE_MOUSE);
    }

    static void click(boolean right) {
        int btn = right ? BTN_RIGHT : BTN_LEFT;
        if (ev(new int[][]{{EV_KEY, btn, 1}, {EV_SYN, 0, 0}})) {
            try { Thread.sleep(25); } catch (Throwable ignored) { }
            ev(new int[][]{{EV_KEY, btn, 0}, {EV_SYN, 0, 0}});
            return;
        }
        if (right) { key("back"); return; }
        size();
        if (cx < 0) { cx = W / 2f; cy = H / 2f; }
        motion(android.view.MotionEvent.ACTION_DOWN, android.view.InputDevice.SOURCE_TOUCHSCREEN);
        motion(android.view.MotionEvent.ACTION_UP, android.view.InputDevice.SOURCE_TOUCHSCREEN);
    }

    static void scroll(int d) {
        d = Math.max(-10, Math.min(10, d));
        if (d == 0) return;
        if (ev(new int[][]{{EV_REL, REL_WHEEL, d}, {EV_SYN, 0, 0}})) return;
        key(d > 0 ? "up" : "down");
    }

    private static void size() {
        if (W > 0) return;
        String s = SysTune.sh("wm size");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+)x(\\d+)").matcher(s);
        String last = null;
        while (m.find()) last = m.group(0);                       // «Override size» идёт последним
        if (last != null) { String[] p = last.split("x"); W = Integer.parseInt(p[0]); H = Integer.parseInt(p[1]); }
        if (W <= 0) { W = 1920; H = 1080; }
    }

    // ---------- системный ввод ----------
    private static Object im;
    private static Method inject;

    private static boolean injectEvent(android.view.InputEvent e) {
        try {
            if (inject == null) {
                Class<?> c = Class.forName("android.hardware.input.InputManager");
                im = c.getMethod("getInstance").invoke(null);
                inject = c.getMethod("injectInputEvent", android.view.InputEvent.class, int.class);
            }
            return (Boolean) inject.invoke(im, e, 0);
        } catch (Throwable t) {
            System.out.println("mswheel: inject " + t);
            return false;
        }
    }

    private static void motion(int action, int source) {
        long now = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent e = android.view.MotionEvent.obtain(now, now, action, cx, cy, 0);
        e.setSource(source);
        injectEvent(e);
        e.recycle();
    }

    static void keyCode(int code) {
        long now = android.os.SystemClock.uptimeMillis();
        android.view.KeyEvent d = new android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, code, 0, 0, -1, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD);
        android.view.KeyEvent u = new android.view.KeyEvent(now, now + 20, android.view.KeyEvent.ACTION_UP, code, 0, 0, -1, 0, 0, android.view.InputDevice.SOURCE_KEYBOARD);
        if (!injectEvent(d) || !injectEvent(u)) SysTune.sh("input keyevent " + code);   // запасной путь
    }

    static void key(String k) {
        if (k == null) return;
        int c;
        switch (k) {
            case "up": c = 19; break;
            case "down": c = 20; break;
            case "left": c = 21; break;
            case "right": c = 22; break;
            case "ok": c = 23; break;
            case "back": c = 4; break;
            case "home": c = 3; break;
            case "play": c = 85; break;
            case "next": c = 87; break;
            case "prev": c = 88; break;
            case "ff": c = 90; break;
            case "rew": c = 89; break;
            case "mute": c = 164; break;
            case "enter": c = 66; break;
            case "del": c = 67; break;
            case "menu": c = 82; break;
            case "wake": c = 224; break;
            default:
                try { c = Integer.parseInt(k); } catch (Throwable e) { return; }
                if (c <= 0 || c > 300) return;
        }
        keyCode(c);
    }
}
