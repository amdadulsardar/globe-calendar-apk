package com.amdadul.globecalendar;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.unity3d.ads.IUnityAdsInitializationListener;
import com.unity3d.ads.IUnityAdsLoadListener;
import com.unity3d.ads.IUnityAdsShowListener;
import com.unity3d.ads.UnityAds;
import com.unity3d.ads.UnityAdsShowOptions;
import com.unity3d.services.banners.BannerErrorInfo;
import com.unity3d.services.banners.BannerView;
import com.unity3d.services.banners.UnityBannerSize;

public class MainActivity extends Activity {

    private static final String UNITY_GAME_ID = "800560680";
    private static final String BANNER_PLACEMENT = "Banner_Android";
    private static final String REWARDED_PLACEMENT = "Rewarded_Android";
    private static final boolean TEST_ADS = false; // FINAL RELEASE MODE
    private static final long GRACE_PERIOD_MS = 4200L;

    private WebView webView;
    private FrameLayout bannerContainer;
    private BannerView bannerView;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean unityInitialized = false;
    private boolean isRewardedLoaded = false;
    private boolean isRewardedLoading = false;
    private boolean isAdShowing = false;
    private long lastAdClosedTime = 0L;

    private AlertDialog networkDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0E2642"));

        webView = new WebView(this);
        LinearLayout.LayoutParams webParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1.0f);
        webView.setLayoutParams(webParams);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");
        webView.loadUrl("file:///android_asset/index.html");

        bannerContainer = new FrameLayout(this);
        int bannerHeightPx = Math.round(56 * getResources().getDisplayMetrics().density);
        LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, bannerHeightPx);
        bannerContainer.setLayoutParams(bannerParams);
        bannerContainer.setBackgroundColor(Color.parseColor("#1A202C"));
        bannerContainer.setVisibility(View.GONE); // Hide empty black box until banner actually loads

        root.addView(webView);
        root.addView(bannerContainer);
        setContentView(root);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT_WATCH) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    android.graphics.Insets sys = insets.getInsets(
                            android.view.WindowInsets.Type.systemBars()
                            | android.view.WindowInsets.Type.displayCutout());
                    v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                    return android.view.WindowInsets.CONSUMED;
                } else {
                    v.setPadding(
                            insets.getSystemWindowInsetLeft(),
                            insets.getSystemWindowInsetTop(),
                            insets.getSystemWindowInsetRight(),
                            insets.getSystemWindowInsetBottom());
                    return insets.consumeSystemWindowInsets();
                }
            });
            root.requestApplyInsets();
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.setSystemBarsAppearance(0,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            getWindow().setStatusBarColor(Color.parseColor("#0E2642"));
            getWindow().setNavigationBarColor(Color.parseColor("#1A202C"));
        }

        initUnityAds();
        checkNetworkGate();
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkNetworkGate();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            checkNetworkGate();
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        if (bannerView != null) {
            bannerView.destroy();
            bannerView = null;
        }
        if (networkDialog != null && networkDialog.isShowing()) {
            networkDialog.dismiss();
        }
        super.onDestroy();
    }

    private boolean isInternetAvailable() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Network network = cm.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } else {
            NetworkInfo info = cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        }
    }

    private void checkNetworkGate() {
        if (isAdShowing) return;
        if (System.currentTimeMillis() - lastAdClosedTime < GRACE_PERIOD_MS) return;

        if (!isInternetAvailable()) {
            showOfflineDialog();
        } else if (networkDialog != null && networkDialog.isShowing()) {
            networkDialog.dismiss();
            if (unityInitialized && !isRewardedLoaded && !isRewardedLoading) loadRewardedAd();
            if (unityInitialized && bannerView == null) loadBannerAd();
        }
    }

    private void showOfflineDialog() {
        if (isFinishing()) return;
        if (networkDialog != null && networkDialog.isShowing()) return;

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Internet Required");
        builder.setMessage("Please turn on Internet to use Globe Calendar.");
        builder.setCancelable(false);
        builder.setPositiveButton("Retry", null);

        networkDialog = builder.create();
        networkDialog.show();

        networkDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (isInternetAvailable()) {
                networkDialog.dismiss();
                if (!unityInitialized) {
                    initUnityAds();
                } else {
                    if (!isRewardedLoaded && !isRewardedLoading) loadRewardedAd();
                    if (bannerView == null) loadBannerAd();
                }
            }
        });
    }

    private void initUnityAds() {
        UnityAds.initialize(getApplicationContext(), UNITY_GAME_ID, TEST_ADS, new IUnityAdsInitializationListener() {
            @Override
            public void onInitializationComplete() {
                runOnUiThread(() -> {
                    unityInitialized = true;
                    loadBannerAd();
                    loadRewardedAd();
                });
            }

            @Override
            public void onInitializationFailed(UnityAds.UnityAdsInitializationError error, String message) {
                mainHandler.postDelayed(() -> {
                    if (!unityInitialized && isInternetAvailable()) initUnityAds();
                }, 5000);
            }
        });
    }

    private void loadBannerAd() {
        if (!unityInitialized || bannerContainer == null) return;
        if (bannerView != null) {
            bannerView.destroy();
            bannerContainer.removeAllViews();
        }
        bannerView = new BannerView(this, BANNER_PLACEMENT, new UnityBannerSize(320, 50));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        bannerView.setLayoutParams(lp);
        bannerView.setListener(new BannerView.IListener() {
            @Override
            public void onBannerLoaded(BannerView bannerAdView) {
                runOnUiThread(() -> bannerContainer.setVisibility(View.VISIBLE));
            }

            @Override public void onBannerShown(BannerView bannerAdView) {}
            @Override public void onBannerClick(BannerView bannerAdView) {}
            @Override public void onBannerLeftApplication(BannerView bannerAdView) {}

            @Override
            public void onBannerFailedToLoad(BannerView bannerAdView, BannerErrorInfo errorInfo) {
                runOnUiThread(() -> bannerContainer.setVisibility(View.GONE));
                mainHandler.postDelayed(() -> {
                    if (isInternetAvailable()) loadBannerAd();
                }, 15000);
            }
        });
        bannerContainer.addView(bannerView);
        bannerView.load();
    }

    private void loadRewardedAd() {
        if (!unityInitialized || isRewardedLoading || isRewardedLoaded) return;
        isRewardedLoading = true;
        UnityAds.load(REWARDED_PLACEMENT, new IUnityAdsLoadListener() {
            @Override
            public void onUnityAdsAdLoaded(String placementId) {
                isRewardedLoading = false;
                isRewardedLoaded = true;
            }

            @Override
            public void onUnityAdsFailedToLoad(String placementId, UnityAds.UnityAdsLoadError error, String message) {
                isRewardedLoading = false;
                isRewardedLoaded = false;
                mainHandler.postDelayed(() -> {
                    if (isInternetAvailable()) loadRewardedAd();
                }, 4000);
            }
        });
    }

    private void showRewardedInternal() {
        if (isAdShowing) return;

        if (!isInternetAvailable()) {
            notifyJsAdDone(false);
            showOfflineDialog();
            return;
        }

        if (isRewardedLoaded) {
            launchRewardedAd();
            return;
        }

        loadRewardedAd();
        waitAndShowRewarded(0);
    }

    private void waitAndShowRewarded(int attempt) {
        if (isRewardedLoaded) {
            launchRewardedAd();
            return;
        }
        if (attempt >= 10) {
            notifyJsAdDone(false);
            return;
        }
        mainHandler.postDelayed(() -> waitAndShowRewarded(attempt + 1), 500);
    }

    private void launchRewardedAd() {
        isAdShowing = true;
        isRewardedLoaded = false;

        UnityAds.show(MainActivity.this, REWARDED_PLACEMENT, new UnityAdsShowOptions(), new IUnityAdsShowListener() {
            @Override
            public void onUnityAdsShowFailure(String placementId, UnityAds.UnityAdsShowError error, String message) {
                isAdShowing = false;
                lastAdClosedTime = System.currentTimeMillis();
                notifyJsAdDone(false);
                loadRewardedAd();
            }

            @Override public void onUnityAdsShowStart(String placementId) {}
            @Override public void onUnityAdsShowClick(String placementId) {}

            @Override
            public void onUnityAdsShowComplete(String placementId, UnityAds.UnityAdsShowCompletionState state) {
                isAdShowing = false;
                lastAdClosedTime = System.currentTimeMillis();
                notifyJsAdDone(state == UnityAds.UnityAdsShowCompletionState.COMPLETED);
                loadRewardedAd();
            }
        });
    }

    private void notifyJsAdDone(boolean rewarded) {
        runOnUiThread(() -> {
            if (webView != null) {
                webView.evaluateJavascript("window.onUnityAdComplete(" + rewarded + ");", null);
            }
        });
    }

    private class AndroidBridge {
        @JavascriptInterface
        public void showRewardedAd() {
            runOnUiThread(() -> showRewardedInternal());
        }
    }
}
