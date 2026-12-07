package com.fupan.ladder;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_PICK_BG = 1001;
    private WebView webView;
    private final ExecutorService executor = Executors.newFixedThreadPool(4);
    private int safeTopDp = 0;
    private int safeBottomDp = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        window.setStatusBarColor(Color.parseColor("#F7F8FA"));
        window.setNavigationBarColor(Color.parseColor("#F7F8FA"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#F7F8FA"));
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setAllowFileAccessFromFileURLs(true);
        settings.setAllowUniversalAccessFromFileURLs(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setTextZoom(100);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                injectSafeArea();
            }
        });

        setContentView(webView);

        webView.setOnApplyWindowInsetsListener((v, insets) -> {
            float density = getResources().getDisplayMetrics().density;
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                top = sys.top;
                bottom = sys.bottom;
            }
            safeTopDp = Math.round(top / density);
            safeBottomDp = Math.round(bottom / density);
            injectSafeArea();
            return insets;
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    private void injectSafeArea() {
        if (webView == null) return;
        String js = "document.documentElement.style.setProperty('--safe-top','" + safeTopDp + "px');"
                + "document.documentElement.style.setProperty('--safe-bottom','" + safeBottomDp + "px');";
        webView.evaluateJavascript(js, null);
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript("window.__handleAndroidBack ? window.__handleAndroidBack() : false", value -> {
                if (!"true".equals(value)) {
                    runOnUiThread(MainActivity.super::onBackPressed);
                }
            });
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_BG && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            executor.execute(() -> {
                try {
                    InputStream is = getContentResolver().openInputStream(uri);
                    if (is == null) throw new Exception("无法读取所选图片");
                    Bitmap bmp = BitmapFactory.decodeStream(is);
                    is.close();
                    if (bmp == null) throw new Exception("图片格式不支持");

                    int maxDim = 1440;
                    int w = bmp.getWidth(), h = bmp.getHeight();
                    if (w > maxDim || h > maxDim) {
                        float scale = Math.min((float) maxDim / w, (float) maxDim / h);
                        Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.round(w * scale), Math.round(h * scale), true);
                        bmp.recycle();
                        bmp = scaled;
                    }

                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, 86, baos);
                    bmp.recycle();
                    byte[] jpgBytes = baos.toByteArray();

                    File bgFile = new File(getFilesDir(), "custom_bg.jpg");
                    try (FileOutputStream fos = new FileOutputStream(bgFile)) {
                        fos.write(jpgBytes);
                    }

                    final String dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(jpgBytes, Base64.NO_WRAP);
                    final String safeUrl = JSONObject.quote(dataUrl);
                    runOnUiThread(() -> {
                        if (webView != null) {
                            webView.evaluateJavascript("window.__onBgPicked && window.__onBgPicked(" + safeUrl + ");", null);
                        }
                    });
                } catch (Exception e) {
                    final String msg = e.getMessage() != null ? e.getMessage() : "读取图片失败";
                    runOnUiThread(() -> Toast.makeText(MainActivity.this, "设置背景失败: " + msg, Toast.LENGTH_SHORT).show());
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.evaluateJavascript("window.__onAppVisibility && window.__onAppVisibility(true);", null);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) {
            webView.evaluateJavascript("window.__onAppVisibility && window.__onAppVisibility(false);", null);
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private class AndroidBridge {

        @JavascriptInterface
        public void fetchAsync(final String requestId, final String urlStr) {
            executor.execute(() -> {
                String lastErr = "Network error";
                int maxAttempts = urlStr.contains("push2.eastmoney.com") ? 1 : 2;
                for (int attempt = 0; attempt < maxAttempts; attempt++) {
                    HttpURLConnection conn = null;
                    try {
                        URL url = new URL(urlStr);
                        conn = (HttpURLConnection) url.openConnection();
                        conn.setRequestMethod("GET");
                        conn.setConnectTimeout(8000);
                        conn.setReadTimeout(10000);
                        conn.setUseCaches(false);
                        conn.setRequestProperty("Cache-Control", "no-cache");
                        conn.setRequestProperty("Connection", "close");
                        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36");
                        conn.setRequestProperty("Referer", "https://quote.eastmoney.com/");
                        conn.setRequestProperty("Accept", "*/*");

                        int code = conn.getResponseCode();
                        InputStream is = (code >= 200 && code < 400) ? conn.getInputStream() : conn.getErrorStream();
                        ByteArrayOutputStream baos = new ByteArrayOutputStream();
                        if (is != null) {
                            byte[] buf = new byte[8192];
                            int len;
                            while ((len = is.read(buf)) != -1) {
                                baos.write(buf, 0, len);
                            }
                            is.close();
                        }
                        String ct = conn.getContentType();
                        String charset = "UTF-8";
                        if (ct != null && (ct.toLowerCase().contains("gbk") || ct.toLowerCase().contains("gb2312"))) {
                            charset = "GBK";
                        } else if (urlStr.contains("qt.gtimg.cn")) {
                            charset = "GBK";
                        }
                        String body = new String(baos.toByteArray(), charset);
                        if (code >= 200 && code < 300 && !body.isEmpty()) {
                            deliverResponse(requestId, true, body);
                            return;
                        }
                        lastErr = "HTTP " + code;
                    } catch (Exception e) {
                        lastErr = e.getClass().getSimpleName() + ": " + (e.getMessage() != null ? e.getMessage() : "error");
                    } finally {
                        if (conn != null) conn.disconnect();
                    }
                    android.util.Log.w("FupanNet", "attempt=" + attempt + " err=" + lastErr + " url=" + urlStr);
                    try { Thread.sleep(220L * (attempt + 1)); } catch (InterruptedException ignored) {}
                }
                deliverResponse(requestId, false, lastErr);
            });
        }

        private void deliverResponse(final String requestId, final boolean ok, final String payload) {
            final String safeId = JSONObject.quote(requestId);
            final String safeBody = JSONObject.quote(payload == null ? "" : payload);
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.__onNativeResponse(" + safeId + "," + ok + "," + safeBody + ");",
                            null
                    );
                }
            });
        }

        @JavascriptInterface
        public void saveImageBase64(final String dataUrl, final String fileName) {
            executor.execute(() -> {
                try {
                    String base64 = dataUrl;
                    int comma = dataUrl.indexOf(',');
                    if (comma >= 0) {
                        base64 = dataUrl.substring(comma + 1);
                    }
                    byte[] bytes = Base64.decode(base64, Base64.DEFAULT);

                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                    values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    if (Build.VERSION.SDK_INT >= 29) {
                        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/涨停复盘");
                        values.put(MediaStore.Images.Media.IS_PENDING, 1);
                    }

                    ContentResolver resolver = getContentResolver();
                    Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) {
                        throw new Exception("无法创建相册文件");
                    }
                    try (OutputStream os = resolver.openOutputStream(uri)) {
                        if (os == null) throw new Exception("无法写入图片流");
                        os.write(bytes);
                        os.flush();
                    }
                    if (Build.VERSION.SDK_INT >= 29) {
                        values.clear();
                        values.put(MediaStore.Images.Media.IS_PENDING, 0);
                        resolver.update(uri, values, null, null);
                    }
                    runOnUiThread(() -> {
                        Toast.makeText(MainActivity.this, "复盘长图已保存到相册「涨停复盘」", Toast.LENGTH_LONG).show();
                        if (webView != null) {
                            webView.evaluateJavascript("window.__onImageSaved && window.__onImageSaved(true)", null);
                        }
                    });
                } catch (Exception e) {
                    final String msg = e.getMessage() != null ? e.getMessage() : "保存失败";
                    runOnUiThread(() -> {
                        Toast.makeText(MainActivity.this, "保存失败: " + msg, Toast.LENGTH_SHORT).show();
                        if (webView != null) {
                            webView.evaluateJavascript("window.__onImageSaved && window.__onImageSaved(false)", null);
                        }
                    });
                }
            });
        }

        @JavascriptInterface
        public void showToast(final String message) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void haptic() {
            runOnUiThread(() -> {
                if (webView != null) {
                    webView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                }
            });
        }

        @JavascriptInterface
        public void pickBackgroundImage() {
            runOnUiThread(() -> {
                try {
                    Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                    intent.setType("image/*");
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(Intent.createChooser(intent, "选择背景图片"), REQ_PICK_BG);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "无法打开相册", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void loadSavedBackground() {
            executor.execute(() -> {
                try {
                    File bgFile = new File(getFilesDir(), "custom_bg.jpg");
                    if (!bgFile.exists()) return;
                    byte[] bytes = new byte[(int) bgFile.length()];
                    try (FileInputStream fis = new FileInputStream(bgFile)) {
                        int off = 0, r;
                        while (off < bytes.length && (r = fis.read(bytes, off, bytes.length - off)) != -1) {
                            off += r;
                        }
                    }
                    final String dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP);
                    final String safeUrl = JSONObject.quote(dataUrl);
                    runOnUiThread(() -> {
                        if (webView != null) {
                            webView.evaluateJavascript("window.__onBgLoaded && window.__onBgLoaded(" + safeUrl + ");", null);
                        }
                    });
                } catch (Exception ignored) {}
            });
        }

        @JavascriptInterface
        public void clearSavedBackground() {
            executor.execute(() -> {
                File bgFile = new File(getFilesDir(), "custom_bg.jpg");
                if (bgFile.exists()) bgFile.delete();
            });
        }
    }
}
