package media.savransky.station;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * Полноэкранный плеер «Настроения»: YouTube-ролик сразу на весь экран, без страницы YouTube,
 * со звуком и по кругу. Картинка масштабируется «с заполнением» — без чёрных полос.
 * Если ролик запрещён к встраиванию — автоматически берётся следующий из списка.
 */
public class PlayerActivity extends Activity {
    private WebView web;
    private FrameLayout root;
    private View custom;
    private WebChromeClient.CustomViewCallback customCb;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        SysCtl.applyMode(this);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36");
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onShowCustomView(View v, CustomViewCallback cb) {
                if (custom != null) { cb.onCustomViewHidden(); return; }
                custom = v; customCb = cb;
                root.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                immersive();
            }
            @Override public void onHideCustomView() { hideCustom(); }
        });

        String ids = getIntent().getStringExtra("ids");
        if (ids == null) ids = "";
        ids = ids.replaceAll("[^A-Za-z0-9_,-]", "");
        web.loadDataWithBaseURL("https://savransky.media/", html(ids), "text/html", "utf-8", null);
        web.requestFocus();
    }

    private static String html(String ids) {
        return "<!DOCTYPE html><html><head><meta name=viewport content='width=device-width,initial-scale=1'>"
            + "<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}"
            + "#w{position:absolute;left:50%;top:50%;transform:translate(-50%,-50%)}#w iframe,#p{width:100%;height:100%;border:0;display:block}"
            + "#m{position:fixed;left:0;right:0;bottom:12%;text-align:center;color:#fff8;font:500 22px sans-serif}</style></head><body>"
            + "<div id=w><div id=p></div></div><div id=m>Загрузка…</div>"
            + "<script>var IDS='" + ids + "'.split(',').filter(Boolean),k=0,pl;"
            + "function fit(){var W=innerWidth,H=innerHeight,w,h;if(W/H>16/9){w=W;h=W*9/16}else{h=H;w=H*16/9}"
            + "var e=document.getElementById('w');e.style.width=w+'px';e.style.height=h+'px'}"
            + "addEventListener('resize',fit);fit();"
            + "function onYouTubeIframeAPIReady(){pl=new YT.Player('p',{videoId:IDS[0],host:'https://www.youtube.com',"
            + "playerVars:{autoplay:1,controls:1,rel:0,playsinline:1,iv_load_policy:3,modestbranding:1,fs:0,loop:1,playlist:IDS[0],origin:'https://savransky.media'},"
            + "events:{onReady:function(e){document.getElementById('m').style.display='none';e.target.unMute();e.target.setVolume(100);e.target.playVideo()},"
            + "onStateChange:function(e){if(e.data===0){e.target.seekTo(0);e.target.playVideo()}},"
            + "onError:function(e){k++;if(k<IDS.length){e.target.loadVideoById(IDS[k])}else{var m=document.getElementById('m');m.style.display='block';m.textContent='Видео недоступно'}}}})}"
            + "</script><script src='https://www.youtube.com/iframe_api'></script></body></html>";
    }

    private void hideCustom() {
        if (custom == null) return;
        root.removeView(custom);
        custom = null;
        if (customCb != null) customCb.onCustomViewHidden();
        customCb = null;
        immersive();
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    @Override public void onBackPressed() { if (custom != null) hideCustom(); else finish(); }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_FORWARD) { finish(); return true; }
        return super.onKeyDown(code, e);
    }

    @Override protected void onPause() { super.onPause(); web.onPause(); }
    @Override protected void onResume() { super.onResume(); web.onResume(); immersive(); }
    @Override protected void onStop() { super.onStop(); finish(); }   // ушли на главный — выключаем звук
    @Override protected void onDestroy() { web.loadUrl("about:blank"); web.destroy(); super.onDestroy(); }
}
