package com.spool.recorder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** Molette : glisser vers le haut/bas pour régler, double-toucher pour revenir à la valeur par défaut. */
public class KnobView extends View {
    public interface Listener { void onChange(float value); }
    public interface Format { String of(float value); }

    private final String label;
    private final float min, max, def;
    private float value;
    private Listener listener;
    private Format format;
    private boolean dragging;
    private float downY, downValue;
    private long lastTap;
    private int lastStep = -1;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final float d;

    public KnobView(Context c, String label, float min, float max, float def, float value) {
        super(c);
        this.label = label;
        this.min = min;
        this.max = max;
        this.def = def;
        this.value = value;
        d = c.getResources().getDisplayMetrics().density;
        p.setTextAlign(Paint.Align.CENTER);
        setContentDescription(label);
    }

    public KnobView onChange(Listener l) { listener = l; return this; }
    public KnobView format(Format f) { format = f; return this; }

    /** Change la valeur sans prévenir le listener (chargement d'un profil). */
    public void setValue(float v) {
        value = Math.max(min, Math.min(max, v));
        lastStep = Math.round(norm() * 20);
        invalidate();
    }

    private float norm() { return (value - min) / (max - min); }

    private void set(float v) {
        v = Math.max(min, Math.min(max, v));
        if (v == value) return;
        value = v;
        int step = Math.round(norm() * 20);
        if (step != lastStep) { lastStep = step; performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }
        if (listener != null) listener.onChange(v);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float labelH = 14 * d;
        float R = Math.min(w, h - labelH * 2) / 2f - 3 * d;
        if (R <= 0) return;
        float cx = w / 2f, cy = labelH * 0.2f + R + 3 * d;

        // piste de l'arc (270°)
        float ar = R;
        rf.set(cx - ar, cy - ar, cx + ar, cy + ar);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(3 * d);
        p.setColor(Theme.alpha(Theme.cur.onPanel, 0x33));
        c.drawArc(rf, 135, 270, false, p);
        p.setColor(0xFFE4572E);
        boolean bipolar = min < 0 && max > 0;
        float n = norm();
        if (bipolar) {
            float zero = (0 - min) / (max - min);
            float a0 = 135 + 270 * Math.min(zero, n), a1 = 135 + 270 * Math.max(zero, n);
            c.drawArc(rf, a0, Math.max(0.5f, a1 - a0), false, p);
        } else {
            c.drawArc(rf, 135, Math.max(0.5f, 270 * n), false, p);
        }

        // corps
        p.setStyle(Paint.Style.FILL);
        p.setColor(Theme.cur.dark);
        c.drawCircle(cx, cy, R * 0.74f, p);
        p.setColor(0x14FFFFFF);
        c.drawCircle(cx, cy - R * 0.06f, R * 0.6f, p);
        // index
        double a = Math.toRadians(135 + 270 * n);
        p.setStrokeWidth(2.5f * d);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Theme.cur.cream);
        c.drawLine(cx + (float) Math.cos(a) * R * 0.25f, cy + (float) Math.sin(a) * R * 0.25f,
                cx + (float) Math.cos(a) * R * 0.62f, cy + (float) Math.sin(a) * R * 0.62f, p);
        p.setStrokeCap(Paint.Cap.BUTT);

        // libellé ou valeur
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setTextSize(10.5f * d);
        String txt = dragging && format != null ? format.of(value) : label;
        p.setColor(dragging ? 0xFFE4572E : Theme.cur.onPanel);
        float tw = p.measureText(txt);
        if (tw > w - 2 * d) p.setTextSize(p.getTextSize() * (w - 2 * d) / tw);
        c.drawText(txt, cx, cy + R + 14 * d, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                long now = System.currentTimeMillis();
                if (now - lastTap < 300) { set(def); lastTap = 0; }
                else lastTap = now;
                downY = e.getY();
                downValue = value;
                dragging = true;
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                // 160 dp de course = toute la plage
                set(downValue + (downY - e.getY()) / (160 * d) * (max - min));
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
