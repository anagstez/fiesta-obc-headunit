package local.moto.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;
import android.widget.TextView;

/** One-line text that fits as usual, or, when too long, scrolls endlessly in a loop (text, gap, text, ...). */
final class Ticker extends TextView {
    private static final float SPEED_DP = 38f, GAP_DP = 44f, FADE_DP = 14f;
    private float offset;
    private long last;
    private String shown = "";

    Ticker(Context c) {
        super(c);
        setSingleLine(true);
    }

    @Override protected void onTextChanged(CharSequence t, int s, int b, int a) {
        super.onTextChanged(t, s, b, a);
        String n = t == null ? "" : t.toString();
        if (!n.equals(shown)) { shown = n; offset = 0; last = 0; }
    }

    @Override protected void onDraw(Canvas c) {
        TextPaint p = getPaint();
        float tw = p.measureText(shown);
        float avail = getWidth() - getPaddingLeft() - getPaddingRight();
        if (tw <= avail || avail <= 0) { last = 0; super.onDraw(c); return; }

        float d = getResources().getDisplayMetrics().density;
        long now = SystemClock.uptimeMillis();
        float dt = last == 0 ? 0 : Math.min(64, now - last) / 1000f;
        last = now;
        float period = tw + GAP_DP * d;
        offset = (offset + SPEED_DP * d * dt) % period;

        p.setColor(getCurrentTextColor());
        float base = getBaseline();
        float x0 = getPaddingLeft();
        int save = c.save();
        c.clipRect(x0, 0, x0 + avail, getHeight());
        c.drawText(shown, x0 - offset, base, p);
        c.drawText(shown, x0 - offset + period, base, p);
        c.restoreToCount(save);
        postInvalidateOnAnimation();
    }

    @Override protected void onDetachedFromWindow() { last = 0; super.onDetachedFromWindow(); }
}
