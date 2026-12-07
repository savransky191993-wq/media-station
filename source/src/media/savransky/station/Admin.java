package media.savransky.station;

import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.provider.Settings;

/** Режим «система»: Media Station — владелец устройства (Device Owner). */
public class Admin extends DeviceAdminReceiver {

    @Override
    public void onEnabled(Context c, Intent i) {
        apply(c);
    }

    static ComponentName who(Context c) {
        return new ComponentName(c, Admin.class);
    }

    static DevicePolicyManager dpm(Context c) {
        return (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    static boolean isOwner(Context c) {
        try {
            return dpm(c).isDeviceOwnerApp(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** Права и поведение «как у системы». Безопасно вызывать при каждом запуске. */
    static void apply(Context c) {
        if (!isOwner(c)) return;
        DevicePolicyManager d = dpm(c);
        ComponentName a = who(c);
        String pkg = c.getPackageName();
        try {
            d.setPermissionPolicy(a, DevicePolicyManager.PERMISSION_POLICY_AUTO_GRANT);
            for (String p : new String[]{"android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION", "android.permission.RECORD_AUDIO"}) {
                d.setPermissionGrantState(a, pkg, p, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED);
            }
        } catch (Throwable ignored) {
        }
        try {
            // Media Station — главный экран навсегда, без вопросов «Какое приложение использовать?»
            IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
            f.addCategory(Intent.CATEGORY_HOME);
            f.addCategory(Intent.CATEGORY_DEFAULT);
            d.addPersistentPreferredActivity(a, f, new ComponentName(c, MainActivity.class));
        } catch (Throwable ignored) {
        }
        try {
            d.setSecureSetting(a, "install_non_market_apps", "1");
        } catch (Throwable ignored) {
        }
        VolumeService.ensureEnabled(c);
    }

    /** Выход из режима «система» (Media Station остаётся обычным приложением). */
    static boolean leave(Context c) {
        if (!isOwner(c)) return false;
        try {
            DevicePolicyManager d = dpm(c);
            d.clearPackagePersistentPreferredActivities(who(c), c.getPackageName());
            d.setPermissionPolicy(who(c), DevicePolicyManager.PERMISSION_POLICY_PROMPT);
            d.clearDeviceOwnerApp(c.getPackageName());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean canSecure(Context c) {
        return c.checkCallingOrSelfPermission("android.permission.WRITE_SECURE_SETTINGS")
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    static boolean putSecure(Context c, String k, String v) {
        try {
            return Settings.Secure.putString(c.getContentResolver(), k, v);
        } catch (Throwable t) {
            return false;
        }
    }

    static final String SYSUI = "com.android.systemui";

    /** Панели Android (часы, значки, кнопки снизу): "on" — видны, "off" — убраны, "?" — не знаем. */
    static String sysUiState(Context c) {
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            int st = pm.getApplicationEnabledSetting(SYSUI);
            if (st == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER
                    || st == android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED) return "off";
            if (isOwner(c)) {
                android.app.admin.DevicePolicyManager dpm = (android.app.admin.DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
                if (dpm.isApplicationHidden(who(c), SYSUI)) return "off";
            }
            return "on";
        } catch (Throwable t) {
            return "?";
        }
    }

    /** Показать или убрать панели Android во всех приложениях (нужен режим «система»). */
    static String setSysUi(Context c, boolean show) {
        if (!isOwner(c)) return "нужен режим «система»";
        try {
            android.app.admin.DevicePolicyManager dpm = (android.app.admin.DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName a = who(c);
            if (show) {
                dpm.setApplicationHidden(a, SYSUI, false);
                try { dpm.enableSystemApp(a, SYSUI); } catch (Throwable ignored) { }
            } else {
                dpm.setApplicationHidden(a, SYSUI, true);
            }
            String st = sysUiState(c);
            if (show && "off".equals(st)) return "Android не дал вернуть панели отсюда — нужна команда с Mac";
            if (!show && !"off".equals(st)) return "Android не дал убрать панели";
            return "";
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        }
    }
}
