package media.savransky.station;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * Питание: сон, перезагрузка, выключение (через системную службу с правами root, запасной путь — режим «система»),
 * таймер сна, засыпание без действий и вместе с телевизором.
 */
public final class Power {
    static SharedPreferences p(Context c) { return Updater.prefs(c); }

    /** what: sleep / reboot / off */
    static boolean act(Context c, String what) {
        if (WheelDaemonSeen.alive()) {
            daemon("sleep".equals(what) ? "sleep" : "reboot".equals(what) ? "reboot" : "shutdown");
            return true;
        }
        try {
            android.app.admin.DevicePolicyManager dpm = (android.app.admin.DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            if ("reboot".equals(what) && Admin.isOwner(c)) { dpm.getClass().getMethod("reboot", android.content.ComponentName.class).invoke(dpm, Admin.who(c)); return true; }
            if ("sleep".equals(what)) { dpm.lockNow(); return true; }
        } catch (Throwable ignored) { }
        return SysCtl.power("reboot".equals(what) ? "reboot" : "off");
    }

    static void daemon(String cmd) {
        try {
            java.net.DatagramSocket d = new java.net.DatagramSocket();
            byte[] b = cmd.getBytes("UTF-8");
            d.send(new java.net.DatagramPacket(b, b.length, java.net.InetAddress.getByName("127.0.0.1"), WheelDaemon.CMD_PORT));
            d.close();
        } catch (Throwable ignored) { }
    }

    // ---------- таймер сна ----------
    static void timer(Context c, int minutes) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 41, new Intent(c, Rcv.class).setAction("ms.SLEEP_TIMER"),
                PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        am.cancel(pi);
        if (minutes <= 0) { p(c).edit().putLong("sleep_at", 0).apply(); return; }
        long at = System.currentTimeMillis() + minutes * 60000L;
        p(c).edit().putLong("sleep_at", at).apply();
        if (android.os.Build.VERSION.SDK_INT >= 23) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        else am.setExact(AlarmManager.RTC_WAKEUP, at, pi);
    }

    static long timerLeft(Context c) {
        long at = p(c).getLong("sleep_at", 0);
        return at > System.currentTimeMillis() ? at - System.currentTimeMillis() : 0;
    }

    public static class Rcv extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            p(c).edit().putLong("sleep_at", 0).apply();
            act(c, p(c).getString("timer_action", "sleep"));
        }
    }

    // ---------- без действий / телевизор выключен (сигналы приходят от службы каждые 3 с) ----------
    private static long hdmiOffSince = 0, lastAuto = 0;

    /** idleSec — сколько секунд не трогали мышь/пульт; hdmi — connected / disconnected / ? */
    static void tick(Context c, long idleSec, String hdmi) {
        long now = System.currentTimeMillis();
        if (now - lastAuto < 120000) return;                // только что усыпили — не дёргаем
        boolean sound = false;
        try { sound = ((android.media.AudioManager) c.getSystemService(Context.AUDIO_SERVICE)).isMusicActive(); } catch (Throwable ignored) { }
        int idleMin = p(c).getInt("idle_min", 0);
        if (idleMin > 0 && idleSec >= idleMin * 60L && !sound) { lastAuto = now; act(c, "sleep"); return; }
        if (p(c).getBoolean("tv_off", false)) {
            if ("disconnected".equals(hdmi)) {
                if (hdmiOffSince == 0) hdmiOffSince = now;
                else if (now - hdmiOffSince > 60000) { hdmiOffSince = 0; lastAuto = now; act(c, "sleep"); }
            } else hdmiOffSince = 0;
        }
    }

    static void tvOff(Context c, boolean on) {
        p(c).edit().putBoolean("tv_off", on).apply();
        daemon(on ? "cec1" : "cec0");                         // HDMI-CEC: телевизор выключился → приставка засыпает
    }
}
