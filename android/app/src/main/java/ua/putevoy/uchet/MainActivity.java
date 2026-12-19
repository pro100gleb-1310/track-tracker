package ua.putevoy.uchet;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;

import org.json.JSONArray;

/**
 * "Путевой учёт": shows the same index.html as the Telegram Mini App; records live in this WebView's localStorage.
 * "Автопарк": shows park/index.html from the app's assets under https://appassets.androidplatform.net,
 * records go to Firebase and wait in the WebView's IndexedDB while offline.
 */
public class MainActivity extends Activity {
    private static final String ASSET_HOST = "appassets.androidplatform.net";
    private WebView web;
    private static final int PICK = 7;
    private ValueCallback<Uri[]> pickCb;
    static final String EXTRA_OPEN = "open";
    /** Tab to show after a tap on a notification; the page takes it once it knows who is signed in. */
    private volatile String openTab;

    /** window.AndroidNotify: notifications about trips (see TripNotify). Only in "Автопарк". */
    private class Notify {
        @JavascriptInterface
        public void setup(String json) {
            try { TripNotify.setup(getApplicationContext(), json); } catch (Exception ignored) { }
            if (android.os.Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 8));
        }
        @JavascriptInterface
        public void stop() { TripNotify.stop(getApplicationContext()); }
        @JavascriptInterface
        public String news(String json, boolean show) {
            try { return TripNotify.process(getApplicationContext(), new JSONArray(json), show).toString(); }
            catch (Exception e) { return "[]"; }
        }
        @JavascriptInterface
        public String takeOpen() { String t = openTab; openTab = null; return t == null ? "" : t; }
    }

    private WebResourceResponse asset(String path) {
        if (path == null || path.equals("/") || path.isEmpty()) path = "/index.html";
        String name = path.substring(1);
        String mime = name.endsWith(".js") ? "application/javascript" : name.endsWith(".css") ? "text/css"
                : name.endsWith(".png") ? "image/png" : name.endsWith(".svg") ? "image/svg+xml" : "text/html";
        try {
            return new WebResourceResponse(mime, "utf-8", getAssets().open(name));
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
        }
    }

    /** window.AndroidShare.share(title, '["data:image/jpeg;base64,…", …]') opens the system share sheet with the photos. */
    private class Share {
        @JavascriptInterface
        public void share(String title, String json) {
            try {
                File dir = new File(getCacheDir(), "share");
                File[] old = dir.listFiles();
                if (old != null) for (File f : old) f.delete();
                dir.mkdirs();
                JSONArray a = new JSONArray(json);
                ArrayList<Uri> uris = new ArrayList<>();
                String base = title.replaceAll("[^\\p{L}\\p{N}]+", "_");
                if (base.length() > 40) base = base.substring(0, 40);
                for (int i = 0; i < a.length(); i++) {
                    String d = a.getString(i);
                    byte[] bytes = Base64.decode(d.substring(d.indexOf(',') + 1), Base64.DEFAULT);
                    String name = base + (a.length() > 1 ? "_" + (i + 1) : "") + ".jpg";
                    try (FileOutputStream o = new FileOutputStream(new File(dir, name))) { o.write(bytes); }
                    uris.add(Uri.parse("content://" + getPackageName() + ".share/" + Uri.encode(name)));
                }
                if (uris.isEmpty()) return;
                Intent send = new Intent(uris.size() > 1 ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
                send.setType("image/jpeg");
                if (uris.size() > 1) send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                else send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                send.putExtra(Intent.EXTRA_TEXT, title);
                ClipData clip = ClipData.newRawUri(title, uris.get(0));
                for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
                send.setClipData(clip);
                send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (Exception e) {
                runOnUiThread(() -> android.widget.Toast.makeText(MainActivity.this, "Не получилось поделиться: " + e.getMessage(), android.widget.Toast.LENGTH_LONG).show());
            }
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.setBackgroundColor(getResources().getColor(R.color.bg, getTheme()));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setTextZoom(100);
        // The page reads this marker to hide the "opened outside Telegram" banner.
        s.setUserAgentString(s.getUserAgentString() + " PutevoyUchet/Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                if (ASSET_HOST.equals(req.getUrl().getHost())) return asset(req.getUrl().getPath());
                // The Telegram script is useless here and would stall start-up when offline.
                if ("telegram.org".equals(req.getUrl().getHost())) {
                    return new WebResourceResponse("application/javascript", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("file".equals(u.getScheme()) || ASSET_HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        // Lets <input type="file"> open the gallery or camera (photos of documents in "Автопарк").
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (pickCb != null) pickCb.onReceiveValue(null);
                pickCb = cb;
                try { startActivityForResult(p.createIntent(), PICK); }
                catch (Exception e) { pickCb = null; return false; }
                return true;
            }
        });
        web.addJavascriptInterface(new Share(), "AndroidShare");
        if ("park".equals(BuildConfig.FLAVOR)) {
            web.addJavascriptInterface(new Notify(), "AndroidNotify");
            openTab = getIntent().getStringExtra(EXTRA_OPEN);
        }
        setContentView(web);
        if (state != null) web.restoreState(state);
        else web.loadUrl(BuildConfig.START_URL);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String t = intent.getStringExtra(EXTRA_OPEN);
        if (t != null && t.matches("[a-z]+")) web.evaluateJavascript("window.parkOpen&&parkOpen('" + t + "')", null);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK && pickCb != null) {
            pickCb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            pickCb = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
