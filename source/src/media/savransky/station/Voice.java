package media.savransky.station;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Голосовое управление: запись с микрофона платы (16 кГц, моно) и маленький локальный веб-сервер,
 * который отдаёт интерфейсу распознаватель Vosk и русскую модель. Распознавание идёт на приставке, без интернета.
 */
final class Voice {
    static final String MODEL_URL = Updater.DEFAULT_SOURCE + "voice/vosk-model-small-ru-0.4.tar.gz";
    private static volatile AudioRecord rec;
    private static volatile boolean recording = false;
    private static ServerSocket server;
    private static int port = 0;
    private static volatile boolean downloading = false;
    private static java.io.RandomAccessFile wav;          // последняя фраза — для проверки, что слышит приставка
    static Context ctx;

    static File modelFile(Context c) {
        File d = new File(c.getFilesDir(), "voice");
        d.mkdirs();
        return new File(d, "model.tar.gz");
    }

    static String state(Context c) {
        if (downloading) return "downloading";
        File f = modelFile(c);
        return f.exists() && f.length() > 1000000 ? "ready" : "none";
    }

    /** Скачать модель (~40 МБ) — один раз. Прогресс приходит событием "voicedl". */
    static void download(final Context c) {
        if (downloading) return;
        downloading = true;
        new Thread(new Runnable() {
            public void run() {
                File dst = modelFile(c), part = new File(dst.getPath() + ".part");
                try {
                    Net.file(MODEL_URL, part, new Net.Progress() {
                        long last = 0;
                        public void on(long done, long total) {
                            long now = System.currentTimeMillis();
                            if (now - last < 400) return;
                            last = now;
                            Events.emit("voicedl", "{\"done\":" + done + ",\"total\":" + total + "}");
                        }
                    });
                    if (part.length() < 1000000) throw new Exception("файл модели повреждён");
                    dst.delete();
                    part.renameTo(dst);
                    downloading = false;
                    Events.emit("voicedl", "{\"ok\":true}");
                } catch (Throwable t) {
                    part.delete();
                    downloading = false;
                    Events.emit("voicedl", "{\"ok\":false,\"msg\":" + Json.q(String.valueOf(t.getMessage())) + "}");
                }
            }
        }, "voice-dl").start();
    }

    // ---------- локальный сервер: /vosk.js (из приложения) и /model.tar.gz ----------
    static synchronized String base(final Context c) {
        if (server == null) {
            try {
                server = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
                port = server.getLocalPort();
                Thread t = new Thread(new Runnable() {
                    public void run() {
                        while (true) {
                            try {
                                final Socket s = server.accept();
                                new Thread(new Runnable() { public void run() { serve(c, s); } }, "voice-http").start();
                            } catch (Throwable e) {
                                return;
                            }
                        }
                    }
                }, "voice-server");
                t.setDaemon(true);
                t.start();
            } catch (Throwable e) {
                return "";
            }
        }
        return "http://127.0.0.1:" + port + "/";
    }

    private static void serve(Context c, Socket s) {
        try {
            InputStream in = s.getInputStream();
            StringBuilder head = new StringBuilder();
            int b;
            while ((b = in.read()) >= 0) {
                head.append((char) b);
                if (head.length() > 4 && head.substring(head.length() - 4).equals("\r\n\r\n")) break;
                if (head.length() > 8192) break;
            }
            String line = head.toString().split("\r\n")[0];
            String path = line.split(" ").length > 1 ? line.split(" ")[1] : "/";
            boolean options = line.startsWith("OPTIONS");
            OutputStream out = s.getOutputStream();
            String cors = "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: *\r\n";
            if (options) {
                out.write(("HTTP/1.1 204 No Content\r\n" + cors + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
                out.close();
                return;
            }
            InputStream body = null;
            long len = -1;
            String type = "application/octet-stream";
            if (path.startsWith("/vosk.js")) {
                body = c.getAssets().open("vosk/vosk.js");
                len = -1;
                type = "application/javascript";
            } else if (path.startsWith("/model.tar.gz")) {
                File f = modelFile(c);
                if (f.exists()) { body = new FileInputStream(f); len = f.length(); type = "application/gzip"; }
            }
            if (body == null) {
                out.write(("HTTP/1.1 404 Not Found\r\n" + cors + "Content-Length: 0\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
                out.close();
                return;
            }
            out.write(("HTTP/1.1 200 OK\r\n" + cors + "Content-Type: " + type + "\r\n"
                    + (len >= 0 ? "Content-Length: " + len + "\r\n" : "") + "Connection: close\r\n\r\n").getBytes("UTF-8"));
            byte[] buf = new byte[65536];
            int n;
            while ((n = body.read(buf)) > 0) out.write(buf, 0, n);
            body.close();
            out.close();
        } catch (Throwable ignored) {
        } finally {
            try { s.close(); } catch (Throwable ignored) { }
        }
    }

    // ---------- микрофон ----------
    /** Запись 16 кГц моно; каждые ~100 мс кусок уходит в интерфейс событием "mic" {d: base64 int16, lv: 0..100}. */
    private static volatile java.net.DatagramSocket micSock;

    private static void daemonCmd(String c) {
        try {
            java.net.DatagramSocket d = new java.net.DatagramSocket();
            byte[] b = c.getBytes("UTF-8");
            d.send(new java.net.DatagramPacket(b, b.length, InetAddress.getByName("127.0.0.1"), WheelDaemon.CMD_PORT));
            d.close();
        } catch (Throwable ignored) { }
    }

    /** Звук от системной службы (микрофон платы напрямую): у этой прошивки Android отдаёт с микрофона помехи. */
    private static boolean startDaemon() {
        try {
            if (micSock == null) micSock = new java.net.DatagramSocket(WheelDaemon.MIC_PORT, InetAddress.getByName("127.0.0.1"));
        } catch (Throwable e) { return false; }
        recording = true;
        openWav();
        Thread t = new Thread(new Runnable() {
            public void run() {
                byte[] b = new byte[4096];
                long keep = 0;
                while (recording) {
                    try {
                        if (System.currentTimeMillis() - keep > 10000) { daemonCmd("mic1"); keep = System.currentTimeMillis(); }   // продлеваем
                        java.net.DatagramPacket p = new java.net.DatagramPacket(b, b.length);
                        micSock.setSoTimeout(500);
                        micSock.receive(p);
                        if (recording) chunk(p.getData(), p.getLength());
                    } catch (java.net.SocketTimeoutException ignored) {
                    } catch (Throwable e) { break; }
                }
            }
        }, "mic-daemon");
        t.start();
        return true;
    }

    private static void openWav() {
        try {
            if (ctx != null) {
                File f = new File(modelFile(ctx).getParentFile(), "last.wav");
                wav = new java.io.RandomAccessFile(f, "rw");
                wav.setLength(0);
                wav.write(new byte[44]);
            }
        } catch (Throwable ignored) { wav = null; }
    }

    /** Кусок звука 16 кГц моно → в интерфейс (с автоусилением для тихого микрофона). */
    private static float gain = 1f;
    private static void chunk(byte[] bytes, int len) {
        int n = len / 2, peak = 0;
        for (int i = 0; i < n; i++) { int v = Math.abs((short) ((bytes[2 * i] & 0xff) | (bytes[2 * i + 1] << 8))); if (v > peak) peak = v; }
        // тихий микрофон платы: подтягиваем речь к нормальной громкости (до ×30), фоновый шум не раздуваем
        if (peak > 40) { float want = Math.min(40f, 14000f / peak); gain = want < gain ? want : gain * 0.7f + want * 0.3f; }
        byte[] o = new byte[len];
        for (int i = 0; i < n; i++) {
            int v = (int) ((short) ((bytes[2 * i] & 0xff) | (bytes[2 * i + 1] << 8)) * gain);
            v = Math.max(-32768, Math.min(32767, v));
            o[2 * i] = (byte) v; o[2 * i + 1] = (byte) (v >> 8);
        }
        try { if (wav != null) wav.write(o, 0, len); } catch (Throwable ignored) { }
        String b64 = Base64.encodeToString(o, 0, len, Base64.NO_WRAP);
        Events.emit("mic", "{\"d\":\"" + b64 + "\",\"lv\":" + Math.min(100, (int) (peak * gain) * 100 / 16000) + "}");
    }

    /** 3 секунды через Android (AudioRecord) — проверить, нормально ли Android слышит микрофон платы. */
    static synchronized boolean testAndroid() {
        if (recording) return false;
        final AudioRecord r;
        try {
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            r = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 16000));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { r.release(); return false; }
            r.startRecording();
        } catch (Throwable t) { return false; }
        recording = true;
        openWav();
        new Thread(new Runnable() {
            public void run() {
                short[] pcm = new short[1600];
                byte[] bytes = new byte[3200];
                int maxPeak = 0; double sum = 0; long cnt = 0; int zero = 0;
                for (int k = 0; k < 30; k++) {
                    int n = r.read(pcm, 0, pcm.length);
                    if (n <= 0) continue;
                    int peak = 0;
                    for (int i = 0; i < n; i++) {
                        int v = pcm[i]; bytes[2 * i] = (byte) v; bytes[2 * i + 1] = (byte) (v >> 8);
                        int a = Math.abs(v); if (a > peak) peak = a; sum += (double) v * v; cnt++;
                        if (v == 0) zero++;
                    }
                    try { if (wav != null) wav.write(bytes, 0, 2 * n); } catch (Throwable ignored) { }
                    if (peak > maxPeak) maxPeak = peak;
                    Events.emit("mictest", "{\"lv\":" + Math.min(100, peak * 100 / 8000) + "}");
                }
                try { r.stop(); } catch (Throwable ignored) { }
                r.release();
                recording = false;
                closeWav();
                int rms = cnt > 0 ? (int) Math.sqrt(sum / cnt) : 0;
                Events.emit("mictest", "{\"done\":true,\"peak\":" + maxPeak + ",\"rms\":" + rms + ",\"zero\":" + (cnt > 0 ? zero * 100 / cnt : 100) + "}");
            }
        }, "mictest").start();
        return true;
    }

    private static void closeWav() {
        try {
            if (wav != null) {
                long len = wav.length() - 44;
                java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                h.put("RIFF".getBytes()).putInt((int) (len + 36)).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                        .putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt((int) len);
                wav.seek(0);
                wav.write(h.array());
                wav.close();
            }
        } catch (Throwable ignored) { }
        wav = null;
    }

    static synchronized boolean start() {
        if (recording) return true;
        if (WheelDaemonSeen.alive()) { gain = 6f; return startDaemon(); }
        try {
            int min = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.MIC, 16000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 16000));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { r.release(); return false; }
            r.startRecording();
            rec = r;
            recording = true;
            try {
                if (ctx != null) {
                    File f = new File(modelFile(ctx).getParentFile(), "last.wav");
                    wav = new java.io.RandomAccessFile(f, "rw");
                    wav.setLength(0);
                    wav.write(new byte[44]);
                }
            } catch (Throwable ignored) { wav = null; }
        } catch (Throwable t) {
            return false;
        }
        Thread t = new Thread(new Runnable() {
            public void run() {
                short[] pcm = new short[1600];
                byte[] bytes = new byte[3200];
                while (recording && rec != null) {
                    int n = rec.read(pcm, 0, pcm.length);
                    if (n <= 0) continue;
                    int peak = 0;
                    for (int i = 0; i < n; i++) {
                        int v = pcm[i];
                        bytes[2 * i] = (byte) v;
                        bytes[2 * i + 1] = (byte) (v >> 8);
                        int a = Math.abs(v);
                        if (a > peak) peak = a;
                    }
                    try { if (wav != null) wav.write(bytes, 0, 2 * n); } catch (Throwable ignored) { }
                    String b64 = Base64.encodeToString(bytes, 0, 2 * n, Base64.NO_WRAP);
                    Events.emit("mic", "{\"d\":\"" + b64 + "\",\"lv\":" + Math.min(100, peak * 100 / 12000) + "}");
                }
            }
        }, "mic");
        t.setPriority(Thread.MAX_PRIORITY);
        t.start();
        return true;
    }

    static synchronized void stop() {
        boolean was = recording;
        recording = false;
        if (was && WheelDaemonSeen.alive()) daemonCmd("mic0");
        try {
            if (wav != null) {
                long len = wav.length() - 44;
                java.nio.ByteBuffer h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                h.put("RIFF".getBytes()).putInt((int) (len + 36)).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                        .putInt(16000).putInt(32000).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt((int) len);
                wav.seek(0);
                wav.write(h.array());
                wav.close();
            }
        } catch (Throwable ignored) { }
        wav = null;
        AudioRecord r = rec;
        rec = null;
        if (r != null) {
            try { r.stop(); } catch (Throwable ignored) { }
            r.release();
        }
    }
}
