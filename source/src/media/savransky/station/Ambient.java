package media.savransky.station;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.Random;

/**
 * Живой звук настроения, который синтезируется на лету — без файлов и без повторов:
 * fire — треск дров, rain — дождь, sea — прибой. Плавно появляется и исчезает.
 */
final class Ambient {
    private static final int SR = 44100;
    private final String kind;
    private volatile boolean run = true;
    private Thread t;

    Ambient(String kind) { this.kind = kind == null ? "" : kind; }

    void start() {
        if (kind.length() == 0 || "none".equals(kind)) return;
        t = new Thread(new Runnable() { public void run() {
            try { loop(); } catch (Throwable e) { android.util.Log.w("MediaStation", "ambient", e); }   // звук не должен ронять приложение
        } }, "ambient");
        t.setPriority(Thread.MAX_PRIORITY);
        t.start();
    }

    void stop() { run = false; }

    private void loop() {
        int min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bytes = Math.max(min, SR * 4 / 2);                 // ~0,5 с стерео 16 бит; размер в байтах, кратный кадру (4 байта)
        bytes -= bytes % 4;
        AudioTrack at = new AudioTrack(AudioManager.STREAM_MUSIC, SR, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, bytes, AudioTrack.MODE_STREAM);
        if (at.getState() != AudioTrack.STATE_INITIALIZED) { at.release(); return; }
        try { at.play(); } catch (Throwable e) { at.release(); return; }
        Random r = new Random();
        short[] buf = new short[2048];
        // состояние фильтров
        double b0 = 0, b1 = 0, b2 = 0, brownL = 0, brownR = 0, lpL = 0, lpR = 0, hp = 0, hpPrev = 0;
        double wavePhase = r.nextDouble(), wavePeriod = 8 + r.nextDouble() * 4;
        double crack = 0, crackDecay = 0, crackPan = .5, crackLp = 0;
        double drop = 0, dropDecay = 0, dropPan = .5;
        long n = 0;
        double fade = 0;
        while (run || fade > 0) {
            for (int i = 0; i < buf.length; i += 2, n++) {
                fade = run ? Math.min(1, fade + 1.0 / (SR * 2.5)) : Math.max(0, fade - 1.0 / (SR * 1.2));
                double w = r.nextGaussian() * .33, w2 = r.nextGaussian() * .33;
                // розовый шум (Пол Келлет, упрощённо)
                b0 = .99765 * b0 + w * .0990460; b1 = .96300 * b1 + w * .2965164; b2 = .57000 * b2 + w * 1.0526913;
                double pink = (b0 + b1 + b2 + w * .1848) * .25;
                brownL = (brownL + .02 * w) / 1.02; brownR = (brownR + .02 * w2) / 1.02;
                double L = 0, R = 0;
                if ("rain".equals(kind)) {
                    hp = .97 * (hp + pink - hpPrev); hpPrev = pink;           // шелест капель
                    double bed = hp * .55 + brownL * 1.4;
                    if (r.nextDouble() < 28.0 / SR) { drop = .25 + r.nextDouble() * .5; dropDecay = Math.exp(-1.0 / (SR * (.002 + r.nextDouble() * .01))); dropPan = r.nextDouble(); }
                    double d = drop * r.nextGaussian(); drop *= dropDecay;
                    L = bed + d * (1 - dropPan) * .5; R = hp * .5 + brownR * 1.4 + d * dropPan * .5;
                } else if ("sea".equals(kind)) {
                    wavePhase += 1.0 / (SR * wavePeriod);
                    if (wavePhase >= 1) { wavePhase -= 1; wavePeriod = 7 + r.nextDouble() * 5; }
                    double sw = Math.sin(Math.PI * wavePhase); sw = sw * sw;           // накат волны
                    double env = .18 + .82 * Math.pow(sw, 1.6);
                    double cut = .02 + .25 * env;                                     // на пике прибоя шум светлее
                    lpL += cut * (pink - lpL); lpR += cut * (pink * .9 + w2 * .05 - lpR);
                    L = (lpL * 1.1 + brownL * 1.25) * env; R = (lpR * 1.1 + brownR * 1.25) * env;
                } else {                                                              // камин (и новогодний)
                    double rumble = (brownL + brownR) * 1.8;
                    double rate = "xmas".equals(kind) ? 9 : 11;
                    if (r.nextDouble() < rate / SR) {
                        crack = .2 + Math.pow(r.nextDouble(), 3) * 1.1;
                        crackDecay = Math.exp(-1.0 / (SR * (.0008 + r.nextDouble() * .006)));
                        crackPan = .25 + r.nextDouble() * .5;
                    }
                    double c = crack * r.nextGaussian(); crack *= crackDecay;
                    crackLp += .55 * (c - crackLp);
                    double hiss = pink * .06;
                    L = rumble + hiss + crackLp * (1 - crackPan); R = rumble + hiss + crackLp * crackPan;
                }
                L = Math.tanh(L * fade); R = Math.tanh(R * fade);                     // мягкое ограничение без щелчков
                buf[i] = (short) (L * 26000); buf[i + 1] = (short) (R * 26000);
            }
            if (at.write(buf, 0, buf.length) < 0) break;
        }
        try { at.stop(); } catch (Throwable ignored) { }
        at.release();
    }
}
