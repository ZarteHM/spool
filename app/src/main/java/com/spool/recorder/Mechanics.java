package com.spool.recorder;

/**
 * Bruits de la machine, synthétisés à la volée (mono) : clac des touches, ronronnement
 * du moteur pendant la lecture, frottement de la bande quand on fait tourner la bobine,
 * et clics du métronome. Rien de tout ça n'est enregistré ni exporté.
 */
final class Mechanics {
    private static final float SR = AudioEngine.SR;
    private int seed = 0x2545F491;
    // clac
    private int clackT = -1;
    // moteur
    private double humPh = 0;
    private float humEnv = 0, humLp = 0;
    // frottement
    private float rubEnv = 0, rubLp = 0, rubHp = 0, rubPrev = 0;
    // métronome
    private int clickT = -1;
    private float clickHz = 1400;
    private double clickPh = 0;

    private float noise() {
        seed ^= seed << 13; seed ^= seed >>> 17; seed ^= seed << 5;
        return (seed & 0xFFFF) / 32768f - 1f;
    }

    void clack() { clackT = 0; }

    void click(boolean accent) {
        clickT = 0;
        clickPh = 0;
        clickHz = accent ? 2200 : 1400;
    }

    /**
     * @param level volume général (0..1)
     * @param motor vitesse de la bande en lecture (0..1)
     * @param rub   intensité du frottement au scrub (0..1)
     */
    float next(float level, float motor, float rub) {
        if (level <= 0.001f) { clackT = -1; humEnv = 0; rubEnv = 0; return 0; }
        float out = 0;
        if (clackT >= 0) {
            float t = clackT / SR;
            out += noise() * (float) Math.exp(-t / 0.0022) * 0.35f
                    + (float) Math.sin(2 * Math.PI * 170 * t) * (float) Math.exp(-t / 0.009) * 0.3f;
            if (++clackT > SR * 0.05f) clackT = -1;
        }
        humEnv += (motor - humEnv) * 0.0006f;
        if (humEnv > 0.002f) {
            humPh += 2 * Math.PI * 100 / SR;
            if (humPh > 2 * Math.PI) humPh -= 2 * Math.PI;
            humLp += (noise() - humLp) * 0.02f;
            out += ((float) Math.sin(humPh) * 0.55f + (float) Math.sin(3 * humPh) * 0.2f + humLp * 0.6f)
                    * 0.022f * humEnv;
        }
        rubEnv += (rub - rubEnv) * 0.004f;
        if (rubEnv > 0.002f) {
            float n = noise();
            rubLp += (n - rubLp) * 0.35f;          // passe-bas
            rubHp = 0.97f * (rubHp + rubLp - rubPrev); // passe-haut
            rubPrev = rubLp;
            out += rubHp * 0.16f * rubEnv;
        }
        return out * level;
    }

    /** Clic du métronome, indépendant du volume des bruits de mécanique. */
    float nextClick() {
        if (clickT < 0) return 0;
        float t = clickT / SR;
        clickPh += 2 * Math.PI * clickHz / SR;
        float s = (float) Math.sin(clickPh) * (float) Math.exp(-t / 0.006) * 0.4f;
        if (++clickT > SR * 0.04f) clickT = -1;
        return s;
    }
}
