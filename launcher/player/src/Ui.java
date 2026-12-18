package local.moto.player;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.widget.TextView;

/** Shared look of the launcher: palette, cards, backgrounds, press animation. */
final class Ui {
    static final int BG0 = 0xFF07090D, BG1 = 0xFF141923,
            PANEL_T = 0xFF1E222B, PANEL_B = 0xFF14171E, STROKE = 0xFF282D38, CHIP = 0xFF262B35,
            ACCENT = 0xFF3E8BFF, ACCENT2 = 0xFF35D0C4, PURPLE = 0xFF8A5CFF,
            TEXT = 0xFFF2F4F8, DIM = 0xFF8C93A0, WARN = 0xFFFFB84D, ALERT = 0xFFFF6B5E;

    private Ui() { }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static Drawable card(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{PANEL_T, PANEL_B});
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, dp(c, 1)), STROKE);
        return g;
    }

    /** Translucent dark panel with a hairline highlight, for floating over the map. */
    static Drawable glass(Context c, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xE61A1F29, 0xE0111620});
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, dp(c, 1)), 0x30FFFFFF);
        return g;
    }

    static Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null);
    }

    static Drawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return ripple(g);
    }

    static Drawable gradientCircle(int from, int to) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{from, to});
        g.setShape(GradientDrawable.OVAL);
        return ripple(g);
    }

    static TextView text(Context c, float sp, int color, String family) {
        TextView t = new TextView(c);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Springy scale-down while the finger is on the view. Does not consume the touch, so clicks still work. */
    static void press(View v) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new OvershootInterpolator(3f)).start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    /** Dark gradient with a blue glow top-left and a violet glow bottom-right. */
    static final class Glow extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Shader base, g1, g2;

        @Override protected void onBoundsChange(Rect b) {
            float w = b.width(), h = b.height();
            base = new LinearGradient(0, 0, w, h, BG0, BG1, Shader.TileMode.CLAMP);
            g1 = new RadialGradient(w * 0.12f, 0, w * 0.55f, 0x2E3E8BFF, 0x003E8BFF, Shader.TileMode.CLAMP);
            g2 = new RadialGradient(w * 0.95f, h, w * 0.45f, 0x268A5CFF, 0x008A5CFF, Shader.TileMode.CLAMP);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            p.setShader(base); c.drawRect(b, p);
            p.setShader(g1); c.drawRect(b, p);
            p.setShader(g2); c.drawRect(b, p);
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
