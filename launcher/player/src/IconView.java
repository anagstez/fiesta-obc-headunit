package local.moto.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Crisp vector glyphs drawn on a canvas (no emoji fonts, no bitmaps). */
final class IconView extends View {
    static final int BT = 0, GRID = 1, PREV = 2, NEXT = 3, PLAY = 4, PAUSE = 5, NAV = 6, BACK = 7, CROSSHAIR = 8;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int type;

    IconView(Context c, int type, int color) {
        super(c);
        this.type = type;
        fill.setStyle(Paint.Style.FILL);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        setColor(color);
    }

    void setColor(int color) { fill.setColor(color); line.setColor(color); invalidate(); }

    void setType(int t) { if (t != type) { type = t; invalidate(); } }

    private static Path poly(float cx, float cy, float s, float... xy) {
        Path p = new Path();
        for (int i = 0; i < xy.length; i += 2) {
            float x = cx + xy[i] * s, y = cy + xy[i + 1] * s;
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        return p;
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, s = Math.min(getWidth(), getHeight()) * 0.30f;
        line.setStrokeWidth(s * 0.24f);
        switch (type) {
            case BT:
                c.drawPath(poly(cx, cy, s, -0.55f, -0.5f, 0.5f, 0.5f, 0f, 1f, 0f, -1f, 0.5f, -0.5f, -0.55f, 0.5f), line);
                break;
            case GRID:
                for (int i = -1; i <= 1; i++)
                    for (int j = -1; j <= 1; j++)
                        c.drawCircle(cx + i * s * 0.78f, cy + j * s * 0.78f, s * 0.2f, fill);
                break;
            case PREV:
                c.drawRoundRect(new RectF(cx - s * 0.75f, cy - s * 0.62f, cx - s * 0.5f, cy + s * 0.62f), s * 0.1f, s * 0.1f, fill);
                c.drawPath(close(poly(cx, cy, s, 0.7f, -0.66f, -0.35f, 0f, 0.7f, 0.66f)), fill);
                break;
            case NEXT:
                c.drawRoundRect(new RectF(cx + s * 0.5f, cy - s * 0.62f, cx + s * 0.75f, cy + s * 0.62f), s * 0.1f, s * 0.1f, fill);
                c.drawPath(close(poly(cx, cy, s, -0.7f, -0.66f, 0.35f, 0f, -0.7f, 0.66f)), fill);
                break;
            case PLAY:
                c.drawPath(close(poly(cx, cy, s, -0.45f, -0.75f, 0.8f, 0f, -0.45f, 0.75f)), fill);
                break;
            case PAUSE:
                c.drawRoundRect(new RectF(cx - s * 0.6f, cy - s * 0.7f, cx - s * 0.15f, cy + s * 0.7f), s * 0.1f, s * 0.1f, fill);
                c.drawRoundRect(new RectF(cx + s * 0.15f, cy - s * 0.7f, cx + s * 0.6f, cy + s * 0.7f), s * 0.1f, s * 0.1f, fill);
                break;
            case NAV:
                c.drawPath(close(poly(cx, cy, s, 0f, -0.95f, 0.7f, 0.8f, 0f, 0.4f, -0.7f, 0.8f)), fill);
                break;
            case BACK:
                c.drawPath(poly(cx, cy, s, 0.4f, -0.85f, -0.45f, 0f, 0.4f, 0.85f), line);
                break;
            case CROSSHAIR:
                c.drawCircle(cx, cy, s * 0.62f, line);
                c.drawCircle(cx, cy, s * 0.2f, fill);
                c.drawLine(cx, cy - s * 1.05f, cx, cy - s * 0.62f, line);
                c.drawLine(cx, cy + s * 0.62f, cx, cy + s * 1.05f, line);
                c.drawLine(cx - s * 1.05f, cy, cx - s * 0.62f, cy, line);
                c.drawLine(cx + s * 0.62f, cy, cx + s * 1.05f, cy, line);
                break;
            default:
                break;
        }
    }

    private static Path close(Path p) { p.close(); return p; }
}
