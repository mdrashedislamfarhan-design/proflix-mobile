package com.proflixultra.mobile;

import android.content.pm.ActivityInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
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

import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebChromeClient;
import com.getcapacitor.BridgeWebViewClient;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class MainActivity extends BridgeActivity {
    private static final int PROFLIX_BG = Color.parseColor("#141414");
    private static final String APP_URL = "https://proflixultra.vercel.app";
    private static final String OFFLINE_URL = "file:///android_asset/public/offline.html";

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

    private final Set<String> blockedDomains = new HashSet<>();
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
                // Deny spammy third-party ad popups cleanly.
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
    }

    private void injectRuntimeFlags(WebView webView) {
        String js = "(function(){" +
                "try{localStorage.setItem('proflix_entry_seen','1');}catch(e){}" +
                "window.proflixMobile={isMobile:true,platform:'android',version:'1.0.0',adBlockEnabled:true};" +
                "window.proflixDesktop={isDesktop:true,platform:'android',version:'1.0.0',adBlockEnabled:true};" +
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

    private void loadAdBlockDomains() {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(getAssets().open("public/adblock_domains.txt"), StandardCharsets.UTF_8)
        )) {
            String line;
            while ((line = reader.readLine()) != null) {
                String d = line.trim().toLowerCase(Locale.ROOT);
                if (!d.isEmpty() && !d.startsWith("#")) {
                    blockedDomains.add(d);
                }
            }
        } catch (Exception ignored) {
            // If blocklist asset is missing, continue normally without crashing.
        }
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
