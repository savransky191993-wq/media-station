package media.savransky.station;

import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;

/** Передаёт события из фоновых потоков в интерфейс: window.boxEvent(name, data). */
final class Events {
    private Events() {}

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    static volatile WebView web;

    static void emit(final String name, final String json) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                WebView w = web;
                if (w == null) return;
                try {
                    w.evaluateJavascript("window.boxEvent&&window.boxEvent(" + Json.q(name) + "," + json + ")", null);
                } catch (Throwable ignored) {
                }
            }
        });
    }
}
