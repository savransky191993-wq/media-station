package media.savransky.station;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.File;

/** Главный экран приставки: полноэкранный WebView с нашим интерфейсом. */
public class MainActivity extends Activity {
    private static final long HOUR = 60L * 60 * 1000;

    WebView web;
    private final Handler h = new Handler();
    private boolean resumed = false;
    private long lastLoad = 0;

    private final Runnable periodic = new Runnable() {
        @Override
        public void run() {
            Updater.checkAsync(MainActivity.this, false);
            h.postDelayed(this, HOUR);
        }
    };

    private final BroadcastReceiver pkgs = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String pkg = i.getData() == null ? "" : i.getData().getSchemeSpecificPart();
            Events.emit("apps", "{\"action\":" + Json.q(i.getAction()) + ",\"pkg\":" + Json.q(pkg) + "}");
            if (getPackageName().equals(pkg)) Updater.prefs(c).edit().remove("apk_ready").apply();
        }
    };

    private final BroadcastReceiver sys = SysCtl.receiver();

    private final BroadcastReceiver net = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            Events.emit("net", "{}");
            // как только появилась сеть после включения — сразу проверяем обновления
            if (System.currentTimeMillis() - Updater.lastCheck > 10 * 60 * 1000) Updater.checkAsync(c, false);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.BLACK));

        WebView.setWebContentsDebuggingEnabled(true);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setTextZoom(100);
        s.setOffscreenPreRaster(true);                         // окно рисуется заранее — без белых вспышек и рывков при прокрутке
        try { WebView.class.getMethod("setRendererPriorityPolicy", int.class, boolean.class).invoke(web, 2, false); } catch (Throwable ignored) { }   // отрисовка страницы — в приоритете
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                // ссылки из интерфейса не уводят главный экран со страницы
                if (url.startsWith("file:")) return false;
                Intent i = new Intent(MainActivity.this, SiteActivity.class);
                i.putExtra("url", url);
                startActivity(i);
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage m) {
                android.util.Log.d("MediaStation", m.message() + " @" + m.lineNumber());
                return true;
            }
        });
        web.addJavascriptInterface(new Box(this), "Box");
        web.setFocusable(true);
        web.setFocusableInTouchMode(true);
        setContentView(web);
        SysCtl.applyMode(this);
        Events.web = web;
        Admin.apply(this);
        loadUi();
        web.requestFocus();

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
        pf.addDataScheme("package");
        registerReceiver(pkgs, pf);
        registerReceiver(net, new IntentFilter("android.net.conn.CONNECTIVITY_CHANGE"));
        registerReceiver(sys, SysCtl.filter());
        SysCtl.btProxies(this);

        h.postDelayed(periodic, 15000);
    }

    void loadUi() {
        File f = Updater.uiFile(this);
        int fv = 0, av = 0;
        try { if (f.exists() && f.length() > 500) fv = Updater.metaVer(new java.io.FileInputStream(f)); } catch (Exception ignored) { }
        try { av = Updater.metaVer(getAssets().open("ui/index.html")); } catch (Exception ignored) { }
        // берём более новый интерфейс: скачанный или встроенный в приложение
        String url = fv > av ? "file://" + f.getAbsolutePath() : "file:///android_asset/ui/index.html";
        if (fv <= av && Updater.uiVersion(this) < av) Updater.prefs(this).edit().putInt("ui_ver", av).apply();
        Updater.uiChanged = false;
        lastLoad = System.currentTimeMillis();
        web.loadUrl(url);
    }

    private void immersive() {
        if (android.os.Build.VERSION.SDK_INT >= 19) {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    @Override
    protected void onResume() {
        super.onResume();
        VolumeService.ownScreens++;
        resumed = true;
        immersive();
        SysCtl.applyMode(this);
        Events.web = web;
        h.postDelayed(new Runnable() { public void run() { try { VolumeService.ensureEnabled(MainActivity.this); } catch (Throwable ignored) { } } }, 3000);
        if (Updater.uiChanged) {
            loadUi();            // новый интерфейс пришёл, пока смотрели кино — показываем его при возврате
        } else {
            Events.emit("resume", "{}");
        }
    }

    @Override
    protected void onPause() {
        resumed = false;
        VolumeService.ownScreens = Math.max(0, VolumeService.ownScreens - 1);
        super.onPause();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.getBooleanExtra("voice", false)) {
            h.postDelayed(new Runnable() { public void run() { Events.emit("mouse", "{\"btn\":\"voice\"}"); } }, 400);
        } else if (intent != null && intent.getBooleanExtra("settings", false)) Events.emit("opensettings", "{}");
        else Events.emit("home", "{}");
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        boolean ok = res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (code == 7) { Events.emit("perm", "{\"mic\":" + ok + "}"); return; }
        Events.emit("perm", "{\"location\":" + ok + "}");
    }

    @Override
    public void onBackPressed() {
        // главный экран не закрывается: «Назад» обрабатывает интерфейс (закрыть окно, выйти из режима правки)
        Events.emit("back", "{}");
    }

    /** Кнопки мыши: «Вперёд», «Назад» и нажатия — передаём интерфейсу (назначения и проверка кнопок). */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        boolean mouse = (e.getSource() & android.view.InputDevice.SOURCE_MOUSE) == android.view.InputDevice.SOURCE_MOUSE;
        if (e.getKeyCode() == KeyEvent.KEYCODE_FORWARD) {   // «Вперёд»: короткое — действие кнопки, удержание — настройки
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                fwdHeld = false;
                h.removeCallbacks(fwdHold);
                h.postDelayed(fwdHold, 450);
            } else if (e.getAction() == KeyEvent.ACTION_UP) {
                h.removeCallbacks(fwdHold);
                if (!fwdHeld && System.currentTimeMillis() - VolumeService.homeAt > 1500) Events.emit("mouse", "{\"btn\":\"fwd\"}");
            }
            return true;
        }
        if (mouse && e.getKeyCode() == KeyEvent.KEYCODE_BACK && e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            Events.emit("mouse", "{\"btn\":\"back\"}");
        }
        return super.dispatchKeyEvent(e);
    }

    private long lastHover = 0;
    private boolean fwdHeld = false;
    private final Runnable fwdHold = new Runnable() {
        @Override public void run() { fwdHeld = true; if (VolumeService.claimHold()) Events.emit("mouse", "{\"btn\":\"fwdhold\"}"); }
    };

    private void mouseButton(android.view.MotionEvent ev) {
        if (android.os.Build.VERSION.SDK_INT >= 23 && ev.getActionMasked() == android.view.MotionEvent.ACTION_BUTTON_PRESS) {
            Events.emit("mouse", "{\"button\":" + ev.getActionButton() + "}");
        }
    }

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent ev) {
        mouseButton(ev);
        // наведение мыши: передаём интерфейсу сами — при включённых спецвозможностях WebView может его не получать
        int act = ev.getActionMasked();
        if (act == android.view.MotionEvent.ACTION_HOVER_MOVE || act == android.view.MotionEvent.ACTION_HOVER_ENTER) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - lastHover > 40) {
                lastHover = now;
                int[] loc = new int[2];
                web.getLocationOnScreen(loc);
                Events.emit("hover", "{\"x\":" + (ev.getRawX() - loc[0]) + ",\"y\":" + (ev.getRawY() - loc[1]) + "}");
            }
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        mouseButton(ev);
        return super.dispatchTouchEvent(ev);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_MENU) {
            Events.emit("menu", "{}");
            return true;
        }
        return super.onKeyDown(code, e);
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacks(periodic);
        try { unregisterReceiver(pkgs); } catch (Exception ignored) {}
        try { unregisterReceiver(net); } catch (Exception ignored) {}
        try { unregisterReceiver(sys); } catch (Exception ignored) {}
        if (Events.web == web) Events.web = null;
        web.destroy();
        super.onDestroy();
    }
}
