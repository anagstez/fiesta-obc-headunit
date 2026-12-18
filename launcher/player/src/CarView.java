package local.moto.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

/**
 * Top-down hatchback with metallic paint, glass reflections, LED lights.
 * Doors and the tailgate swing open with an animation; brake / reverse lights follow the CAN data.
 */
final class CarView extends View {
    private final CarData car;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), ln = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path body = new Path(), tmp = new Path();
    private final float[] amt = new float[5];       // FL, FR, RL, RR, tailgate: 0 closed .. 1 open
    static final float EXTRA_TOP_DP = 10f;
    private float l, t, bw, bh, d;
    private float arL, arR;                        // turn-signal brightness, blinked by our own steady clock
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);

    CarView(Context c, CarData car) {
        super(c);
        this.car = car;
        d = c.getResources().getDisplayMetrics().density;
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeJoin(Paint.Join.ROUND);
        ln.setStrokeCap(Paint.Cap.ROUND);
    }

    /** One beam layer: a trapezoid from the lamp forward, fading with distance. */
    private void cone(Canvas c, float u, float out, float vNear, float vFar, float wNear, float wFar, int alpha, int rgb) { cone(c, u, out, vNear, vFar, wNear, wFar, alpha, rgb, 0f); }

    private void cone(Canvas c, float u, float out, float vNear, float vFar, float wNear, float wFar, int alpha, int rgb, float endKeep) {
        Path b = new Path();
        float uf = u + out;
        b.moveTo(x(u - wNear), y(vNear));
        b.lineTo(x(u + wNear), y(vNear));
        b.lineTo(x(uf + wFar), y(vFar));
        b.lineTo(x(uf - wFar), y(vFar));
        b.close();
        p.setShader(new LinearGradient(0, y(vNear), 0, y(vFar), (alpha << 24) | rgb, ((int) (alpha * endKeep) << 24) | rgb, Shader.TileMode.CLAMP));
        c.drawPath(b, p);
        p.setShader(null);
    }

    private float x(float u) { return l + u * bw; }
    private float y(float v) { return t + v * bh; }

    private Path poly(float... uv) {
        tmp.reset();
        for (int i = 0; i < uv.length; i += 2) {
            if (i == 0) tmp.moveTo(x(uv[i]), y(uv[i + 1])); else tmp.lineTo(x(uv[i]), y(uv[i + 1]));
        }
        tmp.close();
        return tmp;
    }

    private Path mirrorPoly(float... uv) {
        float[] m = new float[uv.length];
        for (int i = 0; i < uv.length; i += 2) { m[i] = 1f - uv[i]; m[i + 1] = uv[i + 1]; }
        return poly(m);
    }

    private void vGrad(float v0, float v1, int c0, int c1) { p.setShader(new LinearGradient(0, y(v0), 0, y(v1), c0, c1, Shader.TileMode.CLAMP)); }

    private void fillPath(Canvas c, Path path, int color) { p.setShader(null); p.setColor(color); c.drawPath(path, p); }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float exTop = EXTRA_TOP_DP * d, h0 = h - exTop;      // the view reaches up to the card's top edge so the high beam can run off it
        bh = Math.min(h0 * 0.77f, w * 2.1f);
        bw = bh / 2.2f;
        l = (w - bw) / 2f;
        t = exTop + h0 * 0.145f;
        // a shader is multiplied by the paint's alpha: never inherit it from the last thing drawn
        p.setShader(null);
        p.setColor(0xFF000000);
        boolean ok = car.valid();
        int doors = ok ? car.doors : 0;
        long now = SystemClock.uptimeMillis();
        boolean animating = false;
        boolean lit = car.sideLight(), hb = car.highBeam();
        boolean onPhase = now % 760 < 420;
        arL += ((car.arrowL() && onPhase ? 1f : 0f) - arL) * .55f;
        arR += ((car.arrowR() && onPhase ? 1f : 0f) - arR) * .55f;

        int[] bits = {CarData.DOOR_FL, CarData.DOOR_FR, CarData.DOOR_RL, CarData.DOOR_RR, CarData.DOOR_TRUNK};
        for (int i = 0; i < 5; i++) {
            float tg = (doors & bits[i]) != 0 ? 1f : 0f;
            amt[i] += (tg - amt[i]) * 0.2f;
            if (Math.abs(tg - amt[i]) < 0.01f) amt[i] = tg; else animating = true;
        }

        // ---- headlight beams: low beam is short and soft, high beam is wide and bright
        final int LO = 0xFFD84A, HI = 0x4D9BFF;   // warm yellow low beam, blue high beam
        if (lit) {
            final float flick = 1f;
            for (int s = 0; s < 2; s++) {
                float u = s == 0 ? .19f : .81f, out = s == 0 ? -.07f : .07f;
                if (hb) {
                    cone(c, u, out, .07f, -.33f, .08f, .42f, (int) (0x44 * flick), HI, .55f);
                    cone(c, u, out, .07f, -.33f, .055f, .27f, (int) (0x66 * flick), HI, .65f);
                    cone(c, u, out, .07f, -.33f, .04f, .15f, (int) (0x8C * flick), HI, .7f);
                } else {
                    cone(c, u, out, .07f, -.10f, .06f, .17f, (int) (0x2C * flick), LO);
                    cone(c, u, out, .07f, -.09f, .045f, .11f, (int) (0x48 * flick), LO);
                    cone(c, u, out, .07f, -.06f, .03f, .06f, (int) (0x6A * flick), LO);
                }
            }
            c.save();
            c.translate(x(.5f), y(hb ? -.08f : -.02f));
            c.scale(1f, .40f);
            int pa = (int) ((hb ? 0x44 : 0x22) * flick);
            float pr0 = bw * (hb ? 1.0f : .75f);
            p.setShader(new RadialGradient(0, 0, pr0, pa << 24 | (hb ? HI : LO), hb ? HI : LO, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, pr0, p);
            p.setShader(null);
            c.restore();
        }

        // ---- wheels
        for (float v : new float[]{0.10f, 0.67f}) {
            float ww = bw * 0.19f, wl = bh * 0.185f;
            for (int s = 0; s < 2; s++) {
                float x0 = s == 0 ? x(-0.065f) : x(1.065f) - ww;
                RectF r = new RectF(x0, y(v), x0 + ww, y(v) + wl);
                p.setShader(null);
                p.setColor(0xFF07080B);
                c.drawRoundRect(r, d * 3, d * 3, p);
                ln.setStrokeWidth(d * 1f);
                ln.setColor(0x40FFFFFF);
                float ex = s == 0 ? r.left + d * 0.8f : r.right - d * 0.8f;
                c.drawLine(ex, r.top + d * 3, ex, r.bottom - d * 3, ln);
                // tread
                ln.setColor(0x16FFFFFF);
                ln.setStrokeWidth(d * 0.7f);
                for (int k = 1; k < 3; k++) c.drawLine(r.left + d, r.top + wl * k / 3f, r.right - d, r.top + wl * k / 3f, ln);
            }
        }

        // ---- body path
        body.reset();
        body.moveTo(x(.22f), y(.025f));
        body.quadTo(x(.5f), y(-.012f), x(.78f), y(.025f));
        body.cubicTo(x(.93f), y(.045f), x(.99f), y(.11f), x(1f), y(.22f));
        body.cubicTo(x(1.012f), y(.35f), x(1.012f), y(.5f), x(1f), y(.62f));
        body.cubicTo(x(1f), y(.78f), x(.99f), y(.9f), x(.95f), y(.95f));
        body.cubicTo(x(.9f), y(.985f), x(.84f), y(.99f), x(.78f), y(.99f));
        body.quadTo(x(.5f), y(1.012f), x(.22f), y(.99f));
        body.cubicTo(x(.16f), y(.99f), x(.1f), y(.985f), x(.05f), y(.95f));
        body.cubicTo(x(.01f), y(.9f), x(0f), y(.78f), x(0f), y(.62f));
        body.cubicTo(x(-.012f), y(.5f), x(-.012f), y(.35f), x(0f), y(.22f));
        body.cubicTo(x(.01f), y(.11f), x(.07f), y(.045f), x(.22f), y(.025f));
        body.close();

        // paint: dark metallic blue, lighter along the middle
        p.setShader(new LinearGradient(x(0), 0, x(1), 0,
                new int[]{0xFF07090C, 0xFF171B22, 0xFF2A303A, 0xFF171B22, 0xFF07090C}, new float[]{0f, .25f, .5f, .75f, 1f}, Shader.TileMode.CLAMP));
        c.drawPath(body, p);
        p.setShader(null);

        c.save();
        c.clipPath(body);
        // shade the nose and tail
        vGrad(0f, 1f, 0x66000000, 0x66000000);
        p.setShader(new LinearGradient(0, y(0), 0, y(1), new int[]{0x66000000, 0x00000000, 0x00000000, 0x77000000},
                new float[]{0f, .14f, .86f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(x(-.1f), y(0), x(1.1f), y(1f), p);
        // hood sheen
        vGrad(.06f, .30f, 0x34FFFFFF, 0x00FFFFFF);
        c.drawPath(poly(.24f, .06f, .76f, .06f, .70f, .30f, .30f, .30f), p);
        // door tint while open
        p.setShader(null);
        p.setColor(0x553E8BFF);
        if (amt[0] > .05f) c.drawRect(x(0), y(.31f), x(.5f), y(.545f), p);
        if (amt[1] > .05f) c.drawRect(x(.5f), y(.31f), x(1f), y(.545f), p);
        if (amt[2] > .05f) c.drawRect(x(0), y(.545f), x(.5f), y(.765f), p);
        if (amt[3] > .05f) c.drawRect(x(.5f), y(.545f), x(1f), y(.765f), p);
        c.restore();

        // hood creases
        ln.setStrokeWidth(d * 0.9f);
        ln.setColor(0x30000000);
        c.drawLine(x(.32f), y(.08f), x(.30f), y(.285f), ln);
        c.drawLine(x(.68f), y(.08f), x(.70f), y(.285f), ln);
        ln.setColor(0x22FFFFFF);
        c.drawLine(x(.335f), y(.08f), x(.315f), y(.285f), ln);
        c.drawLine(x(.695f), y(.08f), x(.715f), y(.285f), ln);

        // ---- glass
        vGrad(.30f, .415f, 0xFF0A0F1A, 0xFF1E2C44);
        c.drawPath(poly(.17f, .30f, .83f, .30f, .77f, .415f, .23f, .415f), p);
        vGrad(.765f, .865f, 0xFF1E2C44, 0xFF0A0F1A);
        c.drawPath(poly(.23f, .765f, .77f, .765f, .83f, .865f, .17f, .865f), p);
        p.setShader(null);
        p.setColor(0x16FFFFFF);
        c.drawPath(poly(.27f, .30f, .43f, .30f, .35f, .415f, .23f, .415f), p);
        c.drawPath(poly(.35f, .765f, .52f, .765f, .56f, .865f, .39f, .865f), p);
        // side windows
        p.setColor(0xFF0B101B);
        c.drawPath(poly(.035f, .34f, .145f, .35f, .145f, .745f, .035f, .735f), p);
        c.drawPath(mirrorPoly(.035f, .34f, .145f, .35f, .145f, .745f, .035f, .735f), p);

        // roof, brushed silver
        p.setShader(new LinearGradient(x(.18f), 0, x(.82f), 0,
                new int[]{0xFF1A1E26, 0xFF353C49, 0xFF20252E}, new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(x(.18f), y(.425f), x(.82f), y(.76f)), d * 8, d * 8, p);
        p.setShader(null);
        p.setColor(0x20FFFFFF);
        c.drawRoundRect(new RectF(x(.23f), y(.44f), x(.36f), y(.745f)), d * 5, d * 5, p);
        ln.setStrokeWidth(d * 1f);
        ln.setColor(0x44000000);
        c.drawRoundRect(new RectF(x(.18f), y(.425f), x(.82f), y(.76f)), d * 8, d * 8, ln);

        // door seams and handles
        ln.setStrokeWidth(d * 0.9f);
        ln.setColor(0x55000000);
        c.drawLine(x(0f), y(.545f), x(.18f), y(.545f), ln);
        c.drawLine(x(.82f), y(.545f), x(1f), y(.545f), ln);
        c.drawLine(x(.012f), y(.315f), x(.17f), y(.31f), ln);
        c.drawLine(x(.988f), y(.315f), x(.83f), y(.31f), ln);
        ln.setStrokeWidth(d * 1.6f);
        ln.setColor(0x66E6ECF7);
        c.drawLine(x(.025f), y(.49f), x(.025f), y(.52f), ln);
        c.drawLine(x(.975f), y(.49f), x(.975f), y(.52f), ln);
        c.drawLine(x(.025f), y(.705f), x(.025f), y(.735f), ln);
        c.drawLine(x(.975f), y(.705f), x(.975f), y(.735f), ln);

        // padlock on the roof
        if (ok) {
            float cx = x(.5f), cy = y(.60f), s = bw * 0.10f;
            ln.setColor(0xCCFFFFFF);
            ln.setStrokeWidth(d * 1.4f);
            RectF sh = new RectF(cx - s * .62f, cy - s * 1.3f, cx + s * .62f, cy - s * .1f);
            if (car.locked) c.drawArc(sh, 180, 180, false, ln);
            else c.drawArc(new RectF(sh.left + s * .9f, sh.top - s * .3f, sh.right + s * .9f, sh.bottom - s * .3f), 180, 180, false, ln);
            p.setColor(car.locked ? 0xCCFFFFFF : 0xCC35D0C4);
            c.drawRoundRect(new RectF(cx - s, cy - s * .15f, cx + s, cy + s * 1.1f), d * 1.5f, d * 1.5f, p);
        }

        // ---- mirrors: small and body-coloured so they stay in the background
        for (int s = 0; s < 2; s++) {
            float cx = x(s == 0 ? -.045f : 1.045f);
            RectF m = new RectF(cx - bw * .062f, y(.285f), cx + bw * .062f, y(.335f));
            p.setColor(0xFF11151C);
            c.drawOval(m, p);
            p.setColor(0xFF080A0F);
            c.drawOval(new RectF(m.left + d * .8f, m.top + d * .8f, m.right - d * .8f, m.bottom - d * 1.1f), p);
        }

        // ---- outline
        ln.setStrokeWidth(d * 1.2f);
        ln.setShader(new LinearGradient(0, y(0), 0, y(1), 0xAAD6DEEC, 0x55D6DEEC, Shader.TileMode.CLAMP));
        c.drawPath(body, ln);
        ln.setShader(null);

        // ---- headlights: dark housing, glass lens, curved LED strip, bloom
        for (int s = 0; s < 2; s++) {
            boolean L = s == 0;
            float[] bez = {.030f, .090f, .325f, .038f, .305f, .122f, .055f, .178f};
                        p.setShader(null);
            p.setColor(0xFF080A0F);
            c.drawPath(L ? poly(bez) : mirrorPoly(bez), p);
            float[] lens = {.060f, .100f, .295f, .056f, .280f, .108f, .078f, .152f};
            p.setShader(new LinearGradient(x(L ? .06f : .94f), y(.06f), x(L ? .28f : .72f), y(.15f),
                    lit ? 0xFFFFFFFF : 0xFF59606E, lit ? 0xFFBFD8FF : 0xFF3F4552, Shader.TileMode.CLAMP));
            c.drawPath(L ? poly(lens) : mirrorPoly(lens), p);
            p.setShader(null);
            float cx = x(L ? .205f : .795f), cy = y(.108f), pr = bw * .052f;
            // curved LED strip along the lower edge
            Path led = new Path();
            float ax = x(L ? .075f : .925f), ay = y(.158f), bx = x(L ? .292f : .708f), by = y(.118f);
            led.moveTo(ax, ay);
            led.quadTo((ax + bx) / 2f, y(.178f), bx, by);
            if (lit) {
                ln.setStrokeCap(Paint.Cap.ROUND);
                ln.setStrokeWidth(d * 3.4f);
                ln.setColor(0x4435D0C4);
                c.drawPath(led, ln);
                ln.setStrokeWidth(d * 1.4f);
                ln.setColor(0xFFB8FFF6);
                c.drawPath(led, ln);
            } else {
                ln.setStrokeWidth(d * 1.2f);
                ln.setColor(0xFF3B414D);
                c.drawPath(led, ln);
            }
            if (lit) {
                p.setShader(new RadialGradient(cx, cy, bw * .30f, 0x66DCEBFF, 0x00DCEBFF, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, bw * .30f, p);
                p.setShader(null);
            }
        }

        // ---- tail lights
        boolean br = ok && car.brake, rv = ok && car.reverse;
        for (int s = 0; s < 2; s++) {
            Path tl = s == 0 ? poly(.035f, .925f, .27f, .95f, .25f, .985f, .08f, .965f) : mirrorPoly(.035f, .925f, .27f, .95f, .25f, .985f, .08f, .965f);
            p.setShader(new LinearGradient(x(s == 0 ? .03f : .97f), 0, x(s == 0 ? .27f : .73f), 0,
                    br ? 0xFFFF2D20 : 0xFF8E1F26, br ? 0xFFFF6A5E : 0xFFB8343A, Shader.TileMode.CLAMP));
            c.drawPath(tl, p);
            p.setShader(null);
        }
        if (lit && !br) {
            p.setShader(new RadialGradient(x(.5f), y(1.0f), bw * 0.5f, 0x33FF3B30, 0x00FF3B30, Shader.TileMode.CLAMP));
            c.drawCircle(x(.5f), y(1.0f), bw * 0.5f, p);
            p.setShader(null);
        }
        if (br) {
            p.setShader(new RadialGradient(x(.5f), y(1.0f), bw * 0.6f, 0x77FF3B30, 0x00FF3B30, Shader.TileMode.CLAMP));
            c.drawCircle(x(.5f), y(1.0f), bw * 0.6f, p);
            p.setShader(null);
        }
        if (rv) {
            for (int s = 0; s < 2; s++) {
                float u0 = s == 0 ? .26f : .74f;
                p.setShader(new RadialGradient(x(u0), y(.975f), bw * .30f, 0x88FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                c.drawCircle(x(u0), y(.975f), bw * .30f, p);
                p.setShader(null);
                p.setColor(0xFFFFFFFF);
                c.drawRoundRect(new RectF(x(u0 - .075f), y(.957f), x(u0 + .075f), y(.985f)), d * 2f, d * 2f, p);
            }
            c.save();
            c.translate(x(.5f), y(1.03f));
            c.scale(1f, .45f);
            p.setShader(new RadialGradient(0, 0, bw * .75f, 0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, bw * .75f, p);
            p.setShader(null);
            c.restore();
        }
        p.setColor(rv ? 0xFFFFFFFF : 0x55C9CED8);
        c.drawRoundRect(new RectF(x(.38f), y(.962f), x(.62f), y(.985f)), d * 1.5f, d * 1.5f, p);

        // ---- turn signals: amber corner lamps + green arrows beside the car
        for (int s = 0; s < 2; s++) {
            float k = s == 0 ? arL : arR;
            if (k < .03f) continue;
            boolean L = s == 0;
            int al = (int) (255 * k);
            float[][] pts = {{L ? -.02f : 1.02f, .075f}, {L ? .0f : 1.0f, .955f}};
            for (float[] q : pts) {
                p.setColor(0xFF000000);
                p.setShader(new RadialGradient(x(q[0]), y(q[1]), bw * .17f, (int) (0xAA * k) << 24 | 0xFFA000, 0x00FFA000, Shader.TileMode.CLAMP));
                c.drawCircle(x(q[0]), y(q[1]), bw * .17f, p);
                p.setShader(null);
            }
            float ax = x(L ? -.30f : 1.30f), ay = y(.09f), sz = bw * .13f, dir = L ? -1f : 1f;
            Path ar = new Path();
            ar.moveTo(ax + dir * sz, ay);
            ar.lineTo(ax - dir * sz * .2f, ay - sz * .85f);
            ar.lineTo(ax - dir * sz * .2f, ay - sz * .35f);
            ar.lineTo(ax - dir * sz * 1.0f, ay - sz * .35f);
            ar.lineTo(ax - dir * sz * 1.0f, ay + sz * .35f);
            ar.lineTo(ax - dir * sz * .2f, ay + sz * .35f);
            ar.lineTo(ax - dir * sz * .2f, ay + sz * .85f);
            ar.close();
            p.setShader(null);
            p.setColor(al << 24 | 0x30D158);
            c.drawPath(ar, p);
        }

        // ---- handbrake (red P) in the corner
        float br0 = Math.min(w, h) * .075f;
        if (car.handbrake()) {
            float bx = br0 * 1.5f, by = h - br0 * 1.5f;
            p.setShader(null);
            p.setColor(0x33FF453A);
            c.drawCircle(bx, by, br0 * 1.3f, p);
            ln.setStrokeWidth(d * 2f);
            ln.setColor(Ui.ALERT);
            c.drawCircle(bx, by, br0, ln);
            tp.setColor(Ui.ALERT);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            tp.setTextSize(br0 * 1.25f);
            c.drawText("P", bx, by + br0 * .44f, tp);
        }

        if (car.valid() && car.reverse) {
            float bx = w - br0 * 1.5f, by = h - br0 * 1.5f;
            p.setShader(null);
            p.setColor(0x22FFFFFF);
            c.drawCircle(bx, by, br0 * 1.3f, p);
            ln.setStrokeWidth(d * 2f);
            ln.setColor(0xFFFFFFFF);
            c.drawCircle(bx, by, br0, ln);
            tp.setColor(0xFFFFFFFF);
            tp.setTextAlign(Paint.Align.CENTER);
            tp.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            tp.setTextSize(br0 * 1.25f);
            c.drawText("R", bx, by + br0 * .44f, tp);
        }

        // ---- swinging doors
        float[] v0 = {.31f, .31f, .545f, .545f}, v1 = {.545f, .545f, .765f, .765f};
        for (int i = 0; i < 4; i++) {
            if (amt[i] < .02f) continue;
            float k = i % 2 == 0 ? -1f : 1f, th = (float) Math.toRadians(54 * amt[i]);
            float hx = x(i % 2 == 0 ? 0f : 1f), hy = y(v0[i]), L = y(v1[i]) - y(v0[i]), T = bw * 0.20f;
            float tx = hx + k * L * (float) Math.sin(th), ty = hy + L * (float) Math.cos(th);
            float nx = k * (float) Math.cos(th) * T, ny = -(float) Math.sin(th) * T;
            Path door = new Path();
            door.moveTo(hx, hy);
            door.lineTo(tx, ty);
            door.lineTo(tx + nx, ty + ny);
            door.lineTo(hx + nx, hy + ny);
            door.close();
            p.setShader(new LinearGradient(hx, hy, tx, ty, 0xAA5AA0FF, 0x883E8BFF, Shader.TileMode.CLAMP));
            c.drawPath(door, p);
            p.setShader(null);
            ln.setStrokeWidth(d * 1.8f);
            ln.setColor(Ui.ACCENT);
            c.drawPath(door, ln);
            ln.setStrokeWidth(d * 1f);
            ln.setColor(0x88FFFFFF);
            c.drawLine(hx + nx * .5f + (tx - hx) * .12f, hy + ny * .5f + (ty - hy) * .12f,
                    hx + nx * .5f + (tx - hx) * .88f, hy + ny * .5f + (ty - hy) * .88f, ln);
            p.setColor(0xFFFFFFFF);
            c.drawCircle(hx, hy, d * 1.8f, p);
        }
        if (amt[4] > .02f) {
            float ext = .11f * amt[4];
            Path g = new Path();
            g.moveTo(x(.15f), y(.99f));
            g.lineTo(x(.85f), y(.99f));
            g.lineTo(x(.80f), y(.99f + ext));
            g.lineTo(x(.20f), y(.99f + ext));
            g.close();
            p.setColor(0x773E8BFF);
            c.drawPath(g, p);
            ln.setStrokeWidth(d * 1.8f);
            ln.setColor(Ui.ACCENT);
            c.drawPath(g, ln);
        }

        if (animating || car.arrowL() || car.arrowR() || arL > .02f || arR > .02f) postInvalidateDelayed(40);
    }
}
