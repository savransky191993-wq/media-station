package media.savransky.station;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Простые загрузки по HTTP(S) с переходами по редиректам (GitHub отдаёт файлы через редирект). */
final class Net {
    static final String UA = "Mozilla/5.0 (X11; Linux aarch64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36 MediaStation";

    private Net() {}

    static HttpURLConnection open(String url) throws Exception {
        String u = url;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Cache-Control", "no-cache");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("redirect without location");
                u = new URL(new URL(u), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("HTTP " + code + " " + u);
            }
            return c;
        }
        throw new Exception("too many redirects");
    }

    static String text(String url) throws Exception {
        HttpURLConnection c = open(url);
        try {
            InputStream in = c.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            copy(in, b, null);
            return b.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    interface Progress { void on(long done, long total); }

    /** Скачивает во временный файл и атомарно переименовывает. */
    static File file(String url, File dst, Progress p) throws Exception {
        HttpURLConnection c = open(url);
        File tmp = new File(dst.getPath() + ".part");
        try {
            long total = c.getContentLength();
            InputStream in = c.getInputStream();
            OutputStream out = new FileOutputStream(tmp);
            try {
                copyP(in, out, total, p);
            } finally {
                out.close();
            }
        } finally {
            c.disconnect();
        }
        if (tmp.length() == 0) throw new Exception("empty file");
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) throw new Exception("rename failed");
        return dst;
    }

    static void copy(InputStream in, OutputStream out, Progress p) throws Exception {
        copyP(in, out, -1, p);
    }

    private static void copyP(InputStream in, OutputStream out, long total, Progress p) throws Exception {
        byte[] buf = new byte[64 * 1024];
        long done = 0, last = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            done += n;
            if (p != null && done - last > 256 * 1024) {
                last = done;
                p.on(done, total);
            }
        }
        if (p != null) p.on(done, total);
    }
}
