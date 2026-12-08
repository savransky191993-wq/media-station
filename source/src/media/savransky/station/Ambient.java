package media.savransky.station;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import java.util.Random;

/**
 * Живой звук настроения, который синтезируется на лету — без файлов и без повторов:
 * fire — треск дров, rain — дождь, sea — прибой, wind — ветер, stream — ручей, storm — гроза, calm — спокойный аккорд. Плавно появляется и исчезает.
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
        Synth syn = new Synth(kind, SR, new Random());
        short[] buf = new short[2048];
        double[] lr = new double[2];
        double fade = 0;
        while (run || fade > 0) {
            for (int i = 0; i < buf.length; i += 2) {
                fade = run ? Math.min(1, fade + 1.0 / (SR * 2.5)) : Math.max(0, fade - 1.0 / (SR * 1.2));
                syn.next(lr);
                double L = Math.tanh(lr[0] * fade), R = Math.tanh(lr[1] * fade);   // мягкое ограничение без щелчков
                buf[i] = (short) (L * 26000); buf[i + 1] = (short) (R * 26000);
            }
            if (at.write(buf, 0, buf.length) < 0) break;
        }
        try { at.stop(); } catch (Throwable ignored) { }
        at.release();
    }

    /** Генератор звука по одному сэмплу (без Android — проверяется на обычной JVM). */
    static final class Synth {
        final String kind; final int sr; final Random r;
        double b0, b1, b2, brownL, brownR, lpL, lpR, hp, hpPrev;
        double wavePhase, wavePeriod;
        double crack, crackDecay, crackPan = .5, crackLp;
        double drop, dropDecay, dropPan = .5;
        // ветер
        double gust = .5, gustT = .5, windLpL, windLpR, windBp1L, windBp2L, windBp1R, windBp2R, whistle;
        // ручей
        double bub, bubF, bubPh, bubDecay, bubPan = .5, strLp, strHp, strHpPrev;
        // гроза
        double thunder, thunderEnv, thunderDecay, thunderLp, thunderLp2, thunderAtk, flash;
        // спокойный дрон
        double ph1, ph2, ph3, ph4, calmT;

        Synth(String kind, int sr, Random r) {
            this.kind = kind == null ? "" : kind; this.sr = sr; this.r = r;
            wavePhase = r.nextDouble(); wavePeriod = 8 + r.nextDouble() * 4;
        }

        void next(double[] out) {
            double w = r.nextGaussian() * .33, w2 = r.nextGaussian() * .33;
            b0 = .99765 * b0 + w * .0990460; b1 = .96300 * b1 + w * .2965164; b2 = .57000 * b2 + w * 1.0526913;
            double pink = (b0 + b1 + b2 + w * .1848) * .25;                 // розовый шум (Пол Келлет, упрощённо)
            brownL = (brownL + .02 * w) / 1.02; brownR = (brownR + .02 * w2) / 1.02;
            double L = 0, R = 0;
            String k = kind;
            if ("rain".equals(k) || "storm".equals(k)) {
                hp = .97 * (hp + pink - hpPrev); hpPrev = pink;               // шелест капель
                double hv = "storm".equals(k) ? 1.35 : 1;
                if (r.nextDouble() < 28.0 * hv / sr) { drop = .25 + r.nextDouble() * .5; dropDecay = Math.exp(-1.0 / (sr * (.002 + r.nextDouble() * .01))); dropPan = r.nextDouble(); }
                double d = drop * r.nextGaussian(); drop *= dropDecay;
                L = hp * .55 * hv + brownL * 1.4 * hv + d * (1 - dropPan) * .5;
                R = hp * .5 * hv + brownR * 1.4 * hv + d * dropPan * .5;
                if ("storm".equals(k)) {
                    if (thunderEnv < .02 && r.nextDouble() < 1.0 / (sr * 16)) { // раскат примерно раз в 15–25 с
                        thunder = .7 + r.nextDouble() * .9;
                        thunderAtk = 0;
                        thunderDecay = Math.exp(-1.0 / (sr * (2.5 + r.nextDouble() * 3)));
                    }
                    if (thunder > 0) { thunderAtk = Math.min(1, thunderAtk + 1.0 / (sr * .2)); thunderEnv = thunder * thunderAtk; thunder *= thunderDecay; if (thunder < .001) thunder = 0; }
                    else thunderEnv *= .9999;
                    double rum = r.nextGaussian();
                    thunderLp += .004 * (rum - thunderLp); thunderLp2 += .01 * (thunderLp - thunderLp2);
                    double t = thunderLp2 * 6 * thunderEnv;
                    L += t; R += t * .9;
                }
            } else if ("sea".equals(k)) {
                wavePhase += 1.0 / (sr * wavePeriod);
                if (wavePhase >= 1) { wavePhase -= 1; wavePeriod = 7 + r.nextDouble() * 5; }
                double sw = Math.sin(Math.PI * wavePhase); sw = sw * sw;       // накат волны
                double env = .18 + .82 * Math.pow(sw, 1.6);
                double cut = .02 + .25 * env;                                 // на пике прибоя шум светлее
                lpL += cut * (pink - lpL); lpR += cut * (pink * .9 + w2 * .05 - lpR);
                L = (lpL * 1.1 + brownL * 1.25) * env; R = (lpR * 1.1 + brownR * 1.25) * env;
            } else if ("wind".equals(k)) {
                if (r.nextDouble() < 1.0 / (sr * 3)) gustT = .15 + r.nextDouble() * .85;   // порывы
                gust += (gustT - gust) / (sr * 1.6);
                double cut = .004 + .05 * gust;
                windLpL += cut * (pink - windLpL); windLpR += cut * (pink * .8 + w2 * .1 - windLpR);
                // резонанс-«свист»: двухполюсный полосовой фильтр, частота гуляет с порывом
                double f = 2 * Math.sin(Math.PI * (300 + 500 * gust) / sr), q = .04;
                windBp2L += f * windBp1L; double hpL = w - windBp2L - q * windBp1L; windBp1L += f * hpL;
                windBp2R += f * windBp1R; double hpR = w2 - windBp2R - q * windBp1R; windBp1R += f * hpR;
                double g = (.35 + gust * 1.3) * .24;
                L = (windLpL * 3.2 + windBp1L * .05) * g; R = (windLpR * 3.2 + windBp1R * .05) * g;
            } else if ("stream".equals(k)) {
                strHp = .9 * (strHp + pink - strHpPrev); strHpPrev = pink;
                strLp += .35 * (strHp - strLp);
                if (r.nextDouble() < 90.0 / sr) {                             // пузырьки: короткие свисты с падающим тоном
                    bub = .1 + r.nextDouble() * .25; bubF = 500 + r.nextDouble() * 1600; bubPh = 0;
                    bubDecay = Math.exp(-1.0 / (sr * (.006 + r.nextDouble() * .02))); bubPan = r.nextDouble();
                }
                double b = 0;
                if (bub > .0005) { bubPh += 2 * Math.PI * bubF / sr; bubF *= 1.00004; b = Math.sin(bubPh) * bub; bub *= bubDecay; }
                double bed = strLp * .9 + brownL * .5;
                L = bed + b * (1 - bubPan); R = strLp * .85 + brownR * .5 + b * bubPan;
            } else if ("calm".equals(k)) {                                    // мягкий аккорд, медленно дышит
                calmT += 1.0 / sr;
                double br = .55 + .45 * Math.sin(2 * Math.PI * calmT / 11);
                ph1 += 2 * Math.PI * 110.0 / sr; ph2 += 2 * Math.PI * 164.81 / sr; ph3 += 2 * Math.PI * 220.4 / sr; ph4 += 2 * Math.PI * 277.18 / sr;
                double a = Math.sin(ph1) * .22 + Math.sin(ph2) * .16 * (.6 + .4 * Math.sin(2 * Math.PI * calmT / 7));
                double c = Math.sin(ph3) * .12 + Math.sin(ph4) * .09 * (.5 + .5 * Math.sin(2 * Math.PI * calmT / 13));
                lpL += .01 * (pink - lpL);
                L = (a + c * .8) * br + lpL * .4; R = (a * .8 + c) * br + lpL * .4;
            } else {                                                          // камин (и новогодний)
                double rumble = (brownL + brownR) * 1.8;
                double rate = "xmas".equals(k) ? 9 : 11;
                if (r.nextDouble() < rate / sr) {
                    crack = .2 + Math.pow(r.nextDouble(), 3) * 1.1;
                    crackDecay = Math.exp(-1.0 / (sr * (.0008 + r.nextDouble() * .006)));
                    crackPan = .25 + r.nextDouble() * .5;
                }
                double c = crack * r.nextGaussian(); crack *= crackDecay;
                crackLp += .55 * (c - crackLp);
                double hiss = pink * .06;
                L = rumble + hiss + crackLp * (1 - crackPan); R = rumble + hiss + crackLp * crackPan;
            }
            out[0] = L; out[1] = R;
        }
    }
}
