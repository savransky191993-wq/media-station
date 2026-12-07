package media.savransky.station;

import android.app.Activity;
import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.wifi.ScanResult;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.reflect.Method;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

/** Системные настройки в нашем интерфейсе: Wi-Fi, Bluetooth, звук, экран, сведения об устройстве. */
final class SysCtl {
    private SysCtl() {}

    static final int PERM_REQ = 77;
    private static String pendingSsid = null;

    // ======================= разрешения =======================
    static boolean hasLocation(Context c) {
        return Build.VERSION.SDK_INT < 23
                || c.checkSelfPermission("android.permission.ACCESS_FINE_LOCATION") == PackageManager.PERMISSION_GRANTED;
    }

    static boolean locationOn(Context c) {
        try {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            return lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        } catch (Throwable t) {
            return true;
        }
    }

    static void askLocation(Activity a) {
        if (Build.VERSION.SDK_INT >= 23 && !hasLocation(a)) {
            a.requestPermissions(new String[]{"android.permission.ACCESS_FINE_LOCATION",
                    "android.permission.ACCESS_COARSE_LOCATION"}, PERM_REQ);
        }
    }

    /** Без «местоположения» Android не отдаёт список сетей и устройств. С root включаем сами. */
    static boolean enableLocation(Activity a) {
        if (locationOn(a)) return true;
        if (Installer.hasRoot()) {
            Root.run("cmd location set-location-enabled true; settings put secure location_mode 3");
            if (locationOn(a)) return true;
        }
        try {
            Intent i = new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(i);
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ======================= Wi-Fi =======================
    static WifiManager wifi(Context c) {
        return (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
    }

    static String unq(String s) {
        if (s == null) return "";
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) return s.substring(1, s.length() - 1);
        return s;
    }

    static String ip(int a) {
        return (a & 0xff) + "." + ((a >> 8) & 0xff) + "." + ((a >> 16) & 0xff) + "." + ((a >> 24) & 0xff);
    }

    static String wifiInfo(Context c) {
        WifiManager w = wifi(c);
        StringBuilder b = new StringBuilder("{");
        b.append("\"enabled\":").append(w.isWifiEnabled());
        b.append(",\"perm\":").append(hasLocation(c));
        b.append(",\"location\":").append(locationOn(c));
        WifiInfo i = w.getConnectionInfo();
        boolean conn = i != null && i.getNetworkId() != -1 && i.getSupplicantState() == SupplicantState.COMPLETED;
        b.append(",\"connected\":").append(conn);
        if (i != null) {
            String ssid = unq(i.getSSID());
            if ("<unknown ssid>".equals(ssid)) ssid = "";
            b.append(",\"ssid\":").append(Json.q(ssid));
            b.append(",\"level\":").append(WifiManager.calculateSignalLevel(i.getRssi(), 5));
            b.append(",\"speed\":").append(i.getLinkSpeed());
            b.append(",\"freq\":").append(Build.VERSION.SDK_INT >= 21 ? i.getFrequency() : 0);
            b.append(",\"ip\":").append(Json.q(i.getIpAddress() == 0 ? "" : ip(i.getIpAddress())));
            b.append(",\"state\":").append(Json.q(String.valueOf(i.getSupplicantState())));
        }
        b.append(",\"pending\":").append(Json.q(pendingSsid));
        return b.append('}').toString();
    }

    static String security(String caps) {
        if (caps == null) return "OPEN";
        if (caps.contains("EAP")) return "EAP";
        if (caps.contains("SAE") && !caps.contains("PSK")) return "SAE";
        if (caps.contains("PSK") || caps.contains("WPA")) return "WPA";
        if (caps.contains("WEP")) return "WEP";
        return "OPEN";
    }

    static String wifiList(Context c) {
        WifiManager w = wifi(c);
        List<ScanResult> res;
        try {
            res = w.getScanResults();
        } catch (Throwable t) {
            res = null;
        }
        HashMap<String, ScanResult> best = new HashMap<String, ScanResult>();
        if (res != null) {
            for (ScanResult r : res) {
                if (r.SSID == null || r.SSID.length() == 0) continue;
                ScanResult o = best.get(r.SSID);
                if (o == null || r.level > o.level) best.put(r.SSID, r);
            }
        }
        HashMap<String, Boolean> saved = new HashMap<String, Boolean>();
        try {
            List<WifiConfiguration> cfg = w.getConfiguredNetworks();
            if (cfg != null) for (WifiConfiguration x : cfg) saved.put(unq(x.SSID), true);
        } catch (Throwable ignored) {
        }
        WifiInfo i = w.getConnectionInfo();
        String cur = i == null ? "" : unq(i.getSSID());
        StringBuilder b = new StringBuilder("[");
        for (ScanResult r : best.values()) {
            if (b.length() > 1) b.append(',');
            b.append("{\"ssid\":").append(Json.q(r.SSID))
             .append(",\"level\":").append(WifiManager.calculateSignalLevel(r.level, 5))
             .append(",\"sec\":").append(Json.q(security(r.capabilities)))
             .append(",\"ghz5\":").append(r.frequency > 4900)
             .append(",\"saved\":").append(saved.containsKey(r.SSID))
             .append(",\"current\":").append(r.SSID.equals(cur))
             .append('}');
        }
        return b.append(']').toString();
    }

    static void wifiEnable(Context c, boolean on) {
        try {
            wifi(c).setWifiEnabled(on);
        } catch (Throwable t) {
            if (Installer.hasRoot()) Root.run("svc wifi " + (on ? "enable" : "disable"));
        }
    }

    static void wifiScan(Context c) {
        try {
            wifi(c).startScan();
        } catch (Throwable ignored) {
        }
        Events.emit("wifi", "{\"scan\":true}");
    }

    private static WifiConfiguration findConfig(WifiManager w, String ssid) {
        try {
            List<WifiConfiguration> cfg = w.getConfiguredNetworks();
            if (cfg != null) for (WifiConfiguration x : cfg) if (ssid.equals(unq(x.SSID))) return x;
        } catch (Throwable ignored) {
        }
        return null;
    }

    static boolean wifiConnect(Context c, String ssid, String pass, String sec) {
        WifiManager w = wifi(c);
        if (!w.isWifiEnabled()) w.setWifiEnabled(true);
        WifiConfiguration old = findConfig(w, ssid);
        int id;
        if (old != null && (pass == null || pass.length() == 0)) {
            id = old.networkId;
        } else {
            if (old != null) w.removeNetwork(old.networkId);
            WifiConfiguration cf = new WifiConfiguration();
            cf.SSID = "\"" + ssid + "\"";
            if ("OPEN".equals(sec)) {
                cf.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
            } else if ("WEP".equals(sec)) {
                cf.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE);
                cf.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.OPEN);
                cf.allowedAuthAlgorithms.set(WifiConfiguration.AuthAlgorithm.SHARED);
                boolean hex = pass.matches("[0-9A-Fa-f]{10}|[0-9A-Fa-f]{26}");
                cf.wepKeys[0] = hex ? pass : "\"" + pass + "\"";
                cf.wepTxKeyIndex = 0;
            } else if ("SAE".equals(sec)) {
                cf.allowedKeyManagement.set(8); // KeyMgmt.SAE (WPA3)
                cf.preSharedKey = "\"" + pass + "\"";
                try {
                    cf.getClass().getField("requirePmf").setBoolean(cf, true);
                } catch (Throwable ignored) {
                }
            } else {
                cf.allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK);
                cf.preSharedKey = "\"" + pass + "\"";
            }
            id = w.addNetwork(cf);
        }
        if (id == -1) {
            // запасной путь через root (если сеть «принадлежит» системе)
            if (Installer.hasRoot()) {
                String type = "OPEN".equals(sec) ? "open" : "SAE".equals(sec) ? "wpa3" : "wpa2";
                pendingSsid = ssid;
                return Root.run("cmd wifi connect-network '" + ssid.replace("'", "") + "' " + type
                        + ("open".equals(type) ? "" : " '" + pass.replace("'", "") + "'")) == 0;
            }
            return false;
        }
        pendingSsid = ssid;
        w.disconnect();
        boolean ok = w.enableNetwork(id, true);
        w.reconnect();
        try {
            w.saveConfiguration();
        } catch (Throwable ignored) {
        }
        return ok;
    }

    static boolean wifiForget(Context c, String ssid) {
        WifiManager w = wifi(c);
        WifiConfiguration cf = findConfig(w, ssid);
        if (cf == null) return false;
        boolean ok = w.removeNetwork(cf.networkId);
        try {
            w.saveConfiguration();
        } catch (Throwable ignored) {
        }
        return ok;
    }

    // ======================= Bluetooth =======================
    private static final HashMap<String, BluetoothDevice> found = new HashMap<String, BluetoothDevice>();
    private static BluetoothProfile a2dp, hid;

    static BluetoothAdapter bt() {
        return BluetoothAdapter.getDefaultAdapter();
    }

    static void btProxies(Context c) {
        BluetoothAdapter ba = bt();
        if (ba == null) return;
        BluetoothProfile.ServiceListener l = new BluetoothProfile.ServiceListener() {
            @Override
            public void onServiceConnected(int p, BluetoothProfile proxy) {
                if (p == BluetoothProfile.A2DP) a2dp = proxy;
                else hid = proxy;
            }

            @Override
            public void onServiceDisconnected(int p) {
                if (p == BluetoothProfile.A2DP) a2dp = null;
                else hid = null;
            }
        };
        try {
            ba.getProfileProxy(c, l, BluetoothProfile.A2DP);
            ba.getProfileProxy(c, l, 4); // INPUT_DEVICE (пульты, мыши, клавиатуры)
        } catch (Throwable ignored) {
        }
    }

    static String kind(BluetoothDevice d) {
        try {
            BluetoothClass k = d.getBluetoothClass();
            if (k == null) return "other";
            int m = k.getMajorDeviceClass();
            if (m == BluetoothClass.Device.Major.AUDIO_VIDEO) return "audio";
            if (m == BluetoothClass.Device.Major.PERIPHERAL) {
                int dc = k.getDeviceClass();
                if ((dc & 0x40) != 0) return "keyboard";
                if ((dc & 0x80) != 0) return "mouse";
                return "remote";
            }
            if (m == BluetoothClass.Device.Major.PHONE) return "phone";
            if (m == BluetoothClass.Device.Major.COMPUTER) return "computer";
        } catch (Throwable ignored) {
        }
        return "other";
    }

    static boolean isConnected(BluetoothDevice d) {
        try {
            Method m = d.getClass().getMethod("isConnected");
            return (Boolean) m.invoke(d);
        } catch (Throwable t) {
            return false;
        }
    }

    private static String devJson(BluetoothDevice d) {
        String name = null;
        try {
            name = d.getName();
        } catch (Throwable ignored) {
        }
        return "{\"addr\":" + Json.q(d.getAddress())
                + ",\"name\":" + Json.q(name == null ? d.getAddress() : name)
                + ",\"kind\":" + Json.q(kind(d))
                + ",\"bonded\":" + (d.getBondState() == BluetoothDevice.BOND_BONDED)
                + ",\"bonding\":" + (d.getBondState() == BluetoothDevice.BOND_BONDING)
                + ",\"connected\":" + isConnected(d) + "}";
    }

    static String btInfo(Context c) {
        BluetoothAdapter ba = bt();
        if (ba == null) return "{\"present\":false}";
        StringBuilder b = new StringBuilder("{\"present\":true");
        b.append(",\"enabled\":").append(ba.isEnabled());
        b.append(",\"scanning\":").append(ba.isDiscovering());
        b.append(",\"perm\":").append(hasLocation(c));
        String nm = null;
        try { nm = ba.getName(); } catch (Throwable ignored) {}
        b.append(",\"name\":").append(Json.q(nm));
        b.append(",\"paired\":[");
        Set<BluetoothDevice> bonded = ba.isEnabled() ? ba.getBondedDevices() : null;
        boolean first = true;
        if (bonded != null) for (BluetoothDevice d : bonded) {
            if (!first) b.append(',');
            first = false;
            b.append(devJson(d));
        }
        b.append("],\"found\":[");
        first = true;
        synchronized (found) {
            for (BluetoothDevice d : found.values()) {
                if (d.getBondState() == BluetoothDevice.BOND_BONDED) continue;
                if (!first) b.append(',');
                first = false;
                b.append(devJson(d));
            }
        }
        return b.append("]}").toString();
    }

    static void btEnable(boolean on) {
        BluetoothAdapter ba = bt();
        if (ba == null) return;
        try {
            if (on) ba.enable(); else ba.disable();
        } catch (Throwable t) {
            if (Installer.hasRoot()) Root.run("svc bluetooth " + (on ? "enable" : "disable"));
        }
    }

    static void btScan() {
        BluetoothAdapter ba = bt();
        if (ba == null) return;
        synchronized (found) { found.clear(); }
        try {
            if (ba.isDiscovering()) ba.cancelDiscovery();
            ba.startDiscovery();
        } catch (Throwable ignored) {
        }
        Events.emit("bt", "{\"scan\":true}");
    }

    static void btFound(BluetoothDevice d) {
        if (d == null) return;
        synchronized (found) { found.put(d.getAddress(), d); }
    }

    static BluetoothDevice dev(String addr) {
        BluetoothAdapter ba = bt();
        return ba == null ? null : ba.getRemoteDevice(addr);
    }

    static boolean btPair(String addr) {
        BluetoothDevice d = dev(addr);
        if (d == null) return false;
        try { bt().cancelDiscovery(); } catch (Throwable ignored) {}
        if (d.getBondState() == BluetoothDevice.BOND_BONDED) return btConnect(addr);
        return d.createBond();
    }

    static boolean btUnpair(String addr) {
        BluetoothDevice d = dev(addr);
        if (d == null) return false;
        try {
            Method m = d.getClass().getMethod("removeBond");
            return (Boolean) m.invoke(d);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean proxyCall(BluetoothProfile p, String method, BluetoothDevice d) {
        if (p == null) return false;
        try {
            Method m = p.getClass().getMethod(method, BluetoothDevice.class);
            Object r = m.invoke(p, d);
            return r instanceof Boolean ? (Boolean) r : true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean btConnect(String addr) {
        BluetoothDevice d = dev(addr);
        if (d == null) return false;
        String k = kind(d);
        if ("audio".equals(k)) return proxyCall(a2dp, "connect", d);
        boolean ok = proxyCall(hid, "connect", d);
        return ok || proxyCall(a2dp, "connect", d);
    }

    static boolean btDisconnect(String addr) {
        BluetoothDevice d = dev(addr);
        if (d == null) return false;
        boolean ok = proxyCall(a2dp, "disconnect", d);
        return proxyCall(hid, "disconnect", d) || ok;
    }

    // ======================= звук =======================
    static String volume(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        int s = AudioManager.STREAM_MUSIC;
        boolean muted = false;
        try { muted = am.isStreamMute(s); } catch (Throwable ignored) {}
        return "{\"cur\":" + am.getStreamVolume(s) + ",\"max\":" + am.getStreamMaxVolume(s) + ",\"muted\":" + muted + "}";
    }

    static void setVolume(Context c, int v) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(v, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))), AudioManager.FLAG_SHOW_UI);
    }

    static void setVolumeQuiet(Context c, int v) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(0, Math.min(v, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))), 0);
    }

    static void toggleMute(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
    }

    // ======================= экран =======================
    static String display(Activity a) {
        DisplayMetrics m = new DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(m);
        float hz = a.getWindowManager().getDefaultDisplay().getRefreshRate();
        int timeout = -1;
        try { timeout = Settings.System.getInt(a.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT); } catch (Throwable ignored) {}
        boolean canWrite = Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(a);
        return "{\"w\":" + m.widthPixels + ",\"h\":" + m.heightPixels + ",\"dpi\":" + m.densityDpi
                + ",\"hz\":" + Math.round(hz) + ",\"timeout\":" + timeout + ",\"canWrite\":" + canWrite + "}";
    }

    /** ms; 0 или больше суток = «никогда». Нужен доступ «Изменение системных настроек» (просим один раз). */
    static boolean setTimeout(Activity a, int ms) {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.System.canWrite(a)) {
            if (Installer.hasRoot()) {
                return Root.run("settings put system screen_off_timeout " + (ms <= 0 ? 2147483647 : ms)) == 0;
            }
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:" + a.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                a.startActivity(i);
            } catch (Throwable ignored) {
            }
            return false;
        }
        return Settings.System.putInt(a.getContentResolver(), Settings.System.SCREEN_OFF_TIMEOUT, ms <= 0 ? Integer.MAX_VALUE : ms);
    }

    // ======================= устройство =======================
    static String device(Context c) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        long total = 0, free = 0;
        try {
            StatFs fs = new StatFs(Environment.getDataDirectory().getPath());
            total = fs.getBlockCountLong() * fs.getBlockSizeLong();
            free = fs.getAvailableBlocksLong() * fs.getBlockSizeLong();
        } catch (Throwable ignored) {
        }
        return "{\"model\":" + Json.q(Build.MANUFACTURER + " " + Build.MODEL)
                + ",\"android\":" + Json.q(Build.VERSION.RELEASE)
                + ",\"sdk\":" + Build.VERSION.SDK_INT
                + ",\"cpu\":" + Json.q(Build.HARDWARE)
                + ",\"cores\":" + Runtime.getRuntime().availableProcessors()
                + ",\"ramTotal\":" + mi.totalMem + ",\"ramFree\":" + mi.availMem
                + ",\"diskTotal\":" + total + ",\"diskFree\":" + free
                + ",\"temp\":" + cpuTemp()
                + ",\"thermal\":" + thermalStatus(c)
                + ",\"headroom\":" + thermalHeadroom(c)
                + ",\"freq\":" + cpuFreq()
                + ",\"modes\":" + (c instanceof Activity ? modes((Activity) c) : "[]")
                + ",\"uptime\":" + SystemClock.elapsedRealtime()
                + ",\"ip\":" + Json.q(localIp())
                + ",\"root\":" + Installer.hasRoot()
                + ",\"tz\":" + Json.q(java.util.TimeZone.getDefault().getID())
                + "}";
    }

    /** Температура: пробуем все известные места; без root Android 13 часто их закрывает. */
    static double cpuTemp() {
        double max = 0;
        String[] dirs = {"/sys/class/thermal", "/sys/devices/virtual/thermal"};
        for (String dir : dirs) {
            File[] zones = new File(dir).listFiles();
            if (zones == null) continue;
            for (File z : zones) {
                if (!z.getName().startsWith("thermal_zone")) continue;
                double v = readNum(new File(z, "temp"));
                if (v > max && v < 150) max = v;
            }
            if (max > 0) break;
        }
        if (max == 0) {
            File[] hw = new File("/sys/class/hwmon").listFiles();
            if (hw != null) for (File h : hw) {
                double v = readNum(new File(h, "temp1_input"));
                if (v > max && v < 150) max = v;
            }
        }
        if (max == 0 && Installer.hasRoot()) {
            String out = Root.out("cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null");
            if (out != null) for (String line : out.split("\\s+")) {
                try {
                    double v = Double.parseDouble(line.trim());
                    if (v > 1000) v /= 1000.0;
                    if (v > max && v < 150) max = v;
                } catch (Exception ignored) {
                }
            }
        }
        return Math.round(max * 10) / 10.0;
    }

    private static double readNum(File f) {
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            try {
                double v = Double.parseDouble(r.readLine().trim());
                return v > 1000 ? v / 1000.0 : v;
            } finally {
                r.close();
            }
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Состояние нагрева от самой системы (работает и без root): 0 — норма … 6 — аварийно. */
    static int thermalStatus(Context c) {
        try {
            Object pm = c.getSystemService(Context.POWER_SERVICE);
            return (Integer) pm.getClass().getMethod("getCurrentThermalStatus").invoke(pm);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Запас до перегрева: 0 — холодно, 1 — система начинает снижать частоты. */
    static double thermalHeadroom(Context c) {
        try {
            Object pm = c.getSystemService(Context.POWER_SERVICE);
            float f = (Float) pm.getClass().getMethod("getThermalHeadroom", int.class).invoke(pm, 0);
            return Float.isNaN(f) ? -1 : Math.round(f * 100) / 100.0;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Режимы HDMI, которые поддерживает телевизор, и текущий. */
    static String modes(Activity a) {
        StringBuilder b = new StringBuilder("[");
        try {
            android.view.Display d = a.getWindowManager().getDefaultDisplay();
            android.view.Display.Mode curM = d.getMode();
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                if (b.length() > 1) b.append(',');
                b.append("{\"w\":").append(m.getPhysicalWidth()).append(",\"h\":").append(m.getPhysicalHeight())
                 .append(",\"hz\":").append(Math.round(m.getRefreshRate()))
                 .append(",\"cur\":").append(m.getModeId() == curM.getModeId()).append('}');
            }
        } catch (Throwable ignored) {
        }
        return b.append(']').toString();
    }

    /** Режим HDMI для окон Media Station (главный экран и сайты): "w,h,hz" или "" — как в системе. */
    static void applyMode(Activity a) {
        try {
            String m = Updater.prefs(a).getString("mode", "");
            android.view.Display d = a.getWindowManager().getDefaultDisplay();
            int id = 0;
            if (m.length() > 0) {
                String[] p = m.split(",");
                int w = Integer.parseInt(p[0]), h = Integer.parseInt(p[1]), hz = Integer.parseInt(p[2]);
                for (android.view.Display.Mode md : d.getSupportedModes()) {
                    if (md.getPhysicalWidth() == w && md.getPhysicalHeight() == h && Math.round(md.getRefreshRate()) == hz) { id = md.getModeId(); break; }
                }
            }
            android.view.WindowManager.LayoutParams lp = a.getWindow().getAttributes();
            if (lp.preferredDisplayModeId != id) {
                lp.preferredDisplayModeId = id;
                a.getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) {
        }
    }

    static String cpuFreq() {
        long max = 0, cur = 0;
        for (int i = 0; i < 8; i++) {
            double c = readNum(new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/scaling_cur_freq"));
            double m = readNum(new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq"));
            if (c > cur) cur = (long) c;
            if (m > max) max = (long) m;
        }
        return "{\"cur\":" + cur + ",\"max\":" + max + "}";
    }

    static String localIp() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) return a.getHostAddress();
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    static boolean power(String what) {
        if (!Installer.hasRoot()) return false;
        return Root.run("reboot".equals(what) ? "svc power reboot || reboot" : "svc power shutdown || reboot -p") == 0;
    }

    // ======================= события системы → интерфейс =======================
    static BroadcastReceiver receiver() {
        return new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String a = i.getAction();
                if (a == null) return;
                if (a.startsWith("android.net.wifi.")) {
                    String extra = "";
                    if (WifiManager.SUPPLICANT_STATE_CHANGED_ACTION.equals(a)) {
                        int err = i.getIntExtra(WifiManager.EXTRA_SUPPLICANT_ERROR, -1);
                        if (err == WifiManager.ERROR_AUTHENTICATING) {
                            extra = ",\"authError\":" + Json.q(pendingSsid);
                            pendingSsid = null;
                        }
                    }
                    if (WifiManager.NETWORK_STATE_CHANGED_ACTION.equals(a)) {
                        WifiInfo wi = wifi(c).getConnectionInfo();
                        if (wi != null && pendingSsid != null && pendingSsid.equals(unq(wi.getSSID()))
                                && wi.getSupplicantState() == SupplicantState.COMPLETED) {
                            extra = ",\"connectedTo\":" + Json.q(pendingSsid);
                            pendingSsid = null;
                        }
                    }
                    Events.emit("wifi", "{\"action\":" + Json.q(a) + extra + "}");
                } else {
                    if (BluetoothDevice.ACTION_FOUND.equals(a)) {
                        btFound((BluetoothDevice) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE));
                    }
                    String extra = "";
                    if (BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(a)) {
                        BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                        int st = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1);
                        if (d != null && st == BluetoothDevice.BOND_BONDED) {
                            extra = ",\"bonded\":" + Json.q(d.getAddress());
                            final String addr = d.getAddress();
                            // после сопряжения сразу подключаем (наушники/колонки сами не всегда подключаются)
                            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                                @Override
                                public void run() { btConnect(addr); }
                            }, 1500);
                        }
                    }
                    Events.emit("bt", "{\"action\":" + Json.q(a) + extra + "}");
                }
            }
        };
    }

    static IntentFilter filter() {
        IntentFilter f = new IntentFilter();
        f.addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
        f.addAction(WifiManager.WIFI_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        f.addAction(WifiManager.SUPPLICANT_STATE_CHANGED_ACTION);
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        f.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        f.addAction("android.bluetooth.a2dp.profile.action.CONNECTION_STATE_CHANGED");
        return f;
    }
}
