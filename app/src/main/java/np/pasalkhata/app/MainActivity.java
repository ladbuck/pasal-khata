package np.pasalkhata.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;
import androidx.webkit.WebViewAssetLoader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {
    static final String REPO = "ladbuck/pasal-khata";
    static final String HOST = "appassets.androidplatform.net";
    static final int REQ_FILE = 41, REQ_INSTALL = 42, REQ_DRIVE = 43;

    WebView web;
    ValueCallback<Uri[]> fileCb;
    File dbDir;
    String pendingUpdateUrl;
    String pendingDriveJson;
    final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        dbDir = new File(getFilesDir(), "db");
        dbDir.mkdirs();

        web = new WebView(this);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setSupportMultipleWindows(false);
        s.setTextZoom(100);

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                openExternal(u);
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    startActivityForResult(Intent.createChooser(i, "Choose backup file"), REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidPK");
        if (state != null) web.restoreState(state);
        else web.loadUrl("https://" + HOST + "/assets/www/index.html");
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_FILE && fileCb != null) {
            Uri[] r = null;
            if (res == RESULT_OK && data != null && data.getData() != null) r = new Uri[]{data.getData()};
            fileCb.onReceiveValue(r);
            fileCb = null;
        } else if (req == REQ_DRIVE) {
            final String json = pendingDriveJson;
            pendingDriveJson = null;
            if (res != RESULT_OK || data == null || data.getData() == null) {
                js("window.PK&&PK.onDrive(false,'cancel',false)");
                return;
            }
            final Uri u = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            prefs().edit().putString("uri", u.toString()).putString("name", displayName(u)).apply();
            new Thread(() -> driveWriteNow(json, false)).start();
        } else if (req == REQ_INSTALL && pendingUpdateUrl != null) {
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) {
                download(pendingUpdateUrl);
            } else {
                js("window.PK&&PK.onUpdateMsg('denied')");
            }
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("(window.PK&&PK.back())?'1':'0'", v -> {
            if (!"\"1\"".equals(v)) finish();
        });
    }

    void openExternal(Uri u) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, u);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    SharedPreferences prefs() {
        return getSharedPreferences("drive", MODE_PRIVATE);
    }

    String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        }
        return "Pasal Khata backup.json";
    }

    static String q(String s) {
        return JSONObject.quote(s == null ? "" : s);
    }

    void driveWriteNow(String json, boolean auto) {
        String us = prefs().getString("uri", "");
        if (us.isEmpty() || json == null) {
            js("window.PK&&PK.onDrive(false,'nolink'," + auto + ")");
            return;
        }
        Uri u = Uri.parse(us);
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        String err = null;
        for (String mode : new String[]{"wt", "w", "rwt"}) {
            try (OutputStream o = getContentResolver().openOutputStream(u, mode)) {
                if (o == null) throw new Exception("null stream");
                o.write(bytes);
                o.flush();
                err = null;
                break;
            } catch (Exception e) {
                err = String.valueOf(e.getMessage());
            }
        }
        if (err == null) {
            long now = System.currentTimeMillis();
            prefs().edit().putLong("at", now).putLong("size", bytes.length).apply();
            js("window.PK&&PK.onDrive(true," + q(prefs().getString("name", "")) + "," + auto + ")");
        } else {
            js("window.PK&&PK.onDrive(false," + q(err) + "," + auto + ")");
        }
    }

    void js(final String code) {
        ui.post(() -> web.evaluateJavascript(code, null));
    }

    File fileFor(String path) throws Exception {
        return new File(dbDir, URLEncoder.encode(path, "UTF-8") + ".json");
    }

    static String read(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        return bo.toByteArray();
    }

    static int parseCss(String css) {
        String[] p = css.replaceAll("[^0-9,.]", "").split(",");
        int r = Math.round(Float.parseFloat(p[0])), g = Math.round(Float.parseFloat(p[1])), b = Math.round(Float.parseFloat(p[2]));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static String mimeFor(String name) {
        String n = name.toLowerCase();
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".csv")) return "text/csv";
        if (n.endsWith(".json")) return "application/json";
        return "text/plain";
    }

    static boolean newer(String tag, String cur) {
        try {
            String[] a = tag.replaceAll("^[vV]", "").split("[.-]");
            String[] b = cur.replaceAll("^[vV]", "").split("[.-]");
            for (int i = 0; i < 3; i++) {
                int x = i < a.length ? parse(a[i]) : 0, y = i < b.length ? parse(b[i]) : 0;
                if (x != y) return x > y;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static int parse(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    static JSONObject latestFromWeb() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://github.com/" + REPO + "/releases/latest").openConnection();
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", "PasalKhata-Android");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        String loc;
        try { c.getResponseCode(); loc = c.getHeaderField("Location"); } finally { c.disconnect(); }
        if (loc == null || !loc.contains("/tag/")) throw new Exception("no tag");
        String tag = loc.substring(loc.lastIndexOf("/tag/") + 5);
        String ver = tag.replaceAll("^[vV]", "");
        JSONObject r = new JSONObject();
        r.put("tag_name", tag);
        JSONArray as = new JSONArray();
        JSONObject a = new JSONObject();
        a.put("name", "pasal-khata-" + ver + ".apk");
        a.put("browser_download_url", "https://github.com/" + REPO + "/releases/download/" + tag + "/pasal-khata-" + ver + ".apk");
        as.put(a);
        r.put("assets", as);
        return r;
    }

    static String httpGet(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setRequestProperty("User-Agent", "PasalKhata-Android");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setConnectTimeout(15000);
        c.setReadTimeout(20000);
        try (InputStream in = c.getInputStream()) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    void download(final String url) {
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "updates");
                dir.mkdirs();
                File f = new File(dir, "pasal-khata-update.apk");
                String u = url;
                HttpURLConnection c = null;
                for (int hop = 0; hop < 6; hop++) {
                    c = (HttpURLConnection) new URL(u).openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setRequestProperty("User-Agent", "PasalKhata-Android");
                    c.setConnectTimeout(20000);
                    c.setReadTimeout(30000);
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400) {
                        u = new URL(new URL(u), c.getHeaderField("Location")).toString();
                        c.disconnect();
                        continue;
                    }
                    break;
                }
                long total = c.getContentLengthLong(), got = 0;
                int last = -1;
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(f)) {
                    byte[] b = new byte[32768];
                    int n;
                    while ((n = in.read(b)) > 0) {
                        out.write(b, 0, n);
                        got += n;
                        if (total > 0) {
                            int p = (int) (got * 100 / total);
                            if (p != last) {
                                last = p;
                                js("window.PK&&PK.onProgress(" + p + ")");
                            }
                        }
                    }
                }
                c.disconnect();
                final Uri apk = FileProvider.getUriForFile(this, getPackageName() + ".files", f);
                ui.post(() -> {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(apk, "application/vnd.android.package-archive");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        startActivity(i);
                        js("window.PK&&PK.onUpdateMsg('install')");
                    } catch (Exception e) {
                        js("window.PK&&PK.onUpdateMsg('fail')");
                    }
                });
            } catch (Exception e) {
                js("window.PK&&PK.onUpdateMsg('fail')");
            }
        }).start();
    }

    class Bridge {
        @JavascriptInterface
        public void driveLink(final String name, final String json) {
            pendingDriveJson = json;
            ui.post(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/json");
                    i.putExtra(Intent.EXTRA_TITLE, name);
                    startActivityForResult(i, REQ_DRIVE);
                } catch (Exception e) {
                    pendingDriveJson = null;
                    js("window.PK&&PK.onDrive(false,'nopicker',false)");
                }
            });
        }

        @JavascriptInterface
        public void driveSave(final String json, final boolean auto) {
            new Thread(() -> driveWriteNow(json, auto)).start();
        }

        @JavascriptInterface
        public String driveInfo() {
            try {
                JSONObject o = new JSONObject();
                o.put("linked", !prefs().getString("uri", "").isEmpty());
                o.put("name", prefs().getString("name", ""));
                o.put("at", prefs().getLong("at", 0));
                o.put("size", prefs().getLong("size", 0));
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void driveUnlink() {
            String us = prefs().getString("uri", "");
            try {
                if (!us.isEmpty()) getContentResolver().releasePersistableUriPermission(Uri.parse(us), Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            prefs().edit().clear().apply();
        }

        @JavascriptInterface
        public void driveRead() {
            new Thread(() -> {
                String us = prefs().getString("uri", "");
                try (InputStream in = getContentResolver().openInputStream(Uri.parse(us))) {
                    if (in == null) throw new Exception("null");
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] b = new byte[16384];
                    int n;
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                    String b64 = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                    js("window.PK&&PK.onDriveRead('" + b64 + "')");
                } catch (Exception e) {
                    js("window.PK&&PK.onDriveRead('')");
                }
            }).start();
        }

        @JavascriptInterface
        public String loadAll() {
            StringBuilder sb = new StringBuilder("{");
            File[] fs = dbDir.listFiles();
            boolean first = true;
            if (fs != null) for (File f : fs) {
                String n = f.getName();
                if (!n.endsWith(".json")) continue;
                try {
                    String body = read(f).trim();
                    if (body.isEmpty() || !body.startsWith("{")) continue;
                    new JSONObject(body);
                    String p = URLDecoder.decode(n.substring(0, n.length() - 5), "UTF-8");
                    if (!first) sb.append(',');
                    sb.append(JSONObject.quote(p)).append(':').append(body);
                    first = false;
                } catch (Exception ignored) {
                }
            }
            return sb.append('}').toString();
        }

        @JavascriptInterface
        public synchronized boolean put(String path, String json) {
            try {
                File f = fileFor(path);
                File tmp = new File(f.getPath() + ".tmp");
                try (OutputStream out = new FileOutputStream(tmp)) {
                    out.write(json.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                }
                return tmp.renameTo(f);
            } catch (Exception e) {
                return false;
            }
        }

        @JavascriptInterface
        public synchronized void del(String path) {
            try {
                fileFor(path).delete();
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public synchronized void clearAll() {
            File[] fs = dbDir.listFiles();
            if (fs != null) for (File f : fs) f.delete();
        }

        @JavascriptInterface
        public void exit() {
            ui.post(() -> finish());
        }

        @JavascriptInterface
        public void setBars(final String css, final boolean lightBg) {
            ui.post(() -> {
                try {
                    int c = parseCss(css);
                    getWindow().setStatusBarColor(c);
                    getWindow().setNavigationBarColor(c);
                    int f = getWindow().getDecorView().getSystemUiVisibility();
                    f = lightBg ? (f | android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) : (f & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
                    if (Build.VERSION.SDK_INT >= 26)
                        f = lightBg ? (f | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR) : (f & ~android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
                    getWindow().getDecorView().setSystemUiVisibility(f);
                    web.setBackgroundColor(c);
                } catch (Exception ignored) {
                }
            });
        }

        @JavascriptInterface
        public String version() {
            return BuildConfig.VERSION_NAME;
        }

        @JavascriptInterface
        public void copy(final String text) {
            ui.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Pasal Khata", text));
            });
        }

        @JavascriptInterface
        public String saveFile(String name, String b64) {
            try {
                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                String mime = mimeFor(name);
                String safe = name.replaceAll("[\\\\/:*?\"<>|]", "_");
                File dir = new File(getCacheDir(), "exports");
                dir.mkdirs();
                File f = new File(dir, safe);
                try (OutputStream out = new FileOutputStream(f)) {
                    out.write(bytes);
                }
                String where = "shared";
                if (Build.VERSION.SDK_INT >= 29) {
                    try {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
                        cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                        cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Pasal Khata");
                        Uri du = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                        if (du != null) {
                            try (OutputStream o = getContentResolver().openOutputStream(du)) {
                                if (o != null) o.write(bytes);
                            }
                            where = "downloads";
                        }
                    } catch (Exception ignored) {
                    }
                }
                final Uri su = FileProvider.getUriForFile(MainActivity.this, getPackageName() + ".files", f);
                final Intent i = new Intent(Intent.ACTION_SEND);
                i.setType(mime);
                i.putExtra(Intent.EXTRA_STREAM, su);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                ui.post(() -> {
                    try {
                        startActivity(Intent.createChooser(i, safe));
                    } catch (Exception ignored) {
                    }
                });
                return where;
            } catch (Exception e) {
                return "error";
            }
        }

        @JavascriptInterface
        public void checkUpdate(final boolean manual) {
            new Thread(() -> {
                try {
                    JSONObject r;
                    try {
                        r = new JSONObject(httpGet("https://api.github.com/repos/" + REPO + "/releases/latest"));
                    } catch (Exception apiErr) {
                        r = latestFromWeb();
                    }
                    String tag = r.optString("tag_name", "");
                    String url = null;
                    JSONArray as = r.optJSONArray("assets");
                    if (as != null) for (int i = 0; i < as.length(); i++) {
                        JSONObject a = as.getJSONObject(i);
                        if (a.optString("name").toLowerCase().endsWith(".apk")) {
                            url = a.optString("browser_download_url");
                            break;
                        }
                    }
                    JSONObject o = new JSONObject();
                    o.put("tag", tag);
                    o.put("url", url == null ? "" : url);
                    o.put("notes", r.optString("body", ""));
                    o.put("current", BuildConfig.VERSION_NAME);
                    o.put("newer", url != null && newer(tag, BuildConfig.VERSION_NAME));
                    o.put("manual", manual);
                    js("window.PK&&PK.onUpdate(" + o + ")");
                } catch (Exception e) {
                    js("window.PK&&PK.onUpdateErr(" + manual + ")");
                }
            }).start();
        }

        @JavascriptInterface
        public void installUpdate(final String url) {
            pendingUpdateUrl = url;
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                ui.post(() -> {
                    try {
                        startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName())), REQ_INSTALL);
                    } catch (Exception e) {
                        download(url);
                    }
                });
                return;
            }
            download(url);
        }
    }
}
