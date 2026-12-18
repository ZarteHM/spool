package com.spool.recorder;

import android.content.Context;

/** Couleurs du boîtier. L'écran (fond vert-noir) et les accents rouge et menthe ne changent pas. */
final class Theme {
    final String name;
    /** body : boîtier · panel : panneau FX · plate : plateau de la bobine · stone : touches claires · dark : touches sombres et molettes. */
    final int body, panel, plate, stone, dark, cream;
    /** Texte sur le boîtier, sur les touches claires, dans le panneau ; graduations de la bobine. */
    final int onBody, onStone, onPanel, onPlate;
    /** Barres système claires (icônes sombres). */
    final boolean lightBars;

    private Theme(String name, int body, int panel, int plate, int stone, int dark, int cream,
                  int onBody, int onStone, int onPanel, int onPlate, boolean lightBars) {
        this.name = name; this.body = body; this.panel = panel; this.plate = plate; this.stone = stone;
        this.dark = dark; this.cream = cream; this.onBody = onBody; this.onStone = onStone;
        this.onPanel = onPanel; this.onPlate = onPlate; this.lightBars = lightBars;
    }

    static final Theme[] ALL = {
            new Theme("Crème", 0xFFE9E4D8, 0xFFDCD6C8, 0xFFD8D1C1, 0xFFCFC8B8, 0xFF2A2A2A, 0xFFE9E4D8,
                    0xFF2A2A2A, 0xFF2A2A2A, 0xFF2A2A2A, 0xFF2A2A2A, true),
            new Theme("Noir", 0xFF1C1C1E, 0xFF2A2A2D, 0xFF2E2E31, 0xFF3A3A3D, 0xFF0E0E0F, 0xFFE9E4D8,
                    0xFFE9E4D8, 0xFFE9E4D8, 0xFFE9E4D8, 0xFFBDB7AA, false),
            new Theme("Aluminium", 0xFFC9CCD0, 0xFFB8BCC1, 0xFFBEC2C6, 0xFFE4E6E9, 0xFF2B2E33, 0xFFF0F1F3,
                    0xFF22252A, 0xFF22252A, 0xFF22252A, 0xFF22252A, true),
            new Theme("Rouge vintage", 0xFFA3302B, 0xFFEEE4CF, 0xFFE4D8C0, 0xFFE0D3B8, 0xFF2A2422, 0xFFF1E7D3,
                    0xFFF1E7D3, 0xFF2A2422, 0xFF2A2422, 0xFF2A2422, false),
    };

    /** Thème en cours (lu par les vues dessinées). */
    static Theme cur = ALL[0];

    static void load(Context c) {
        int i = c.getSharedPreferences("spool", Context.MODE_PRIVATE).getInt("theme", 0);
        cur = ALL[Math.max(0, Math.min(ALL.length - 1, i))];
    }

    static void save(Context c, int i) {
        c.getSharedPreferences("spool", Context.MODE_PRIVATE).edit().putInt("theme", i).apply();
        cur = ALL[i];
    }

    static int index() {
        for (int i = 0; i < ALL.length; i++) if (ALL[i] == cur) return i;
        return 0;
    }

    static int alpha(int color, int a) { return (color & 0x00FFFFFF) | (a << 24); }
}
