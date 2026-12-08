package media.savransky.station;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Мост между интерфейсом (JS) и Android. В JS доступен как window.Box. */
public class Box {
    private final MainActivity a;
    private final HashMap<String, String> iconCache = new HashMap<String, String>();

    Box(MainActivity a) {
        this.a = a;
    }

    // ---------- приложения ----------
    @JavascriptInterface
    public String apps() {
        PackageManager pm = a.getPackageManager();
        List<ResolveInfo> all = new ArrayList<ResolveInfo>();
        String[] cats = {Intent.CATEGORY_LAUNCHER, "android.intent.category.LEANBACK_LAUNCHER"};
        for (String cat : cats) {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(cat);
            try {
                all.addAll(pm.queryIntentActivities(i, 0));
            } catch (Exception ignored) {
            }
        }
        StringBuilder b = new StringBuilder("[");
        HashMap<String, Boolean> seen = new HashMap<String, Boolean>();
        for (ResolveInfo r : all) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(a.getPackageName()) || seen.containsKey(pkg)) continue;
            seen.put(pkg, true);
            String label;
            try {
                label = String.valueOf(r.loadLabel(pm));
            } catch (Exception e) {
                label = pkg;
            }
            boolean sys = (r.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (b.length() > 1) b.append(',');
            b.append("{\"pkg\":").append(Json.q(pkg))
             .append(",\"name\":").append(Json.q(label))
             .append(",\"sys\":").append(sys)
             .append(",\"icon\":").append(Json.q(icon(pm, r, pkg)))
             .append('}');
        }
        return b.append(']').toString();
    }

    private String icon(PackageManager pm, ResolveInfo r, String pkg) {
        String c = iconCache.get(pkg);
        if (c != null) return c;
        String out = "";
        try {
            Drawable d = r.loadIcon(pm);
            int s = 128;
            Bitmap bmp;
            if (d instanceof BitmapDrawable && ((BitmapDrawable) d).getBitmap() != null) {
                bmp = Bitmap.createScaledBitmap(((BitmapDrawable) d).getBitmap(), s, s, true);
            } else {
                bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(bmp);
                d.setBounds(0, 0, s, s);
                d.draw(cv);
            }
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            bmp.compress(Bitmap.CompressFormat.PNG, 100, o);
            out = "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable ignored) {
        }
        iconCache.put(pkg, out);
        return out;
    }

    @JavascriptInterface
    public boolean has(String pkg) {
        try {
            a.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public boolean launch(String pkg) {
        PackageManager pm = a.getPackageManager();
        Intent i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) {
            try {
                i = pm.getLeanbackLaunchIntentForPackage(pkg);
            } catch (Throwable ignored) {
            }
        }
        if (i == null) return false;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return start(i);
    }

    @JavascriptInterface
    public void appInfo(String pkg) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        start(i);
    }

    @JavascriptInterface
    public void uninstall(String pkg) {
        Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        start(i);
    }

    /** Полноэкранный плеер настроений: ids — YouTube-ролики через запятую (следующий — запасной). */
    @JavascriptInterface
    public boolean player(String ids) {
        Intent i = new Intent(a, PlayerActivity.class);
        i.putExtra("ids", ids);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return start(i);
    }

    @JavascriptInterface public String sysUi() { return Admin.sysUiState(a); }
    @JavascriptInterface public String setSysUi(boolean show) { return Admin.setSysUi(a, show); }

    // ---------- голос ----------
    @JavascriptInterface public String voiceState() { Voice.ctx = a.getApplicationContext(); return Voice.state(a); }
    @JavascriptInterface public void voiceDownload() { Voice.download(a); }
    @JavascriptInterface public String voiceBase() { return Voice.base(a); }
    @JavascriptInterface public boolean micStart() {
        if (android.os.Build.VERSION.SDK_INT >= 23 && a.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 7);
            return false;
        }
        return Voice.start();
    }
    @JavascriptInterface public void micStop() { Voice.stop(); }
    /** Проверка микрофона через Android (3 с): уровень приходит событием "mictest". */
    @JavascriptInterface public boolean micTest() { Voice.ctx = a.getApplicationContext(); return Voice.testAndroid(); }
    // системное распознавание Android
    @JavascriptInterface public String srServices() { return SysVoice.services(a); }
    @JavascriptInterface public String srCurrent() { return SysVoice.current(a); }
    @JavascriptInterface public boolean srAvailable() { return SysVoice.available(a); }
    @JavascriptInterface public boolean srMakeDefault(String pkg) { return SysVoice.makeDefault(a, pkg); }
    @JavascriptInterface public void srStart() { a.runOnUiThread(new Runnable() { public void run() { SysVoice.start(a); } }); }
    @JavascriptInterface public void srStop() { a.runOnUiThread(new Runnable() { public void run() { SysVoice.stop(); } }); }
    @JavascriptInterface public void srCancel() { a.runOnUiThread(new Runnable() { public void run() { SysVoice.cancel(); } }); }

    /** Настроение в родном плеере: spec = {"name","sound","clips":[[pexelsId,fps],...]}. */
    @JavascriptInterface
    public boolean mood(String spec) {
        Intent i = new Intent(a, MoodActivity.class);
        i.putExtra("spec", spec);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return start(i);
    }

    /** Загрузка текста через приложение (без ограничений браузера): ответ придёт событием "http" {id, ok, body}. */
    @JavascriptInterface
    public void httpGet(final String url, final String id) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String body = Net.text(url);
                    Events.emit("http", "{\"id\":" + Json.q(id) + ",\"ok\":true,\"body\":" + Json.q(body) + "}");
                } catch (Throwable t) {
                    Events.emit("http", "{\"id\":" + Json.q(id) + ",\"ok\":false,\"body\":" + Json.q(String.valueOf(t.getMessage())) + "}");
                }
            }
        }, "http").start();
    }

    // ---------- сайты ----------
    /** mode: "inside" — встроенный просмотрщик на весь экран; "browser" — установленный браузер. */
    @JavascriptInterface
    public void openUrl(String url, String mode, boolean desktop) {
        if ("browser".equals(mode)) {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            String[] prefer = {"org.mozilla.firefox", "com.android.chrome", "com.opera.browser", "com.brave.browser"};
            for (String p : prefer) {
                if (has(p)) {
                    i.setPackage(p);
                    break;
                }
            }
            if (start(i)) return;
        }
        Intent s = new Intent(a, SiteActivity.class);
        s.putExtra("url", url);
        s.putExtra("desktop", desktop);
        start(s);
    }

    // ---------- системные настройки ----------
    @JavascriptInterface
    public void settings(String which) {
        String act = Settings.ACTION_SETTINGS;
        if ("wifi".equals(which)) act = Settings.ACTION_WIFI_SETTINGS;
        else if ("bt".equals(which)) act = Settings.ACTION_BLUETOOTH_SETTINGS;
        else if ("display".equals(which)) act = Settings.ACTION_DISPLAY_SETTINGS;
        else if ("sound".equals(which)) act = Settings.ACTION_SOUND_SETTINGS;
        else if ("date".equals(which)) act = Settings.ACTION_DATE_SETTINGS;
        else if ("lang".equals(which)) act = Settings.ACTION_LOCALE_SETTINGS;
        else if ("home".equals(which)) act = Settings.ACTION_HOME_SETTINGS;
        else if ("dev".equals(which)) act = Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS;
        else if ("unknown".equals(which)) act = "android.settings.MANAGE_UNKNOWN_APP_SOURCES";
        else if ("access".equals(which)) act = Settings.ACTION_ACCESSIBILITY_SETTINGS;
        else if ("ime".equals(which)) act = Settings.ACTION_INPUT_METHOD_SETTINGS;
        if ("app".equals(which)) {                       // «О приложении» Media Station — там «Разрешить ограниченные настройки»
            Intent d = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName()));
            d.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (start(d)) return;
        }
        if ("nav".equals(which)) {                       // Система → Жесты → Навигация в системе
            String[] cls = {"com.android.settings.Settings$SystemNavigationSettingsActivity",
                    "com.android.settings.Settings$GestureNavigationSettingsActivity",
                    "com.android.settings.Settings$SystemNavigationGestureSettingsActivity"};
            for (String c : cls) {
                Intent n = new Intent();
                n.setClassName("com.android.settings", c);
                n.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (start(n)) return;
            }
        }
        Intent i = new Intent(act);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!start(i)) {
            Intent f = new Intent(Settings.ACTION_SETTINGS);
            f.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            start(f);
        }
    }

    // ---------- хранилище настроек интерфейса ----------
    @JavascriptInterface
    public String load() {
        return Updater.prefs(a).getString("store", "");
    }

    @JavascriptInterface
    public void save(String json) {
        Updater.prefs(a).edit().putString("store", json).apply();
    }

    // ---------- состояние и обновления ----------
    @JavascriptInterface
    public String info() {
        String net = "offline";
        try {
            ConnectivityManager cm = (ConnectivityManager) a.getSystemService(Activity.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getActiveNetworkInfo();
            if (ni != null && ni.isConnected()) {
                net = ni.getType() == ConnectivityManager.TYPE_WIFI ? "wifi"
                        : ni.getType() == ConnectivityManager.TYPE_ETHERNET ? "lan" : "online";
            }
        } catch (Exception ignored) {
        }
        return "{\"app\":" + Json.q(Updater.apkName(a))
                + ",\"code\":" + Updater.apkVersion(a)
                + ",\"ui\":" + Updater.uiVersion(a)
                + ",\"source\":" + Json.q(Updater.source(a))
                + ",\"apkReady\":" + Updater.apkReady(a)
                + ",\"busy\":" + Updater.busy
                + ",\"lastCheck\":" + Updater.lastCheck
                + ",\"lastError\":" + Json.q(Updater.lastError)
                + ",\"net\":" + Json.q(net)
                + ",\"android\":" + Json.q(android.os.Build.VERSION.RELEASE)
                + ",\"model\":" + Json.q(android.os.Build.MODEL)
                + "}";
    }

    @JavascriptInterface
    public void setSource(String url) {
        Updater.prefs(a).edit().putString("source", url == null ? "" : url.trim()).apply();
    }

    @JavascriptInterface
    public void checkUpdates() {
        Updater.checkAsync(a, true);
    }

    @JavascriptInterface
    public void installUpdate() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                Installer.install(a, Updater.updateApk(a));
            }
        }).start();
    }

    @JavascriptInterface
    public void installFrom(String spec, String title) {
        Updater.installFromAsync(a, spec, title);
    }

    @JavascriptInterface
    public boolean root() {
        return Installer.hasRoot();
    }

    @JavascriptInterface
    public void reload() {
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                a.loadUi();
            }
        });
    }

    /** Вернуть встроенный интерфейс (если скачанный оказался сломанным). */
    @JavascriptInterface
    public void resetUi() {
        Updater.uiFile(a).delete();
        Updater.prefs(a).edit().putInt("ui_ver", 0).apply();
        reload();
    }

    @JavascriptInterface
    public void toast(final String msg) {
        a.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                android.widget.Toast.makeText(a, msg, android.widget.Toast.LENGTH_SHORT).show();
            }
        });
    }

    // ---------- свои системные настройки (версия моста 2) ----------
    @JavascriptInterface public int caps() { return 14; }
    @JavascriptInterface public void sfx(String w) { Sfx.play(w); }
    @JavascriptInterface public void setSfx(boolean on) { Updater.prefs(a).edit().putBoolean("sfx", on).apply(); }
    @JavascriptInterface public boolean ring() { return VolumeService.ringPref(a); }
    @JavascriptInterface public void setRing(boolean on) { Updater.prefs(a).edit().putBoolean("ring", on).apply(); }

    /** Команда системной службе (root). */
    @JavascriptInterface public void sys(String cmd) { if (cmd != null && cmd.length() < 200) Power.daemon(cmd); }

    /** Вопрос системной службе: ответ придёт событием "sysq" {id, ok, body}. */
    @JavascriptInterface public void sysAsk(final String q, final String id) {
        new Thread(new Runnable() { @Override public void run() {
            String body = null;
            try {
                java.net.DatagramSocket d = new java.net.DatagramSocket();
                d.setSoTimeout(5000);
                byte[] b = q.getBytes("UTF-8");
                d.send(new java.net.DatagramPacket(b, b.length, java.net.InetAddress.getByName("127.0.0.1"), WheelDaemon.CMD_PORT));
                byte[] r = new byte[65535];
                java.net.DatagramPacket p = new java.net.DatagramPacket(r, r.length);
                d.receive(p);
                body = new String(p.getData(), 0, p.getLength(), "UTF-8");
                d.close();
            } catch (Throwable ignored) { }
            Events.emit("sysq", "{\"id\":" + Json.q(id) + ",\"ok\":" + (body != null) + ",\"body\":" + Json.q(body == null ? "" : body) + "}");
        } }, "sysq").start();
    }

    /** Установленные клавиатуры: id|название по строке; первой — текущая. */
    @JavascriptInterface public String imes() {
        StringBuilder b = new StringBuilder();
        try {
            String cur = android.provider.Settings.Secure.getString(a.getContentResolver(), android.provider.Settings.Secure.DEFAULT_INPUT_METHOD);
            b.append(cur == null ? "" : cur).append('\n');
            b.append("#show|").append(android.provider.Settings.Secure.getInt(a.getContentResolver(), "show_ime_with_hard_keyboard", 0)).append('|')
             .append(a.getResources().getConfiguration().keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS).append('\n');
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            for (android.view.inputmethod.InputMethodInfo i : im.getInputMethodList())
                b.append(i.getId()).append('|').append(i.loadLabel(a.getPackageManager())).append('\n');
        } catch (Throwable ignored) { }
        return b.toString();
    }
    /** Открыть ссылку в подходящем приложении (YouTube-ссылки — в SmartTube, если он есть). */
    @JavascriptInterface public boolean view(String url, String pkgs) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (pkgs != null) for (String p : pkgs.split(",")) { if (p.length() > 0 && has(p)) { i.setPackage(p); break; } }
        return start(i);
    }
    // ---- режим «система» и громкость поверх приложений ----
    @JavascriptInterface public boolean owner() { return Admin.isOwner(a); }
    @JavascriptInterface public boolean ownerLeave() { return Admin.leave(a); }
    @JavascriptInterface public boolean secure() { return Admin.canSecure(a); }
    @JavascriptInterface public boolean gvolService() { return VolumeService.isOn(a); }
    @JavascriptInterface public boolean gvolEnable() {
        if (VolumeService.ensureEnabled(a)) return true;
        Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        start(i);
        return false;
    }
    @JavascriptInterface public boolean gvol() { return VolumeService.enabledPref(a); }
    @JavascriptInterface public void setGvol(boolean on) { Updater.prefs(a).edit().putBoolean("gvol", on).apply(); }
    static boolean cold = true;
    /** true только при первом запуске оболочки после включения — для заставки. */
    @JavascriptInterface public boolean coldStart() { boolean c = cold; cold = false; return c; }
    @JavascriptInterface public String mode() { return Updater.prefs(a).getString("mode", ""); }
    @JavascriptInterface public void setMode(String m) {
        Updater.prefs(a).edit().putString("mode", m == null ? "" : m).apply();
        a.runOnUiThread(new Runnable() { @Override public void run() { SysCtl.applyMode(a); } });
    }
    @JavascriptInterface public String wifiInfo() { return SysCtl.wifiInfo(a); }
    @JavascriptInterface public String wifiList() { return SysCtl.wifiList(a); }
    @JavascriptInterface public void wifiEnable(boolean on) { SysCtl.wifiEnable(a, on); }
    @JavascriptInterface public void wifiScan() { SysCtl.wifiScan(a); }
    @JavascriptInterface public boolean wifiConnect(String ssid, String pass, String sec) { return SysCtl.wifiConnect(a, ssid, pass, sec); }
    @JavascriptInterface public boolean wifiForget(String ssid) { return SysCtl.wifiForget(a, ssid); }
    @JavascriptInterface public void askLocation() { SysCtl.askLocation(a); }
    @JavascriptInterface public boolean enableLocation() { return SysCtl.enableLocation(a); }
    @JavascriptInterface public String btInfo() { return SysCtl.btInfo(a); }
    @JavascriptInterface public void btEnable(boolean on) { SysCtl.btEnable(on); }
    @JavascriptInterface public void btScan() { SysCtl.btScan(); }
    @JavascriptInterface public boolean btPair(String addr) { return SysCtl.btPair(addr); }
    @JavascriptInterface public boolean btUnpair(String addr) { return SysCtl.btUnpair(addr); }
    @JavascriptInterface public boolean btConnect(String addr) { return SysCtl.btConnect(addr); }
    @JavascriptInterface public boolean btDisconnect(String addr) { return SysCtl.btDisconnect(addr); }
    @JavascriptInterface public String volume() { return SysCtl.volume(a); }
    @JavascriptInterface public void setVolume(int v) { SysCtl.setVolume(a, v); }
    @JavascriptInterface public void toggleMute() { SysCtl.toggleMute(a); }
    @JavascriptInterface public void setVolumeQuiet(int v) { SysCtl.setVolumeQuiet(a, v); }
    @JavascriptInterface public String display() { return SysCtl.display(a); }
    @JavascriptInterface public boolean setTimeout(int ms) { return SysCtl.setTimeout(a, ms); }
    @JavascriptInterface public String device() { return SysCtl.device(a); }
    @JavascriptInterface public boolean power(String what) { return Power.act(a, "off".equals(what) ? "off" : what); }
    @JavascriptInterface public String powerState() {
        android.content.SharedPreferences p = Updater.prefs(a);
        return "{\"timerLeft\":" + Power.timerLeft(a) + ",\"timerAction\":" + Json.q(p.getString("timer_action", "sleep")) + ",\"idleMin\":" + p.getInt("idle_min", 0)
                + ",\"tvOff\":" + p.getBoolean("tv_off", false) + ",\"daemon\":" + WheelDaemonSeen.alive() + "}";
    }
    @JavascriptInterface public void sleepTimer(int min) { Power.timer(a, min); }
    @JavascriptInterface public void setTimerAction(String w) { Updater.prefs(a).edit().putString("timer_action", w).apply(); }
    @JavascriptInterface public void setIdleSleep(int min) { Updater.prefs(a).edit().putInt("idle_min", min).apply(); }
    @JavascriptInterface public void setTvOff(boolean on) { Power.tvOff(a, on); }
    @JavascriptInterface public boolean voiceOn() { return Updater.prefs(a).getBoolean("voice_on", false); }
    @JavascriptInterface public void setVoiceOn(boolean on) { Updater.prefs(a).edit().putBoolean("voice_on", on).apply(); if (!on) { Voice.stop(); SysVoice.cancel(); } }

    private boolean start(Intent i) {
        try {
            a.startActivity(i);
            return true;
        } catch (ActivityNotFoundException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }
}
