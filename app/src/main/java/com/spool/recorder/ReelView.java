package com.spool.recorder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** La grande bobine : tourne avec la bande, et se fait tourner au doigt pour scrubber. */
public class ReelView extends View {
    private final AudioEngine engine;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private float lastAngle;
    private double tickAccum;
    // inertie : vitesse angulaire en rad/s, lissée pendant le geste
    private double velocity;
    private long lastMoveNs, lastFrameNs;
    private boolean flinging;
    /** Constante de temps du ralentissement (s) : plus grand = la bobine tourne plus longtemps. */
    private static final double DECAY_S = 0.9;
    /** Vitesse max ≈ 7× le temps réel (le moteur suit jusqu'à 8×). */
    private static final double MAX_VEL = 7 * Math.PI;
    private static final double MIN_VEL = 0.25;

    private final Runnable flingStep = new Runnable() {
        @Override public void run() {
            if (!flinging) return;
            long now = System.nanoTime();
            double dt = Math.min(0.05, (now - lastFrameNs) / 1e9);
            lastFrameNs = now;
            velocity *= Math.exp(-dt / DECAY_S);
            // En lecture, le moteur continue d'entraîner la bande : l'élan s'ajoute à la
            // vitesse de lecture, puis s'éteint pour revenir doucement à la vitesse normale.
            double motor = engine.mode == AudioEngine.PLAY ? (engine.reverse ? -engine.speed : engine.speed) : 0;
            double total = Math.max(-7.5, Math.min(7.5, velocity / Math.PI + motor)); // × temps réel
            double moved = total * AudioEngine.SR * dt;
            double before = engine.scrubTarget;
            engine.scrubBy(moved);
            tick(velocity * dt, false);
            boolean hitEdge = engine.scrubTarget == before && Math.abs(moved) > 1e-3;
            if (Math.abs(velocity) < MIN_VEL || hitEdge || engine.mode == AudioEngine.REC) {
                stopFling();
                engine.endScrub();
            } else {
                postOnAnimation(this);
            }
        }
    };

    /** Arrête net une bobine lancée (touche ■). */
    public void stopSpin() {
        if (flinging) { stopFling(); engine.endScrub(); }
    }

    private void stopFling() {
        flinging = false;
        removeCallbacks(flingStep);
    }

    private void tick(double da, boolean strong) {
        tickAccum += da;
        if (Math.abs(tickAccum) > Math.PI / 18) {
            tickAccum = 0;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }
    private final float d;

    public ReelView(Context c, AudioEngine e) {
        super(c);
        engine = e;
        d = c.getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float R = Math.min(w, h) / 2f - 2 * d;
        if (R <= 0) return;
        double pos = engine.mode == AudioEngine.REC || !engine.scrubbing ? engine.pos : engine.pos;
        int ml = engine.maxLen();

        // plateau
        p.setStyle(Paint.Style.FILL);
        p.setColor(Theme.cur.plate);
        c.drawCircle(cx, cy, R, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2 * d);
        p.setColor(0x22000000);
        c.drawCircle(cx, cy, R - 1 * d, p);

        // graduations fixes
        p.setColor(Theme.cur.onPlate);
        for (int i = 0; i < 72; i++) {
            double a = i * Math.PI * 2 / 72;
            float r0 = R * (i % 6 == 0 ? 0.905f : 0.935f), r1 = R * 0.965f;
            p.setStrokeWidth((i % 6 == 0 ? 2.2f : 1.2f) * d);
            c.drawLine(cx + (float) Math.cos(a) * r0, cy + (float) Math.sin(a) * r0,
                    cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1, p);
        }

        // arc de progression
        if (ml > 0) {
            float frac = (float) Math.min(1, pos / ml);
            float ar = R * 0.865f;
            rf.set(cx - ar, cy - ar, cx + ar, cy + ar);
            p.setStrokeWidth(4 * d);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(Theme.alpha(Theme.cur.onPlate, 0x33));
            c.drawArc(rf, -90, 360, false, p);
            p.setColor(0xFFE4572E);
            c.drawArc(rf, -90, 360 * frac, false, p);
            p.setStrokeCap(Paint.Cap.BUTT);
        }

        float angle = (float) Math.toDegrees((pos / AudioEngine.SR) * Math.PI);
        float flange = R * 0.8f;

        c.save();
        c.rotate(angle, cx, cy);
        // flasque
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF262626);
        c.drawCircle(cx, cy, flange, p);

        // bande enroulée : diminue au fil de la lecture
        float remain = ml > 0 ? (float) Math.max(0, 1 - pos / ml) : 0.15f;
        float rt = R * 0.33f + (flange - 6 * d - R * 0.33f) * remain;
        p.setColor(0xFF4B3A31);
        c.drawCircle(cx, cy, rt, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1 * d);
        p.setColor(0x22FFFFFF);
        for (float r = R * 0.36f; r < rt; r += 7 * d) c.drawCircle(cx, cy, r, p);

        // fenêtres de la flasque
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 3; i++) {
            c.save();
            c.rotate(i * 120 + 60, cx, cy);
            p.setColor(0x55000000);
            rf.set(cx - flange * 0.16f, cy - flange * 0.93f, cx + flange * 0.16f, cy - flange * 0.72f);
            c.drawRoundRect(rf, 10 * d, 10 * d, p);
            c.restore();
        }

        // repère
        p.setColor(0xFFE4572E);
        c.drawCircle(cx, cy - flange * 0.88f, 5 * d, p);

        // moyeu
        p.setColor(Theme.cur.cream);
        c.drawCircle(cx, cy, R * 0.3f, p);
        p.setColor(0xFF262626);
        for (int i = 0; i < 3; i++) {
            c.save();
            c.rotate(i * 120, cx, cy);
            rf.set(cx - R * 0.035f, cy - R * 0.27f, cx + R * 0.035f, cy - R * 0.12f);
            c.drawRoundRect(rf, R * 0.035f, R * 0.035f, p);
            c.restore();
        }
        c.restore();

        p.setColor(0xFF262626);
        c.drawCircle(cx, cy, R * 0.085f, p);
        p.setColor(0xFF7CF2C2);
        c.drawCircle(cx, cy, R * 0.05f, p);
    }

    private float angleOf(MotionEvent e) {
        return (float) Math.atan2(e.getY() - getHeight() / 2f, e.getX() - getWidth() / 2f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (engine.mode == AudioEngine.REC || engine.punch) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastAngle = angleOf(e);
                tickAccum = 0;
                velocity = 0;
                lastMoveNs = System.nanoTime();
                if (flinging) stopFling();   // poser le doigt arrête la bobine qui tourne
                engine.beginScrub();
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE: {
                float a = angleOf(e);
                double da = a - lastAngle;
                if (da > Math.PI) da -= 2 * Math.PI;
                if (da < -Math.PI) da += 2 * Math.PI;
                lastAngle = a;
                long now = System.nanoTime();
                double dt = (now - lastMoveNs) / 1e9;
                lastMoveNs = now;
                if (dt > 1e-4) {
                    double inst = da / dt;
                    velocity = velocity * 0.6 + inst * 0.4;
                }
                // 1/2 tour = 1 seconde : la bande suit le doigt
                engine.scrubBy(da / Math.PI * AudioEngine.SR);
                tick(da, true);
                return true;
            }
            case MotionEvent.ACTION_UP: {
                // doigt immobile avant de lâcher : pas d'élan
                double idle = (System.nanoTime() - lastMoveNs) / 1e9;
                if (idle > 0.06) velocity = 0;
                velocity = Math.max(-MAX_VEL, Math.min(MAX_VEL, velocity));
                if (Math.abs(velocity) > 1.5) {
                    flinging = true;
                    lastFrameNs = System.nanoTime();
                    postOnAnimation(flingStep);
                } else {
                    engine.endScrub();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                stopFling();
                engine.endScrub();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
