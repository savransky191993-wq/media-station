package media.savransky.station;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Установка APK: сначала тихо через root (если система его даёт),
 * иначе — штатно через PackageInstaller с одним системным подтверждением.
 */
final class Installer {
    private Installer() {}

    private static Boolean suCache = null;
    static String suPath = "su";

    static synchronized boolean hasRoot() {
        if (suCache != null) return suCache;
        boolean ok = false;
        String su = "su";
        for (String path : new String[]{"/system/xbin/su", "/system/bin/su", "/sbin/su", "/debug_ramdisk/su", "/data/adb/magisk/su"}) {
            if (new File(path).exists()) { su = path; break; }
        }
        suPath = su;
        try {
            Process p = Runtime.getRuntime().exec(new String[]{su, "-c", "id"});
            InputStream in = p.getInputStream();
            byte[] b = new byte[256];
            int n = in.read(b);
            p.waitFor();
            ok = p.exitValue() == 0 && n > 0 && new String(b, 0, n).contains("uid=0");
        } catch (Throwable ignored) {
        }
        suCache = ok;
        return ok;
    }

    static boolean silent(File apk) {
        if (!hasRoot()) return false;
        try {
            // pm читает файл от root: кладём копию в /data/local/tmp, чтобы не было проблем с правами
            String tmp = "/data/local/tmp/station_install.apk";
            String cmd = "cat '" + apk.getAbsolutePath() + "' > " + tmp + " && chmod 644 " + tmp
                    + " && pm install -r " + tmp + "; r=$?; rm -f " + tmp + "; exit $r";
            Process p = Runtime.getRuntime().exec(new String[]{Installer.suPath, "-c", cmd});
            p.waitFor();
            return p.exitValue() == 0;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Выполняется в фоновом потоке. */
    static void install(Context ctx, File apk) {
        Events.emit("install", "{\"stage\":\"start\",\"file\":" + Json.q(apk.getName()) + "}");
        if (silent(apk)) {
            report(ctx, true, null, "silent");
            return;
        }
        try {
            PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setSize(apk.length());
            int id = pi.createSession(params);
            PackageInstaller.Session s = pi.openSession(id);
            InputStream in = new FileInputStream(apk);
            OutputStream out = s.openWrite("base.apk", 0, apk.length());
            try {
                Net.copy(in, out, null);
                s.fsync(out);
            } finally {
                in.close();
                out.close();
            }
            Intent i = new Intent(ctx, InstallReceiver.class);
            PendingIntent pend = PendingIntent.getBroadcast(ctx, id, i, PendingIntent.FLAG_UPDATE_CURRENT);
            s.commit(pend.getIntentSender());
            s.close();
        } catch (Throwable t) {
            // Последний вариант — классическое окно установщика
            try {
                Intent v = new Intent(Intent.ACTION_VIEW);
                v.setDataAndType(Uri.fromFile(apk), "application/vnd.android.package-archive");
                v.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                apk.setReadable(true, false);
                ctx.startActivity(v);
            } catch (Throwable t2) {
                report(ctx, false, null, String.valueOf(t2.getMessage()));
            }
        }
    }

    static void report(Context ctx, boolean ok, String pkg, String msg) {
        Events.emit("install", "{\"stage\":\"done\",\"ok\":" + ok + ",\"pkg\":" + Json.q(pkg)
                + ",\"msg\":" + Json.q(msg) + "}");
    }
}
