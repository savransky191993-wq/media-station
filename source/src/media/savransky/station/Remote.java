package media.savransky.station;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Пульт в телефоне. Маленький веб-сервер внутри системной службы (root): телефон открывает
 * http://адрес-приставки:8080, вводит код с экрана телевизора — и управляет курсором, кнопками,
 * громкостью и вводом текста. Только домашняя сеть, только после ввода кода.
 */
final class Remote {
    static final int[] PORTS = {8080, 8088, 8800};
    static volatile int port = 0;
    private static final File TOKENS = new File("/data/local/tmp/ms_remote");
    private static final SecureRandom RND = new SecureRandom();
    private static volatile String pin = null;
    private static volatile long pinUntil = 0;
    private static int pinTries = 0;

    static void start() {
        Thread t = new Thread(new Runnable() { public void run() {
            ServerSocket ss = null;
            for (int p : PORTS) {
                try { ss = new ServerSocket(p, 16); port = p; break; } catch (Throwable ignored) { }
            }
            if (ss == null) { System.out.println("mswheel: remote — нет свободного порта"); return; }
            System.out.println("mswheel: remote on " + port);
            while (true) {
                try {
                    final Socket s = ss.accept();
                    Thread c = new Thread(new Runnable() { public void run() { serve(s); } }, "rc");
                    c.setDaemon(true);
                    c.start();
                } catch (Throwable e) { try { Thread.sleep(200); } catch (Throwable ignored) { } }
            }
        } }, "remote");
        t.setDaemon(true);
        t.start();
    }

    // ---------- HTTP ----------
    private static void serve(Socket s) {
        try {
            InetAddress a = s.getInetAddress();
            if (!(a.isSiteLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress())) { s.close(); return; }   // только домашняя сеть
            s.setTcpNoDelay(true);
            s.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            while (true) {
                String line = readLine(in);
                if (line == null || line.length() == 0) break;
                String h;
                boolean close = false;
                while ((h = readLine(in)) != null && h.length() > 0) {
                    if (h.toLowerCase().startsWith("connection:") && h.toLowerCase().contains("close")) close = true;
                }
                String[] parts = line.split(" ");
                if (parts.length < 2) break;
                String path = parts[1], q = "";
                int qi = path.indexOf('?');
                if (qi >= 0) { q = path.substring(qi + 1); path = path.substring(0, qi); }
                if (path.equals("/api")) send(out, 200, "application/json; charset=utf-8", api(params(q)).getBytes("UTF-8"));
                else {
                    String name = path.equals("/") ? "index.html" : path.substring(1);
                    byte[] body = name.matches("[a-z0-9_.-]+") ? asset("assets/remote/" + name) : null;
                    if (body == null) send(out, 404, "text/plain", "not found".getBytes("UTF-8"));
                    else send(out, 200, mime(name), body);
                }
                if (close) break;
            }
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) return null;
        }
        if (c < 0 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    private static void send(OutputStream out, int code, String type, byte[] body) throws Exception {
        String h = "HTTP/1.1 " + code + (code == 200 ? " OK" : " Error") + "\r\nContent-Type: " + type
                + "\r\nContent-Length: " + body.length + "\r\nCache-Control: no-store\r\nConnection: keep-alive\r\n\r\n";
        out.write(h.getBytes("UTF-8"));
        out.write(body);
        out.flush();
    }

    private static String mime(String n) {
        if (n.endsWith(".html")) return "text/html; charset=utf-8";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".json") || n.endsWith(".webmanifest")) return "application/manifest+json";
        if (n.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    private static final Map<String, byte[]> CACHE = new HashMap<String, byte[]>();

    /** Файлы страницы берём прямо из APK Media Station. */
    private static synchronized byte[] asset(String name) {
        if (CACHE.containsKey(name)) return CACHE.get(name);
        String apk = "";
        for (String c : System.getProperty("java.class.path", "").split(":")) if (c.endsWith(".apk")) apk = c;
        try {
            ZipFile z = new ZipFile(apk);
            ZipEntry e = z.getEntry(name);
            if (e == null) { z.close(); return null; }
            InputStream in = z.getInputStream(e);
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            in.close();
            z.close();
            CACHE.put(name, b.toByteArray());
            return b.toByteArray();
        } catch (Throwable t) { return null; }
    }

    private static Map<String, String> params(String q) {
        Map<String, String> m = new HashMap<String, String>();
        for (String kv : q.split("&")) {
            int i = kv.indexOf('=');
            try {
                if (i > 0) m.put(kv.substring(0, i), URLDecoder.decode(kv.substring(i + 1), "UTF-8"));
                else if (kv.length() > 0) m.put(kv, "");
            } catch (Throwable ignored) { }
        }
        return m;
    }

    private static int num(Map<String, String> p, String k) {
        try { return Math.round(Float.parseFloat(p.get(k))); } catch (Throwable e) { return 0; }
    }

    // ---------- телефоны ----------
    private static String tokCache = null;
    /** Список телефонов держим в памяти — файл читаем один раз. */
    private static synchronized String tokens() {
        if (tokCache == null) {
            try {
                java.io.FileInputStream f = new java.io.FileInputStream(TOKENS);
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = f.read(buf)) > 0) b.write(buf, 0, n);
                f.close();
                tokCache = b.toString("UTF-8");
            } catch (Throwable e) { tokCache = ""; }
        }
        return tokCache;
    }

    private static boolean valid(String t) {
        if (t == null || t.length() < 16 || !t.matches("[0-9a-f]+")) return false;
        for (String l : tokens().split("\n")) if (l.startsWith(t + " ")) return true;
        return false;
    }

    static synchronized void forget() { TOKENS.delete(); tokCache = ""; }

    static int paired() {
        int n = 0;
        for (String l : tokens().split("\n")) if (l.trim().length() > 0) n++;
        return n;
    }

    private static String api(Map<String, String> p) {
        String a = p.get("a");
        if (a == null) a = "";
        if (a.equals("hello")) return "{\"ok\":true,\"paired\":" + valid(p.get("t")) + "}";
        if (a.equals("pin")) {                                  // показать код на телевизоре
            if (pin == null || System.currentTimeMillis() > pinUntil) { pin = String.valueOf(1000 + RND.nextInt(9000)); pinTries = 0; }
            pinUntil = System.currentTimeMillis() + 180000;
            toApp("rpin:" + pin);
            return "{\"ok\":true}";
        }
        if (a.equals("pair")) {
            String want = pin;
            if (want == null || System.currentTimeMillis() > pinUntil) return "{\"ok\":false,\"err\":\"Код устарел — запроси новый\"}";
            if (!want.equals(p.get("pin"))) {
                if (++pinTries >= 5) { pin = null; return "{\"ok\":false,\"err\":\"Много попыток — запроси новый код\"}"; }
                return "{\"ok\":false,\"err\":\"Неверный код\"}";
            }
            byte[] r = new byte[16];
            RND.nextBytes(r);
            StringBuilder t = new StringBuilder();
            for (byte x : r) t.append(String.format("%02x", x & 0xff));
            String name = p.get("name") == null ? "Телефон" : p.get("name").replaceAll("[\\r\\n]", " ");
            if (name.length() > 40) name = name.substring(0, 40);
            synchronized (Remote.class) {
                try {
                    FileOutputStream f = new FileOutputStream(TOKENS, true);
                    f.write((t + " " + name + "\n").getBytes("UTF-8"));
                    f.close();
                    tokCache = null;
                } catch (Throwable ignored) { }
            }
            pin = null;
            toApp("rpaired:" + name);
            return "{\"ok\":true,\"token\":\"" + t + "\"}";
        }
        if (!valid(p.get("t"))) return "{\"ok\":false,\"auth\":false}";
        if (a.equals("m")) { Inject.move(num(p, "x"), num(p, "y")); return "{\"ok\":true}"; }
        if (a.equals("c")) { Inject.click("r".equals(p.get("b"))); return "{\"ok\":true}"; }
        if (a.equals("s")) { Inject.scroll(num(p, "y")); return "{\"ok\":true}"; }
        if (a.equals("k")) { Inject.key(p.get("k")); return "{\"ok\":true}"; }
        if (a.equals("v")) { toApp("vol:" + num(p, "d")); return "{\"ok\":true}"; }
        if (a.equals("t")) {
            String v = p.get("v") == null ? "" : p.get("v");
            if (v.length() > 2000) v = v.substring(0, 2000);
            try { toApp("rtext:" + ("1".equals(p.get("enter")) ? "1" : "0") + android.util.Base64.encodeToString(v.getBytes("UTF-8"), android.util.Base64.NO_WRAP)); } catch (Throwable ignored) { }
            return "{\"ok\":true}";
        }
        if (a.equals("diag")) return "{\"ok\":true,\"text\":" + jq(SysTune.diag()) + "}";
        if (a.equals("field")) { toApp("rfield"); return "{\"ok\":true}"; }
        if (a.equals("sleep")) { SysTune.sh("input keyevent 223"); return "{\"ok\":true}"; }
        if (a.equals("wake")) { Inject.key("wake"); return "{\"ok\":true}"; }
        return "{\"ok\":false}";
    }

    private static String jq(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c == '\n') b.append("\\n");
            else if (c < 32) b.append(' ');
            else b.append(c);
        }
        return b.append('"').toString();
    }

    static void toApp(String msg) {
        try {
            DatagramSocket d = new DatagramSocket();
            byte[] b = msg.getBytes("UTF-8");
            d.send(new DatagramPacket(b, b.length, InetAddress.getByName("127.0.0.1"), WheelDaemon.PORT));
            d.close();
        } catch (Throwable ignored) { }
    }
}
