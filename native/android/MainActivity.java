package com.proflixultra.mobile;

import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Message;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.core.content.FileProvider;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebChromeClient;
import com.getcapacitor.BridgeWebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class MainActivity extends BridgeActivity {
    private static final int PROFLIX_BG = Color.parseColor("#141414");
    private static final String OFFLINE_URL = "file:///android_asset/public/offline.html";
    private static final String GITHUB_RELEASE_API =
            "https://api.github.com/repos/mdrashedislamfarhan-design/proflix-mobile/releases/latest";
    private static final String OTA_ADBLOCK_URL =
            "https://raw.githubusercontent.com/mdrashedislamfarhan-design/proflix-mobile/main/www/adblock_domains.txt";
    private static final long OTA_INTERVAL_MS = 24L * 60L * 60L * 1000L;

    private static final Set<String> ALLOWED_MAIN_HOSTS = new HashSet<>(Arrays.asList(
            "proflixultra.vercel.app",
            "proflixultra.firebaseapp.com",
            "accounts.google.com",
            "apis.google.com"
    ));

    private static final Set<String> ALLOWLIST_SUBDOMAINS = new HashSet<>(Arrays.asList(
            "proflixultra.vercel.app",
            "proflixultra.firebaseapp.com",
            "googleapis.com",
            "accounts.google.com",
            "apis.google.com",
            "gstatic.com",
            "googleusercontent.com",
            "themoviedb.org",
            "tmdb.org",
            "anilist.co",
            "youtube.com",
            "youtube-nocookie.com",
            "youtu.be",
            "googlevideo.com",
            "ytimg.com",
            "tvmaze.com",
            "media-imdb.com"
    ));

    // Thread-safe so OTA updates apply immediately while WebView intercepts requests.
    private final Set<String> blockedDomains = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private View customVideoView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private FrameLayout fullscreenContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        loadAdBlockDomains();
        styleSystemBars();

        final WebView webView = getBridge().getWebView();
        webView.setBackgroundColor(PROFLIX_BG);

        WebSettings settings = webView.getSettings();
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);

        // Strip Android WebView "; wv" token so Google Sign-In works smoothly.
        String rawUa = settings.getUserAgentString();
        if (rawUa != null) {
            settings.setUserAgentString(rawUa.replace("; wv", ""));
        }

        // Built-in ad & tracker blocker + navigation hijack guard + offline fallback.
        webView.setWebViewClient(new BridgeWebViewClient(getBridge()) {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                injectRuntimeFlags(view);
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request != null && request.getUrl() != null) {
                    String host = request.getUrl().getHost();
                    if (isBlockedHost(host)) {
                        return new WebResourceResponse(
                                "text/plain",
                                "UTF-8",
                                204,
                                "No Content",
                                Collections.emptyMap(),
                                new ByteArrayInputStream(new byte[0])
                        );
                    }
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request != null && request.isForMainFrame() && request.getUrl() != null) {
                    Uri uri = request.getUrl();
                    String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
                    if ("file".equals(scheme)) {
                        return false;
                    }
                    String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
                    if (!ALLOWED_MAIN_HOSTS.contains(host)) {
                        // Block ad redirects / intent hijacks from leaving PROFLIX.
                        return true;
                    }
                }
                return super.shouldOverrideUrlLoading(view, request);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    String url = request.getUrl() != null ? request.getUrl().toString() : "";
                    if (!url.startsWith("file://")) {
                        view.loadUrl(OFFLINE_URL);
                        return;
                    }
                }
                super.onReceivedError(view, request, error);
            }
        });

        // True fullscreen landscape video support + popup blocking.
        webView.setWebChromeClient(new BridgeWebChromeClient(getBridge()) {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                return false;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customVideoView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                customVideoView = view;
                customViewCallback = callback;

                fullscreenContainer = new FrameLayout(MainActivity.this);
                fullscreenContainer.setBackgroundColor(Color.BLACK);
                fullscreenContainer.addView(
                        view,
                        new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                        )
                );

                ViewGroup decor = (ViewGroup) getWindow().getDecorView();
                decor.addView(
                        fullscreenContainer,
                        new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                        )
                );

                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
                hideSystemBars();
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }

            @Override
            public void onHideCustomView() {
                exitFullscreenVideo();
            }
        });

        // Hardware back button exits fullscreen video first, then navigates history.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (customVideoView != null) {
                    exitFullscreenVideo();
                } else if (webView.canGoBack()) {
                    webView.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });

        injectRuntimeFlags(webView);

        // Background OTA ad-block list refresh + in-app APK update check.
        new Thread(() -> {
            try {
                Thread.sleep(4000);
            } catch (InterruptedException ignored) {}
            refreshOtaAdBlockList();
            checkForAppUpdate();
        }).start();
    }

    private void injectRuntimeFlags(WebView webView) {
        String ver = getInstalledVersionName();
        String js = "(function(){" +
                "try{localStorage.setItem('proflix_entry_seen','1');}catch(e){}" +
                "window.proflixMobile={isMobile:true,platform:'android',version:'" + ver + "',adBlockEnabled:true,autoUpdateEnabled:true};" +
                "window.proflixDesktop={isDesktop:true,platform:'android',version:'" + ver + "',adBlockEnabled:true,autoUpdateEnabled:true};" +
                "if(!window.__proflixPopupGuard){" +
                "  window.__proflixPopupGuard=true;" +
                "  var origOpen=window.open;" +
                "  window.open=function(u){" +
                "    try{" +
                "      var s=String(u||'');" +
                "      if(s.indexOf('accounts.google.com')!==-1||s.indexOf('proflixultra.firebaseapp.com')!==-1||s.indexOf('proflixultra.vercel.app')!==-1){" +
                "        return origOpen.apply(window,arguments);" +
                "      }" +
                "    }catch(e){}" +
                "    return null;" +
                "  };" +
                "}" +
                "})();";
        webView.evaluateJavascript(js, null);
    }

    private String getInstalledVersionName() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return info.versionName != null ? info.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private void loadAdBlockDomainsFromStream(InputStream is) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String d = line.trim().toLowerCase(Locale.ROOT);
                if (!d.isEmpty() && !d.startsWith("#") && !isAllowlisted(d)) {
                    blockedDomains.add(d);
                }
            }
        } catch (Exception ignored) {}
    }

    private void loadAdBlockDomains() {
        try {
            loadAdBlockDomainsFromStream(getAssets().open("public/adblock_domains.txt"));
        } catch (Exception ignored) {}

        File cached = new File(getFilesDir(), "ota_adblock_domains.txt");
        if (cached.exists()) {
            try (FileInputStream fis = new FileInputStream(cached)) {
                loadAdBlockDomainsFromStream(fis);
            } catch (Exception ignored) {}
        }
    }

    private void refreshOtaAdBlockList() {
        try {
            File cached = new File(getFilesDir(), "ota_adblock_domains.txt");
            File stamp = new File(getFilesDir(), "ota_adblock_stamp.txt");
            if (stamp.exists() && cached.exists()) {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(stamp), StandardCharsets.UTF_8))) {
                    long last = Long.parseLong(r.readLine().trim());
                    if (System.currentTimeMillis() - last < OTA_INTERVAL_MS) return;
                } catch (Exception ignored) {}
            }

            String text = httpGetString(OTA_ADBLOCK_URL);
            if (text == null || text.length() < 1000) return;

            int count = 0;
            StringBuilder cleanOut = new StringBuilder();
            for (String raw : text.split("\\r?\\n")) {
                String d = raw.trim().toLowerCase(Locale.ROOT);
                if (!d.isEmpty() && !d.startsWith("#") && d.contains(".") && !isAllowlisted(d)) {
                    blockedDomains.add(d);
                    cleanOut.append(d).append('\n');
                    count++;
                }
            }

            if (count > 100) {
                try (FileOutputStream fos = new FileOutputStream(cached)) {
                    fos.write(cleanOut.toString().getBytes(StandardCharsets.UTF_8));
                }
                try (FileOutputStream fos = new FileOutputStream(stamp)) {
                    fos.write(String.valueOf(System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception ignored) {}
    }

    private void checkForAppUpdate() {
        try {
            String raw = httpGetString(GITHUB_RELEASE_API);
            if (raw == null || raw.isEmpty()) return;

            JSONObject json = new JSONObject(raw);
            String latestTag = json.optString("tag_name", "").trim();
            String currentVer = getInstalledVersionName();
            if (latestTag.isEmpty() || compareSemver(latestTag, currentVer) <= 0) return;

            JSONArray assets = json.optJSONArray("assets");
            if (assets == null) return;
            String apkUrl = null;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                String name = a.optString("name", "").toLowerCase(Locale.ROOT);
                if (name.endsWith(".apk")) {
                    apkUrl = a.optString("browser_download_url", "");
                    break;
                }
            }
            if (apkUrl == null || apkUrl.isEmpty()) return;

            final String finalApkUrl = apkUrl;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("PROFLIX আপডেট পাওয়া গেছে")
                        .setMessage("নতুন ভার্সন (" + latestTag + ") পাওয়া গেছে!\nবর্তমান ভার্সন: v" + currentVer + "\nএখনই আপডেট করতে চান?")
                        .setPositiveButton("আপডেট করুন", (d, w) -> downloadAndInstallApk(finalApkUrl, latestTag))
                        .setNegativeButton("পরে", null)
                        .show();
            });
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("deprecation")
    private void downloadAndInstallApk(String apkUrl, String tag) {
        final ProgressDialog progress = new ProgressDialog(MainActivity.this);
        progress.setTitle("PROFLIX " + tag);
        progress.setMessage("আপডেট ডাউনলোড হচ্ছে...");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                File dir = new File(getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                File apkFile = new File(dir, "PROFLIX-" + tag.replaceAll("[^a-zA-Z0-9._-]", "") + ".apk");

                conn = openFollowingRedirects(apkUrl, 5);
                int total = conn.getContentLength();
                int downloaded = 0;

                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(apkFile)) {
                    byte[] buf = new byte[16384];
                    int read;
                    while ((read = in.read(buf)) != -1) {
                        out.write(buf, 0, read);
                        downloaded += read;
                        if (total > 0) {
                            int pct = (int) ((downloaded * 100L) / total);
                            runOnUiThread(() -> progress.setProgress(pct));
                        }
                    }
                }

                runOnUiThread(() -> {
                    progress.dismiss();
                    installApkFile(apkFile);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    progress.dismiss();
                    Toast.makeText(MainActivity.this, "আপডেট ডাউনলোড ব্যর্থ হয়েছে। পরে চেষ্টা করুন।", Toast.LENGTH_LONG).show();
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private void installApkFile(File apkFile) {
        try {
            Uri uri = FileProvider.getUriForFile(
                    MainActivity.this,
                    getPackageName() + ".fileprovider",
                    apkFile
            );
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(MainActivity.this, "ইনস্টলার খুলতে সমস্যা হয়েছে।", Toast.LENGTH_LONG).show();
        }
    }

    private HttpURLConnection openFollowingRedirects(String urlStr, int maxRedirects) throws Exception {
        String current = urlStr;
        for (int i = 0; i <= maxRedirects; i++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);
            conn.setRequestProperty("User-Agent", "PROFLIX-Android/" + getInstalledVersionName());
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.isEmpty()) throw new Exception("Empty redirect");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code != 200) {
                conn.disconnect();
                throw new Exception("HTTP " + code);
            }
            return conn;
        }
        throw new Exception("Too many redirects");
    }

    private String httpGetString(String urlStr) {
        HttpURLConnection conn = null;
        try {
            conn = openFollowingRedirects(urlStr, 5);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private int compareSemver(String remoteTag, String localVer) {
        String[] r = remoteTag.replaceFirst("^[vV]", "").split("\\.");
        String[] l = localVer.replaceFirst("^[vV]", "").split("\\.");
        int len = Math.max(Math.max(r.length, l.length), 3);
        for (int i = 0; i < len; i++) {
            int rv = 0, lv = 0;
            try { if (i < r.length) rv = Integer.parseInt(r[i].replaceAll("[^0-9]", "")); } catch (Exception ignored) {}
            try { if (i < l.length) lv = Integer.parseInt(l[i].replaceAll("[^0-9]", "")); } catch (Exception ignored) {}
            if (rv > lv) return 1;
            if (rv < lv) return -1;
        }
        return 0;
    }

    private boolean isAllowlisted(String host) {
        for (String allow : ALLOWLIST_SUBDOMAINS) {
            if (host.equals(allow) || host.endsWith("." + allow)) {
                return true;
            }
        }
        return false;
    }

    private boolean isBlockedHost(String rawHost) {
        if (rawHost == null || rawHost.isEmpty() || blockedDomains.isEmpty()) return false;
        String host = rawHost.toLowerCase(Locale.ROOT);
        if (isAllowlisted(host)) return false;

        if (blockedDomains.contains(host)) return true;
        int dot = host.indexOf('.');
        while (dot != -1 && dot + 1 < host.length()) {
            String parent = host.substring(dot + 1);
            if (blockedDomains.contains(parent)) return true;
            dot = host.indexOf('.', dot + 1);
        }
        return false;
    }

    private void styleSystemBars() {
        Window window = getWindow();
        window.setStatusBarColor(PROFLIX_BG);
        window.setNavigationBarColor(PROFLIX_BG);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(false);
            controller.setAppearanceLightNavigationBars(false);
        }
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void showSystemBars() {
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.show(WindowInsetsCompat.Type.systemBars());
        }
        styleSystemBars();
    }

    private void exitFullscreenVideo() {
        if (customVideoView == null) return;
        ViewGroup decor = (ViewGroup) getWindow().getDecorView();
        if (fullscreenContainer != null) {
            decor.removeView(fullscreenContainer);
            fullscreenContainer = null;
        }
        customVideoView = null;
        if (customViewCallback != null) {
            customViewCallback.onCustomViewHidden();
            customViewCallback = null;
        }
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        showSystemBars();
    }

    @Override
    public void onDestroy() {
        exitFullscreenVideo();
        super.onDestroy();
    }
}
