package com.spool.recorder;

/**
 * Chaîne "bande" : pleurage (wow), scintillement (flutter), saturation, souffle et filtre lo-fi.
 * Une instance garde son propre état : une pour la lecture en direct, une autre pour l'export.
 */
final class FxChain {
    private static final double TWO_PI = Math.PI * 2;
    private double wowPh, flPh;
    private float drift, driftTarget;
    private int counter;
    private int seed = 0x2545F491;
    private float lp1L, lp1R, lp2L, lp2R;

    /** Paramètres, tous entre 0 et 1. */
    static final class Params {
        float wow, flutter, sat, hiss, lofi;
        double lofiAlpha;

        void prepare() {
            // lo-fi = 0 → ~20 kHz (transparent), lo-fi = 1 → ~1,6 kHz
            double fc = 20000 * Math.pow(0.08, lofi);
            lofiAlpha = 1 - Math.exp(-TWO_PI * fc / AudioEngine.SR);
        }
    }

    private float noise() {
        seed ^= seed << 13;
        seed ^= seed >>> 17;
        seed ^= seed << 5;
        return seed / 2147483648f;
    }

    /** Multiplicateur de vitesse de la bande pour l'échantillon courant (≈1). */
    double rateMod(Params p) {
        wowPh += TWO_PI * 0.55 / AudioEngine.SR;
        flPh += TWO_PI * 6.3 / AudioEngine.SR;
        if (wowPh > TWO_PI) wowPh -= TWO_PI;
        if (flPh > TWO_PI) flPh -= TWO_PI;
        if ((++counter & 2047) == 0) driftTarget = noise();
        drift += (driftTarget - drift) * 0.00015f;
        if (p.wow <= 0.001f && p.flutter <= 0.001f) return 1.0;
        return 1.0
                + p.wow * 0.007 * (0.7 * Math.sin(wowPh) + 0.6 * drift)
                + p.flutter * 0.0022 * (Math.sin(flPh) + 0.35 * Math.sin(flPh * 2.7));
    }

    /** Traite une trame stéréo en place ; moving (0..1) = la bande défile-t-elle ? */
    void process(float[] fr, float moving, Params p) {
        float L = fr[0], R = fr[1];
        if (p.sat > 0.001f) {
            float drive = 1 + p.sat * 5;
            float norm = (float) Math.tanh(drive);
            L = (float) Math.tanh(L * drive) / norm;
            R = (float) Math.tanh(R * drive) / norm;
        }
        if (p.hiss > 0.001f && moving > 0) {
            float a = p.hiss * p.hiss * 0.045f * moving;
            L += noise() * a;
            R += noise() * a;
        }
        if (p.lofi > 0.001f) {
            float al = (float) p.lofiAlpha;
            lp1L += (L - lp1L) * al; lp2L += (lp1L - lp2L) * al;
            lp1R += (R - lp1R) * al; lp2R += (lp1R - lp2R) * al;
            L = lp2L;
            R = lp2R;
        } else {
            lp1L = lp2L = L;
            lp1R = lp2R = R;
        }
        fr[0] = L;
        fr[1] = R;
    }
}
