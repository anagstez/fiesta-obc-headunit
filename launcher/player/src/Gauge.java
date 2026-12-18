package local.moto.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.View;

/** 270-degree speed arc with ticks, glowing end dot and a smooth needle-less animation. */
final class Gauge extends View {
    private static final float MAX = 180f, RPM_MAX = 6500f;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG),
            tick = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG),
            rpmPaint = new Paint(Paint.ANTI_ALIAS_FLAG), num = new Paint(Paint.ANTI_ALIAS_FLAG), unit = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float cur, target, rpmCur, rpmTarget;
    private String speedText = "—";
    private boolean on;

    Gauge(Context c) {
        super(c);
        track.setStyle(Paint.Style.STROKE); track.setColor(0xFF262B35); track.setStrokeCap(Paint.Cap.ROUND);
        arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND);
        rpmPaint.setStyle(Paint.Style.STROKE); rpmPaint.setStrokeCap(Paint.Cap.ROUND);
        tick.setStyle(Paint.Style.STROKE); tick.setStrokeCap(Paint.Cap.ROUND);
        dot.setColor(Ui.TEXT);
        num.setTextAlign(Paint.Align.CENTER); num.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        unit.setTextAlign(Paint.Align.CENTER); unit.setColor(Ui.DIM);
    }

    void set(boolean ok, int speed) { set(ok, speed, 0); }

    void set(boolean ok, int speed, int rpm) {
        on = ok;
        rpmTarget = ok ? Math.max(0f, Math.min(1f, rpm / RPM_MAX)) : 0f;
        target = ok ? Math.max(0f, Math.min(1f, speed / MAX)) : 0f;
        speedText = ok ? String.valueOf(speed) : "—";
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        SweepGradient g = new SweepGradient(w / 2f, h / 2f,
                new int[]{Ui.ACCENT2, Ui.ACCENT, Ui.PURPLE, Ui.ACCENT2}, new float[]{0f, 0.36f, 0.75f, 1f});
        Matrix m = new Matrix();
        m.setRotate(135, w / 2f, h / 2f);
        g.setLocalMatrix(m);
        arc.setShader(g);
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), d = Math.min(w, h), cx = w / 2f, cy = h / 2f;
        float stroke = d * 0.065f, rr = d / 2f - stroke;
        track.setStrokeWidth(stroke);
        arc.setStrokeWidth(stroke);
        RectF r = new RectF(cx - rr, cy - rr, cx + rr, cy + rr);
        c.drawArc(r, 135, 270, false, track);

        cur += (target - cur) * 0.16f;
        rpmCur += (rpmTarget - rpmCur) * 0.2f;
        boolean moving = Math.abs(target - cur) > 0.002f || Math.abs(rpmTarget - rpmCur) > 0.002f;
        if (Math.abs(target - cur) <= 0.002f) cur = target;
        if (Math.abs(rpmTarget - rpmCur) <= 0.002f) rpmCur = rpmTarget;
        if (cur > 0.004f) c.drawArc(r, 135, 270 * cur, false, arc);

        // thin inner ring = engine revs, turns warm near the red zone
        float rs = stroke * 0.32f, rrpm = rr - stroke * 1.25f;
        RectF rr2 = new RectF(cx - rrpm, cy - rrpm, cx + rrpm, cy + rrpm);
        rpmPaint.setStrokeWidth(rs);
        rpmPaint.setColor(0xFF20252F);
        c.drawArc(rr2, 135, 270, false, rpmPaint);
        if (rpmCur > 0.004f) {
            float warn = 5200f / RPM_MAX;
            rpmPaint.setColor(0xCC35D0C4);
            c.drawArc(rr2, 135, 270 * Math.min(rpmCur, warn), false, rpmPaint);
            if (rpmCur > warn) {
                rpmPaint.setColor(rpmCur > 5800f / RPM_MAX ? Ui.ALERT : Ui.WARN);
                c.drawArc(rr2, 135 + 270 * warn, 270 * (rpmCur - warn), false, rpmPaint);
            }
        }

        tick.setStrokeWidth(Math.max(2f, d * 0.012f));
        for (int i = 0; i <= 9; i++) {
            double a = Math.toRadians(135 + 270.0 * i / 9);
            float r1 = rr - stroke * 2.0f, r2 = rr - stroke * 2.6f;
            tick.setColor(i / 9f <= cur + 0.001f && on ? 0xCCFFFFFF : 0xFF3A4150);
            c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                    cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, tick);
        }
        if (on) {
            double a = Math.toRadians(135 + 270.0 * cur);
            float px = cx + (float) Math.cos(a) * rr, py = cy + (float) Math.sin(a) * rr;
            dot.setAlpha(60);
            c.drawCircle(px, py, stroke * 1.15f, dot);
            dot.setAlpha(255);
            c.drawCircle(px, py, stroke * 0.5f, dot);
        }

        num.setTextSize(d * 0.30f);
        num.setColor(on ? Ui.TEXT : Ui.DIM);
        c.drawText(speedText, cx, cy + d * 0.07f, num);
        unit.setTextSize(d * 0.085f);
        c.drawText("км/год", cx, cy + d * 0.22f, unit);

        if (moving) postInvalidateOnAnimation();
    }
}
