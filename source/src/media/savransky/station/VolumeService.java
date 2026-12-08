package media.savransky.station;

import android.accessibilityservice.AccessibilityService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.media.AudioManager;
import android.os.Handler;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * Громкость мышью поверх любых приложений.
 * В чужом приложении кнопка мыши «Вперёд» показывает индикатор громкости;
 * пока он на экране, любое колесо мыши делает громче или тише.
 */
public class VolumeService extends AccessibilityService {
    static VolumeService self;
    /** Сколько экранов Media Station сейчас на экране (главный, настроение) — там колесо обрабатывают они сами. */
    static volatile int ownScreens = 0;
    private String fg = "";
    private WindowManager wm;
    private Hud hud;
    private final Handler h = new Handler();
    private final Runnable hide = new Runnable() {
        @Override
        public void run() { close(); }
    };

    static boolean enabledPref(Context c) {
        return Updater.prefs(c).getBoolean("gvol", true);
    }

    static boolean isOn(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_accessibility_services");
        String me = new ComponentName(c, VolumeService.class).flattenToString();
        return s != null && s.contains(me);
    }

    /** Включить службу самим (если выдано WRITE_SECURE_SETTINGS — это делает скрипт установки). */
    static boolean ensureEnabled(final Context c) {
        if (isOn(c) && self == null && Admin.canSecure(c)) {
            // включена, но Android её не запустил (бывает после обновления) — выключаем и включаем заново
            final String me = new ComponentName(c, VolumeService.class).flattenToString();
            final String s = Settings.Secure.getString(c.getContentResolver(), "enabled_accessibility_services");
            String without = s.replace(":" + me, "").replace(me + ":", "").replace(me, "");
            Admin.putSecure(c, "enabled_accessibility_services", without);
            new Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                public void run() {
                    Admin.putSecure(c, "enabled_accessibility_services", s);
                    Admin.putSecure(c, "accessibility_enabled", "1");
                }
            }, 1200);
            return true;
        }
        if (isOn(c)) return true;
        if (!Admin.canSecure(c)) return false;
        String me = new ComponentName(c, VolumeService.class).flattenToString();
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_accessibility_services");
        String v = s == null || s.length() == 0 ? me : s + ":" + me;
        Admin.putSecure(c, "enabled_accessibility_services", v);
        Admin.putSecure(c, "accessibility_enabled", "1");
        return isOn(c);
    }

    @Override
    protected void onServiceConnected() {
        self = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        listenWheel();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.getPackageName() != null) {
            String p = e.getPackageName().toString();
            String cls = e.getClassName() == null ? "" : e.getClassName().toString();
            if (p.equals("com.android.systemui")) return;
            // своя шкала громкости — не «открытое приложение»: считаем Media Station открытой только по её экранам
            if (p.equals(getPackageName()) && !cls.endsWith("Activity")) return;
            if (hud != null && p.equals(getPackageName()) && !cls.startsWith(getPackageName())) return;
            fg = p;
            h.post(new Runnable() { public void run() { hideRing(); } });
            return;
        }
        int t = e.getEventType();
        if (t == AccessibilityEvent.TYPE_VIEW_FOCUSED) {
            final android.view.accessibility.AccessibilityNodeInfo n = e.getSource();
            if (n == null) return;
            h.post(new Runnable() { public void run() { ringOn(n); } });
        } else if (t == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            h.post(new Runnable() { public void run() { ringRefresh(); } });
        }
    }

    // ---------- подсветка выбранного в чужих приложениях ----------
    private static volatile long lastKeyAt = 0;
    private View ring;
    private android.view.accessibility.AccessibilityNodeInfo ringNode;
    private boolean ringEdit;
    private final Runnable ringIdle = new Runnable() { public void run() { if (!ringEdit) hideRing(); } };

    static boolean ringPref(Context c) { return Updater.prefs(c).getBoolean("ring", true); }

    private void ringOn(android.view.accessibility.AccessibilityNodeInfo n) {
        if (wm == null || !ringPref(this)) return;
        CharSequence pk = n.getPackageName();
        if (pk != null && pk.toString().equals(getPackageName())) { hideRing(); return; }   // у Media Station своя подсветка
        boolean edit = n.isEditable();
        if (!edit && System.currentTimeMillis() - lastKeyAt > 1500) { hideRing(); return; }  // мышью — подсветка не нужна
        ringNode = n;
        ringEdit = edit;
        placeRing();
    }

    private void ringRefresh() {
        if (ringNode == null) return;
        try { if (!ringNode.refresh() || !ringNode.isFocused()) { hideRing(); return; } } catch (Throwable e) { hideRing(); return; }
        placeRing();
    }

    private void placeRing() {
        android.graphics.Rect r = new android.graphics.Rect();
        ringNode.getBoundsInScreen(r);
        if (r.width() < 8 || r.height() < 8) { hideRing(); return; }
        final float k = getResources().getDisplayMetrics().widthPixels / 1920f;
        int pad = (int) (8 * k), lab = ringEdit ? (int) (46 * k) : 0;
        WindowManager.LayoutParams lp;
        if (ring == null) {
            ring = new View(this) {
                final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas c) {
                    float kk = getResources().getDisplayMetrics().widthPixels / 1920f, pd = 8 * kk;
                    float lb = ringEdit ? 46 * kk : 0;
                    RectF b = new RectF(pd, pd, getWidth() - pd, getHeight() - pd - lb);
                    p.setStyle(Paint.Style.STROKE);
                    p.setColor(Color.argb(70, 47, 215, 149)); p.setStrokeWidth(12 * kk); c.drawRoundRect(b, 16 * kk, 16 * kk, p);
                    p.setColor(Color.rgb(47, 215, 149)); p.setStrokeWidth(4 * kk); c.drawRoundRect(b, 14 * kk, 14 * kk, p);
                    if (ringEdit) {
                        String t = "✎  поле ввода — печатай с телефона или клавиатурой";
                        p.setStyle(Paint.Style.FILL); p.setTextSize(20 * kk);
                        float tw = p.measureText(t), x = pd, y = getHeight() - lb + 8 * kk;
                        p.setColor(Color.rgb(47, 215, 149));
                        c.drawRoundRect(new RectF(x, y, x + tw + 28 * kk, y + 34 * kk), 17 * kk, 17 * kk, p);
                        p.setColor(Color.rgb(3, 23, 14)); c.drawText(t, x + 14 * kk, y + 24 * kk, p);
                    }
                }
            };
            lp = new WindowManager.LayoutParams(1, 1, 2032,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
        } else lp = (WindowManager.LayoutParams) ring.getLayoutParams();
        lp.x = r.left - pad; lp.y = r.top - pad; lp.width = r.width() + pad * 2; lp.height = r.height() + pad * 2 + lab;
        try {
            if (ring.getParent() == null) wm.addView(ring, lp); else wm.updateViewLayout(ring, lp);
            ring.invalidate();
        } catch (Throwable ignored) { }
        h.removeCallbacks(ringIdle);
        h.postDelayed(ringIdle, 6000);
    }

    private void hideRing() {
        ringNode = null;
        h.removeCallbacks(ringIdle);
        if (ring != null) { try { wm.removeView(ring); } catch (Throwable ignored) { } ring = null; }
    }

    /** Найти поле ввода на экране (сначала выбранное, потом поиск, потом первое видимое). */
    private android.view.accessibility.AccessibilityNodeInfo findField() {
        android.view.accessibility.AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        android.view.accessibility.AccessibilityNodeInfo f = root.findFocus(android.view.accessibility.AccessibilityNodeInfo.FOCUS_INPUT);
        if (f != null && f.isEditable()) return f;
        java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo> q = new java.util.ArrayDeque<android.view.accessibility.AccessibilityNodeInfo>();
        q.add(root);
        android.view.accessibility.AccessibilityNodeInfo first = null;
        int seen = 0;
        while (!q.isEmpty() && seen++ < 1500) {
            android.view.accessibility.AccessibilityNodeInfo n = q.poll();
            if (n == null) continue;
            if (n.isEditable() && n.isVisibleToUser()) {
                String id = (n.getViewIdResourceName() + " " + n.getText() + " " + n.getContentDescription()).toLowerCase();
                if (id.contains("search") || id.contains("поиск") || id.contains("query")) return n;
                if (first == null) first = n;
            }
            for (int i = 0; i < n.getChildCount(); i++) q.add(n.getChild(i));
        }
        return first;
    }

    private android.view.accessibility.AccessibilityNodeInfo grabField() {
        android.view.accessibility.AccessibilityNodeInfo n = findField();
        if (n == null) return null;
        if (!n.isFocused()) {
            n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
            n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_FOCUS);
        }
        lastKeyAt = System.currentTimeMillis();
        ringNode = n; ringEdit = true; placeRing();
        return n;
    }

    @Override
    public void onInterrupt() {}

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        int kc = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && (kc >= KeyEvent.KEYCODE_DPAD_UP && kc <= KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER || kc == KeyEvent.KEYCODE_BACK)) {
            lastKeyAt = System.currentTimeMillis();
            if (ownScreens == 0 && Updater.prefs(this).getBoolean("sfx", true))
                Sfx.play(kc == KeyEvent.KEYCODE_BACK ? "back" : kc == KeyEvent.KEYCODE_DPAD_CENTER || kc == KeyEvent.KEYCODE_ENTER ? "tap" : "tick");
        }
        // кнопка 8 мыши («Назад»): короткое нажатие — «Назад», удержание — голос (удержание ловит служба колеса)
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK && (e.getSource() & android.view.InputDevice.SOURCE_MOUSE) == android.view.InputDevice.SOURCE_MOUSE
                && WheelDaemonSeen.alive()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) backDownAt = System.currentTimeMillis();
            else if (e.getAction() == KeyEvent.ACTION_UP && voiceAt < backDownAt) {   // держали ради голоса — «Назад» не нужен
                try { performGlobalAction(GLOBAL_ACTION_BACK); } catch (Throwable ignored) { }
            }
            return true;
        }
        if (e.getKeyCode() != KeyEvent.KEYCODE_FORWARD) return false;
        if (ownScreens > 0) return false;                     // на главном экране и в настроении кнопки обрабатывает Media Station
        if (!enabledPref(this)) return false;
        // кнопка 7 в приложениях: удержание — домой (это ловит служба колеса напрямую от мыши),
        // короткое нажатие ничего не делает — и не уходит в приложение
        return true;
    }

    /** Боковое колесо от системной службы (WheelDaemon): громкость поверх любого приложения, без кнопки. */
    private volatile java.net.DatagramSocket wheelSock;
    private float wheelAcc = 0;
    static volatile long lastWheel = 0;
    static volatile long homeAt = 0;
    static volatile long voiceAt = 0;
    private static volatile long backDownAt = 0;                     // когда служба колеса последний раз включила голос
    private static long lastHoldAt = 0;
    /** Удержание кнопки 7 могут поймать и Android, и служба колеса — срабатываем один раз. */
    static synchronized boolean claimHold() {
        long now = System.currentTimeMillis();
        if (now - lastHoldAt < 1500) return false;
        lastHoldAt = now;
        return true;
    }                      // когда служба колеса последний раз отправила «домой»

    private void listenWheel() {
        if (wheelSock != null) return;
        Thread t = new Thread(new Runnable() {
            public void run() {
                try {
                    wheelSock = new java.net.DatagramSocket(WheelDaemon.PORT, java.net.InetAddress.getByName("127.0.0.1"));
                    byte[] b = new byte[8192];
                    while (wheelSock != null) {
                        java.net.DatagramPacket p = new java.net.DatagramPacket(b, b.length);
                        wheelSock.receive(p);
                        String s = new String(p.getData(), 0, p.getLength(), "UTF-8");
                        WheelDaemonSeen.at = System.currentTimeMillis();
                        if (s.startsWith("ping")) {
                            String[] q = s.split(":");
                            if (q.length >= 3) try { Power.tick(VolumeService.this, Long.parseLong(q[1]), q[2]); } catch (Throwable ignored) { }
                            continue;
                        }
                        if (s.equals("voice") && !Updater.prefs(VolumeService.this).getBoolean("voice_on", false)) continue;   // голос выключен — кнопка 8 просто «Назад»
                        if (s.equals("voice")) {                       // удержание кнопки 8 — голос
                            voiceAt = System.currentTimeMillis();
                            h.post(new Runnable() { public void run() {
                                if (ownScreens > 0) { Events.emit("mouse", "{\"btn\":\"voice\"}"); return; }
                                android.content.Intent i = new android.content.Intent(VolumeService.this, MainActivity.class);
                                i.putExtra("voice", true);
                                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                                try { startActivity(i); } catch (Throwable ignored) { }
                            } });
                            continue;
                        }
                        if (s.equals("voiceup")) { Events.emit("mouse", "{\"btn\":\"voiceup\"}"); continue; }
                        if (s.equals("home")) {
                            homeAt = System.currentTimeMillis();
                            h.post(new Runnable() { public void run() {
                                if (!claimHold()) return;
                                if (ownScreens == 0) hold.run();                                  // приложение или сайт — домой
                                else Events.emit("mouse", "{\"btn\":\"fwdhold\"}");         // главный экран — настройки
                            } });
                            continue;
                        }
                        if (s.equals("rfield") || s.startsWith("rpin:") || s.startsWith("rpaired:") || s.startsWith("vol:") || s.startsWith("rtext:") || s.startsWith("rcur:")) {
                            final String msg = s;
                            h.post(new Runnable() { public void run() { remote(msg); } });
                            continue;
                        }
                        if (!s.startsWith("h")) continue;
                        final int v = Integer.parseInt(s.substring(1).trim());
                        lastWheel = System.currentTimeMillis();
                        h.post(new Runnable() { public void run() { onWheel(v); } });
                    }
                } catch (Throwable ignored) { }
            }
        }, "wheel");
        t.setDaemon(true);
        t.start();
    }

    // ---------- пульт в телефоне ----------
    private android.widget.TextView card;
    private View cursor;
    private final Runnable hideCard = new Runnable() { public void run() { if (card != null) { try { wm.removeView(card); } catch (Throwable ignored) { } card = null; } } };
    private final Runnable hideCursor = new Runnable() { public void run() { if (cursor != null) { try { wm.removeView(cursor); } catch (Throwable ignored) { } cursor = null; } } };

    private void showCard(CharSequence text, long ms) {
        if (wm == null) return;
        h.removeCallbacks(hideCard);
        if (card == null) {
            card = new android.widget.TextView(this);
            float k = getResources().getDisplayMetrics().widthPixels / 1920f;
            card.setTextColor(Color.WHITE);
            card.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 34 * k);
            card.setGravity(android.view.Gravity.CENTER);
            card.setPadding((int) (56 * k), (int) (30 * k), (int) (56 * k), (int) (34 * k));
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(Color.argb(240, 24, 26, 36));
            bg.setCornerRadius(36 * k);
            bg.setStroke((int) Math.max(1, 2 * k), Color.argb(90, 47, 215, 149));
            card.setBackground(bg);
            card.setLineSpacing(0, 1.15f);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2, 2032,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL;
            lp.y = (int) (70 * k);
            try { wm.addView(card, lp); } catch (Throwable t) { card = null; return; }
        }
        card.setText(text);
        h.postDelayed(hideCard, ms);
    }

    private void remote(String m) {
        if (m.startsWith("rpin:")) {
            String pin = m.substring(5);
            android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder("Пульт в телефоне — введи код\n");
            int st = b.length();
            b.append(pin.replace("", " ").trim());
            b.setSpan(new android.text.style.RelativeSizeSpan(2.6f), st, b.length(), 0);
            b.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, b.length(), 0);
            b.setSpan(new android.text.style.ForegroundColorSpan(Color.rgb(47, 215, 149)), st, b.length(), 0);
            showCard(b, 120000);
        } else if (m.startsWith("rpaired:")) {
            showCard("Подключено: " + m.substring(8) + "\nтеперь им можно управлять приставкой", 4000);
        } else if (m.startsWith("vol:")) {
            try {
                int d = Integer.parseInt(m.substring(4));
                if (hud == null) open(false);
                step(d > 0 ? 1 : -1);
            } catch (Throwable ignored) { }
        } else if (m.startsWith("rtext:")) {
            boolean enter = m.charAt(6) == '1';
            String t = "";
            try { t = new String(android.util.Base64.decode(m.substring(7), android.util.Base64.DEFAULT), "UTF-8"); } catch (Throwable ignored) { }
            if (ownScreens > 0) { Events.emit("rtext", "{\"v\":" + Json.q(t) + ",\"enter\":" + enter + "}"); return; }
            SiteActivity site = SiteActivity.top;
            if (site != null) { site.remoteText(t, enter); return; }
            boolean ok = false;
            try {
                android.view.accessibility.AccessibilityNodeInfo n = grabField();
                if (n != null) {
                    android.os.Bundle a = new android.os.Bundle();
                    a.putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, t);
                    ok = n.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT, a);
                }
            } catch (Throwable ignored) { }
            if (!ok) showCard("На экране нет поля для ввода", 2500);
            else if (enter) Power.daemon("key:enter");
        } else if (m.equals("rfield")) {
            if (ownScreens > 0) { Events.emit("rfield", "{}"); return; }
            SiteActivity site = SiteActivity.top;
            if (site != null) { site.remoteField(); return; }
            if (grabField() == null) showCard("На экране нет поля для ввода", 2500);
        } else if (m.startsWith("rcur:")) {
            String[] p = m.substring(5).split(",");
            try { cursorAt(Integer.parseInt(p[0]), Integer.parseInt(p[1])); } catch (Throwable ignored) { }
        }
    }

    /** Свой курсор — когда мышь не подключена. */
    private void cursorAt(int x, int y) {
        if (wm == null) return;
        h.removeCallbacks(hideCursor);
        float k = getResources().getDisplayMetrics().widthPixels / 1920f;
        int sz = (int) (30 * k);
        WindowManager.LayoutParams lp;
        if (cursor == null) {
            cursor = new View(this) {
                final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas c) {
                    float r = getWidth() / 2f;
                    p.setStyle(Paint.Style.FILL); p.setColor(Color.argb(230, 255, 255, 255)); c.drawCircle(r, r, r * .62f, p);
                    p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(r * .18f); p.setColor(Color.argb(200, 20, 20, 20)); c.drawCircle(r, r, r * .62f, p);
                }
            };
            lp = new WindowManager.LayoutParams(sz, sz, 2032,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
            lp.x = x - sz / 2; lp.y = y - sz / 2;
            try { wm.addView(cursor, lp); } catch (Throwable t) { cursor = null; return; }
        } else {
            lp = (WindowManager.LayoutParams) cursor.getLayoutParams();
            lp.x = x - sz / 2; lp.y = y - sz / 2;
            try { wm.updateViewLayout(cursor, lp); } catch (Throwable ignored) { }
        }
        h.postDelayed(hideCursor, 4000);
    }

    private void onWheel(int v) {
        if (ownScreens > 0) return;                            // в Media Station колесо обрабатывает она сама
        if (!enabledPref(this)) return;
        if (hud == null) open(false);
        wheelAcc += -v;                                        // то же направление, что на главном экране и в настроениях
        if (Math.abs(wheelAcc) >= 1) { step(wheelAcc > 0 ? 1 : -1); wheelAcc = 0; }
    }

    private boolean held = false;
    /** Удержание «Вперёд» в любом приложении — на главный экран Media Station. */
    private final Runnable hold = new Runnable() {
        @Override public void run() {
            held = true;
            close();
            try { if (performGlobalAction(GLOBAL_ACTION_HOME)) return; } catch (Throwable ignored) { }
            android.content.Intent i = new android.content.Intent(VolumeService.this, MainActivity.class);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            try { startActivity(i); } catch (Throwable ignored) { }
        }
    };

    private void open() { open(true); }

    /** touch=false — шкала только показывается и не мешает кликам в приложении. */
    private void open(boolean touch) {
        if (wm == null) return;
        hud = new Hud(this);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                2032 /* TYPE_ACCESSIBILITY_OVERLAY */,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | (touch ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
                PixelFormat.TRANSLUCENT);
        try {
            wm.addView(hud, lp);
        } catch (Throwable t) {
            hud = null;
            return;
        }
        bump();
    }

    void close() {
        h.removeCallbacks(hide);
        if (hud != null) {
            try { wm.removeView(hud); } catch (Throwable ignored) {}
            hud = null;
        }
    }

    void bump() {
        h.removeCallbacks(hide);
        h.postDelayed(hide, 2500);
        if (hud != null) hud.invalidate();
    }

    void step(int d) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int v = Math.max(0, Math.min(max, am.getStreamVolume(AudioManager.STREAM_MUSIC) + d));
        am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0);
        bump();
    }

    @Override
    public void onDestroy() {
        close();
        try { if (wheelSock != null) wheelSock.close(); } catch (Throwable ignored) { }
        wheelSock = null;
        if (self == this) self = null;
        super.onDestroy();
    }

    /** Индикатор громкости в стиле Media Station, ловит прокрутку колёс мыши по всему экрану. */
    static final class Hud extends View {
        private final VolumeService s;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float acc = 0;

        Hud(VolumeService s) {
            super(s);
            this.s = s;
            setFocusable(false);
        }

        @Override
        public boolean onGenericMotionEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
                float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
                if (v == 0) v = -e.getAxisValue(MotionEvent.AXIS_HSCROLL);   // боковое колесо — в ту же сторону, что на главном экране
                acc += v;
                if (Math.abs(acc) >= 1f) {
                    s.step(acc > 0 ? 1 : -1);
                    acc = 0;
                }
                return true;
            }
            if (e.getActionMasked() == MotionEvent.ACTION_HOVER_MOVE) { s.bump(); return true; }
            return super.onGenericMotionEvent(e);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) s.close();
            return true;
        }

        @Override
        protected void onDraw(Canvas c) {
            AudioManager am = (AudioManager) getContext().getSystemService(AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            float k = getWidth() / 1920f;
            float w = 520 * k, hh = 84 * k, x = (getWidth() - w) / 2, y = 48 * k;
            RectF r = new RectF(x, y, x + w, y + hh);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.argb(225, 30, 32, 42));
            c.drawRoundRect(r, hh / 2, hh / 2, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.5f * k);
            p.setColor(Color.argb(60, 255, 255, 255));
            c.drawRoundRect(r, hh / 2, hh / 2, p);
            // динамик
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            float cx = x + 44 * k, cy = y + hh / 2;
            c.drawRect(cx - 12 * k, cy - 8 * k, cx - 2 * k, cy + 8 * k, p);
            android.graphics.Path sp = new android.graphics.Path();
            sp.moveTo(cx - 2 * k, cy - 8 * k); sp.lineTo(cx + 12 * k, cy - 18 * k); sp.lineTo(cx + 12 * k, cy + 18 * k); sp.lineTo(cx - 2 * k, cy + 8 * k); sp.close();
            c.drawPath(sp, p);
            // полоса
            float bx = x + 84 * k, bw = w - 200 * k, by = cy - 5 * k;
            p.setColor(Color.argb(55, 255, 255, 255));
            c.drawRoundRect(new RectF(bx, by, bx + bw, by + 10 * k), 5 * k, 5 * k, p);
            p.setColor(Color.WHITE);
            float f = max > 0 ? cur / (float) max : 0;
            c.drawRoundRect(new RectF(bx, by, bx + bw * f, by + 10 * k), 5 * k, 5 * k, p);
            p.setTextSize(30 * k);
            p.setFakeBoldText(true);
            String t = Math.round(f * 100) + "%";
            c.drawText(t, x + w - 36 * k - p.measureText(t), cy + 11 * k, p);
            p.setFakeBoldText(false);
        }
    }
}
