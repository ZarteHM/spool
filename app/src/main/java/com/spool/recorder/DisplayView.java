package com.spool.recorder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/** Petit écran : mode, temps, piste, vitesse, forme d'onde et vu-mètre. */
public class DisplayView extends View {
    private static final int BG = 0xFF0F1A1C, FG = 0xFF7CF2C2, DIM = 0x447CF2C2, RED = 0xFFE4572E;
    private final AudioEngine engine;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final float d;
    private float meter = 0;

    public DisplayView(Context c, AudioEngine e) {
        super(c);
        engine = e;
        d = c.getResources().getDisplayMetrics().density;
        p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float pad = 14 * d;
        p.setStyle(Paint.Style.FILL);
        p.setColor(BG);
        rf.set(0, 0, w, h);
        c.drawRoundRect(rf, 14 * d, 14 * d, p);

        int mode = engine.mode;
        double pos = engine.pos;
        boolean blink = (System.currentTimeMillis() / 400) % 2 == 0;

        // ligne 1
        p.setTextSize(12 * d);
        p.setTextAlign(Paint.Align.LEFT);
        String ms;
        if (mode == AudioEngine.REC) { p.setColor(blink ? RED : 0x66E4572E); ms = "● ENREG."; }
        else if (mode == AudioEngine.PLAY) { p.setColor(FG); ms = "▶ LECTURE"; }
        else if (engine.scrubbing) { p.setColor(FG); ms = "◎ BOBINE"; }
        else { p.setColor(FG); ms = "■ ARRÊT"; }
        float y1 = pad + 12 * d;
        c.drawText(ms, pad, y1, p);
        p.setColor(FG);
        p.setTextAlign(Paint.Align.RIGHT);
        String tr = "PISTE " + (engine.current + 1) + (engine.mix ? " + MIX" : "");
        c.drawText(tr, w - pad, y1, p);

        // temps
        double sec = pos / AudioEngine.SR;
        int mm = (int) (sec / 60), ss = (int) (sec % 60), cc = (int) ((sec * 100) % 100);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(34 * d);
        float y2 = y1 + 40 * d;
        c.drawText(String.format(Locale.ROOT, "%02d:%02d.%02d", mm, ss, cc), pad, y2, p);

        // vitesse + pistes occupées
        p.setTextAlign(Paint.Align.RIGHT);
        p.setTextSize(12 * d);
        String sp = String.format(Locale.ROOT, "%s×%.2f", engine.reverse ? "◀ " : "", engine.speed);
        c.drawText(sp, w - pad, y2 - 18 * d, p);
        float bx = w - pad;
        for (int i = 2; i >= 0; i--) {
            boolean has = engine.tracks[i].len > 0;
            boolean cur = i == engine.current;
            float s = 9 * d;
            rf.set(bx - s, y2 - s + 1 * d, bx, y2 + 1 * d);
            p.setStyle(has ? Paint.Style.FILL : Paint.Style.STROKE);
            p.setStrokeWidth(1.2f * d);
            p.setColor(cur ? FG : DIM);
            c.drawRect(rf, p);
            bx -= s + 5 * d;
        }
        p.setStyle(Paint.Style.FILL);

        // forme d'onde (±2 s autour de la tête)
        float wy0 = y2 + 12 * d, wy1 = h - pad - 12 * d;
        float mid = (wy0 + wy1) / 2f, amp = (wy1 - wy0) / 2f;
        float ww = w - 2 * pad;
        double window = 4.0 * AudioEngine.SR;
        double start = pos - window / 2;
        int cols = (int) (ww / (3 * d));
        double per = window / cols;
        AudioEngine.Track[] tr3 = engine.tracks;
        p.setStrokeWidth(2 * d);
        for (int x = 0; x < cols; x++) {
            int a = (int) (start + x * per), b = (int) (start + (x + 1) * per);
            float pk = 0;
            for (int ti = 0; ti < 3; ti++) {
                if (!engine.mix && ti != engine.current) continue;
                AudioEngine.Track t = tr3[ti];
                short[] dd = t.data;
                int l = Math.min(t.len, dd.length);
                int aa = Math.max(0, a), bb = Math.min(l, b);
                for (int i = aa; i < bb; i += 6) {
                    int v = Math.abs(dd[i]);
                    if (v > pk) pk = v;
                }
            }
            float xx = pad + x * 3 * d + 1.5f * d;
            float hh = Math.max(1 * d, (float) Math.sqrt(pk / 32768f) * amp);
            p.setColor(a + per / 2 < pos ? FG : DIM);
            c.drawLine(xx, mid - hh, xx, mid + hh, p);
        }
        p.setColor(RED);
        p.setStrokeWidth(2 * d);
        c.drawLine(w / 2f, wy0 - 2 * d, w / 2f, wy1 + 2 * d, p);

        // vu-mètre
        meter = Math.max(engine.level, meter * 0.88f);
        float my = h - pad;
        int segs = 24;
        float sw = ww / segs;
        float lv = (float) Math.min(1, Math.sqrt(meter) * 1.1);
        for (int i = 0; i < segs; i++) {
            boolean on = i < lv * segs;
            p.setColor(on ? (i >= segs - 3 ? RED : FG) : 0x227CF2C2);
            rf.set(pad + i * sw + 1 * d, my - 4 * d, pad + (i + 1) * sw - 1 * d, my);
            c.drawRect(rf, p);
        }
    }
}
