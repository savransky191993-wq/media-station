package media.savransky.station;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

/**
 * Встроенный просмотрщик сайтов на весь экран: кинотеатры, YouTube и т.п.
 * Видео разворачивается на весь экран, всплывающая реклама на чужие сайты блокируется,
 * ссылки на .apk скачиваются и ставятся.
 */
public class SiteActivity extends Activity {
    private static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private FrameLayout root;
    private WebView web;
    private ProgressBar bar;
    private View custom;
    private WebChromeClient.CustomViewCallback customCb;
    private String homeHost = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 8, Gravity.TOP);
        root.addView(bar, lp);
        cursor = new View(this) {
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas c) {
                float r = getWidth() / 2f;
                p.setStyle(android.graphics.Paint.Style.FILL);
                p.setColor(overField ? 0x552FD795 : 0x33FFFFFF); c.drawCircle(r, r, r * .95f, p);
                p.setColor(overField ? 0xFF2FD795 : 0xF2FFFFFF); c.drawCircle(r, r, r * .42f, p);
                p.setStyle(android.graphics.Paint.Style.STROKE); p.setStrokeWidth(r * .1f); p.setColor(0xCC111111); c.drawCircle(r, r, r * .42f, p);
            }
        };
        int cs = (int) (44 * getResources().getDisplayMetrics().density);
        root.addView(cursor, new FrameLayout.LayoutParams(cs, cs, Gravity.TOP | Gravity.LEFT));
        cursor.setVisibility(View.GONE);
        setContentView(root);
        SysCtl.applyMode(this);

        String url = getIntent().getStringExtra("url");
        boolean desktop = getIntent().getBooleanExtra("desktop", true);
        try {
            homeHost = baseHost(Uri.parse(url).getHost());
        } catch (Exception ignored) {
        }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setOffscreenPreRaster(true);                         // окно рисуется заранее — без белых вспышек и рывков при прокрутке
        try { WebView.class.getMethod("setRendererPriorityPolicy", int.class, boolean.class).invoke(web, 2, false); } catch (Throwable ignored) { }   // отрисовка страницы — в приоритете
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(true);
        if (desktop) s.setUserAgentString(DESKTOP_UA);
        web.addJavascriptInterface(new Js(), "MSField");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (u.startsWith("http://") || u.startsWith("https://")) return false;
                // intent:, market:, tg: и т.п. — пробуем открыть приложением, иначе игнорируем
                try {
                    Intent i = u.startsWith("intent:") ? Intent.parseUri(u, Intent.URI_INTENT_SCHEME)
                            : new Intent(Intent.ACTION_VIEW, Uri.parse(u));
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    startActivity(i);
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String u) {
                bar.setVisibility(View.GONE);
                v.evaluateJavascript(FOCUS_CSS, null);
                v.evaluateJavascript(FIELD_WATCH, null);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView v, int p) {
                bar.setVisibility(p < 100 ? View.VISIBLE : View.GONE);
                bar.setProgress(p);
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback cb) {
                if (custom != null) {
                    cb.onCustomViewHidden();
                    return;
                }
                custom = view;
                customCb = cb;
                root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                web.setVisibility(View.GONE);
                immersive();
            }

            @Override
            public void onHideCustomView() {
                hideCustom();
            }

            /** Новые окна: свои ссылки открываем здесь же, рекламные на чужие сайты — молча закрываем. */
            @Override
            public boolean onCreateWindow(WebView v, boolean dialog, boolean userGesture, Message resultMsg) {
                if (!userGesture) return false;
                final WebView probe = new WebView(SiteActivity.this);
                probe.setWebViewClient(new WebViewClient() {
                    private boolean done = false;

                    @Override
                    public boolean shouldOverrideUrlLoading(WebView pv, String u) {
                        route(u);
                        return true;
                    }

                    @Override
                    public void onPageStarted(WebView pv, String u, android.graphics.Bitmap f) {
                        route(u);
                        pv.stopLoading();
                    }

                    private void route(String u) {
                        if (done || u == null || u.startsWith("about:")) return;
                        done = true;
                        String host = "";
                        try {
                            host = baseHost(Uri.parse(u).getHost());
                        } catch (Exception ignored) {
                        }
                        if (host.length() > 0 && host.equals(homeHost)) web.loadUrl(u);
                        probe.destroy();
                    }
                });
                WebView.WebViewTransport t = (WebView.WebViewTransport) resultMsg.obj;
                t.setWebView(probe);
                resultMsg.sendToTarget();
                return true;
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String u, String ua, String cd, String mime, long len) {
                boolean apk = (mime != null && mime.contains("android.package-archive"))
                        || u.toLowerCase().contains(".apk");
                if (apk) {
                    Toast.makeText(SiteActivity.this, "Скачиваю и устанавливаю приложение…", Toast.LENGTH_LONG).show();
                    Updater.installFromAsync(SiteActivity.this, u, null);
                } else {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                    } catch (Exception e) {
                        Toast.makeText(SiteActivity.this, "Этот файл здесь не открыть", Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });

        web.loadUrl(url);
        web.requestFocus();
    }

    static String baseHost(String h) {
        if (h == null) return "";
        h = h.toLowerCase();
        String[] p = h.split("\\.");
        if (p.length <= 2) return h;
        return p[p.length - 2] + "." + p[p.length - 1];
    }

    private void hideCustom() {
        if (custom == null) return;
        root.removeView(custom);
        custom = null;
        web.setVisibility(View.VISIBLE);
        if (customCb != null) customCb.onCustomViewHidden();
        customCb = null;
        immersive();
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) immersive();
    }

    @Override
    public void onBackPressed() {
        if (custom != null) {
            hideCustom();
        } else if (web.canGoBack()) {
            web.goBack();
        } else {
            finish();
        }
    }

    @Override
    public boolean onKeyLongPress(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_BACK) {   // долгое «Назад» — сразу на главный экран
            finish();
            return true;
        }
        return super.onKeyLongPress(code, e);
    }

    private final android.os.Handler fh = new android.os.Handler();
    private boolean fwdHeld = false;
    private final Runnable fwdHold = new Runnable() { public void run() { fwdHeld = true; finish(); } };

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_FORWARD) {
            fh.removeCallbacks(fwdHold);
            if (!fwdHeld && web.canGoForward()) web.goForward();
            return true;
        }
        return super.onKeyUp(code, e);
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_FORWARD) {           // «Вперёд»: удержание — на главный экран, нажатие — вперёд по сайту
            if (e.getRepeatCount() == 0) { fwdHeld = false; fh.removeCallbacks(fwdHold); fh.postDelayed(fwdHold, 450); }
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK) e.startTracking();
        return super.onKeyDown(code, e);
    }

    // ================= управление со стрелок и с телефона =================
    static volatile SiteActivity top;
    private View cursor;
    private float cx = -1, cy = -1;
    private boolean overField = false;
    private int dirX = 0, dirY = 0;
    private long moveStart = 0;
    private final android.os.Handler ch = new android.os.Handler();
    private final Runnable hideCursor = new Runnable() { public void run() { cursor.setVisibility(View.GONE); } };

    /** Выбранное поле ввода на сайте — заметная зелёная рамка. */
    static final String FOCUS_CSS = "(function(){if(document.getElementById('ms-focus'))return;var s=document.createElement('style');s.id='ms-focus';"
            + "s.textContent='input:focus,textarea:focus,select:focus,[contenteditable=true]:focus{outline:4px solid #2fd795!important;outline-offset:2px!important;box-shadow:0 0 0 10px rgba(47,215,149,.28)!important;border-radius:6px}';"
            + "(document.head||document.documentElement).appendChild(s);})()";

    /** JS: ближайшее к точке поле ввода (в пределах 60 px) — курсор «прилипает» к полям. */
    private static String nearJs(float x, float y, float w) {
        return "(function(px,py,ww){var f=ww/window.innerWidth,x=px/f,y=py/f,best=null,bd=60/f*1.5;"
                + "document.querySelectorAll('input:not([type=hidden]):not([type=checkbox]):not([type=radio]):not([type=submit]):not([type=button]),textarea,[contenteditable=true]').forEach(function(e){"
                + "var r=e.getBoundingClientRect();if(r.width<4||r.height<4||r.bottom<0||r.top>innerHeight)return;"
                + "var dx=Math.max(r.left-x,0,x-r.right),dy=Math.max(r.top-y,0,y-r.bottom),d=Math.hypot(dx,dy);if(d<bd){bd=d;best=r;}});"
                + "return best?[ (Math.min(Math.max(x,best.left+6),best.right-6))*f, (Math.min(Math.max(y,best.top+4),best.bottom-4))*f ]:null;})("
                + x + "," + y + "," + w + ")";
    }

    private boolean fieldFocused = false;

    private void showCursor() {
        if (cx < 0) { cx = web.getWidth() / 2f; cy = web.getHeight() / 2f; }
        cursor.setVisibility(View.VISIBLE);
        placeCursor();
        ch.removeCallbacks(hideCursor);
        ch.postDelayed(hideCursor, 8000);
    }

    private void placeCursor() {
        cursor.setTranslationX(cx - cursor.getWidth() / 2f);
        cursor.setTranslationY(cy - cursor.getHeight() / 2f);
    }

    private long lastProbe = 0;
    private void probeField() {
        long now = System.currentTimeMillis();
        if (now - lastProbe < 120) return;
        lastProbe = now;
        web.evaluateJavascript(nearJs(cx, cy, web.getWidth()), new android.webkit.ValueCallback<String>() {
            public void onReceiveValue(String v) {
                boolean f = v != null && v.startsWith("[");
                if (f != overField) { overField = f; cursor.invalidate(); }
            }
        });
    }

    private final Runnable mover = new Runnable() {
        public void run() {
            if (dirX == 0 && dirY == 0) return;
            float t = (System.currentTimeMillis() - moveStart) / 1000f;
            float v = getResources().getDisplayMetrics().density * (3 + Math.min(22, t * t * 26));   // разгон: сначала точно, потом быстро
            float nx = cx + dirX * v, ny = cy + dirY * v, W = web.getWidth(), H = web.getHeight(), edge = 6;
            int sx = 0, sy = 0;
            if (ny < edge) { sy = -1; ny = edge; } else if (ny > H - edge) { sy = 1; ny = H - edge; }
            if (nx < edge) { sx = -1; nx = edge; } else if (nx > W - edge) { sx = 1; nx = W - edge; }
            cx = nx; cy = ny;
            placeCursor();
            hover();
            if (sx != 0 || sy != 0) scrollAt(sx, sy);        // у края — листаем страницу
            probeField();
            ch.postDelayed(this, 16);
        }
    };

    private void hover() {
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, cx, cy, 0);
        e.setSource(android.view.InputDevice.SOURCE_MOUSE);
        web.dispatchGenericMotionEvent(e);
        e.recycle();
    }

    private void scrollAt(int sx, int sy) {
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent.PointerProperties[] pp = {new MotionEvent.PointerProperties()};
        pp[0].id = 0; pp[0].toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] pc = {new MotionEvent.PointerCoords()};
        pc[0].x = cx; pc[0].y = cy;
        pc[0].setAxisValue(MotionEvent.AXIS_VSCROLL, -sy * .6f);
        pc[0].setAxisValue(MotionEvent.AXIS_HSCROLL, sx * .6f);
        MotionEvent e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, pp, pc, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0);
        web.dispatchGenericMotionEvent(e);
        e.recycle();
    }

    private void tapAt(float x, float y) {
        long now = android.os.SystemClock.uptimeMillis();
        MotionEvent d = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        d.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        web.dispatchTouchEvent(d);
        MotionEvent u = MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_UP, x, y, 0);
        u.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        web.dispatchTouchEvent(u);
        d.recycle(); u.recycle();
    }

    /** OK: нажать там, где курсор; рядом с полем ввода — прямо в поле. */
    private void click() {
        web.evaluateJavascript(nearJs(cx, cy, web.getWidth()), new android.webkit.ValueCallback<String>() {
            public void onReceiveValue(String v) {
                float x = cx, y = cy;
                if (v != null && v.startsWith("[")) {
                    try { String[] p = v.replace("[", "").replace("]", "").split(","); x = Float.parseFloat(p[0]); y = Float.parseFloat(p[1]); } catch (Throwable ignored) { }
                }
                tapAt(x, y);
            }
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean arrow = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean ok = k == KeyEvent.KEYCODE_DPAD_CENTER || (k == KeyEvent.KEYCODE_ENTER && !fieldFocused);
        if (custom != null || (!arrow && !ok)) return super.dispatchKeyEvent(e);
        if (fieldFocused && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) return super.dispatchKeyEvent(e);   // в поле — двигаем каретку
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            showCursor();
            if (ok) { if (e.getRepeatCount() == 0) click(); return true; }
            int dx = k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : 0;
            int dy = k == KeyEvent.KEYCODE_DPAD_UP ? -1 : k == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : 0;
            if (e.getRepeatCount() == 0 || (dirX == 0 && dirY == 0)) {
                boolean idle = dirX == 0 && dirY == 0;
                if (dx != 0) dirX = dx;
                if (dy != 0) dirY = dy;
                if (idle) { moveStart = System.currentTimeMillis(); ch.removeCallbacks(mover); ch.post(mover); }
            }
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) dirX = 0;
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) dirY = 0;
            return true;
        }
        return true;
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.isFromSource(android.view.InputDevice.SOURCE_MOUSE) && cursor.getVisibility() == View.VISIBLE) { ch.removeCallbacks(hideCursor); cursor.setVisibility(View.GONE); }   // взяли мышь — свой курсор прячем
        return super.dispatchGenericMotionEvent(e);
    }

    /** Есть ли сейчас выбранное поле ввода на странице (обновляется скриптом). */
    final class Js {
        @android.webkit.JavascriptInterface public void field(boolean on) { fieldFocused = on; }
    }

    static final String FIELD_WATCH = "(function(){if(window.__msw)return;window.__msw=1;var ed=function(e){return e&&(e.isContentEditable||/^(INPUT|TEXTAREA)$/.test(e.tagName))};"
            + "document.addEventListener('focusin',function(e){MSField.field(ed(e.target))},true);document.addEventListener('focusout',function(){setTimeout(function(){MSField.field(ed(document.activeElement))},0)},true);})()";

    /** JS: выбрать поле ввода (выбранное, поиск или первое видимое) и вставить текст как будто его напечатали. */
    private static String putJs(String text, boolean enterAfter) {
        return "(function(t){var ed=function(e){return e&&(e.isContentEditable||/^(INPUT|TEXTAREA)$/.test(e.tagName)&&!/^(hidden|checkbox|radio|submit|button|file|range|color)$/.test(e.type))};"
                + "var e=document.activeElement;if(!ed(e)){var all=[].slice.call(document.querySelectorAll('input,textarea,[contenteditable=true]')).filter(function(x){var r=x.getBoundingClientRect();return ed(x)&&r.width>4&&r.height>4&&getComputedStyle(x).visibility!='hidden'});"
                + "e=all.filter(function(x){return /search|поиск|query|q$/i.test((x.name||'')+' '+(x.type||'')+' '+(x.placeholder||'')+' '+(x.id||'')+' '+(x.getAttribute('aria-label')||''))})[0]||all[0];"
                + "if(!e)return 'none';e.scrollIntoView({block:'center'});e.focus();e.click&&e.click();}"
                + "if(t===null)return 'ok';"
                + "if(e.select)e.select();else document.execCommand('selectAll');"
                + "if(!document.execCommand('insertText',false,t)){var d=Object.getOwnPropertyDescriptor(Object.getPrototypeOf(e),'value');d&&d.set?d.set.call(e,t):e.value=t;e.dispatchEvent(new Event('input',{bubbles:true}));}"
                + "return 'ok';})(" + (text == null ? "null" : Json.q(text)) + ")";
    }

    void remoteText(final String t, final boolean enter) {
        runOnUiThread(new Runnable() { public void run() {
            web.requestFocus();
            web.evaluateJavascript(putJs(t, enter), new android.webkit.ValueCallback<String>() {
                public void onReceiveValue(String v) {
                    if (v != null && v.contains("none")) { android.widget.Toast.makeText(SiteActivity.this, "На странице нет поля для ввода", android.widget.Toast.LENGTH_SHORT).show(); return; }
                    if (enter) {                                   // настоящий Enter — сайт запускает поиск как обычно
                        long now = android.os.SystemClock.uptimeMillis();
                        web.dispatchKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
                        web.dispatchKeyEvent(new KeyEvent(now, now + 30, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
                    }
                }
            });
        } });
    }

    void remoteField() { remoteText(null, false); }

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause();
        if (top == this) top = null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        top = this;
        immersive();
    }

    @Override
    protected void onDestroy() {
        if (custom != null) hideCustom();
        web.stopLoading();
        web.destroy();
        super.onDestroy();
    }
}
