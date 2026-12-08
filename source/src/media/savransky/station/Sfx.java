package media.savransky.station;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/**
 * Мягкие звуки нажатий вместо системных «щелчков» Android — в духе Apple TV:
 * короткий глухой «тик» при перемещении, лёгкий «тап» при выборе, тихий спад при «Назад».
 * Звуки синтезируются один раз и играются без задержки.
 */
final class Sfx {
    static final int SR = 44100;
    private static AudioTrack tick, tap, back;
    private static long lastTick = 0;

    /** Короткий звук: f0→f1 Гц, длительность ms, громкость vol, «тело» body (0 — чистый тон, 1 — с шорохом). */
    static short[] synth(double f0, double f1, int ms, double vol, double body) {
        int n = SR * ms / 1000;
        short[] s = new short[n];
        double ph = 0, lp = 0;
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < n; i++) {
            double t = i / (double) n;
            double f = f0 * Math.pow(f1 / f0, t);
            ph += 2 * Math.PI * f / SR;
            double env = Math.min(1, i / (SR * .0015)) * Math.exp(-t * 6.5);   // быстрая атака, мягкий хвост
            lp += .25 * (r.nextGaussian() - lp);
            double v = (Math.sin(ph) * (1 - body) + (Math.sin(ph) * .6 + lp * .4) * body) * env * vol;
            s[i] = (short) (Math.tanh(v) * 32000);
        }
        return s;
    }

    private static AudioTrack make(short[] pcm) {
        try {
            AudioTrack a = new AudioTrack(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                    new AudioFormat.Builder().setSampleRate(SR).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build(),
                    pcm.length * 2, AudioTrack.MODE_STATIC, 0);
            a.write(pcm, 0, pcm.length);
            return a;
        } catch (Throwable t) { return null; }
    }

    private static synchronized void init() {
        if (tick != null) return;
        tick = make(synth(2300, 1700, 28, .16, .35));
        tap = make(synth(900, 1300, 70, .26, .15));
        back = make(synth(800, 480, 90, .2, .2));
    }

    private static void play(AudioTrack a) {
        if (a == null) return;
        try {
            if (a.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) a.stop();
            a.reloadStaticData();
            a.play();
        } catch (Throwable ignored) { }
    }

    static void play(String what) {
        init();
        if ("tick".equals(what)) {
            long now = System.currentTimeMillis();
            if (now - lastTick < 45) return;                   // при удержании стрелки — не трещать
            lastTick = now;
            play(tick);
        } else if ("tap".equals(what)) play(tap);
        else if ("back".equals(what)) play(back);
    }
}
