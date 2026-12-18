package com.spool.recorder;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.View;

/** Touche physique dessinée : relief, enfoncement et petite LED. */
public class KeyView extends View {
    private final String label;
    private final int color, textColor, ledColor;
    private boolean active;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rf = new RectF();
    private final float d;

    public KeyView(Context c, String label, int color, int textColor, int ledColor) {
        super(c);
        this.label = label;
        this.color = color;
        this.textColor = textColor;
        this.ledColor = ledColor;
        d = c.getResources().getDisplayMetrics().density;
        p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        p.setTextAlign(Paint.Align.CENTER);
        setClickable(true);
        setHapticFeedbackEnabled(true);
        setContentDescription(label);
    }

    public void setActive(boolean a) {
        if (a != active) { active = a; invalidate(); }
    }

    @Override
    public boolean performClick() {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        AudioEngine e = AudioEngine.shared;
        if (e != null) e.clack();
        return super.performClick();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float depth = 4 * d;
        float off = isPressed() ? depth - 1 * d : 0;
        float r = 12 * d;
        p.setStyle(Paint.Style.FILL);
        p.setColor(0x40000000);
        rf.set(0, depth, w, h);
        c.drawRoundRect(rf, r, r, p);
        p.setColor(color);
        rf.set(0, off, w, h - depth + off);
        c.drawRoundRect(rf, r, r, p);
        p.setColor(0x18FFFFFF);
        rf.set(2 * d, off + 2 * d, w - 2 * d, off + (h - depth) * 0.45f);
        c.drawRoundRect(rf, r - 2 * d, r - 2 * d, p);

        if (ledColor != 0) {
            p.setColor(active ? ledColor : 0x33FFFFFF);
            c.drawCircle(10 * d, off + 10 * d, 3 * d, p);
        }

        p.setColor(textColor);
        p.setTextSize(Math.min(18 * d, (h - depth) * 0.36f));
        float tw = p.measureText(label), maxW = w - 12 * d;
        if (tw > maxW && tw > 0) p.setTextSize(p.getTextSize() * maxW / tw);
        Paint.FontMetrics fm = p.getFontMetrics();
        float cy = off + (h - depth) / 2f - (fm.ascent + fm.descent) / 2f;
        c.drawText(label, w / 2f, cy, p);
    }
}
