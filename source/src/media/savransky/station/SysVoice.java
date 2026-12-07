package media.savransky.station;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.List;

/**
 * Системное распознавание речи Android (SpeechRecognizer) — через установленный распознаватель,
 * например Marmalade STT. События уходят в интерфейс как "sr": ready / level / partial / final / error.
 */
final class SysVoice {
    private static SpeechRecognizer sr;

    /** Установленные распознаватели: "пакет/класс" через запятую. */
    static String services(Context c) {
        StringBuilder b = new StringBuilder();
        List<ResolveInfo> l = c.getPackageManager().queryIntentServices(new Intent(RecognitionService.SERVICE_INTERFACE), 0);
        for (ResolveInfo r : l) {
            if (r.serviceInfo == null) continue;
            if (b.length() > 0) b.append(',');
            b.append(r.serviceInfo.packageName).append('/').append(r.serviceInfo.name);
        }
        return b.toString();
    }

    static String current(Context c) {
        String s = android.provider.Settings.Secure.getString(c.getContentResolver(), "voice_recognition_service");
        return s == null ? "" : s;
    }

    /** Сделать распознаватель из пакета pkg системным (нужно право WRITE_SECURE_SETTINGS — его выдал скрипт «система»). */
    static boolean makeDefault(Context c, String pkg) {
        for (String s : services(c).split(",")) {
            if (s.startsWith(pkg + "/")) {
                ComponentName cn = ComponentName.unflattenFromString(s);
                return cn != null && Admin.putSecure(c, "voice_recognition_service", cn.flattenToString());
            }
        }
        return false;
    }

    static boolean available(Context c) {
        return SpeechRecognizer.isRecognitionAvailable(c) && services(c).length() > 0;
    }

    static void start(Context c) {
        cancel();
        try {
            ComponentName cn = ComponentName.unflattenFromString(current(c));
            sr = cn != null ? SpeechRecognizer.createSpeechRecognizer(c, cn) : SpeechRecognizer.createSpeechRecognizer(c);
        } catch (Throwable t) {
            Events.emit("sr", "{\"t\":\"error\",\"msg\":" + Json.q(String.valueOf(t.getMessage())) + "}");
            return;
        }
        sr.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle b) { Events.emit("sr", "{\"t\":\"ready\"}"); }
            public void onBeginningOfSpeech() { }
            public void onRmsChanged(float db) { Events.emit("sr", "{\"t\":\"level\",\"lv\":" + Math.max(0, Math.min(100, (int) ((db + 2) * 8))) + "}"); }
            public void onBufferReceived(byte[] b) { }
            public void onEndOfSpeech() { }
            public void onError(int e) { Events.emit("sr", "{\"t\":\"error\",\"code\":" + e + "}"); }
            public void onResults(Bundle b) { Events.emit("sr", "{\"t\":\"final\",\"text\":" + Json.q(first(b)) + "}"); }
            public void onPartialResults(Bundle b) { Events.emit("sr", "{\"t\":\"partial\",\"text\":" + Json.q(first(b)) + "}"); }
            public void onEvent(int t, Bundle b) { }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        try { sr.startListening(i); } catch (Throwable t) {
            Events.emit("sr", "{\"t\":\"error\",\"msg\":" + Json.q(String.valueOf(t.getMessage())) + "}");
        }
    }

    private static String first(Bundle b) {
        ArrayList<String> l = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return l == null || l.isEmpty() ? "" : l.get(0);
    }

    static void stop() { if (sr != null) try { sr.stopListening(); } catch (Throwable ignored) { } }

    static void cancel() {
        if (sr != null) {
            try { sr.cancel(); sr.destroy(); } catch (Throwable ignored) { }
            sr = null;
        }
    }
}
