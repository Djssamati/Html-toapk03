package com.htmlapk.template;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * قالب التطبيق: WebView يعرض ملفات assets/www عبر عنوان https وهمي
 * (https://appassets.local/) حتى تعمل fetch و ES modules وغيرها بشكل طبيعي.
 * الإعدادات تُقرأ من assets/config.json الذي يكتبه المحوّل.
 */
public class MainActivity extends Activity {

    private static final String HOST = "appassets.local";
    private static final int FILE_REQUEST = 4711;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;

    private String startPage = "index.html";
    private String orientation = "auto";
    private boolean fullscreen = false;
    private boolean internet = true;
    private boolean keepScreenOn = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadConfig();

        if ("portrait".equals(orientation)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        } else if ("landscape".equals(orientation)) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
        if (keepScreenOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        webView = new WebView(this);
        setContentView(webView);
        if (fullscreen) applyFullscreen();

        setupWebView();
        webView.loadUrl(startUrl());
    }

    private void loadConfig() {
        try (InputStream in = getAssets().open("config.json")) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            JSONObject o = new JSONObject(bos.toString("UTF-8"));
            startPage = o.optString("startPage", "index.html");
            orientation = o.optString("orientation", "auto");
            fullscreen = o.optBoolean("fullscreen", false);
            internet = o.optBoolean("internet", true);
            keepScreenOn = o.optBoolean("keepScreenOn", false);
        } catch (Exception ignored) {
            // القيم الافتراضية
        }
        while (startPage.startsWith("/")) startPage = startPage.substring(1);
        if (startPage.isEmpty()) startPage = "index.html";
    }

    private String startUrl() {
        return new Uri.Builder().scheme("https").authority(HOST).path("/" + startPage).build().toString();
    }

    private void setupWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setSupportMultipleWindows(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (HOST.equals(uri.getHost())) {
                    return serveAsset(uri);
                }
                String scheme = uri.getScheme();
                if (!internet && ("http".equals(scheme) || "https".equals(scheme))) {
                    return blocked();
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if (HOST.equals(uri.getHost())) return false;
                if ("http".equals(scheme) || "https".equals(scheme)) {
                    return !internet; // عند منع الإنترنت لا نفتح أي موقع خارجي
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {
                    // لا يوجد تطبيق يتعامل مع هذا الرابط
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView w, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), FILE_REQUEST);
                } catch (Exception e) {
                    filePathCallback = null;
                    return false;
                }
                return true;
            }
        });

        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, length) -> {
            if (!internet) return;
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {
                // لا شيء
            }
        });
    }

    private WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Blocked",
                new HashMap<String, String>(), new ByteArrayInputStream(new byte[0]));
    }

    private WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                new HashMap<String, String>(), new ByteArrayInputStream("404".getBytes()));
    }

    private WebResourceResponse serveAsset(Uri uri) {
        String path = uri.getPath();
        String rel = path == null ? "" : path;
        while (rel.startsWith("/")) rel = rel.substring(1);
        if (rel.isEmpty()) rel = startPage;
        if (rel.endsWith("/")) rel = rel + "index.html";
        for (String part : rel.split("/")) {
            if (part.equals("..")) return notFound();
        }

        InputStream in = null;
        try {
            in = getAssets().open("www/" + rel);
        } catch (IOException e) {
            if (!rel.substring(rel.lastIndexOf('/') + 1).contains(".")) {
                try {
                    in = getAssets().open("www/" + rel + "/index.html");
                    rel = rel + "/index.html";
                } catch (IOException ignored) {
                    in = null;
                }
            }
        }
        if (in == null) return notFound();

        String mime = mimeFor(rel);
        boolean text = mime.startsWith("text/") || mime.equals("application/json")
                || mime.equals("image/svg+xml") || mime.equals("application/manifest+json");
        WebResourceResponse r = new WebResourceResponse(mime, text ? "UTF-8" : null, in);
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        r.setResponseHeaders(headers);
        return r;
    }

    private static String mimeFor(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        String ext = dot >= 0 ? lower.substring(dot + 1) : "";
        switch (ext) {
            case "html":
            case "htm":
                return "text/html";
            case "js":
            case "mjs":
                return "text/javascript";
            case "css":
                return "text/css";
            case "json":
            case "map":
                return "application/json";
            case "webmanifest":
                return "application/manifest+json";
            case "wasm":
                return "application/wasm";
            case "svg":
                return "image/svg+xml";
            case "txt":
                return "text/plain";
            case "xml":
                return "text/xml";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "ttf":
                return "font/ttf";
            case "otf":
                return "font/otf";
            default:
                break;
        }
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m != null ? m : "application/octet-stream";
    }

    @SuppressWarnings("deprecation")
    private void applyFullscreen() {
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && fullscreen) applyFullscreen();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == FILE_REQUEST) {
            if (filePathCallback != null) {
                filePathCallback.onReceiveValue(
                        WebChromeClient.FileChooserParams.parseResult(resultCode, data));
                filePathCallback = null;
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
