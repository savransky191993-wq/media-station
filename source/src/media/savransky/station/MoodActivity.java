package media.savransky.station;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * «Настроение»: родной плеер Android без YouTube и без браузера.
 * Видео 4K с Pexels (бесплатное, без рекламы) идёт на весь экран по кругу через аппаратный декодер,
 * звук природы синтезируется на лету. Ролик сохраняется на приставку — второй раз включается мгновенно.
 */
public class MoodActivity extends Activity implements SurfaceHolder.Callback {
    private final Handler h = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private SurfaceView sv;
    private TextView title, msg;
    private LinearLayout bar, vol;
    private android.widget.ProgressBar volBar;
    private TextView volPct;
    private float wheelAcc = 0;
    private MediaPlayer mp;
    private Ambient amb;
    private boolean surfaceReady = false;
    private String pendingSrc = null;
    private final List<long[]> clips = new ArrayList<long[]>();   // {id, fps}
    private int clip = 0;
    private String name = "", sound = "";
    private volatile boolean alive = true;
    private int gen = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        SysCtl.applyMode(this);
        try {
            JSONObject o = new JSONObject(getIntent().getStringExtra("spec"));
            name = o.optString("name", "");
            sound = o.optString("sound", "");
            JSONArray a = o.optJSONArray("clips");
            for (int i = 0; a != null && i < a.length(); i++) {
                JSONArray c = a.getJSONArray(i);
                clips.add(new long[]{c.getLong(0), c.optLong(1, 30)});
            }
        } catch (Exception ignored) { }

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        sv = new SurfaceView(this);
        sv.getHolder().addCallback(this);
        root.addView(sv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        title = new TextView(this);
        title.setTextColor(0xEEFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 34);
        title.setText(name);
        title.setShadowLayer(18, 0, 2, 0xAA000000);
        root.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        msg = new TextView(this);
        msg.setTextColor(0x99FFFFFF);
        msg.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        FrameLayout.LayoutParams ml = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        ml.bottomMargin = dp(60);
        root.addView(msg, ml);
        msg.setText("Загрузка…");

        vol = buildVol();
        FrameLayout.LayoutParams vl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        vl.topMargin = dp(40);
        root.addView(vol, vl);
        vol.setAlpha(0f);

        bar = buildBar();
        FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        bl.bottomMargin = dp(48);
        root.addView(bar, bl);
        bar.setVisibility(View.GONE);
        setContentView(root);

        root.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_UP) showBar();
                return true;
            }
        });

        if (clips.size() > 1) clip = new java.util.Random().nextInt(clips.size());   // каждый раз — с другого ролика
        amb = new Ambient(sound);
        amb.start();
        pruneCache();
        next(false);
    }

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + .5f); }

    private SharedPreferences prefs() { return Updater.prefs(this); }

    private boolean uhd() { return !"hd".equals(prefs().getString("mood_q", "4k")); }

    // ---------- громкость колёсами мыши ----------
    private LinearLayout buildVol() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(22), dp(14), dp(22), dp(14));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xB0161A22);
        g.setCornerRadius(dp(30));
        g.setStroke(1, 0x33FFFFFF);
        l.setBackground(g);
        TextView ic = new TextView(this);
        ic.setText("\uD83D\uDD0A");
        ic.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        l.addView(ic);
        volBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        volBar.setMax(100);
        volBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF2FD795));
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(260), dp(10));
        bl.leftMargin = dp(16); bl.rightMargin = dp(16);
        l.addView(volBar, bl);
        volPct = new TextView(this);
        volPct.setTextColor(0xEEFFFFFF);
        volPct.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        volPct.setMinWidth(dp(52));
        l.addView(volPct);
        return l;
    }

    private final Runnable hideVol = new Runnable() { public void run() { vol.animate().alpha(0f).setDuration(300).start(); } };

    private void volStep(int d) {
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
        int v = Math.max(0, Math.min(max, am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) + d));
        am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0);
        int p = max > 0 ? Math.round(v * 100f / max) : 0;
        volBar.setProgress(p);
        volPct.setText(p + "%");
        vol.animate().cancel();
        vol.setAlpha(1f);
        h.removeCallbacks(hideVol);
        h.postDelayed(hideVol, 1500);
    }

    /** Оба колеса MX Master (и обычное, и боковое) меняют громкость. */
    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float dv = e.getAxisValue(MotionEvent.AXIS_VSCROLL), dh = e.getAxisValue(MotionEvent.AXIS_HSCROLL);
            wheelAcc += Math.abs(dh) > Math.abs(dv) ? -dh : dv;            // обычное колесо: вверх — громче; боковое — как на главном экране
            if (Math.abs(wheelAcc) >= 1f) {
                volStep(wheelAcc > 0 ? 1 : -1);
                wheelAcc = 0;
            }
            return true;
        }
        return super.onGenericMotionEvent(e);
    }

    // ---------- панель качества (по клику мыши) ----------
    private LinearLayout buildBar() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xB0161A22);
        g.setCornerRadius(dp(26));
        g.setStroke(1, 0x33FFFFFF);
        l.setBackground(g);
        addBtn(l, "4K", "4k");
        addBtn(l, "1080p", "hd");
        return l;
    }

    private void addBtn(LinearLayout l, String label, final String q) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTag(q);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        t.setPadding(dp(22), dp(8), dp(22), dp(8));
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!q.equals(prefs().getString("mood_q", "4k"))) {
                    prefs().edit().putString("mood_q", q).apply();
                    clip = 0;
                    next(true);
                }
                paintBar();
                bump();
            }
        });
        l.addView(t);
    }

    private void paintBar() {
        String q = uhd() ? "4k" : "hd";
        for (int i = 0; i < bar.getChildCount(); i++) {
            TextView t = (TextView) bar.getChildAt(i);
            boolean on = q.equals(t.getTag());
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(20));
            g.setColor(on ? 0xFF2FD795 : 0x00000000);
            t.setBackground(g);
            t.setTextColor(on ? 0xFF06140E : 0xDDFFFFFF);
        }
    }

    private final Runnable hideBar = new Runnable() { public void run() { bar.setVisibility(View.GONE); } };

    private void showBar() { paintBar(); bar.setVisibility(View.VISIBLE); bump(); }

    private void bump() { h.removeCallbacks(hideBar); h.postDelayed(hideBar, 4000); }

    // ---------- выбор и подготовка ролика ----------
    private static final String[] UHD = {"uhd_3840_2160", "uhd_4096_2160", "hd_1920_1080"};
    private static final String[] HD = {"hd_1920_1080", "uhd_3840_2160"};

    private File cacheFile(long id, String res) {
        File d = new File(getFilesDir(), "moods");
        d.mkdirs();
        return new File(d, id + "_" + res + ".mp4");
    }

    /** Найти рабочую ссылку на ролик clip (или следующий), затем включить. */
    private void next(final boolean reset) {
        final int my = ++gen;
        if (clips.isEmpty()) { msg.setText("Нет роликов"); return; }
        if (reset) msg.setText("Загрузка…");
        final boolean q4k = uhd();
        new Thread(new Runnable() {
            public void run() {
                for (int tries = 0; tries < clips.size() && alive && my == gen; tries++) {
                    long[] c = clips.get(clip % clips.size());
                    String[] resList = q4k ? UHD : HD;
                    for (String res : resList) {                       // уже скачанный — включается сразу
                        File f = cacheFile(c[0], res);
                        if (f.exists() && f.length() > 100000) { f.setLastModified(System.currentTimeMillis()); post(my, f.getAbsolutePath()); return; }
                    }
                    for (String res : resList) {
                        LinkedHashSet<Long> fps = new LinkedHashSet<Long>();
                        fps.add(c[1]); fps.add(30L); fps.add(25L); fps.add(24L); fps.add(60L); fps.add(50L);
                        for (long f : fps) {
                            String u = "https://videos.pexels.com/video-files/" + c[0] + "/" + c[0] + "-" + res + "_" + f + "fps.mp4";
                            if (!alive || my != gen) return;
                            if (exists(u)) { cache(u, cacheFile(c[0], res)); post(my, u); return; }
                        }
                    }
                    clip++;
                }
                h.post(new Runnable() { public void run() { if (my == gen) msg.setText("Видео недоступно — проверь интернет"); } });
            }
        }, "mood-resolve").start();
    }

    private void post(final int my, final String src) {
        h.post(new Runnable() { public void run() { if (my == gen && alive) play(src); } });
    }

    private static boolean exists(String u) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new java.net.URL(u).openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            c.setRequestProperty("User-Agent", Net.UA);
            c.setRequestProperty("Range", "bytes=0-0");
            int code = c.getResponseCode();
            return code == 200 || code == 206;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static volatile boolean caching = false;

    /** Скачать ролик на приставку в фоне, чтобы в следующий раз играть с диска. */
    private void cache(final String u, final File dst) {
        if (caching || dst.exists()) return;
        caching = true;
        new Thread(new Runnable() {
            public void run() {
                File part = new File(dst.getPath() + ".part");
                try {
                    HttpURLConnection c = (HttpURLConnection) new java.net.URL(u).openConnection();
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", Net.UA);
                    InputStream in = c.getInputStream();
                    FileOutputStream out = new FileOutputStream(part);
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                    out.close();
                    in.close();
                    if (part.length() > 100000) part.renameTo(dst); else part.delete();
                } catch (Exception e) {
                    part.delete();
                } finally {
                    caching = false;
                }
            }
        }, "mood-cache").start();
    }

    // ---------- воспроизведение ----------
    private void play(String src) {
        if (!surfaceReady) { pendingSrc = src; return; }
        releasePlayer();
        try {
            mp = new MediaPlayer();
            mp.setDisplay(sv.getHolder());
            if (src.startsWith("/")) mp.setDataSource(src);
            else {
                java.util.HashMap<String, String> hd = new java.util.HashMap<String, String>();
                hd.put("User-Agent", Net.UA);
                mp.setDataSource(this, android.net.Uri.parse(src), hd);
            }
            mp.setLooping(true);
            mp.setVolume(0f, 0f);                    // звук даёт синтезатор — без щелчка на стыке петли
            mp.setScreenOnWhilePlaying(true);
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer p) {
                    fit(p.getVideoWidth(), p.getVideoHeight());
                    p.start();
                    msg.setText("");
                    h.removeCallbacks(rotate);
                    if (clips.size() > 1) h.postDelayed(rotate, ROTATE_MS);
                    title.animate().alpha(0f).setStartDelay(1200).setDuration(900).start();
                }
            });
            mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override public void onVideoSizeChanged(MediaPlayer p, int w, int hh) { fit(w, hh); }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer p, int what, int extra) {
                    clip++;                         // ролик не пошёл — берём следующий
                    next(false);
                    return true;
                }
            });
            mp.prepareAsync();
        } catch (Exception e) {
            clip++;
            next(false);
        }
    }

    private static final long ROTATE_MS = 3 * 60 * 1000;
    /** Раз в несколько минут — следующий ролик того же настроения. */
    private final Runnable rotate = new Runnable() { public void run() {
        if (!alive || clips.size() < 2) return;
        clip++;
        next(false);
    } };

    /** Кэш роликов не больше ~4 ГБ: старые удаляются первыми. */
    private void pruneCache() {
        try {
            File[] fs = new File(getFilesDir(), "moods").listFiles();
            if (fs == null) return;
            java.util.Arrays.sort(fs, new java.util.Comparator<File>() {
                public int compare(File a, File b) { return Long.compare(b.lastModified(), a.lastModified()); }
            });
            long total = 0;
            for (File f : fs) {
                total += f.length();
                if (total > 4L * 1024 * 1024 * 1024 || f.getName().endsWith(".part")) f.delete();
            }
        } catch (Throwable ignored) { }
    }

    /** Заполнить экран без чёрных полос: лишнее по краям обрезается. */
    private void fit(int vw, int vh) {
        if (vw <= 0 || vh <= 0) return;
        int W = root.getWidth(), H = root.getHeight();
        if (W <= 0 || H <= 0) return;
        float s = Math.max(W / (float) vw, H / (float) vh);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(vw * s), Math.round(vh * s), Gravity.CENTER);
        sv.setLayoutParams(lp);
    }

    private void releasePlayer() {
        if (mp != null) {
            try { mp.release(); } catch (Throwable ignored) { }
            mp = null;
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) {
        surfaceReady = true;
        if (pendingSrc != null) { String s = pendingSrc; pendingSrc = null; play(s); }
        else if (mp != null) mp.setDisplay(holder);
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int f, int w, int hh) { }

    @Override public void surfaceDestroyed(SurfaceHolder holder) { surfaceReady = false; }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    @Override public void onBackPressed() { finish(); }

    @Override public boolean onKeyDown(int code, KeyEvent e) {
        if (code == KeyEvent.KEYCODE_FORWARD) { finish(); return true; }
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_DPAD_UP) { volStep(1); return true; }
        if (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_DPAD_DOWN) { volStep(-1); return true; }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) { showBar(); return true; }
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) && bar.getVisibility() == View.VISIBLE) {
            prefs().edit().putString("mood_q", uhd() ? "hd" : "4k").apply();
            clip = 0; next(true); paintBar(); bump(); return true;
        }
        if ((code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MEDIA_NEXT) && clips.size() > 1) { clip++; next(false); return true; }
        if ((code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS) && clips.size() > 1) { clip += clips.size() - 1; next(false); return true; }
        return super.onKeyDown(code, e);
    }

    @Override protected void onResume() { super.onResume(); immersive(); VolumeService.ownScreens++; }

    @Override protected void onPause() { super.onPause(); VolumeService.ownScreens = Math.max(0, VolumeService.ownScreens - 1); }

    @Override protected void onStop() { super.onStop(); finish(); }

    @Override protected void onDestroy() {
        alive = false;
        gen++;
        h.removeCallbacksAndMessages(null);
        if (amb != null) amb.stop();
        releasePlayer();
        super.onDestroy();
    }
}
