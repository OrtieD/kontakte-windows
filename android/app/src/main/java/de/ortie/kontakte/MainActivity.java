package de.ortie.kontakte;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.HapticFeedbackConstants;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.Credentials;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/** Hülle um die Oberfläche in assets/www: Speicher, Netzwerk, Dateiauswahl, Teilen. */
public class MainActivity extends Activity {
    private static final String ORIGIN = "https://appassets.androidplatform.net";
    private static final int REQ_IMPORT = 1, REQ_EXPORT = 2, REQ_PHOTO = 3;

    // Dateizugriffe streng nacheinander, Netzwerk getrennt davon
    private static final ExecutorService DISK = Executors.newSingleThreadExecutor();
    private static final ExecutorService NET = Executors.newFixedThreadPool(2);
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build();

    private FrameLayout root;
    private WebView web;
    private Store store;
    private volatile Store.Account account, candidate;
    private final Map<String, String> results = new ConcurrentHashMap<>();
    private final List<Uri> incoming = new ArrayList<>();
    private boolean pageReady;
    private int rendererCrashes;
    private String pickerCall, exportContent;
    private float topInset, bottomInset;

    @Override
    @SuppressLint("SetJavaScriptEnabled")
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = new Store(this);
        account = store.loadAccount();
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (Build.VERSION.SDK_INT >= 29) getWindow().setNavigationBarContrastEnforced(false);
        root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bar));
        setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, in) -> {
            Insets bars = in.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            int ime = in.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            v.setPadding(bars.left, 0, bars.right, ime);
            float d = getResources().getDisplayMetrics().density;
            topInset = bars.top / d;
            bottomInset = ime > 0 ? 0 : bars.bottom / d;
            sendInsets();
            return WindowInsetsCompat.CONSUMED;
        });
        if (state == null) takeIntent(getIntent());
        createWebView();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void createWebView() {
        pageReady = false;
        web = new WebView(this);
        web.setBackgroundColor(getColor(R.color.bar));
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setTextZoom(100);
        web.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return asset(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return true; // die Oberfläche verlässt nie die eigene Seite
            }

            @Override
            public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
                store.log("render-process-gone crash=" + d.didCrash());
                root.removeView(v);
                v.destroy();
                if (++rendererCrashes > 3) finish(); else createWebView();
                return true;
            }
        });
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.loadUrl(ORIGIN + "/index.html");
    }

    private WebResourceResponse asset(Uri u) {
        String path = u.getLastPathSegment();
        if (u.toString().startsWith(ORIGIN + "/") && path != null) {
            String type = path.endsWith(".html") ? "text/html" : path.endsWith(".js") ? "text/javascript"
                    : path.endsWith(".css") ? "text/css" : path.endsWith(".woff2") ? "font/woff2" : "application/octet-stream";
            try {
                return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, getAssets().open("www/" + path));
            } catch (IOException ignored) {
            }
        }
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", Collections.emptyMap(), new ByteArrayInputStream(new byte[0]));
    }

    private void js(String code) {
        runOnUiThread(() -> { if (!isDestroyed() && web != null) web.evaluateJavascript(code, null); });
    }

    private void sendInsets() {
        js(String.format(Locale.US, "document.documentElement.style.setProperty('--top','%.1fpx');document.documentElement.style.setProperty('--bottom','%.1fpx')", topInset, bottomInset));
    }

    @Override
    protected void onDestroy() {
        root.removeAllViews();
        web.destroy();
        web = null;
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!pageReady) { super.onBackPressed(); return; }
        web.evaluateJavascript("onAndroidBack()", handled -> { if (!"true".equals(handled)) moveTaskToBack(true); });
    }

    // ---------- Geöffnete / geteilte vCards ----------

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (takeIntent(i) && pageReady) js("onAndroidFiles()");
    }

    @SuppressWarnings("deprecation")
    private boolean takeIntent(Intent i) {
        Uri u = null;
        if (Intent.ACTION_VIEW.equals(i.getAction())) u = i.getData();
        else if (Intent.ACTION_SEND.equals(i.getAction())) u = i.getParcelableExtra(Intent.EXTRA_STREAM);
        // Nur content://: file:// könnte auf eigene private Dateien zeigen
        if (u == null || !"content".equals(u.getScheme())) return false;
        synchronized (incoming) { incoming.add(u); }
        return true;
    }

    private byte[] bytes(Uri u) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) throw new IOException("Datei nicht lesbar");
            return readAll(in);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private JSONObject textFile(Uri u) throws Exception {
        byte[] b = bytes(u);
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            text = new String(b, Charset.forName("windows-1252")); // ältere Excel-CSV
        }
        String name = "datei.vcf";
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
        }
        return new JSONObject().put("name", name).put("text", text.startsWith("\uFEFF") ? text.substring(1) : text);
    }

    // ---------- Dateiauswahl ----------

    private void startPicker(String id, Intent i, int req) {
        runOnUiThread(() -> {
            if (pickerCall != null) reply(pickerCall, "null");
            pickerCall = id;
            try {
                startActivityForResult(i, req);
            } catch (ActivityNotFoundException e) {
                pickerCall = null;
                fail(id, "Auf diesem Gerät ist keine Dateiauswahl vorhanden.");
            }
        });
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        String id = pickerCall;
        pickerCall = null;
        if (id == null) return;
        if (res != RESULT_OK || data == null) { reply(id, "null"); return; }
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) { reply(id, "null"); return; }
        run(DISK, id, () -> {
            if (req == REQ_IMPORT) {
                JSONArray a = new JSONArray();
                for (Uri u : uris) a.put(textFile(u));
                return a.toString();
            }
            if (req == REQ_PHOTO) return JSONObject.quote(photo(uris.get(0)));
            try (OutputStream out = getContentResolver().openOutputStream(uris.get(0), "wt")) {
                if (out == null) throw new IOException("Datei nicht beschreibbar");
                out.write(exportContent.getBytes(StandardCharsets.UTF_8));
            }
            return "true";
        });
    }

    /** Dekodiert auch HEIC und beachtet die Drehung; das Zuschneiden übernimmt die Oberfläche. */
    private String photo(Uri u) throws IOException {
        if (Build.VERSION.SDK_INT < 28) return "data:image/jpeg;base64," + Base64.encodeToString(bytes(u), Base64.NO_WRAP);
        Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (d, info, s) -> {
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int w = info.getSize().getWidth(), h = info.getSize().getHeight();
            float f = Math.min(1f, 800f / Math.min(w, h));
            d.setTargetSize(Math.max(1, Math.round(w * f)), Math.max(1, Math.round(h * f)));
        });
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 92, out);
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    // ---------- Brücke zur Oberfläche ----------

    private interface Job { String run() throws Exception; }

    private void run(ExecutorService ex, String id, Job job) {
        ex.execute(() -> {
            try {
                reply(id, job.run());
            } catch (Exception e) {
                store.log("Fehler: " + e);
                fail(id, message(e));
            }
        });
    }

    private static String message(Exception e) {
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException || e instanceof java.net.NoRouteToHostException) return "Offline – wird später abgeglichen";
        if (e instanceof java.net.SocketTimeoutException) return "iCloud antwortet nicht – wird später erneut versucht";
        return e.getMessage() == null ? e.toString() : e.getMessage();
    }

    /** value ist JSON. Die Seite holt das Ergebnis selbst ab, damit auch große Daten sicher ankommen. */
    private void reply(String id, String value) { finish(id, "{\"value\":" + value + "}"); }

    private void fail(String id, String msg) { finish(id, "{\"error\":" + JSONObject.quote(msg) + "}"); }

    private void finish(String id, String json) {
        results.put(id, json);
        js("onAndroidResult(" + JSONObject.quote(id) + ")");
    }

    private final class Bridge {
        @JavascriptInterface
        public String take(String id) { return results.remove(id); }

        @JavascriptInterface
        public String davUrl() { return BuildConfig.DAV_URL; }

        @JavascriptInterface
        public void haptic() { runOnUiThread(() -> root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)); }

        @JavascriptInterface
        public void ready() { runOnUiThread(() -> { pageReady = true; sendInsets(); }); }

        @JavascriptInterface
        public void call(String id, String method, String arg) {
            switch (method) {
                case "load": run(DISK, id, store::load); break;
                case "save": run(DISK, id, () -> { store.save(arg); return "true"; }); break;
                case "log": run(DISK, id, () -> { store.log(arg); return "true"; }); break;
                case "backups": run(DISK, id, () -> new JSONArray(store.backupNames()).toString()); break;
                case "readBackup": run(DISK, id, () -> store.readBackup(arg)); break;
                case "incoming": run(DISK, id, () -> {
                    List<Uri> uris;
                    synchronized (incoming) { uris = new ArrayList<>(incoming); incoming.clear(); }
                    JSONArray a = new JSONArray();
                    for (Uri u : uris) a.put(textFile(u));
                    return a.toString();
                }); break;
                case "import": {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                    startPicker(id, i, REQ_IMPORT);
                    break;
                }
                case "photo":
                    startPicker(id, new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), REQ_PHOTO);
                    break;
                case "export": export(id, arg); break;
                case "share": run(DISK, id, () -> share(new JSONObject(arg))); break;
                case "open": open(id, Uri.parse(arg)); break;
                case "account": {
                    Store.Account a = account;
                    run(DISK, id, () -> a == null ? "null" : new JSONObject().put("appleId", a.appleId).put("book", a.book).toString());
                    break;
                }
                case "accountTry": run(DISK, id, () -> {
                    JSONObject o = new JSONObject(arg);
                    candidate = new Store.Account(o.getString("appleId"), o.getString("pass"), null);
                    return "true";
                }); break;
                case "accountCommit": run(DISK, id, () -> {
                    Store.Account a = new Store.Account(candidate.appleId, candidate.pass, arg);
                    store.saveAccount(a);
                    account = a;
                    candidate = null;
                    return "true";
                }); break;
                case "accountDelete": run(DISK, id, () -> { account = null; store.deleteAccount(); return "true"; }); break;
                case "http": run(NET, id, () -> http(new JSONObject(arg))); break;
                default: fail(id, "Unbekannter Aufruf: " + method);
            }
        }
    }

    private void export(String id, String arg) {
        try {
            JSONObject o = new JSONObject(arg);
            exportContent = o.getString("content");
            startPicker(id, new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(o.getString("mime")).putExtra(Intent.EXTRA_TITLE, o.getString("name")), REQ_EXPORT);
        } catch (Exception e) {
            fail(id, message(e));
        }
    }

    private String share(JSONObject o) throws Exception {
        File dir = new File(getCacheDir(), "share");
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) f.delete();
        dir.mkdirs();
        File f = new File(dir, new File(o.getString("name")).getName());
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(o.getString("content").getBytes(StandardCharsets.UTF_8)); }
        Uri u = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/x-vcard").putExtra(Intent.EXTRA_STREAM, u).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("", u));
        startActivity(Intent.createChooser(i, null));
        return "true";
    }

    private void open(String id, Uri u) {
        String s = String.valueOf(u.getScheme()).toLowerCase(Locale.ROOT);
        Intent i;
        switch (s) {
            case "http": case "https": i = new Intent(Intent.ACTION_VIEW, u); break;
            case "tel": i = new Intent(Intent.ACTION_DIAL, u); break;
            case "sms": case "mailto": i = new Intent(Intent.ACTION_SENDTO, u); break;
            default: fail(id, "Link wird nicht unterstützt"); return;
        }
        try {
            startActivity(i);
            reply(id, "true");
        } catch (ActivityNotFoundException e) {
            fail(id, s.equals("tel") ? "Dieses Tablet hat keine Telefon-App" : s.equals("sms") ? "Dieses Tablet hat keine Nachrichten-App"
                    : s.equals("mailto") ? "Keine E-Mail-App eingerichtet" : "Keine passende App gefunden");
        }
    }

    /** CardDAV-Anfrage mit Anmeldung. Das Passwort geht nur an iCloud und nie zurück in die Oberfläche. */
    private String http(JSONObject o) throws Exception {
        HttpUrl url = HttpUrl.get(o.getString("url")), base = HttpUrl.get(BuildConfig.DAV_URL);
        boolean icloud = url.isHttps() && (url.host().equals("icloud.com") || url.host().endsWith(".icloud.com"));
        if (!icloud && !(BuildConfig.DEBUG && url.host().equals(base.host()))) throw new IOException("Unerwarteter Server: " + url.host());
        Store.Account a = o.optBoolean("probe") ? candidate : account;
        if (a == null) throw new IOException("Nicht mit iCloud verbunden");
        Request.Builder rb = new Request.Builder().url(url).header("Authorization", Credentials.basic(a.appleId, a.pass, StandardCharsets.UTF_8));
        JSONObject h = o.getJSONObject("headers");
        for (java.util.Iterator<String> it = h.keys(); it.hasNext(); ) { String k = it.next(); rb.header(k, h.getString(k)); }
        RequestBody body = o.isNull("body") ? null : RequestBody.create(o.getString("body").getBytes(StandardCharsets.UTF_8), null);
        rb.method(o.getString("method"), body);
        try (Response r = HTTP.newCall(rb.build()).execute()) {
            return new JSONObject().put("status", r.code()).put("etag", r.header("ETag")).put("location", r.header("Location"))
                    .put("text", r.body() == null ? "" : new String(r.body().bytes(), StandardCharsets.UTF_8)).toString();
        }
    }
}
