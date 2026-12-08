package media.savransky.station;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Message;
import android.view.Gravity;
import android.view.KeyEvent;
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

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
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
