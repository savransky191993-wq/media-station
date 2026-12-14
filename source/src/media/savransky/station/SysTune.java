package media.savransky.station;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStreamReader;

/**
 * Настройка производительности приставки. Работает внутри системной службы (root):
 * частоты и режимы ядер процессора, видеочип, скорость системных анимаций,
 * список запущенных приложений и их выгрузка.
 */
final class SysTune {
    static final File MODE = new File("/data/local/tmp/ms_perf");
    static volatile String job = "";          // что сейчас делается в фоне (оптимизация приложений)

    static String read(File f) {
        try {
            BufferedReader r = new BufferedReader(new FileReader(f));
            String s = r.readLine();
            r.close();
            return s == null ? "" : s.trim();
        } catch (Throwable e) { return ""; }
    }

    static boolean write(File f, String v) {
        try { FileWriter w = new FileWriter(f); w.write(v); w.close(); return true; } catch (Throwable e) { return false; }
    }

    static String sh(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder b = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) b.append(l).append('\n');
            p.waitFor();
            return b.toString();
        } catch (Throwable e) { return ""; }
    }

    private static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 32) b.append(' ');
            else b.append(c);
        }
        return b.append('"').toString();
    }

    private static File[] cpus() {
        File[] fs = new File("/sys/devices/system/cpu").listFiles();
        java.util.List<File> l = new java.util.ArrayList<File>();
        if (fs != null) for (File f : fs) if (f.getName().matches("cpu\\d+")) l.add(f);
        java.util.Collections.sort(l, new java.util.Comparator<File>() {
            public int compare(File a, File b) { return Integer.parseInt(a.getName().substring(3)) - Integer.parseInt(b.getName().substring(3)); }
        });
        return l.toArray(new File[0]);
    }

    private static File[] policies() {
        File[] fs = new File("/sys/devices/system/cpu/cpufreq").listFiles();
        java.util.List<File> l = new java.util.ArrayList<File>();
        if (fs != null) for (File f : fs) if (f.getName().startsWith("policy")) l.add(f);
        return l.toArray(new File[0]);
    }

    private static File[] gpus() {
        File[] fs = new File("/sys/class/devfreq").listFiles();
        java.util.List<File> l = new java.util.ArrayList<File>();
        if (fs != null) for (File f : fs) {
            String n = f.getName().toLowerCase();
            if (n.contains("gpu") || n.contains("mali") || n.contains("pvr") || n.contains("img") || n.contains("1800000")) l.add(f);
        }
        return l.toArray(new File[0]);
    }

    /** Всё о производительности одной строкой JSON — для раздела «Производительность». */
    static String state() {
        StringBuilder b = new StringBuilder("{\"cpus\":[");
        File[] cs = cpus();
        for (int i = 0; i < cs.length; i++) {
            File c = cs[i], fq = new File(c, "cpufreq");
            String on = new File(c, "online").exists() ? read(new File(c, "online")) : "1";
            if (i > 0) b.append(',');
            b.append("{\"id\":").append(c.getName().substring(3))
             .append(",\"on\":").append(!"0".equals(on))
             .append(",\"gov\":").append(q(read(new File(fq, "scaling_governor"))))
             .append(",\"cur\":").append(q(read(new File(fq, "scaling_cur_freq"))))
             .append(",\"min\":").append(q(read(new File(fq, "scaling_min_freq"))))
             .append(",\"max\":").append(q(read(new File(fq, "scaling_max_freq"))))
             .append(",\"hw\":").append(q(read(new File(fq, "cpuinfo_max_freq"))))
             .append(",\"govs\":").append(q(read(new File(fq, "scaling_available_governors"))))
             .append('}');
        }
        b.append("],\"gpu\":[");
        File[] gs = gpus();
        for (int i = 0; i < gs.length; i++) {
            File g = gs[i];
            if (i > 0) b.append(',');
            b.append("{\"name\":").append(q(g.getName()))
             .append(",\"gov\":").append(q(read(new File(g, "governor"))))
             .append(",\"cur\":").append(q(read(new File(g, "cur_freq"))))
             .append(",\"max\":").append(q(read(new File(g, "max_freq"))))
             .append(",\"govs\":").append(q(read(new File(g, "available_governors"))))
             .append('}');
        }
        b.append("],\"temps\":[");
        File[] tz = new File("/sys/class/thermal").listFiles();
        boolean first = true;
        if (tz != null) for (File t : tz) {
            if (!t.getName().startsWith("thermal_zone")) continue;
            String v = read(new File(t, "temp"));
            if (v.length() == 0) continue;
            if (!first) b.append(',');
            first = false;
            b.append("{\"type\":").append(q(read(new File(t, "type")))).append(",\"t\":").append(q(v)).append('}');
        }
        b.append("],\"mem\":").append(q(sh("grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo | tr -s ' ' | tr '\\n' ';'")));
        b.append(",\"load\":").append(q(read(new File("/proc/loadavg"))));
        b.append(",\"anim\":").append(q(sh("settings get global animator_duration_scale").trim()));
        b.append(",\"mode\":").append(q(read(MODE)));
        b.append(",\"job\":").append(q(job));
        b.append('}');
        return b.toString();
    }

    private static boolean has(String list, String g) { return (" " + list + " ").contains(" " + g + " "); }

    /** Режим: max — всё на полную; balance — стандартный умный режим, все ядра, без ограничений частоты; eco — тише и холоднее. */
    static void apply(String mode) {
        if (!"max".equals(mode) && !"eco".equals(mode)) mode = "balance";
        for (File c : cpus()) {
            File on = new File(c, "online");
            if (on.exists() && !"0".equals(c.getName().substring(3))) write(on, "1");     // все ядра в работу
        }
        for (File p : policies()) {
            String govs = read(new File(p, "scaling_available_governors"));
            String hw = read(new File(p, "cpuinfo_max_freq")), lo = read(new File(p, "cpuinfo_min_freq"));
            String gov = "max".equals(mode) && has(govs, "performance") ? "performance"
                    : has(govs, "schedutil") ? "schedutil" : has(govs, "interactive") ? "interactive" : has(govs, "ondemand") ? "ondemand" : "";
            if (gov.length() > 0) write(new File(p, "scaling_governor"), gov);
            if ("eco".equals(mode) && hw.length() > 0) {
                try { write(new File(p, "scaling_max_freq"), String.valueOf(Long.parseLong(hw) * 7 / 10)); } catch (Throwable ignored) { }
            } else if (hw.length() > 0) write(new File(p, "scaling_max_freq"), hw);
            if (lo.length() > 0) write(new File(p, "scaling_min_freq"), lo);
        }
        for (File g : gpus()) {
            String govs = read(new File(g, "available_governors"));
            String gov = "max".equals(mode) && has(govs, "performance") ? "performance" : has(govs, "simple_ondemand") ? "simple_ondemand" : "";
            if (gov.length() > 0) write(new File(g, "governor"), gov);
        }
        write(MODE, mode);
        System.out.println("mswheel: perf " + mode);
    }

    static void anim(String scale) {
        if (!scale.matches("0|0\\.5|1|1\\.0|0\\.25")) return;
        sh("settings put global window_animation_scale " + scale + "; settings put global transition_animation_scale " + scale + "; settings put global animator_duration_scale " + scale);
    }

    /** Запущенные приложения: «память_КБ имя_процесса» по строке. */
    static String procs() {
        return sh("ps -A -o RSS,NAME 2>/dev/null | grep '\\.' ");
    }

    static void kill(String pkg) {
        if (!pkg.matches("[A-Za-z0-9_.]+") || pkg.startsWith("media.savransky") || pkg.startsWith("com.android.systemui")) return;
        sh("am force-stop " + pkg);
    }

    static void ime(String id) {
        if (!id.matches("[A-Za-z0-9_./]+")) return;
        sh("ime enable " + id + "; ime set " + id);
    }

    /** Предварительная компиляция приложений — запускаются и работают быстрее. Долго, поэтому в фоне. */
    static void compile() {
        if (job.length() > 0) return;
        job = "compile";
        new Thread(new Runnable() { public void run() {
            try {
                sh("cmd package compile -m speed -f media.savransky.station");
                sh("cmd package bg-dexopt-job");
            } finally { job = ""; }
        } }, "compile").start();
    }

    /** Освободить память: закрыть всё фоновое. */
    static void trim() { sh("am kill-all"); }

    /**
     * Экранная клавиатура в приложениях. Мышь Logitech (и многие пульты) представляется системе ещё и клавиатурой —
     * тогда Android прячет экранную. Разрешаем показывать её всегда; если основная не выбрана — ставим первую доступную
     * (HeliBoard, если установлена).
     */
    static void imeFix() {
        sh("settings put secure show_ime_with_hard_keyboard 1");
        String cur = sh("settings get secure default_input_method").trim();
        String all = sh("ime list -a -s");
        String heli = null, first = null;
        for (String l : all.split("\n")) {
            l = l.trim();
            if (l.length() == 0 || !l.contains("/")) continue;
            if (first == null) first = l;
            if (l.startsWith("helium314.keyboard/")) heli = l;
        }
        String want = cur.length() == 0 || "null".equals(cur) || !all.contains(cur) ? (heli != null ? heli : first) : null;
        if (want != null) ime(want);
        System.out.println("mswheel: ime cur=" + cur + " set=" + want);
    }

    // ---------- что за экран подключён (EDID) ----------
    private static byte[] readAll(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[512];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            in.close();
            return b.toByteArray();
        } catch (Throwable e) { return new byte[0]; }
    }

    private static int u(byte[] b, int i) { return i < b.length ? b[i] & 0xff : 0; }

    /** Подробный тайминг EDID (18 байт): [ширина, высота, частота] или null. */
    private static int[] dtd(byte[] b, int o) {
        int clk = u(b, o) | u(b, o + 1) << 8;
        if (clk == 0) return null;
        int ha = u(b, o + 2) | (u(b, o + 4) & 0xF0) << 4, hb = u(b, o + 3) | (u(b, o + 4) & 0x0F) << 8;
        int va = u(b, o + 5) | (u(b, o + 7) & 0xF0) << 4, vb = u(b, o + 6) | (u(b, o + 7) & 0x0F) << 8;
        if (ha == 0 || va == 0) return null;
        boolean il = (u(b, o + 17) & 0x80) != 0;
        double hz = clk * 10000.0 / ((ha + hb) * (double) (va + vb));
        if (il) { va *= 2; hz *= 2; }
        return new int[]{ha, va, (int) Math.round(hz)};
    }

    /** EDID подключённого экрана: имя, родной режим, какие режимы он умеет. */
    static String edid() {
        byte[] e = new byte[0];
        File[] fs = new File("/sys/class/drm").listFiles();
        if (fs != null) for (File f : fs) {
            if (!f.getName().contains("HDMI")) continue;
            byte[] x = readAll(new File(f, "edid"));
            if (x.length >= 128) { e = x; break; }
        }
        if (e.length < 128) {
            for (String p : new String[]{"/sys/class/hdmi/hdmi/attr/edid", "/sys/class/disp/disp/attr/edid"}) {
                byte[] x = readAll(new File(p));
                if (x.length >= 128 && u(x, 0) == 0 && u(x, 1) == 0xff) { e = x; break; }
            }
        }
        if (e.length < 128) return "{\"ok\":false}";
        String name = "";
        StringBuilder modes = new StringBuilder();
        int[] pref = null;
        for (int o = 54; o <= 108; o += 18) {
            int[] m = dtd(e, o);
            if (m != null) { if (pref == null) pref = m; modes.append(modes.length() > 0 ? "," : "").append("[").append(m[0]).append(',').append(m[1]).append(',').append(m[2]).append(']'); }
            else if (u(e, o + 3) == 0xFC) {
                StringBuilder n = new StringBuilder();
                for (int i = o + 5; i < o + 18; i++) { int c = u(e, i); if (c == 0x0A || c == 0) break; if (c >= 32 && c < 127) n.append((char) c); }
                name = n.toString().trim();
            }
        }
        StringBuilder vics = new StringBuilder();
        if (e.length >= 256 && u(e, 128) == 0x02) {               // CEA-расширение: ещё тайминги и список видеорежимов
            int d = u(e, 130);
            int i = 132;
            while (i < 128 + d && i < e.length) {
                int tag = u(e, i) >> 5, len = u(e, i) & 31;
                if (tag == 2) for (int j = 1; j <= len; j++) { int v = u(e, i + j); vics.append(vics.length() > 0 ? "," : "").append(v); }
                i += len + 1;
            }
            for (int o = 128 + d; d >= 4 && o + 18 <= 256; o += 18) {
                int[] m = dtd(e, o);
                if (m == null) break;
                modes.append(modes.length() > 0 ? "," : "").append("[").append(m[0]).append(',').append(m[1]).append(',').append(m[2]).append(']');
            }
        }
        String mfg = "" + (char) ('A' - 1 + ((u(e, 8) >> 2) & 31)) + (char) ('A' - 1 + (((u(e, 8) & 3) << 3) | (u(e, 9) >> 5))) + (char) ('A' - 1 + (u(e, 9) & 31));
        return "{\"ok\":true,\"name\":" + q(name) + ",\"mfg\":" + q(mfg)
                + ",\"pref\":" + (pref == null ? "null" : "[" + pref[0] + "," + pref[1] + "," + pref[2] + "]")
                + ",\"modes\":[" + modes + "],\"vics\":[" + vics + "]}";
    }

    /** Системный режим HDMI для всех приложений (Android 13: «предпочитаемый режим»). */
    static void displayMode(String spec) {
        if (!spec.matches("\\d{3,4},\\d{3,4},\\d{2,3}")) {
            if ("auto".equals(spec)) { sh("cmd display clear-user-preferred-display-mode"); }
            return;
        }
        String[] p = spec.split(",");
        lastDmode = spec + " → " + sh("cmd display set-user-preferred-display-mode " + p[0] + " " + p[1] + " " + p[2] + " 2>&1").trim();
        System.out.println("mswheel: display mode " + spec);
    }

    static volatile String lastDmode = "ещё не менялся";

    /** Опыты с HDMI-контроллером Allwinner: HDCP и встроенный тестовый узор (минуя видеочип). */
    static void hdmiAttr(String spec) {
        String[] p = spec.split(":");
        if (p.length != 2 || !p[0].matches("hdcp_enable|pattern") || !p[1].matches("\\d")) return;
        String r = sh("echo " + p[1] + " > /sys/class/hdmi/hdmi/attr/" + p[0] + " 2>&1; cat /sys/class/hdmi/hdmi/attr/" + p[0] + " 2>&1 | head -3").trim();
        lastDmode = "hdmi " + spec + " → " + r;
        System.out.println("mswheel: " + lastDmode);
    }

    /** Всё про HDMI-выход одним текстом — чтобы прислать без компьютера. */
    static String diag() {
        return "== Media Station HDMI ==\n"
            + "dmode: " + lastDmode + "\n"
            + "edid: " + edid() + "\n"
            + sh("for d in /sys/class/drm/*HDMI*; do echo \"-- $d\"; cat $d/status $d/enabled $d/mode 2>/dev/null; echo modes:; cat $d/modes 2>/dev/null; done 2>&1 | head -40")
            + "-- wm size/density\n" + sh("wm size; wm density")
            + "-- preferred\n" + sh("cmd display get-user-preferred-display-mode 2>&1 | head -5")
            + "-- display\n" + sh("dumpsys display 2>/dev/null | grep -iE 'mActiveMode|mDefaultMode|supportedModes|mUserPreferredMode|hdrCapabilities|mActiveColorMode|DisplayDeviceInfo' | head -12 | cut -c1-600")
            + "-- surfaceflinger\n" + sh("dumpsys SurfaceFlinger 2>/dev/null | grep -iE 'refresh|resolution|colormode|dataspace|hdr|activeMode|Display [0-9]' | head -25 | cut -c1-300")
            + "-- disp attr\n" + sh("ls /sys/class/disp/disp/attr/ 2>&1 | tr '\\n' ' '; echo; cat /sys/class/disp/disp/attr/sys 2>&1 | head -45")
            + "-- props\n" + sh("getprop | grep -iE 'hdmi|disp|display|tv\\.|hwc|color' | head -45")
            + "-- hdmi sysfs\n" + sh("ls /sys/class/hdmi/hdmi/attr/ 2>&1 | tr '\\n' ' '; echo; for f in hdmi_source hdmi_sink pattern hdcp_enable hdcp_status hdcp_type; do echo \"$f: $(head -c 400 /sys/class/hdmi/hdmi/attr/$f 2>/dev/null | tr '\\n' ' ')\"; done")
            + "-- edid hex\n" + sh("od -An -tx1 -v /sys/class/drm/*HDMI*/edid 2>/dev/null | head -16");
    }

    static final File HWO = new File("/data/local/tmp/ms_hwo");

    /** Аппаратные слои вывода: у видеочипа этой платы с ними бывают артефакты на изображении — можно выключить. */
    static void hwOverlays(boolean off) {
        sh("service call SurfaceFlinger 1008 i32 " + (off ? 1 : 0));
        if (off) write(HWO, "1"); else HWO.delete();
    }

    /** При загрузке — вернуть выбранный режим. */
    static void restore() {
        try { imeFix(); } catch (Throwable ignored) { }
        sh("settings put system sound_effects_enabled 0");
        if (HWO.exists()) hwOverlays(true);      // системные щелчки Android — выключены, у Media Station свои мягкие
        String m = read(MODE);
        if (m.length() > 0) apply(m);
    }
}
