package media.savransky.station;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.regex.Pattern;

/**
 * Обновления «по воздуху» из репозитория:
 *   <source>/version.json  — {"ui": 3, "apk": 2, "apk_file": "app/media-station.apk", "notes": "..."}
 *   <source>/ui/index.html — интерфейс (обновляется сам, без установки)
 *   <source>/<apk_file>    — новое приложение (ставится одним нажатием или тихо через root)
 */
final class Updater {
    private Updater() {}

    /** Адрес по умолчанию; можно поменять из интерфейса («Обновления → Источник»). */
    static final String DEFAULT_SOURCE = "https://raw.githubusercontent.com/savransky191993-wq/media-station/main/";

    static volatile boolean busy = false;
    static volatile boolean uiChanged = false;
    static volatile String lastError = "";
    static volatile long lastCheck = 0;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("box", Context.MODE_PRIVATE);
    }

    static String source(Context c) {
        String s = prefs(c).getString("source", DEFAULT_SOURCE);
        if (s == null) s = "";
        s = s.trim();
        if (s.length() > 0 && !s.endsWith("/")) s += "/";
        return s;
    }

    static int uiVersion(Context c) {
        return prefs(c).getInt("ui_ver", 0);
    }

    static int apkVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    static String apkName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    static File uiFile(Context c) {
        return new File(new File(c.getFilesDir(), "ui"), "index.html");
    }

    static File updateApk(Context c) {
        return new File(c.getFilesDir(), "update.apk");
    }

    static void checkAsync(final Context ctx, final boolean manual) {
        if (busy) return;
        busy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    check(ctx.getApplicationContext(), manual);
                } finally {
                    busy = false;
                }
            }
        }, "updater").start();
    }

    private static void check(Context ctx, boolean manual) {
        String src = source(ctx);
        if (src.length() == 0) {
            Events.emit("update", "{\"state\":\"nosource\",\"manual\":" + manual + "}");
            return;
        }
        Events.emit("update", "{\"state\":\"checking\",\"manual\":" + manual + "}");
        try {
            JSONObject v = new JSONObject(Net.text(src + "version.json?t=" + System.currentTimeMillis()));
            lastCheck = System.currentTimeMillis();
            lastError = "";
            int ui = v.optInt("ui", 0);
            int apk = v.optInt("apk", 0);
            String notes = v.optString("notes", "");
            boolean any = false;

            if (ui > uiVersion(ctx)) {
                File dst = uiFile(ctx);
                dst.getParentFile().mkdirs();
                File tmp = new File(dst.getParentFile(), "index.tmp");
                Net.file(src + v.optString("ui_file", "ui/index.html") + "?v=" + ui, tmp, null);
                int got = metaVer(new java.io.FileInputStream(tmp));
                if (got < ui) {                       // кэш GitHub отдал старый файл — не принимаем, попробуем позже
                    tmp.delete();
                    throw new Exception("GitHub ещё раздаёт прошлую версию — проверь снова через 5 минут");
                }
                if (!tmp.renameTo(dst)) throw new Exception("не удалось сохранить интерфейс");
                prefs(ctx).edit().putInt("ui_ver", ui).apply();
                uiChanged = true;
                any = true;
                Events.emit("update", "{\"state\":\"ui\",\"ver\":" + ui + ",\"notes\":" + Json.q(notes) + "}");
            }

            if (apk > apkVersion(ctx)) {
                any = true;
                File f = updateApk(ctx);
                String apkFile = v.optString("apk_file", "app/media-station.apk");
                if (apkFile.endsWith(".b64")) {
                    // приложение лежит в репозитории текстом (base64) — расшифровываем
                    File b64 = new File(ctx.getFilesDir(), "update.b64");
                    Net.file(src + apkFile + "?v=" + apk, b64, null);
                    java.io.InputStream in = new android.util.Base64InputStream(new java.io.FileInputStream(b64), android.util.Base64.DEFAULT);
                    java.io.OutputStream out = new java.io.FileOutputStream(f);
                    try { Net.copy(in, out, null); } finally { in.close(); out.close(); }
                    b64.delete();
                } else {
                    Net.file(src + apkFile + "?v=" + apk, f, null);
                }
                if (f.length() < 10000) throw new Exception("файл обновления повреждён");
                android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageArchiveInfo(f.getAbsolutePath(), 0);
                if (pi == null) throw new Exception("файл обновления повреждён");
                if (pi.versionCode < apk) { f.delete(); throw new Exception("GitHub ещё раздаёт прошлую версию — проверь снова через 5 минут"); }
                prefs(ctx).edit().putInt("apk_ready", apk).putString("apk_notes", notes).apply();
                if (Installer.silent(f)) {
                    Installer.report(ctx, true, ctx.getPackageName(), "silent");
                } else if (Admin.isOwner(ctx)) {
                    Installer.install(ctx, f);              // режим «система»: Android ставит без подтверждения
                } else {
                    Events.emit("update", "{\"state\":\"apk\",\"ver\":" + apk + ",\"notes\":" + Json.q(notes) + "}");
                }
            }
            if (!any) Events.emit("update", "{\"state\":\"latest\",\"manual\":" + manual + "}");
        } catch (Throwable t) {
            lastError = String.valueOf(t.getMessage());
            Events.emit("update", "{\"state\":\"error\",\"msg\":" + Json.q(lastError) + ",\"manual\":" + manual + "}");
        }
    }

    static boolean apkReady(Context ctx) {
        int r = prefs(ctx).getInt("apk_ready", 0);
        return r > apkVersion(ctx) && updateApk(ctx).exists();
    }

    /** Скачать и установить любое приложение: прямая ссылка на .apk, github:владелец/репо[:шаблон] или codeberg:владелец/репо. */
    static void installFromAsync(final Context ctx, final String spec, final String title) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String url = resolve(spec);
                    File dir = new File(ctx.getFilesDir(), "dl");
                    dir.mkdirs();
                    String name = url.replaceAll("[?#].*$", "");
                    name = name.substring(name.lastIndexOf('/') + 1);
                    if (!name.endsWith(".apk")) name = "app.apk";
                    final String nm = title == null ? name : title;
                    File f = Net.file(url, new File(dir, name), new Net.Progress() {
                        @Override
                        public void on(long done, long total) {
                            Events.emit("download", "{\"title\":" + Json.q(nm) + ",\"done\":" + done + ",\"total\":" + total + "}");
                        }
                    });
                    Installer.install(ctx, f);
                } catch (Throwable t) {
                    Events.emit("install", "{\"stage\":\"done\",\"ok\":false,\"msg\":" + Json.q(String.valueOf(t.getMessage())) + "}");
                }
            }
        }, "download").start();
    }

    static String resolve(String spec) throws Exception {
        if (spec.startsWith("fdroid:")) {                 // fdroid:пакет — свежая версия для arm64 из F-Droid
            String pkg = spec.substring(7);
            JSONObject j = new JSONObject(Net.text("https://f-droid.org/api/v1/packages/" + pkg));
            JSONArray ps = j.getJSONArray("packages");
            long best = -1, any = -1;
            for (int i = 0; i < ps.length(); i++) {
                long vc = ps.getJSONObject(i).optLong("versionCode", 0);
                if (vc > any) any = vc;
                if (vc % 10 == 2 && vc > best) best = vc;      // у многих приложений F-Droid код *2 — сборка arm64-v8a
            }
            long vc = best > 0 ? best : (j.optLong("suggestedVersionCode", 0) > 0 ? j.optLong("suggestedVersionCode", 0) : any);
            return "https://f-droid.org/repo/" + pkg + "_" + vc + ".apk";
        }
        boolean gh = spec.startsWith("github:"), cb = spec.startsWith("codeberg:");
        if (!gh && !cb) return spec;
        String rest = spec.substring(gh ? 7 : 9);
        String pat = null;
        int colon = rest.indexOf(':');
        if (colon > 0) {
            pat = rest.substring(colon + 1);
            rest = rest.substring(0, colon);
        }
        JSONObject rel = new JSONObject(Net.text((gh ? "https://api.github.com/repos/" : "https://codeberg.org/api/v1/repos/") + rest + "/releases/latest"));
        JSONArray assets = rel.getJSONArray("assets");
        Pattern p = pat == null ? null : Pattern.compile(pat, Pattern.CASE_INSENSITIVE);
        String best = null;
        int bestScore = -1;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.getJSONObject(i);
            String n = a.optString("name", "").toLowerCase();
            if (!n.endsWith(".apk")) continue;
            if (p != null && !p.matcher(n).find()) continue;
            int score = 1;
            if (n.contains("arm64") || n.contains("arm64-v8a")) score = 4;
            else if (n.contains("universal")) score = 3;
            else if (n.contains("armeabi") || n.contains("x86")) score = 0;
            if (score > bestScore) {
                bestScore = score;
                best = a.optString("browser_download_url");
            }
        }
        if (best == null) throw new Exception("В релизе " + rest + " нет подходящего .apk");
        return best;
    }

    /** Номер версии интерфейса из <meta name="ui-ver" content="N"> в начале файла (0 — нет). */
    static int metaVer(java.io.InputStream in) {
        try {
            byte[] b = new byte[4096];
            int n = 0, r;
            while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
            String h = new String(b, 0, n, "UTF-8");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("name=\"ui-ver\" content=\"(\\d+)\"").matcher(h);
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (Exception e) {
            return 0;
        } finally {
            try { in.close(); } catch (Exception ignored) { }
        }
    }
}
