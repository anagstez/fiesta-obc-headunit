package local.moto.player;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Offline vector map: MapLibre GL JS in a WebView. The page, fonts and sprites come from the APK assets,
 * tiles from a PMTiles file on the phone, both served to the page under https://map.local/ by
 * shouldInterceptRequest (with HTTP Range support). Every other request is blocked: the map never touches the network.
 */
final class MapPane extends FrameLayout {
    private static final String TAG = "MapPane";
    private final WebView web;
    private final File tiles;
    private volatile boolean loaded;
    private int padL, padT, padR, padB;

    MapPane(Context c, File tilesFile) {
        super(c);
        tiles = tilesFile;
        web = new WebView(c);
        web.setBackgroundColor(0xFF0B0E13);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return serve(r); }
            @Override public void onPageFinished(WebView v, String url) { loaded = true; applyPad(); }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG, m.message() + " (" + m.sourceId() + ":" + m.lineNumber() + ")");
                return true;
            }
        });
        addView(web, new LayoutParams(-1, -1));
        web.loadUrl("https://map.local/index.html");
    }

    boolean hasTiles() { return tiles.isFile() && tiles.length() > 0; }

    void gps(double lat, double lon, float bearing, float kmh) {
        js(String.format(Locale.US, "gps(%.6f,%.6f,%.1f,%.1f)", lat, lon, bearing, kmh));
    }

    void recenter() { js("recenter()"); }

    /** Parts of the map covered by floating panels, in CSS px (= dp); the camera keeps the car in the free area. */
    void setCameraPadding(int l, int t, int r, int b) { padL = l; padT = t; padR = r; padB = b; applyPad(); }

    private void applyPad() { js("setPad(" + padL + "," + padT + "," + padR + "," + padB + ")"); }

    void onShow() { web.onResume(); web.resumeTimers(); }

    void onHide() { web.onPause(); }

    void destroy() { web.destroy(); }

    private void js(String code) { if (loaded) web.evaluateJavascript(code, null); }

    // ---------- request serving ----------

    private static WebResourceResponse status(int code, String reason) {
        return new WebResourceResponse("text/plain", "utf-8", code, reason, new HashMap<String, String>(),
                new ByteArrayInputStream(new byte[0]));
    }

    private static String mime(String path) {
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".js")) return "application/javascript";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".json")) return "application/json";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".pbf")) return "application/x-protobuf";
        return "application/octet-stream";
    }

    private WebResourceResponse serve(WebResourceRequest r) {
        Uri u = r.getUrl();
        if (!"map.local".equals(u.getHost())) return status(403, "Blocked");   // no network at all
        String path = u.getPath();
        if (path == null || path.contains("..")) return status(400, "Bad Request");
        Map<String, String> h = new HashMap<>();
        h.put("Access-Control-Allow-Origin", "*");
        try {
            if (path.equals("/ukraine.pmtiles")) return tilesResponse(r, h);
            InputStream in = getContext().getAssets().open("map" + path);
            return new WebResourceResponse(mime(path), null, 200, "OK", h, in);
        } catch (IOException e) {
            Log.d(TAG, "404 " + path);
            return status(404, "Not Found");
        }
    }

    /** WebView does not pass the Range header to shouldInterceptRequest, so the page asks for ?o=offset&l=length. */
    private WebResourceResponse tilesResponse(WebResourceRequest r, Map<String, String> h) throws IOException {
        if (!hasTiles()) return status(404, "Not Found");
        long len = tiles.length(), from, count;
        try {
            from = Long.parseLong(r.getUrl().getQueryParameter("o"));
            count = Long.parseLong(r.getUrl().getQueryParameter("l"));
        } catch (RuntimeException e) { return status(400, "Bad Request"); }
        if (from < 0 || count <= 0 || from >= len) return status(416, "Range Not Satisfiable");
        count = Math.min(count, len - from);
        h.put("Content-Length", String.valueOf(count));
        h.put("Cache-Control", "no-store");
        return new WebResourceResponse("application/octet-stream", null, 200, "OK", h, new Slice(tiles, from, count));
    }

    /** Reads [from, from+length) of a file. */
    private static final class Slice extends InputStream {
        private final RandomAccessFile f;
        private long left;

        Slice(File file, long from, long length) throws IOException {
            f = new RandomAccessFile(file, "r");
            f.seek(from);
            left = length;
        }

        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (left <= 0) return -1;
            int n = f.read(b, off, (int) Math.min(len, left));
            if (n > 0) left -= n;
            return n;
        }

        @Override public void close() throws IOException { f.close(); }
    }
}
