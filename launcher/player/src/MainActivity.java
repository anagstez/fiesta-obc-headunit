package local.moto.player;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Car launcher. The offline map fills the whole screen; glass panels float over it:
 * car state + app strip on the left, now playing at the bottom right, next turn on top.
 */
public class MainActivity extends Activity {
    private static final int LEFT_W = 304, MARGIN = 16;   // dp

    private final CarData car = new CarData();
    private ObcLink obc;
    private BleLink ble;
    private GpsFeed gps;
    private MapPane mapPane;
    private MediaBrowser browser;
    private MediaController controller;      // what the widget shows and controls
    private MediaController btController;    // iPhone over Bluetooth (AVRCP)

    /** Any app that is playing (YouTube, ...) wins; otherwise the phone, otherwise the newest session. */
    private MediaController pickController() {
        try {
            android.media.session.MediaSessionManager sm = (android.media.session.MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            List<MediaController> list = sm.getActiveSessions(new ComponentName(this, NavListener.class));
            MediaController fallback = null;
            for (MediaController mc : list) {
                String pkg = mc.getPackageName();
                if (pkg.equals(getPackageName()) || pkg.equals("com.google.android.apps.maps")) continue;
                PlaybackState st = mc.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) return mc;
                if (fallback == null) fallback = mc;
            }
            PlaybackState bs = btController == null ? null : btController.getPlaybackState();
            boolean btAlive = bs != null && bs.getState() != PlaybackState.STATE_ERROR && bs.getState() != PlaybackState.STATE_NONE;
            if (btAlive || fallback == null) return btController;
            return fallback;
        } catch (Exception e) {
            return btController;
        }
    }

    private TextView clock, date, battery, title, artist, carStatus, navK, navQ;
    private final TextView[] stat = new TextView[4];
    private IconView btIcon, playIcon;
    private LinearLayout navBanner;
    private ImageView navTurn;
    private Gauge gauge;
    private CarView carView;
    private View statusDot;
    private ArtView art;
    private ProgressLine progress;
    private float density;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat clockFmt = new SimpleDateFormat("HH:mm", Locale.getDefault()),
            dateFmt = new SimpleDateFormat("EEEE, d MMMM", new Locale("uk"));

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            render();
            handler.postDelayed(this, 500);
        }
    };

    private int dp(float v) { return Math.round(v * density); }

    private LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    private FrameLayout.LayoutParams fl(int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        density = getResources().getDisplayMetrics().density;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0E13);

        // 1. the map, edge to edge
        mapPane = new MapPane(this, new File(getExternalFilesDir(null), "ukraine.pmtiles"));
        root.addView(mapPane, new FrameLayout.LayoutParams(-1, -1));
        mapPane.setCameraPadding(LEFT_W + MARGIN, 36, 0, 0);
        if (!mapPane.hasTiles()) {
            TextView m = Ui.text(this, 14, Ui.DIM, "sans-serif");
            m.setGravity(Gravity.CENTER);
            m.setText("Офлайн-карту не знайдено\n(ukraine.pmtiles)");
            root.addView(m, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        }

        // 2. scrims for legibility
        View top = new View(this);
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xE60B0E13, 0x000B0E13}));
        root.addView(top, new FrameLayout.LayoutParams(-1, dp(120), Gravity.TOP));
        View left = new View(this);
        left.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xF20B0E13, 0xB00B0E13, 0x000B0E13}));
        root.addView(left, new FrameLayout.LayoutParams(dp(LEFT_W + 70), -1, Gravity.START));

        // 3. header
        View header = buildHeader();
        root.addView(header, fl(-1, dp(56), Gravity.TOP, 22, 6, 22, 0));

        // 4. left column: car + app strip
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        View carCard = buildCarCard();
        col.addView(carCard, lp(-1, 0, 1));
        recentsHost = new FrameLayout(this);
        VPager pager = new VPager(this, buildDock(), buildPlayerCard(), recentsHost);
        LinearLayout.LayoutParams dlp = lp(-1, dp(88), 0);
        dlp.topMargin = dp(10);
        col.addView(pager, dlp);
        root.addView(col, fl(dp(LEFT_W), -1, Gravity.START, MARGIN, 62, 0, 12));

        // 5. turn banner, route button, recentre, player
        View banner = buildNavBanner();
        root.addView(banner, fl(-2, -2, Gravity.TOP | Gravity.START, LEFT_W + MARGIN + 14, 62, 0, 0));
        View route = buildRouteButton();
        root.addView(route, fl(dp(52), dp(52), Gravity.BOTTOM | Gravity.START, LEFT_W + MARGIN + 14, 0, 0, 12));
        View ctr = buildRecenter();
        root.addView(ctr, fl(dp(46), dp(46), Gravity.BOTTOM | Gravity.END, 0, 0, MARGIN, 12));

        setContentView(root);

        View[] parts = {header, carCard, pager};
        for (int i = 0; i < parts.length; i++) {
            parts[i].setAlpha(0f);
            parts[i].setTranslationY(dp(18));
            parts[i].animate().alpha(1f).translationY(0f).setStartDelay(70L * i).setDuration(420)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        }

        gps = new GpsFeed(this, this::onFix);
        obc = new ObcLink(this, car);
        obc.start();
        ble = new BleLink(this, car);
        ble.start();
        // test feeds (DUMP permission = adb shell only):
        //   adb shell am broadcast -a local.moto.player.OBC --es line '$T,...*XX'
        //   adb shell am broadcast -a local.moto.player.GPS --ef lat 49.44 --ef lon 32.06 --ef brg 45 --ef kmh 50
        registerReceiver(debugRx, new IntentFilter("local.moto.player.OBC"), "android.permission.DUMP", null);
        registerReceiver(debugGps, new IntentFilter("local.moto.player.GPS"), "android.permission.DUMP", null);

        browser = new MediaBrowser(this, new ComponentName("com.android.bluetooth",
                "com.android.bluetooth.avrcpcontroller.BluetoothMediaBrowserService"),
                new MediaBrowser.ConnectionCallback() {
                    @Override public void onConnected() {
                        btController = new MediaController(MainActivity.this, browser.getSessionToken());
                        render();
                    }
                    @Override public void onConnectionSuspended() { btController = null; }
                    @Override public void onConnectionFailed() { title.setText("Bluetooth-плеєр недоступний"); }
                }, null);
    }

    // ---------- header ----------

    private View buildHeader() {
        FrameLayout h = new FrameLayout(this);
        LinearLayout lt = new LinearLayout(this);
        lt.setGravity(Gravity.CENTER_VERTICAL);
        clock = Ui.text(this, 34, Ui.TEXT, "sans-serif-light");
        clock.setShadowLayer(dp(6), 0, 0, 0xFF000000);
        date = Ui.text(this, 14, 0xFFB4BAC6, "sans-serif");
        date.setPadding(dp(14), dp(10), 0, 0);
        date.setShadowLayer(dp(6), 0, 0, 0xFF000000);
        lt.addView(clock);
        lt.addView(date);
        h.addView(lt, new FrameLayout.LayoutParams(-2, -1, Gravity.START | Gravity.CENTER_VERTICAL));

        LinearLayout rt = new LinearLayout(this);
        rt.setGravity(Gravity.CENTER_VERTICAL);
        rt.setBackground(Ui.glass(this, 18));
        rt.setPadding(dp(12), dp(5), dp(14), dp(5));
        btIcon = new IconView(this, IconView.BT, Ui.DIM);
        rt.addView(btIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        battery = Ui.text(this, 14, Ui.DIM, "sans-serif-medium");
        battery.setPadding(dp(8), 0, 0, 0);
        rt.addView(battery);
        h.addView(rt, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        return h;
    }

    // ---------- car card ----------

    private View buildCarCard() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(Ui.glass(this, 26));
        p.setPadding(dp(12), dp(10), dp(12), dp(10));

        LinearLayout row = new LinearLayout(this);
        gauge = new Gauge(this);
        row.addView(gauge, lp(0, -1, 1.2f));
        carView = new CarView(this, car);
        LinearLayout.LayoutParams clp = lp(0, -1, 0.95f);
        clp.topMargin = -dp(CarView.EXTRA_TOP_DP);
        row.addView(carView, clp);
        row.setClipChildren(false);
        p.setClipChildren(false);
        p.setClipToPadding(false);
        p.addView(row, lp(-1, 0, 1));

        LinearLayout stats = new LinearLayout(this);
        String[] caps = {"об/хв", "°C", "В", "л/100 км"};
        for (int i = 0; i < 4; i++) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            GradientDrawable tb = new GradientDrawable();
            tb.setColor(0x1AFFFFFF);
            tb.setCornerRadius(dp(14));
            cell.setBackground(tb);
            stat[i] = Ui.text(this, 17, Ui.TEXT, "sans-serif-medium");
            stat[i].setGravity(Gravity.CENTER);
            stat[i].setText("\u2014");
            TextView cap = Ui.text(this, 10, Ui.DIM, "sans-serif");
            cap.setGravity(Gravity.CENTER);
            cap.setText(caps[i]);
            cap.setPadding(0, dp(1), 0, 0);
            cell.addView(stat[i]);
            cell.addView(cap);
            cell.setPadding(0, dp(7), 0, dp(6));
            LinearLayout.LayoutParams cl = lp(0, -2, 1);
            cl.setMargins(dp(i == 0 ? 0 : 3), 0, dp(i == 3 ? 0 : 3), 0);
            stats.addView(cell, cl);
        }
        p.addView(stats, lp(-1, -2, 0));

        LinearLayout chip = new LinearLayout(this);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable cb = new GradientDrawable();
        cb.setColor(0x14FFFFFF);
        cb.setCornerRadius(dp(14));
        chip.setBackground(cb);
        statusDot = new View(this);
        statusDot.setBackground(Ui.circle(Ui.DIM));
        chip.addView(statusDot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        carStatus = Ui.text(this, 12, Ui.DIM, "sans-serif");
        carStatus.setSingleLine(true);
        carStatus.setPadding(dp(8), 0, 0, 0);
        chip.addView(carStatus, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout.LayoutParams chl = lp(-2, -2, 0);
        chl.gravity = Gravity.CENTER_HORIZONTAL;
        chl.topMargin = dp(8);
        p.addView(chip, chl);
        return p;
    }

    // ---------- map overlays ----------

    /** Organic Maps (offline OSM) if installed, otherwise Google Maps. */
    private String mapsPkg() {
        return getPackageManager().getLaunchIntentForPackage("app.organicmaps.web") != null
                ? "app.organicmaps.web" : "com.google.android.apps.maps";
    }

    private View buildNavBanner() {
        navBanner = new LinearLayout(this);
        navBanner.setGravity(Gravity.CENTER_VERTICAL);
        navBanner.setPadding(dp(12), dp(8), dp(20), dp(8));
        navBanner.setBackground(Ui.glass(this, 22));
        navTurn = new ImageView(this);
        navTurn.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
        navBanner.addView(navTurn, new LinearLayout.LayoutParams(dp(46), dp(46)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.leftMargin = dp(12);
        navQ = Ui.text(this, 28, Ui.TEXT, "sans-serif-light");
        navK = Ui.text(this, 13, Ui.ACCENT2, "sans-serif-medium");
        navK.setSingleLine(true);
        navK.setMaxWidth(dp(200));
        col.addView(navQ);
        col.addView(navK);
        navBanner.addView(col, clp);
        navBanner.setVisibility(View.GONE);
        return navBanner;
    }

    private View buildRouteButton() {
        final Intent maps = getPackageManager().getLaunchIntentForPackage(mapsPkg());
        FrameLayout b = new FrameLayout(this);
        b.setBackground(Ui.gradientCircle(Ui.ACCENT, Ui.PURPLE));
        b.setElevation(dp(6));
        b.addView(new IconView(this, IconView.NAV, Color.WHITE), new FrameLayout.LayoutParams(-1, -1));
        Ui.press(b);
        b.setOnClickListener(v -> { if (maps != null) { try { startActivity(maps); } catch (Exception ignored) { } } });
        return b;
    }

    private View buildRecenter() {
        FrameLayout b = new FrameLayout(this);
        b.setBackground(Ui.circle(0xE61A1F29));
        b.addView(new IconView(this, IconView.CROSSHAIR, Ui.TEXT), new FrameLayout.LayoutParams(-1, -1));
        Ui.press(b);
        b.setOnClickListener(v -> mapPane.recenter());
        return b;
    }

    private void onFix(Location l) {
        mapPane.gps(l.getLatitude(), l.getLongitude(), l.hasBearing() ? l.getBearing() : -1f, l.hasSpeed() ? l.getSpeed() * 3.6f : 0f);
    }

    // ---------- now playing ----------

    private View buildPlayerCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(4), dp(22), 0);
        art = new ArtView(this);
        art.setVisibility(View.GONE);          // shown only when the phone sends real cover art
        row.addView(art, lp(dp(50), dp(50), 0));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = lp(0, -2, 1);
        clp.leftMargin = dp(12);
        row.addView(col, clp);
        title = ticker(15, Ui.TEXT, "sans-serif-medium");
        title.setSingleLine(true);
        title.setText("Увімкни музику на телефоні");
        artist = ticker(12, Ui.DIM, "sans-serif");
        artist.setSingleLine(true);
        artist.setPadding(0, dp(2), 0, 0);
        col.addView(title);
        col.addView(artist);

        FrameLayout prev = control(IconView.PREV, false), next = control(IconView.NEXT, false), play = control(IconView.PLAY, true);
        playIcon = (IconView) play.getChildAt(0);
        prev.setOnClickListener(v -> { if (controller != null) controller.getTransportControls().skipToPrevious(); });
        next.setOnClickListener(v -> { if (controller != null) controller.getTransportControls().skipToNext(); });
        play.setOnClickListener(v -> {
            if (controller == null) return;
            if (playing()) controller.getTransportControls().pause();
            else controller.getTransportControls().play();
        });
        LinearLayout.LayoutParams sm = lp(dp(36), dp(36), 0), big = lp(dp(44), dp(44), 0);
        sm.setMargins(dp(2), 0, dp(2), 0);
        big.setMargins(dp(2), 0, dp(2), 0);
        row.addView(prev, sm);
        row.addView(play, big);
        row.addView(next, new LinearLayout.LayoutParams(sm));
        card.addView(row, lp(-1, 0, 1));

        progress = new ProgressLine(this);
        LinearLayout.LayoutParams pgl = lp(-1, dp(12), 0);
        pgl.setMargins(dp(16), 0, dp(16), dp(6));
        card.addView(progress, pgl);
        return card;
    }

    private TextView ticker(float sp, int color, String family) {
        Ticker t = new Ticker(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTypeface(android.graphics.Typeface.create(family, android.graphics.Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }

    private FrameLayout control(int type, boolean primary) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(primary ? Ui.gradientCircle(Ui.ACCENT, Ui.PURPLE) : Ui.circle(Ui.CHIP));
        f.addView(new IconView(this, type, Color.WHITE), new FrameLayout.LayoutParams(-1, -1));
        Ui.press(f);
        return f;
    }

    /** Album art, or an animated equalizer on a gradient when the phone sends no cover. */
    private class ArtView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private Bitmap bmp;
        private boolean anim;

        ArtView(Context c) { super(c); }

        void set(Bitmap b, boolean playing) {
            bmp = b;
            boolean was = anim;
            anim = playing;
            if (playing && !was) postInvalidateOnAnimation(); else invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = Math.min(w, h) * 0.22f;
            Path clip = new Path();
            clip.addRoundRect(new RectF(0, 0, w, h), rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            if (bmp != null) {
                c.drawBitmap(bmp, null, new RectF(0, 0, w, h), p);
            } else {
                p.setShader(new LinearGradient(0, 0, w, h, new int[]{Ui.ACCENT, Ui.PURPLE}, null, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
                p.setColor(0xCCFFFFFF);
                float bw = w * 0.11f, gap = w * 0.06f, total = 5 * bw + 4 * gap, x0 = (w - total) / 2f;
                double t = SystemClock.uptimeMillis() / 1000.0;
                for (int i = 0; i < 5; i++) {
                    float f = anim ? (float) (0.5 + 0.5 * Math.sin(t * (3.0 + i * 0.9) + i * 1.7)) : 0.3f + 0.1f * (i % 3);
                    float bh = h * (0.18f + 0.46f * f);
                    float x = x0 + i * (bw + gap);
                    c.drawRoundRect(new RectF(x, h / 2f - bh / 2f, x + bw, h / 2f + bh / 2f), bw / 2f, bw / 2f, p);
                }
            }
            c.restore();
            if (anim && bmp == null) postInvalidateOnAnimation();
        }
    }

    private class ProgressLine extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float frac;

        ProgressLine(Context c) { super(c); }

        void set(float f) { if (Math.abs(f - frac) > 0.0005f) { frac = f; invalidate(); } }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), cy = h / 2f, th = dp(4);
            p.setShader(null);
            p.setColor(0xFF2B303B);
            c.drawRoundRect(new RectF(0, cy - th / 2, w, cy + th / 2), th, th, p);
            float x = Math.max(th, w * frac);
            p.setShader(new LinearGradient(0, 0, w, 0, Ui.ACCENT2, Ui.ACCENT, Shader.TileMode.CLAMP));
            c.drawRoundRect(new RectF(0, cy - th / 2, x, cy + th / 2), th, th, p);
            p.setShader(null);
            p.setColor(Ui.TEXT);
            c.drawCircle(x, cy, dp(5), p);
        }
    }

    // ---------- two pages, swiped vertically: apps / now playing ----------

    private FrameLayout recentsHost;

    private class VPager extends FrameLayout {
        private final View[] pages;
        private final Dots dots;
        private final int slop;
        private float pos, startPos, downX, downY;
        private boolean drag;
        private android.view.VelocityTracker vt;
        private android.animation.ValueAnimator anim;

        VPager(Context c, View apps, View player, View recents) {
            super(c);
            setBackground(Ui.glass(c, 28));
            setClipToOutline(true);
            pages = new View[]{apps, player, recents};
            addView(apps, new FrameLayout.LayoutParams(-1, -1));
            addView(player, new FrameLayout.LayoutParams(-1, -1));
            addView(recents, new FrameLayout.LayoutParams(-1, -1));
            dots = new Dots(c);
            addView(dots, new FrameLayout.LayoutParams(dp(14), -1, Gravity.END));
            slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
        }

        private void apply() {
            float h = getHeight();
            for (int i = 0; i < pages.length; i++) {
                float off = i - pos;
                pages[i].setTranslationY(off * h);
                pages[i].setAlpha(1f - 0.7f * Math.min(1f, Math.abs(off)));
                pages[i].setVisibility(Math.abs(off) >= 1f ? View.INVISIBLE : View.VISIBLE);
            }
            dots.set(pos);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { apply(); }

        private void settle(float target) {
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(pos, target);
            anim.setDuration(240);
            anim.setInterpolator(new DecelerateInterpolator(2f));
            anim.addUpdateListener(a -> { pos = (Float) a.getAnimatedValue(); apply(); });
            anim.start();
        }

        private void endGesture() {
            if (vt != null) { vt.recycle(); vt = null; }
            drag = false;
        }

        @Override public boolean onInterceptTouchEvent(android.view.MotionEvent e) {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (anim != null) anim.cancel();
                    downX = e.getX(); downY = e.getY(); startPos = pos;
                    endGesture();
                    vt = android.view.VelocityTracker.obtain();
                    vt.addMovement(e);
                    return false;
                case android.view.MotionEvent.ACTION_MOVE:
                    if (vt != null) vt.addMovement(e);
                    float dy = e.getY() - downY, dx = e.getX() - downX;
                    if (!drag && Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx) * 1.3f) {
                        drag = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return drag;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    endGesture();
                    return false;
                default:
                    return false;
            }
        }

        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            if (vt != null) vt.addMovement(e);
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_MOVE:
                    if (!drag) {
                        float ddy = e.getY() - downY, ddx = e.getX() - downX;
                        if (Math.abs(ddy) > slop && Math.abs(ddy) > Math.abs(ddx) * 1.3f) {
                            drag = true;
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    if (drag) {
                        pos = Math.max(0f, Math.min(pages.length - 1f, startPos - (e.getY() - downY) / Math.max(1, getHeight())));
                        apply();
                    }
                    return true;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    float vy = 0;
                    if (vt != null) { vt.computeCurrentVelocity(1000); vy = vt.getYVelocity(); }
                    boolean was = drag;
                    endGesture();
                    if (was) settle(vy < -600 ? Math.min(pages.length - 1f, (float) Math.floor(pos) + 1f) : vy > 600 ? Math.max(0f, (float) Math.ceil(pos) - 1f) : Math.round(pos));
                    return true;
                default:
                    return true;
            }
        }
    }

    /** Dots on the right edge showing which page is up. */
    private class Dots extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float pos;

        Dots(Context c) { super(c); }

        void set(float v) { pos = v; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float cx = getWidth() - dp(8), cy = getHeight() / 2f, gap = dp(9);
            for (int i = 0; i < 3; i++) {
                float a = 1f - Math.min(1f, Math.abs(pos - i));
                float yy = cy + (i - 1) * gap;
                p.setColor(a > 0.5f ? Ui.ACCENT : 0x55FFFFFF);
                c.drawRoundRect(new RectF(cx - dp(2), yy - dp(2) - dp(3) * a,
                        cx + dp(2), yy + dp(2) + dp(3) * a), dp(2), dp(2), p);
            }
        }
    }

    // ---------- app strip (scrolls sideways) ----------

    private static class Spec {
        final String label; final Drawable icon; final int glyph; final Intent intent;
        Spec(String l, Drawable i, int g, Intent in) { label = l; icon = i; glyph = g; intent = in; }
    }

    private Spec app(String label, String pkg) {
        PackageManager pm = getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(pkg);
        if (launch == null) return null;
        try { return new Spec(label, pm.getApplicationIcon(pkg), -1, launch); }
        catch (PackageManager.NameNotFoundException e) { return null; }
    }

    /** YouTube ReVanced if installed, otherwise the stock app. */
    private String youtubePkg() {
        return getPackageManager().getLaunchIntentForPackage("app.revanced.android.youtube") != null
                ? "app.revanced.android.youtube" : "com.google.android.youtube";
    }

    private View buildDock() {
        List<Spec> specs = new ArrayList<>();
        String[][] apps = {{"Карти", mapsPkg()}, {"YouTube", youtubePkg()},
            {"Chrome", "com.android.chrome"}, {"FM", "com.motorola.fmplayer"}, {"Камера", "com.motorola.camera3"}};
        for (String[] a : apps) { Spec s = app(a[0], a[1]); if (s != null) specs.add(s); }
        specs.add(new Spec("Bluetooth", null, IconView.BT, new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        Spec settings = app("Параметри", "com.android.settings");
        if (settings != null) specs.add(settings);
        specs.add(new Spec("Усі", null, IconView.GRID, new Intent(this, AllAppsActivity.class)));
        return buildStrip(specs);
    }

    private View buildStrip(List<Spec> specs) {
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setHorizontalFadingEdgeEnabled(true);
        sv.setFadingEdgeLength(dp(22));

        LinearLayout strip = new LinearLayout(this);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(dp(8), dp(6), dp(8), dp(6));
        for (final Spec s : specs) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            View icon;
            if (s.icon != null) {
                ImageView iv = new ImageView(this);
                iv.setImageDrawable(s.icon);
                icon = iv;
            } else {
                FrameLayout f = new FrameLayout(this);
                f.setBackground(Ui.circle(Ui.CHIP));
                f.addView(new IconView(this, s.glyph, s.glyph == IconView.BT ? Ui.ACCENT : Ui.TEXT), new FrameLayout.LayoutParams(-1, -1));
                icon = f;
            }
            cell.addView(icon, new LinearLayout.LayoutParams(dp(46), dp(46)));
            TextView l = Ui.text(this, 11, Ui.DIM, "sans-serif");
            l.setGravity(Gravity.CENTER);
            l.setSingleLine(true);
            l.setText(s.label);
            l.setPadding(0, dp(4), 0, 0);
            cell.addView(l);
            Ui.press(cell);
            cell.setOnClickListener(v -> { try { startActivity(s.intent); } catch (Exception ignored) { } });
            strip.addView(cell, new LinearLayout.LayoutParams(dp(68), -1));
        }
        sv.addView(strip, new FrameLayout.LayoutParams(-2, -1));
        return sv;
    }

    // ---------- recent apps (needs usage access, granted over adb) ----------

    private List<Spec> recentSpecs() {
        List<Spec> out = new ArrayList<>();
        try {
            android.app.usage.UsageStatsManager um = (android.app.usage.UsageStatsManager) getSystemService(Context.USAGE_STATS_SERVICE);
            long now = System.currentTimeMillis();
            android.app.usage.UsageEvents ev = um.queryEvents(now - 24L * 3600_000L, now);
            android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
            java.util.LinkedHashMap<String, Long> last = new java.util.LinkedHashMap<>();
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e);
                if (e.getEventType() == android.app.usage.UsageEvents.Event.ACTIVITY_RESUMED) last.put(e.getPackageName(), e.getTimeStamp());
            }
            List<java.util.Map.Entry<String, Long>> list = new ArrayList<>(last.entrySet());
            java.util.Collections.sort(list, (a, b) -> Long.compare(b.getValue(), a.getValue()));
            PackageManager pm = getPackageManager();
            for (java.util.Map.Entry<String, Long> en : list) {
                String pkg = en.getKey();
                if (pkg.equals(getPackageName()) || pkg.equals("com.android.systemui")) continue;
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch == null) continue;
                try {
                    out.add(new Spec(String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0))), pm.getApplicationIcon(pkg), -1, launch));
                } catch (PackageManager.NameNotFoundException ignored) { }
                if (out.size() >= 12) break;
            }
        } catch (Exception ignored) { }
        return out;
    }

    private void refreshRecents() {
        if (recentsHost == null) return;
        recentsHost.removeAllViews();
        List<Spec> specs = recentSpecs();
        if (specs.isEmpty()) {
            TextView t = Ui.text(this, 14, Ui.DIM, "sans-serif");
            t.setGravity(Gravity.CENTER);
            t.setText("Недавніх програм немає");
            recentsHost.addView(t, new FrameLayout.LayoutParams(-1, -1));
        } else {
            recentsHost.addView(buildStrip(specs), new FrameLayout.LayoutParams(-1, -1));
        }
    }

    // ---------- data ----------

    private boolean playing() {
        PlaybackState s = controller == null ? null : controller.getPlaybackState();
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    private void render() {
        controller = pickController();
        clock.setText(clockFmt.format(new Date()));
        String d = dateFmt.format(new Date());
        date.setText(d.substring(0, 1).toUpperCase(new Locale("uk")) + d.substring(1));
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            boolean charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
            battery.setText((charging ? "⚡ " : "") + (level * 100 / scale) + "%");
            battery.setTextColor(charging ? Ui.ACCENT2 : 0xFFB4BAC6);
        }
        btIcon.setColor(btController != null ? Ui.ACCENT : Ui.DIM);
        renderCar();
        renderPlayer();
        renderNav();
    }

    private void renderNav() {
        NavState n = NavState.I;
        if (!n.active) { navBanner.setVisibility(View.GONE); return; }
        navBanner.setVisibility(View.VISIBLE);
        navQ.setText(n.dist);
        navK.setText(n.street);
        navK.setVisibility(n.street.isEmpty() ? View.GONE : View.VISIBLE);
        navTurn.setImageBitmap(n.turn);
        navTurn.setVisibility(n.turn != null ? View.VISIBLE : View.GONE);
    }

    private void renderCar() {
        boolean ok = car.valid();
        int gs = gps.speedKmh();
        if (ok) gauge.set(true, car.speed, car.rpm);
        else if (gs >= 0) gauge.set(true, gs);
        else gauge.set(false, 0);
        if (ok) {
            stat[0].setText(String.valueOf(car.rpm));
            stat[0].setTextColor(car.rpm > 5800 ? Ui.ALERT : car.rpm > 5200 ? Ui.WARN : Ui.TEXT);
            stat[1].setText(String.valueOf(car.cool));
            stat[1].setTextColor(car.cool >= 108 ? Ui.ALERT : car.cool >= 100 ? Ui.WARN : car.cool < 60 ? Ui.ACCENT : Ui.TEXT);
            stat[2].setText(String.format(Locale.US, "%.1f", car.volt10 / 10.0));
            stat[2].setTextColor(car.volt10 < 118 || car.volt10 > 150 ? Ui.WARN : Ui.TEXT);
            if (car.flow10 < 0) stat[3].setText("—");
            else if (car.speed >= 10) stat[3].setText(String.format(Locale.US, "%.1f", car.flow10 * 10.0 / car.speed));
            else stat[3].setText(String.format(Locale.US, "%.1f л/г", car.flow10 / 10.0));
        } else {
            for (TextView t : stat) { t.setText("\u2014"); t.setTextColor(Ui.DIM); }
        }
        String st;
        int color = Ui.DIM;
        if (!car.linked()) st = gs >= 0 ? "Швидкість за GPS" : obc.present() ? obc.status().replace("USB: ", "") : ble.status();
        else if (!car.live) st = "Бортовий комп’ютер: CAN немає";
        else {
            st = car.locked ? "Замкнено" : "Відімкнено";
            if (car.dtc > 0) { st += "  ·  Помилок: " + car.dtc; color = car.mil ? Ui.ALERT : Ui.WARN; }
            if (car.left10 > 0) st += "  ·  Бак ~" + Math.round(car.left10 / 10f) + " л";
        }
        android.text.SpannableString sp = new android.text.SpannableString(st);
        int at = st.indexOf("Помилок");
        if (at >= 0 && color != Ui.DIM) {
            int end = st.indexOf("  ·", at);
            sp.setSpan(new android.text.style.ForegroundColorSpan(color), at, end < 0 ? st.length() : end, 0);
        }
        carStatus.setText(sp);
        carStatus.setTextColor(ok ? Ui.TEXT : Ui.DIM);
        statusDot.setBackground(Ui.circle(!car.linked() ? (gs >= 0 ? Ui.ACCENT : 0xFF4A505C)
                : !car.live ? Ui.WARN : color == Ui.DIM ? 0xFF3DDC84 : color));
        carView.invalidate();
    }

    private void renderPlayer() {
        boolean pl = playing();
        playIcon.setType(pl ? IconView.PAUSE : IconView.PLAY);
        if (controller == null) { art.set(null, false); art.setVisibility(View.GONE); return; }
        MediaMetadata m = controller.getMetadata();
        CharSequence t = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_TITLE);
        CharSequence a = m == null ? null : m.getText(MediaMetadata.METADATA_KEY_ARTIST);
        long duration = m == null ? 0 : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        Bitmap cover = null;
        if (m != null) {
            cover = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (cover == null) cover = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        }
        title.setText(TextUtils.isEmpty(t) ? "Увімкни музику" : t);
        artist.setText(a == null ? "" : a);
        art.set(cover, pl);
        art.setVisibility(cover != null ? View.VISIBLE : View.GONE);

        PlaybackState s = controller.getPlaybackState();
        long position = s == null ? 0 : s.getPosition();
        if (pl) position += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        if (duration > 0) {
            position = Math.max(0, Math.min(position, duration));
            progress.set(position / (float) duration);
        } else {
            progress.set(0);
        }
    }

    private final BroadcastReceiver debugRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String l = i.getStringExtra("line");
            if (l != null) car.parse(l);
        }
    };

    private final BroadcastReceiver debugGps = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            mapPane.gps(i.getFloatExtra("lat", 49.4444f), i.getFloatExtra("lon", 32.0598f),
                    i.getFloatExtra("brg", 0f), i.getFloatExtra("kmh", 0f));
        }
    };

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        obc.scan();
    }

    @Override protected void onDestroy() {
        obc.shutdown();
        ble.shutdown();
        mapPane.destroy();
        unregisterReceiver(debugRx);
        unregisterReceiver(debugGps);
        super.onDestroy();
    }

    @Override protected void onStart() {
        super.onStart();
        mapPane.onShow();
        refreshRecents();
        gps.start();
        browser.connect();
        handler.post(tick);
    }

    @Override protected void onStop() {
        handler.removeCallbacks(tick);
        gps.stop();
        mapPane.onHide();
        browser.disconnect();
        controller = null;
        btController = null;
        super.onStop();
    }

    @Override public void onBackPressed() {
        // home screen: stay here
    }
}
