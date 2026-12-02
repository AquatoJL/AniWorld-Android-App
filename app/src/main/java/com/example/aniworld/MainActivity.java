package com.example.aniworld;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;

import android.content.SharedPreferences;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.webkit.WebChromeClient;
import android.webkit.WebViewClient;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Connection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.InputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.security.MessageDigest;

import android.util.Log;
import android.util.LruCache;
import android.net.http.SslError;
import android.webkit.SslErrorHandler;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import android.webkit.WebResourceResponse;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;


@androidx.media3.common.util.UnstableApi
public class MainActivity extends AppCompatActivity {

    private static final String BASE = "https://aniworld.to";
    private static final String UPDATE_METADATA_URL =
            "https://raw.githubusercontent.com/AquatoJL/AniWorld-Android-App/main/app/release/output-metadata.json";
    private static final String UPDATE_APK_METADATA_URL =
            "https://api.github.com/repos/AquatoJL/AniWorld-Android-App/contents/app/release/app-release.apk?ref=main";
    private static final int REQUEST_INSTALL_PERMISSION = 7101;
    private static final int REQUEST_INSTALL_APK = 7102;
    private static final long MAX_UPDATE_APK_SIZE = 250L * 1024L * 1024L;

    private static final int ORANGE = 0xFFF47521;
    private static final int CARD_BACKGROUND = 0xFF1C1C1C;
    private static final int SEARCH_BACKGROUND = 0xFF242424;

    private long lastLeftPress = 0;
    private long lastRightPress = 0;
    private long firstExitBackPressAt = -1;
    private int exitBackPressCount = 0;
    private static final long EXIT_BACK_PRESS_INTERVAL_MS = 2_000;
    private static final int EXIT_BACK_PRESS_COUNT = 3;
    private static final long DOUBLE_PRESS_TIME = 200;
    private static final long SEEK_NORMAL = 10_000;
    private static final long SEEK_DOUBLE = 70_000;

    private final ExecutorService io =
            Executors.newSingleThreadExecutor();

    private final ExecutorService updateExecutor =
            Executors.newSingleThreadExecutor();

    private final ThreadPoolExecutor imageExecutor =
            (ThreadPoolExecutor) Executors.newFixedThreadPool(1);

    private volatile PosterBatch activePosterBatch;

    private final LruCache<String, Bitmap> posterCache =
            new LruCache<>(
                    (int) Math.max(
                            4L * 1024 * 1024,
                            Math.min(
                                    Runtime.getRuntime().maxMemory() / 16,
                                    24L * 1024 * 1024
                            )
                    )
            ) {
                @Override
                protected int sizeOf(String key, Bitmap bitmap) {
                    return bitmap.getByteCount();
                }
            };

    private LinearLayout catalog;
    private LinearLayout navigation;
    private Button selectedNavigationButton;
    private boolean suppressNavigationFocusLoad = false;
    private boolean pendingFirstAnimeFocus = false;
    private TextView sectionTitle;
    private EditText search;
    private LinearLayout recentSearches;
    private Object searchBackCallback;
    private WebView player;
    private PlayerView nativePlayerView;
    private ExoPlayer nativePlayer;
    private volatile boolean nativeResolveInProgress = false;
    private View customView;
    private WebChromeClient.CustomViewCallback customViewCallback;
    private PlayerWebChromeClient playerChromeClient;

    private final List<Show> currentShows = new ArrayList<>();

    private String currentUrl = BASE + "/";
    private String currentTitle = "Start";

    // 0 = Katalog, 1 = Staffeln, 2 = Episoden, 3 = Hoster
    private int level = 0;

    private Show selectedAnime;
    private Show selectedSeason;
    private Show selectedEpisode;

    private String currentEpisodeId = null;
    private String currentSeriesId = "";
    private String currentEpisodeSeasonNo = "";
    private String currentEpisodeNo = "";
    private String currentCsrfToken = "";
    private boolean currentEpisodeMarked = false;

    private final Handler watchHandler = new Handler(Looper.getMainLooper());

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private String notificationRequestUrl = null;

    private Runnable watchEpisodeRunnable;
    private Runnable playerStartSequence;

    private LinearLayout mainContent;

    private static final boolean DEBUG = false;
    private static final boolean INFO = false;

    private void logDebug(String message) {
        if (DEBUG) {
            Log.d("AniWorld", message);
        }
    }
    private void logInfo(String message) {
        if (INFO) {
            Log.i("AniWorld", message);
        }
    }

    private void logPoster(String message) {
        Log.i("AniWorldPoster", message);
    }

    private static class Show {
        String title;
        String url;
        String posterUrl;
        boolean seen;

        Show(String title, String url) {
            this(title, url, "");
        }

        Show(String title, String url, String posterUrl) {
            this.title = title;
            this.url = url;
            this.posterUrl = posterUrl;
            this.seen = false;
        }
    }

    private static class StreamHoster extends Show {

        String language;
        int languagePriority;

        StreamHoster(
                String title,
                String url,
                String language,
                int languagePriority
        ) {
            super(title, url);
            this.language = language;
            this.languagePriority = languagePriority;
        }
    }

    private static class PosterCard {
        final ImageView imageView;
        final TextView placeholder;
        final Show show;
        boolean requested;

        PosterCard(
                ImageView imageView,
                TextView placeholder,
                Show show
        ) {
            this.imageView = imageView;
            this.placeholder = placeholder;
            this.show = show;
        }
    }

    private static class PosterBatch {
        final int total;
        final AtomicInteger finished = new AtomicInteger(0);
        final AtomicInteger downloaded = new AtomicInteger(0);
        final AtomicInteger diskHits = new AtomicInteger(0);
        final AtomicInteger memoryHits = new AtomicInteger(0);
        final AtomicInteger failed = new AtomicInteger(0);
        volatile boolean cancelled = false;
        volatile boolean persistentDownload = false;
        final List<Future<?>> tasks =
                Collections.synchronizedList(new ArrayList<>());
        final List<HttpURLConnection> connections =
                Collections.synchronizedList(new ArrayList<>());
        PosterBatch(int total) {
            this.total = total;
        }
    }

    private String getCachedPosterUrl(String animeUrl) {
        SharedPreferences prefs = getSharedPreferences(
                "poster_urls_v2",
                MODE_PRIVATE
        );

        return prefs.getString(animeUrl, "");
    }

    private void saveCachedPosterUrl(String animeUrl, String posterUrl) {
        if (animeUrl == null || animeUrl.isEmpty()
                || posterUrl == null || posterUrl.isEmpty()) {
            return;
        }

        SharedPreferences prefs = getSharedPreferences(
                "poster_urls_v2",
                MODE_PRIVATE
        );

        prefs.edit()
                .putString(animeUrl, posterUrl)
                .apply();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {

        if (search != null
                && search.getVisibility() == View.VISIBLE
                && (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                || event.getKeyCode() == KeyEvent.KEYCODE_ESCAPE)) {
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getRepeatCount() == 0) {
                closeSearch();
            }
            return true;
        }

        if (nativePlayerView != null
                && nativePlayerView.getVisibility() == View.VISIBLE
                && nativePlayer != null) {

            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && event.getRepeatCount() == 0) {

                switch (event.getKeyCode()) {

                    case KeyEvent.KEYCODE_DPAD_RIGHT: {
                        long now = SystemClock.uptimeMillis();

                        if (now - lastRightPress < DOUBLE_PRESS_TIME) {
                            nativePlayer.seekTo(
                                    nativePlayer.getCurrentPosition() + SEEK_DOUBLE
                            );
                            lastRightPress = 0;
                        } else {
                            nativePlayer.seekTo(
                                    nativePlayer.getCurrentPosition() + SEEK_NORMAL
                            );
                            lastRightPress = now;
                        }

                        return true;
                    }

                    case KeyEvent.KEYCODE_DPAD_LEFT: {
                        long now = SystemClock.uptimeMillis();

                        if (now - lastLeftPress < DOUBLE_PRESS_TIME) {
                            nativePlayer.seekTo(
                                    Math.max(0,
                                            nativePlayer.getCurrentPosition() - SEEK_DOUBLE)
                            );
                            lastLeftPress = 0;
                        } else {
                            nativePlayer.seekTo(
                                    Math.max(0,
                                            nativePlayer.getCurrentPosition() - SEEK_NORMAL)
                            );
                            lastLeftPress = now;
                        }

                        return true;
                    }

                    case KeyEvent.KEYCODE_DPAD_CENTER:
                    case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_NUMPAD_ENTER:

                        if (nativePlayer.isPlaying()) {
                            nativePlayer.pause();
                        } else {
                            nativePlayer.play();
                        }

                        return true;
                }
            }

            if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT
                    || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                    || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER
                    || event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                return true;
            }
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                && search != null
                && search.getVisibility() == View.VISIBLE) {
            View focused = getCurrentFocus();
            if (isViewInside(focused, recentSearches)) {
                search.requestFocus();
                return true;
            }
            if (focused == search) {
                closeSearch();
                return true;
            }
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP
                && level == 0
                && selectedNavigationButton != null
                && isViewInsideCatalog(getCurrentFocus())) {
            selectedNavigationButton.requestFocus();
            return true;
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN
                && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN
                && level == 0
                && isViewInsideNavigation(getCurrentFocus())) {
            pendingFirstAnimeFocus = !focusFirstAnimeCard();
            return true;
        }

        return super.dispatchKeyEvent(event);
    }

    private boolean isViewInsideCatalog(View view) {
        return isViewInside(view, catalog);
    }

    private boolean isViewInsideNavigation(View view) {
        return isViewInside(view, navigation);
    }

    private boolean isViewInside(View view, View parent) {
        View current = view;
        while (current != null) {
            if (current == parent) {
                return true;
            }
            current = current.getParent() instanceof View
                    ? (View) current.getParent()
                    : null;
        }
        return false;
    }

    private boolean focusFirstAnimeCard() {
        if (catalog == null) {
            return false;
        }

        for (int i = 0; i < catalog.getChildCount(); i++) {
            View child = catalog.getChildAt(i);
            if (!(child instanceof HorizontalScrollView)) {
                continue;
            }

            View row = ((HorizontalScrollView) child).getChildAt(0);
            if (row instanceof android.view.ViewGroup
                    && ((android.view.ViewGroup) row).getChildCount() > 0) {
                View firstCard = ((android.view.ViewGroup) row).getChildAt(0);
                if (firstCard.isFocusable()) {
                    return firstCard.requestFocus();
                }
            }
        }

        return false;
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);

        setContentView(R.layout.activity_main);

        mainContent = findViewById(R.id.mainContent);

        hideSystemBars();

        catalog = findViewById(R.id.catalog);
        navigation = findViewById(R.id.navigation);
        sectionTitle = findViewById(R.id.sectionTitle);
        search = findViewById(R.id.search);
        recentSearches = findViewById(R.id.recentSearches);
        player = findViewById(R.id.playerWeb);
        nativePlayerView = findViewById(R.id.nativePlayerView);

        // Suchfeld auch beim Fokus dunkel halten.
        search.setBackground(
                round(
                        SEARCH_BACKGROUND,
                        0xFF444444,
                        10
                )
        );

        search.setPadding(
                dp(16),
                0,
                dp(16),
                0
        );

        search.setOnFocusChangeListener((v, hasFocus) -> {
            search.setBackground(
                    round(
                            SEARCH_BACKGROUND,
                            hasFocus ? ORANGE : 0xFF444444,
                            10
                    )
            );

            if (!hasFocus && search.getVisibility() == View.VISIBLE) {
                search.post(() -> {
                    if (!search.hasFocus()
                            && search.getVisibility() == View.VISIBLE
                            && !isViewInside(
                                    getCurrentFocus(),
                                    recentSearches
                            )) {
                        closeSearch();
                    }
                });
            }
        });

        getOnBackPressedDispatcher().addCallback(
                this,
                new OnBackPressedCallback(true) {
                    @Override
                    public void handleOnBackPressed() {

                        if (customView != null
                                && playerChromeClient != null) {
                            playerChromeClient.onHideCustomView();
                            return;
                        }

                        if (search.getVisibility() == View.VISIBLE) {
                            closeSearch();
                            return;
                        }

                        if (player.getVisibility() == View.VISIBLE
                                || nativePlayerView.getVisibility() == View.VISIBLE) {
                            showCatalog();
                            if (level == 3 && selectedEpisode != null) {
                                openEpisode(selectedEpisode);
                            }
                            return;
                        }

                        if (level == 3 && selectedSeason != null) {
                            loadEpisodes(selectedSeason);
                            return;
                        }

                        if (level == 2 && selectedAnime != null) {
                            openSeries(selectedAnime);
                            return;
                        }

                        if (level == 1) {
                            level = 0;
                            loadCatalog(currentUrl, currentTitle);
                            return;
                        }

                        long now = SystemClock.uptimeMillis();
                        if (firstExitBackPressAt < 0
                                || now - firstExitBackPressAt
                                > EXIT_BACK_PRESS_INTERVAL_MS) {
                            firstExitBackPressAt = now;
                            exitBackPressCount = 1;
                        } else {
                            exitBackPressCount++;
                        }

                        if (exitBackPressCount >= EXIT_BACK_PRESS_COUNT) {
                            finish();
                            firstExitBackPressAt = -1;
                            exitBackPressCount = 0;
                        }
                    }
                }
        );

        WebSettings ws = player.getSettings();

        logInfo(
                "WebView User-Agent: " + ws.getUserAgentString()
        );

        if (WebView.getCurrentWebViewPackage() != null) {
            logInfo("WebView Version: " + WebView.getCurrentWebViewPackage().versionName);
        }

        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMediaPlaybackRequiresUserGesture(false);
        ws.setLoadsImagesAutomatically(true);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setSupportMultipleWindows(true);

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(player, true);

        playerChromeClient = new PlayerWebChromeClient();
        player.setWebChromeClient(playerChromeClient);

        player.setWebViewClient(new WebViewClient() {

            @Override
            public boolean shouldOverrideUrlLoading(
                    WebView view,
                    WebResourceRequest request
            ) {

                String scheme = request.getUrl().getScheme();

                if (scheme == null
                        || (!scheme.equals("http")
                        && !scheme.equals("https"))) {

                    logDebug(
                            "Externer Aufruf blockiert: "
                                    + request.getUrl()
                    );

                    return true;
                }

                return false;
            }

            @Override
            public void onReceivedError(
                    WebView view,
                    WebResourceRequest request,
                    WebResourceError error
            ) {

                if (request.isForMainFrame()) {
                    Log.e(
                            "AniWorld",
                            "WebView-Netzwerkfehler: "
                                    + error.getErrorCode()
                                    + " - "
                                    + error.getDescription()
                                    + " URL: "
                                    + request.getUrl()
                    );
                }
            }

            @Override
            public void onReceivedSslError(
                    WebView view,
                    SslErrorHandler handler,
                    SslError error
            ) {

                Log.e(
                        "AniWorld",
                        "SSL-Fehler: "
                                + error.toString()
                                + " URL: "
                                + error.getUrl()
                );

                handler.cancel();
            }

            @Override
            public void onReceivedHttpError(
                    WebView view,
                    WebResourceRequest request,
                    WebResourceResponse response
            ) {

                if (request.isForMainFrame()) {
                    Log.e(
                            "AniWorld",
                            "HTTP-Fehler: "
                                    + response.getStatusCode()
                                    + " URL: "
                                    + request.getUrl()
                    );
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);

                CookieManager.getInstance().flush();

                if (notificationRequestUrl != null
                        && isAniWorldUrl(url)
                        && url.contains("/animekalender")) {
                    captureMySeriesIds(notificationRequestUrl, 0);
                } else if (notificationRequestUrl != null
                        && isAniWorldUrl(url)
                        && (url.contains("/login") || url.contains("/anmelden"))) {
                    notificationRequestUrl = null;
                    runOnUiThread(() -> {
                        if (!currentUrl.contains("/animekalender")) return;
                        catalog.removeAllViews();
                        addMessage("Für „Meine Abos“ bitte zuerst über „Account“ bei AniWorld anmelden.");
                    });
                }

                if (playerStartSequence != null) {
                    watchHandler.removeCallbacks(playerStartSequence);
                    playerStartSequence = null;
                }

                if (!isAniWorldUrl(url)) {
                    playerStartSequence = () -> {

                        if (player.getVisibility() != View.VISIBLE) {
                            return;
                        }

                        player.requestFocus(View.FOCUS_DOWN);

                        logDebug("Sende Enter für Vollbild");
                        dispatchEnterKey();

                        watchHandler.postDelayed(() -> {
                            dispatchEnterKey();
                        }, 150);
                    };

                    watchHandler.postDelayed(
                            playerStartSequence,
                            2500
                    );
                } else {
                    logDebug("Überspringe automatische Enter-Tasten auf AniWorld-Seite: " + url);
                }

                view.evaluateJavascript(
                        "(function() {" +
                                "var video = document.querySelector('video');" +
                                "if (video) {" +
                                "video.muted = false;" +
                                "var p = video.play();" +
                                "if (p && p.catch) p.catch(function() {});" +
                                "}" +
                                "})();",
                        null
                );

                view.evaluateJavascript(
                        "(function() {" +
                                "function installFullscreenKeys(doc) {" +
                                "if (!doc || doc.__aniworldFullscreenKeys) return;" +
                                "doc.__aniworldFullscreenKeys = true;" +
                                "var lastPress = 0;" +
                                "doc.addEventListener('keydown', function(e) {" +
                                "var key = e.key || '';" +
                                "var isSelect = key === 'Enter' || key === ' ' || key === 'Spacebar' || e.keyCode === 13 || e.keyCode === 32;" +
                                "if (!isSelect || e.repeat) return;" +
                                "var now = Date.now();" +
                                "if (now - lastPress > 500) { lastPress = now; return; }" +
                                "lastPress = 0;" +
                                "var d = doc;" +
                                "if (d.fullscreenElement || d.webkitFullscreenElement) return;" +
                                "var selectors = 'button[aria-label*=fullscreen i],button[title*=fullscreen i],button[aria-label*=vollbild i],button[title*=vollbild i],.vjs-fullscreen-control,.jw-icon-fullscreen,.plyr__control[data-plyr=fullscreen],.fp-fullscreen,[data-testid*=fullscreen]';" +
                                "var fsButton = d.querySelector(selectors);" +
                                "if (fsButton) { e.preventDefault(); e.stopPropagation(); fsButton.click(); return; }" +
                                "var video = d.querySelector('video');" +
                                "if (!video) return;" +
                                "var target = video.closest('.plyr, .video-js, .jwplayer, .fp-player, .player, .video-container') || video;" +
                                "var request = target.requestFullscreen || target.webkitRequestFullscreen || video.requestFullscreen || video.webkitRequestFullscreen;" +
                                "if (request) { e.preventDefault(); e.stopPropagation(); try { var result = request.call(target); if (result && result.catch) result.catch(function() {}); } catch(err) {} }" +
                                "}, true);" +
                                "Array.prototype.forEach.call(doc.querySelectorAll('iframe'), function(frame) {" +
                                "try { installFullscreenKeys(frame.contentDocument); } catch(err) {}" +
                                "});" +
                                "var observer = new MutationObserver(function() {" +
                                "Array.prototype.forEach.call(doc.querySelectorAll('iframe'), function(frame) {" +
                                "try { installFullscreenKeys(frame.contentDocument); } catch(err) {}" +
                                "});" +
                                "});" +
                                "if (doc.documentElement) observer.observe(doc.documentElement, {childList:true, subtree:true});" +
                                "}" +
                                "installFullscreenKeys(document);" +
                                "})();",
                        null
                );
            }
        });

        player.setOnApplyWindowInsetsListener((view, insets) -> {
            hideSystemBars();
            return view.onApplyWindowInsets(insets);
        });

        buildNavigation();

        search.setOnEditorActionListener((v, action, event) -> {

            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    || (event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {

                String q = search.getText().toString().trim();

                if (!q.isEmpty()) {
                    search(q);
                }

                return true;
            }

            return false;
        });

        loadCatalog(BASE + "/", "Start");
    }

    // ---------------------------------------------------------
    // APP UPDATES
    // ---------------------------------------------------------

    private void checkForAppUpdate() {
        Toast.makeText(this, "Prüfe, ob ein Update installierbar ist …", Toast.LENGTH_SHORT).show();

        updateExecutor.execute(() -> {
            File updateFile = null;

            try {
                JSONObject metadata = requestUpdateMetadata();
                String manifestPackage = metadata.optString("applicationId", "");
                String variantName = metadata.optString("variantName", "");
                long manifestMinSdk = metadata.optLong("minSdkVersionForDexing", -1);
                JSONArray elements = metadata.optJSONArray("elements");
                JSONObject releaseElement = elements == null || elements.length() == 0
                        ? null : elements.optJSONObject(0);
                long manifestVersionCode = releaseElement == null
                        ? -1 : releaseElement.optLong("versionCode", -1);
                String outputFile = releaseElement == null
                        ? "" : releaseElement.optString("outputFile", "");

                if (!getPackageName().equals(manifestPackage)
                        || !"release".equalsIgnoreCase(variantName)
                        || !"app-release.apk".equals(outputFile)
                        || manifestVersionCode <= 0
                        || manifestMinSdk <= 0) {
                    throw new IOException("output-metadata.json fehlt oder passt nicht zur Release-APK");
                }

                if (manifestMinSdk > android.os.Build.VERSION.SDK_INT) {
                    showUpdateMessage("Dieses Update benötigt eine neuere Android-Version.");
                    return;
                }

                PackageManager packageManager = getPackageManager();
                int packageFlags = 0;
                PackageInfo installedPackage = packageManager.getPackageInfo(
                        getPackageName(), packageFlags);
                long installedVersionCode = installedPackage.getLongVersionCode();
                if (manifestVersionCode <= installedVersionCode) {
                    showUpdateMessage("Keine installierbare neuere Version (installiert: "
                            + installedVersionCode + ", angeboten: " + manifestVersionCode + ").");
                    return;
                }

                JSONObject apkMetadata = requestApkFileMetadata();
                String downloadUrl = apkMetadata.optString("download_url", "");
                String expectedBlobSha = apkMetadata.optString("sha", "");
                long expectedSize = apkMetadata.optLong("size", -1);
                if (!expectedBlobSha.matches("(?i)[0-9a-f]{40}")
                        || expectedSize <= 0
                        || expectedSize > MAX_UPDATE_APK_SIZE
                        || !isTrustedUpdateUrl(downloadUrl)) {
                    throw new IOException("GitHub-APK-Metadaten fehlen oder sind ungültig");
                }

                if (android.os.Build.VERSION.SDK_INT >= 26
                        && !packageManager.canRequestPackageInstalls()) {
                    runOnUiThread(() -> {
                        getSharedPreferences("app_update", MODE_PRIVATE)
                                .edit().putBoolean("retry_update_after_permission", true).apply();
                        Intent settingsIntent = new Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + getPackageName()));
                        try {
                            startActivityForResult(settingsIntent, REQUEST_INSTALL_PERMISSION);
                        } catch (Exception e) {
                            Log.e("AniWorldUpdate", "Installations-Einstellungen nicht verfügbar", e);
                            showUpdateMessage("Installation unbekannter Apps für AniWorld erlauben.");
                        }
                    });
                    return;
                }

                File updateDirectory = new File(getCacheDir(), "updates");
                if (!updateDirectory.exists() && !updateDirectory.mkdirs()) {
                    throw new IOException("Update-Ordner konnte nicht erstellt werden");
                }

                updateFile = new File(updateDirectory, "aniworld-update.apk");
                downloadUpdateApk(downloadUrl, updateFile, expectedSize);

                String downloadedBlobSha = computeGitHubBlobSha1(updateFile);
                if (!expectedBlobSha.equalsIgnoreCase(downloadedBlobSha)) {
                    throw new IOException("APK-Prüfsumme stimmt nicht mit GitHub überein");
                }

                PackageInfo remotePackage = packageManager.getPackageArchiveInfo(
                        updateFile.getAbsolutePath(),
                        packageFlags
                );

                if (remotePackage == null
                        || !getPackageName().equals(remotePackage.packageName)
                        || remotePackage.getLongVersionCode() != manifestVersionCode
                        || remotePackage.applicationInfo == null
                        || remotePackage.applicationInfo.minSdkVersion > android.os.Build.VERSION.SDK_INT) {
                    throw new IOException("APK passt nicht zu output-metadata.json oder diesem Gerät");
                }

                File verifiedUpdateFile = updateFile;
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        Toast.makeText(MainActivity.this,
                                "Update ist installierbar – Installation wird geöffnet.",
                                Toast.LENGTH_SHORT).show();
                        installDownloadedUpdate(verifiedUpdateFile);
                    }
                });
            } catch (Exception e) {
                if (updateFile != null && updateFile.exists()) {
                    updateFile.delete();
                }
                Log.w("AniWorldUpdate", "Update-Prüfung fehlgeschlagen", e);
                showUpdateMessage("Update nicht installierbar: " + e.getMessage());
            }
        });
    }

    private void showUpdateMessage(String message) {
        runOnUiThread(() -> Toast.makeText(
                MainActivity.this, message, Toast.LENGTH_LONG).show());
    }

    private JSONObject requestUpdateMetadata() throws Exception {
        return requestJsonFromUrl(UPDATE_METADATA_URL, "application/json");
    }

    private JSONObject requestApkFileMetadata() throws Exception {
        return requestJsonFromUrl(UPDATE_APK_METADATA_URL, "application/vnd.github+json");
    }

    private JSONObject requestJsonFromUrl(String requestUrl, String acceptHeader) throws Exception {
        HttpURLConnection connection =
                (HttpURLConnection) new URL(requestUrl).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept", acceptHeader);
        connection.setRequestProperty("User-Agent", "AniWorld-Android-App");

        try {
            int responseCode = connection.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub antwortete mit HTTP " + responseCode);
            }

            try (InputStream input = connection.getInputStream();
                 java.io.ByteArrayOutputStream output =
                         new java.io.ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                    if (output.size() > 1024 * 1024) {
                        throw new IOException("GitHub-Metadaten sind zu groß");
                    }
                }
                return new JSONObject(
                        new String(output.toByteArray(), java.nio.charset.StandardCharsets.UTF_8)
                );
            }
        } finally {
            connection.disconnect();
        }
    }

    private boolean isTrustedUpdateUrl(String value) {
        try {
            URL url = new URL(value);
            return "https".equalsIgnoreCase(url.getProtocol())
                    && "raw.githubusercontent.com".equalsIgnoreCase(url.getHost());
        } catch (Exception ignored) {
            return false;
        }
    }

    private void downloadUpdateApk(
            String downloadUrl,
            File destination,
            long expectedSize
    ) throws Exception {
        File temporaryFile = new File(
                destination.getParentFile(),
                destination.getName() + ".part"
        );
        HttpURLConnection connection =
                (HttpURLConnection) new URL(downloadUrl).openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(45000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "AniWorld-Android-App");

        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException(
                        "APK-Download fehlgeschlagen: HTTP "
                                + connection.getResponseCode()
                );
            }

            long downloadedBytes = 0;
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(temporaryFile)) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    downloadedBytes += count;
                    if (downloadedBytes > MAX_UPDATE_APK_SIZE
                            || downloadedBytes > expectedSize) {
                        throw new IOException("APK ist größer als erwartet");
                    }
                    output.write(buffer, 0, count);
                }
                output.getFD().sync();
            }

            if (downloadedBytes != expectedSize) {
                throw new IOException("APK-Download ist unvollständig");
            }

            if (destination.exists() && !destination.delete()) {
                throw new IOException("Alte Update-Datei konnte nicht entfernt werden");
            }
            if (!temporaryFile.renameTo(destination)) {
                throw new IOException("Update-Datei konnte nicht gespeichert werden");
            }
        } finally {
            connection.disconnect();
            if (temporaryFile.exists()) {
                temporaryFile.delete();
            }
        }
    }

    private String computeGitHubBlobSha1(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        digest.update(("blob " + file.length() + "\0")
                .getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        try (InputStream input = new java.io.FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) {
                digest.update(buffer, 0, count);
            }
        }

        byte[] hash = digest.digest();
        StringBuilder result = new StringBuilder(hash.length * 2);
        for (byte value : hash) {
            result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return result.toString();
    }

    private void installDownloadedUpdate(File apkFile) {
        if (android.os.Build.VERSION.SDK_INT >= 26
                && !getPackageManager().canRequestPackageInstalls()) {
            getSharedPreferences("app_update", MODE_PRIVATE)
                    .edit()
                    .putString("pending_apk", apkFile.getAbsolutePath())
                    .apply();

            Intent settingsIntent = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())
            );
            try {
                startActivityForResult(
                        settingsIntent,
                        REQUEST_INSTALL_PERMISSION
                );
            } catch (Exception e) {
                Log.e("AniWorldUpdate", "Installations-Einstellungen nicht verfügbar", e);
                Toast.makeText(
                        this,
                        "Installation unbekannter Apps für AniWorld erlauben.",
                        Toast.LENGTH_LONG
                ).show();
            }
            return;
        }

        launchPackageInstaller(apkFile);
    }

    private void launchPackageInstaller(File apkFile) {
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    apkFile
            );
            Intent installIntent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            installIntent.setDataAndType(
                    apkUri,
                    "application/vnd.android.package-archive"
            );
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            installIntent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
            startActivityForResult(installIntent, REQUEST_INSTALL_APK);
        } catch (Exception e) {
            Log.e("AniWorldUpdate", "APK-Installation konnte nicht gestartet werden", e);
            Toast.makeText(
                    this,
                    "Das Update konnte nicht geöffnet werden.",
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != REQUEST_INSTALL_PERMISSION) {
            return;
        }

        SharedPreferences preferences = getSharedPreferences("app_update", MODE_PRIVATE);
        String pendingPath = preferences.getString("pending_apk", "");
        boolean retryUpdate = preferences.getBoolean("retry_update_after_permission", false);
        preferences.edit().remove("pending_apk").apply();
        preferences.edit().remove("retry_update_after_permission").apply();

        if (android.os.Build.VERSION.SDK_INT >= 26
                && getPackageManager().canRequestPackageInstalls()) {
            if (!pendingPath.isEmpty()) {
                launchPackageInstaller(new File(pendingPath));
            } else if (retryUpdate) {
                checkForAppUpdate();
            }
        } else {
            Toast.makeText(
                    this,
                    "AniWorld darf keine Updates installieren.",
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    // ---------------------------------------------------------
    // COOKIES
    // ---------------------------------------------------------

    private Map<String, String> getCookiesFor(String url) {

        Map<String, String> cookies = new HashMap<>();

        String cookieString =
                CookieManager.getInstance().getCookie(url);

        if (cookieString != null && !cookieString.isEmpty()) {

            for (String cookie : cookieString.split(";")) {

                String[] parts = cookie.trim().split("=", 2);

                if (parts.length == 2) {
                    cookies.put(parts[0], parts[1]);
                }
            }
        }

        return cookies;
    }

    // ---------------------------------------------------------
    // EPISODE WATCH TIMER
    // ---------------------------------------------------------

    private void startEpisodeWatchTimer() {

        cancelEpisodeWatchTimer();

        if (currentEpisodeId == null
                || currentEpisodeId.isEmpty()) {

            Log.w(
                    "AniWorld",
                    "Watch-Timer nicht gestartet: Episoden-ID fehlt"
            );

            return;
        }

        final String episodeIdForTimer = currentEpisodeId;

        watchEpisodeRunnable = () -> {

            watchEpisodeRunnable = null;

            if (!episodeIdForTimer.equals(currentEpisodeId)
                    || currentEpisodeMarked) {
                return;
            }

            currentEpisodeMarked = true;
            markEpisodeAsSeen(episodeIdForTimer);
        };

        watchHandler.postDelayed(
                watchEpisodeRunnable,
                2 * 60 * 1000L
        );

        logDebug(
                "Watch-Timer gestartet für Episode: "
                        + episodeIdForTimer
        );
    }

    private void cancelEpisodeWatchTimer() {

        if (watchEpisodeRunnable != null) {
            watchHandler.removeCallbacks(watchEpisodeRunnable);
            watchEpisodeRunnable = null;
        }
    }

    private void markEpisodeAsSeen(String episodeId) {

        if (episodeId == null || episodeId.isEmpty()) {
            Log.e(
                    "AniWorld",
                    "Keine Episoden-ID zum Markieren vorhanden"
            );
            return;
        }

        final String seriesId = currentSeriesId;
        final String seasonNo = currentEpisodeSeasonNo;
        final String episodeNo = currentEpisodeNo;
        final String csrfToken = currentCsrfToken;
        if (seriesId.isEmpty() || seasonNo.isEmpty() || episodeNo.isEmpty() || csrfToken.isEmpty()) {
            Log.e("AniWorld", "Markieren übersprungen: Player-Metadaten oder CSRF-Token fehlen");
            return;
        }

        io.execute(() -> {

            try {

                org.jsoup.Connection.Response response =
                        Jsoup.connect(BASE + "/api/episodes/watched")
                                .cookies(getCookiesFor(BASE))
                                .userAgent(
                                        "Mozilla/5.0 (Linux; Android 10; Fire TV)"
                                )
                                .header("Content-Type", "application/json")
                                .header("X-CSRF-TOKEN", csrfToken)
                                .header(
                                        "X-Requested-With",
                                        "XMLHttpRequest"
                                )
                                .referrer(BASE + "/")
                                .requestBody("{\"series_id\":" + seriesId
                                        + ",\"season_no\":" + seasonNo
                                        + ",\"episode_no\":" + episodeNo
                                        + ",\"episode_id\":" + episodeId
                                        + ",\"seen\":true}")
                                .method(org.jsoup.Connection.Method.POST)
                                .ignoreContentType(true)
                                .execute();

                logInfo("Lastseen Antwort HTTP "
                        + response.statusCode()
                        + " für Episode "
                        + episodeId
                        + "; Antwort: "
                        + response.body()
                );

            } catch (Exception e) {

                Log.e(
                        "AniWorld",
                        "Fehler beim Markieren der Episode "
                                + episodeId,
                        e
                );
            }
        });
    }

    // ---------------------------------------------------------
    // SYSTEM UI
    // ---------------------------------------------------------

    private void hideSystemBars() {

        WindowCompat.setDecorFitsSystemWindows(
                getWindow(),
                false
        );

        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(
                        getWindow(),
                        getWindow().getDecorView()
                );

        controller.hide(
                WindowInsetsCompat.Type.systemBars()
        );

        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat
                        .BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        );
    }

    // ---------------------------------------------------------
    // NAVIGATION
    // ---------------------------------------------------------

    private void buildNavigation() {

        String[][] items = {
                {"Start", BASE + "/"},
                {"Meine Abos", BASE + "/animekalender"},
                {"Neue Folgen", BASE + "/neue-episoden"},
                {"Beliebt", BASE + "/beliebte-animes"},
                {"Alle Anime", BASE + "/animes"}
        };

        LinearLayout accountNavigation = findViewById(R.id.accountNavigation);

        ImageButton searchButton = new ImageButton(this);
        searchButton.setImageResource(android.R.drawable.ic_menu_search);
        searchButton.setColorFilter(Color.WHITE);
        searchButton.setContentDescription("Suche");
        searchButton.setBackgroundColor(Color.TRANSPARENT);
        searchButton.setFocusable(true);

        LinearLayout.LayoutParams searchLp =
                new LinearLayout.LayoutParams(dp(32), dp(32));
        searchLp.setMargins(0, 0, dp(5), 0);
        navigation.addView(searchButton, searchLp);

        searchButton.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                searchButton.post(() -> {
                    if (searchButton.hasFocus()) {
                        showSearch();
                    }
                });
            }
        });

        searchButton.setOnClickListener(v -> showSearch());

        for (String[] item : items) {

            Button b = new Button(this);
            prepareNavigationButton(b);

            b.setText(item[0]);
            b.setAllCaps(false);
            b.setTextColor(Color.WHITE);
            b.setTextSize(12);
            b.setTypeface(null, Typeface.BOLD);
            b.setIncludeFontPadding(false);
            b.setGravity(Gravity.CENTER);
            b.setPadding(dp(8), 0, dp(8), 0);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setMinHeight(0);
            b.setMinimumHeight(0);

            b.setBackground(navigationPill(0xFF101010));

            b.setFocusable(true);

            LinearLayout.LayoutParams lp =
                    new LinearLayout.LayoutParams(
                            -2,
                            dp(32)
                    );

            lp.setMargins(0, 0, dp(5), 0);

            navigation.addView(b, lp);

            b.setOnClickListener(v -> {
                selectNavigationButton(b);
                level = 0;
                loadCatalog(item[1], item[0]);
            });

            b.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    selectNavigationButton(b);
                } else if (selectedNavigationButton != b) {
                    b.setBackground(navigationPill(0xFF101010));
                }

                if (hasFocus
                        && !suppressNavigationFocusLoad
                        && !item[1].equals(currentUrl)) {
                    level = 0;
                    loadCatalog(item[1], item[0]);
                }
            });

            if ("Start".equals(item[0])) {
                b.setFocusedByDefault(true);
                selectNavigationButton(b);
                b.requestFocus();
            }
        }

        Button accountButton = new Button(this);
        prepareNavigationButton(accountButton);

        accountButton.setText("Account");
        accountButton.setAllCaps(false);
        accountButton.setTextColor(Color.WHITE);
        accountButton.setTextSize(12);
        accountButton.setTypeface(null, Typeface.BOLD);
        accountButton.setIncludeFontPadding(false);
        accountButton.setGravity(Gravity.CENTER);
        accountButton.setPadding(dp(8), 0, dp(8), 0);
        accountButton.setMinWidth(0);
        accountButton.setMinimumWidth(0);
        accountButton.setMinHeight(0);
        accountButton.setMinimumHeight(0);

        accountButton.setBackground(
                navigationPill(0xFF101010)
        );

        accountButton.setFocusable(true);

        LinearLayout.LayoutParams accountLp =
                new LinearLayout.LayoutParams(
                        -2,
                        dp(32)
                );

        accountLp.setMargins(0, 0, dp(5), 0);

        accountNavigation.addView(accountButton, accountLp);

        accountButton.setOnFocusChangeListener((v, hasFocus) -> {

            accountButton.setBackground(
                    navigationPill(hasFocus ? ORANGE : 0xFF101010)
            );
        });

        accountButton.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(MainActivity.this, accountButton);
            menu.getMenu().add(0, 1, 0, "Anmelden");
            menu.getMenu().add(0, 2, 1, "Check Updates");
            menu.getMenu().add(
                    0,
                    3,
                    2,
                    "Alle Poster herunterladen und für immer speichern"
            );
            menu.setOnMenuItemClickListener(item -> {
                switch (item.getItemId()) {
                    case 1:
                        openPlayer(BASE + "/account");
                        return true;
                    case 2:
                        checkForAppUpdate();
                        return true;
                    case 3:
                        downloadAllPosters();
                        return true;
                    default:
                        return false;
                }
            });
            menu.show();
        });
    }

    private List<String> getRecentSearchQueries() {
        SharedPreferences preferences =
                getSharedPreferences("search_history", MODE_PRIVATE);
        String saved = preferences.getString("queries", "[]");
        List<String> queries = new ArrayList<>();

        try {
            org.json.JSONArray array = new org.json.JSONArray(saved);
            for (int i = 0; i < array.length() && queries.size() < 5; i++) {
                String query = array.optString(i, "").trim();
                if (!query.isEmpty()) {
                    queries.add(query);
                }
            }
        } catch (Exception ignored) {
        }

        return queries;
    }

    private void rememberSearch(String query) {
        String trimmed = query == null ? "" : query.trim();
        if (trimmed.isEmpty()) {
            return;
        }

        List<String> queries = getRecentSearchQueries();
        queries.removeIf(existing -> existing.equalsIgnoreCase(trimmed));
        queries.add(0, trimmed);
        while (queries.size() > 5) {
            queries.remove(queries.size() - 1);
        }

        getSharedPreferences("search_history", MODE_PRIVATE)
                .edit()
                .putString("queries", new org.json.JSONArray(queries).toString())
                .apply();
    }

    private void updateRecentSearches() {
        if (recentSearches == null) {
            return;
        }

        recentSearches.removeAllViews();
        List<String> queries = getRecentSearchQueries();
        if (queries.isEmpty()) {
            recentSearches.setVisibility(View.GONE);
            return;
        }

        recentSearches.setVisibility(View.VISIBLE);

        TextView heading = new TextView(this);
        heading.setText("Letzte Suchen");
        heading.setTextColor(0xFFAAAAAA);
        heading.setTextSize(14);
        heading.setPadding(dp(8), dp(4), dp(8), dp(8));
        recentSearches.addView(heading);

        for (String query : queries) {
            TextView item = new TextView(this);
            item.setText(query);
            item.setTextColor(Color.WHITE);
            item.setTextSize(15);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setSingleLine(true);
            item.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.setPadding(dp(12), 0, dp(12), 0);
            item.setFocusable(true);
            item.setClickable(true);
            item.setBackground(round(0xFF101010, 0xFF101010, 8));

            item.setOnFocusChangeListener((view, hasFocus) ->
                    item.setBackground(round(
                            hasFocus ? ORANGE : 0xFF101010,
                            hasFocus ? ORANGE : 0xFF101010,
                            8
                    ))
            );

            item.setOnClickListener(view -> {
                search.setText(query);
                search.setSelection(search.length());
                search.requestFocus();
                search(query);
            });

            LinearLayout.LayoutParams itemParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(42)
                    );
            itemParams.setMargins(0, 0, 0, dp(4));
            recentSearches.addView(item, itemParams);
        }
    }

    private void showSearch() {
        search.setVisibility(View.VISIBLE);
        sectionTitle.setVisibility(View.GONE);
        catalog.setVisibility(View.GONE);
        updateRecentSearches();

        if (android.os.Build.VERSION.SDK_INT >= 33
                && searchBackCallback == null) {
            searchBackCallback =
                    (android.window.OnBackInvokedCallback) this::closeSearch;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY,
                    (android.window.OnBackInvokedCallback) searchBackCallback
            );
        }

        search.requestFocus();
    }

    private void closeSearch() {
        if (search == null || search.getVisibility() != View.VISIBLE) {
            return;
        }

        if (android.os.Build.VERSION.SDK_INT >= 33
                && searchBackCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
                    (android.window.OnBackInvokedCallback) searchBackCallback
            );
            searchBackCallback = null;
        }

        android.view.inputmethod.InputMethodManager inputMethodManager =
                (android.view.inputmethod.InputMethodManager)
                        getSystemService(INPUT_METHOD_SERVICE);
        if (inputMethodManager != null) {
            inputMethodManager.hideSoftInputFromWindow(
                    search.getWindowToken(),
                    0
            );
        }

        View focusToRestore = getCurrentFocus();
        search.clearFocus();
        search.setVisibility(View.GONE);
        recentSearches.setVisibility(View.GONE);
        sectionTitle.setVisibility(View.VISIBLE);
        catalog.setVisibility(View.VISIBLE);

        if (focusToRestore != null
                && focusToRestore != search
                && focusToRestore.isFocusable()
                && focusToRestore.getVisibility() == View.VISIBLE
                && !isViewInside(focusToRestore, recentSearches)) {
            focusToRestore.requestFocus();
        } else {
            focusSelectedNavigationButtonWithoutLoading();
        }
    }

    private void focusSelectedNavigationButtonWithoutLoading() {
        if (selectedNavigationButton == null) {
            return;
        }

        boolean previousValue = suppressNavigationFocusLoad;
        suppressNavigationFocusLoad = true;
        selectedNavigationButton.requestFocus();
        suppressNavigationFocusLoad = previousValue;
    }

    private void selectNavigationButton(Button button) {
        if (selectedNavigationButton != null
                && selectedNavigationButton != button) {
            selectedNavigationButton.setBackground(navigationPill(0xFF101010));
        }

        selectedNavigationButton = button;
        button.setBackground(navigationPill(ORANGE));
    }

    // ---------------------------------------------------------
    // DESIGN / HILFSMETHODEN
    // ---------------------------------------------------------

    private GradientDrawable round(
            int color,
            int stroke,
            int radius
    ) {

        GradientDrawable d = new GradientDrawable();

        d.setColor(color);
        d.setCornerRadius(dp(radius));
        d.setStroke(dp(1), stroke);

        return d;
    }

    private GradientDrawable navigationPill(int color) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(24));
        return background;
    }

    private void prepareNavigationButton(Button button) {
        button.setBackgroundTintList(null);
        button.setElevation(0f);
        button.setStateListAnimator(null);
    }

    private int dp(float value) {

        return (int) (
                value
                        * getResources().getDisplayMetrics().density
                        + 0.5f
        );
    }

    private boolean containsUrl(
            List<Show> items,
            String url
    ) {

        for (Show item : items) {
            if (item.url.equals(url)) {
                return true;
            }
        }

        return false;
    }

    // ---------------------------------------------------------
    // POSTER ERKENNUNG
    // ---------------------------------------------------------



    /*
     * Extrahiert Poster unabhängig vom bisherigen AniWorld-Dateipfad.
     * Die Website verwendet je nach Seitentyp/Ladezustand unterschiedliche
     * Attribute (Lazy Loading, srcset oder normale src-URLs).
     */
    private String extractPosterUrl(Element element) {

        if (element == null) {
            return "";
        }

        Elements candidates = new Elements();
        candidates.add(element);
        candidates.addAll(element.select("img, picture source, source"));

        String[] attributes = {
                "data-src",
                "data-original",
                "data-lazy-src",
                "data-original-src",
                "data-image",
                "data-poster",
                "data-srcset",
                "srcset",
                "src"
        };

        for (Element candidate : candidates) {
            for (String attribute : attributes) {
                String raw = candidate.attr(attribute).trim();

                if (raw.isEmpty()) {
                    continue;
                }

                // Bei srcset den ersten Eintrag verwenden; der Browser
                // wählt sonst abhängig von Bildschirmbreite/Dichte.
                if (attribute.endsWith("srcset")) {
                    raw = raw.split(",")[0].trim().split("\\s+")[0];
                }

                String imageUrl = resolveImageUrl(candidate, raw);
                if (isUsablePosterUrl(imageUrl)) {
                    return imageUrl;
                }
            }

            // Einige Layouts setzen das Cover als CSS background-image.
            String style = candidate.attr("style");
            Matcher background = Pattern.compile(
                    "(?i)background-image\\s*:\\s*url\\(['\\\"]?([^'\\\")]+)"
            ).matcher(style);

            if (background.find()) {
                String imageUrl = resolveImageUrl(candidate, background.group(1).trim());
                if (isUsablePosterUrl(imageUrl)) {
                    return imageUrl;
                }
            }
        }

        return "";
    }

    private String resolveImageUrl(Element element, String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }

        String candidate = value.trim();
        try {
            return new URL(new URL(element.baseUri()), candidate).toString();
        } catch (Exception ignored) {
            return element.absUrl("src");
        }
    }

    private boolean isUsablePosterUrl(String imageUrl) {
        if (imageUrl == null || imageUrl.isEmpty()) {
            return false;
        }

        String lower = imageUrl.toLowerCase(Locale.ROOT);
        return (lower.startsWith("http://") || lower.startsWith("https://"))
                && lower.contains("/media/images/channel/desktop")
                && !lower.startsWith("data:")
                && !lower.contains("placeholder")
                && !lower.contains("no-image")
                && !lower.contains("empty-backdrop")
                && !lower.contains("/backdrop/")
                && !lower.endsWith(".svg");
    }


    private String fetchPosterUrl(Show show) {

        if (show == null || show.url == null || show.url.isEmpty()) {
            return "";
        }

        try {

            Document doc = Jsoup.connect(show.url)
                    .cookies(getCookiesFor(show.url))
                    .userAgent(
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                    )
                    .header(
                            "Accept-Language",
                            "de-DE,de;q=0.9,en;q=0.8"
                    )
                    .referrer(BASE + "/")
                    .timeout(5000)
                    .get();

            String imageUrl = fetchPosterUrlFromDocument(doc);

            if (imageUrl.isEmpty()) {

                Log.w(
                        "AniWorld",
                        "Keine gültige Cover-Adresse: " + show.title
                                + " | " + show.url
                );

                return "";
            }

            logDebug(
                    "Cover gefunden: " + show.title
                            + " | " + imageUrl
            );

            return imageUrl;

        } catch (Exception e) {

            Log.w(
                    "AniWorld",
                    "Detailseite konnte nicht geladen werden: "
                            + show.title + " | " + show.url,
                    e
            );

            return "";
        }
    }

    private String resolveUrl(String value) {

        if (value == null || value.trim().isEmpty()) {
            return "";
        }

        value = value.trim();

        try {
            return new URL(new URL(BASE + "/"), value).toString();
        } catch (Exception e) {
            return "";
        }
    }

    private String extractAnimeTitle(Element link) {

        if (link == null) {
            return "";
        }

        Element titleElement = link.selectFirst(
                ".home-hero-title, .show-card-title, .anime-title, h1, h2, h3, [data-title]"
        );
        String title = titleElement == null ? "" : firstNonEmpty(
                titleElement.attr("data-title"), titleElement.text()
        );
        if (title.isEmpty()) {
            Element img = link.selectFirst("img[alt]");
            if (img != null) title = img.attr("alt").trim();
        }
        if (title.isEmpty()) {
            title = firstNonEmpty(link.attr("data-title"), link.attr("title"),
                    link.attr("aria-label"), link.text());
        }

        return cleanTitle(title);
    }

    private String cleanTitle(String title) {

        if (title == null) {
            return "";
        }

        return title.replaceAll("\\s+", " ")
                .replaceAll("(?i)\\s*(ansehen|mehr lesen|Stream anschauen)$", "")
                .trim();
    }

    private boolean isEpisodeUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("/episode-")
                || lower.contains("/episode/");
    }

    private boolean isAnimeDetailUrl(String url) {
        if (url == null) return false;
        String path = url.trim().replaceFirst("(?i)^https?://[^/]+", "");
        path = canonicalizeAniWorldUrl(path);
        return path.matches("(?i)^/anime/[^/?#]+/?(?:[?#].*)?$");
    }

    private String canonicalizeAniWorldUrl(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("/anime/stream/", "/anime/");
    }

    private String getAnimeUrlFromEpisodeUrl(String episodeUrl) {
        if (episodeUrl == null) {
            return "";
        }

        try {
            String absoluteUrl = episodeUrl.trim();
            if (absoluteUrl.startsWith("/")) {
                absoluteUrl = resolveUrl(absoluteUrl);
            }
            Matcher matcher = Pattern.compile(
                    "(?i)(https?://[^/]+/anime/(?:stream/)?[^/?#]+)"
            ).matcher(absoluteUrl);

            if (matcher.find()) {
                return canonicalizeAniWorldUrl(matcher.group(1));
            }
        } catch (Exception e) {
            Log.w("AniWorld", "Anime-URL konnte nicht aus Episode gelesen werden", e);
        }

        return "";
    }

    private void captureMySeriesIds(String requestUrl, int attempt) {
        if (!requestUrl.equals(notificationRequestUrl)
                || !requestUrl.equals(currentUrl)) return;

        player.evaluateJavascript(
                "window.CALENDAR_CFG && Array.isArray(window.CALENDAR_CFG.mySeries)"
                        + " ? window.CALENDAR_CFG.mySeries : null",
                value -> {
                    if (!requestUrl.equals(notificationRequestUrl)
                            || !requestUrl.equals(currentUrl)) return;

                    JSONArray seriesIds = null;
                    try {
                        if (value != null && !"null".equals(value)) {
                            seriesIds = new JSONArray(value);
                        }
                    } catch (Exception e) {
                        Log.w("AniWorld", "AniWorld-Abo-IDs konnten nicht gelesen werden", e);
                    }

                    if (seriesIds != null) {
                        notificationRequestUrl = null;
                        if (seriesIds.length() == 0) {
                            runOnUiThread(() -> {
                                if (!requestUrl.equals(currentUrl)) return;
                                catalog.removeAllViews();
                                addMessage("In deinem AniWorld-Konto sind keine Anime abonniert.");
                            });
                        } else {
                            loadNewEpisodesForSubscriptions(requestUrl, seriesIds);
                        }
                    } else if (attempt >= 16) {
                        notificationRequestUrl = null;
                        runOnUiThread(() -> {
                            if (!requestUrl.equals(currentUrl)) return;
                            catalog.removeAllViews();
                            addMessage("AniWorld hat die Abo-Liste nicht bereitgestellt. Bitte prüfe, ob du in der App angemeldet bist.");
                        });
                    } else {
                        mainHandler.postDelayed(
                                () -> captureMySeriesIds(requestUrl, attempt + 1),
                                300
                        );
                    }
                }
        );
    }

    private void loadNewEpisodesForSubscriptions(String requestUrl, JSONArray subscribedSeriesIds) {
        Set<String> subscribed = new HashSet<>();
        for (int i = 0; i < subscribedSeriesIds.length(); i++) {
            String id = subscribedSeriesIds.optString(i, "");
            if (!id.isEmpty()) subscribed.add(id);
        }

        io.execute(() -> {
            List<Show> filtered = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String error = null;
            try {
                String calendarApiUrl = BASE + "/api/calendar";
                String calendarBody = Jsoup.connect(calendarApiUrl)
                        .cookies(getCookiesFor(calendarApiUrl))
                        .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                        .timeout(15000)
                        .ignoreContentType(true)
                        .execute()
                        .body();

                JSONObject calendar = new JSONObject(calendarBody);
                Map<String, String> seriesIdByAnimeUrl = new HashMap<>();
                java.util.Iterator<String> dateKeys = calendar.keys();
                while (dateKeys.hasNext()) {
                    JSONArray dayEvents = calendar.optJSONArray(dateKeys.next());
                    if (dayEvents == null) continue;
                    for (int i = 0; i < dayEvents.length(); i++) {
                        JSONObject event = dayEvents.optJSONObject(i);
                        if (event == null) continue;
                        String episodePath = event.optString("url", "");
                        String episodeUrl = resolveUrl(episodePath);
                        String animeUrl = getAnimeUrlFromEpisodeUrl(episodeUrl);
                        String seriesId = event.optString("series_id", "");
                        if (!animeUrl.isEmpty() && !seriesId.isEmpty()) {
                            seriesIdByAnimeUrl.put(normalizeAnimeUrlKey(animeUrl), seriesId);
                        }
                    }
                }

                String latestUrl = BASE + "/neue-episoden";
                Document doc = Jsoup.connect(latestUrl)
                        .cookies(getCookiesFor(latestUrl))
                        .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                        .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
                        .referrer(BASE + "/")
                        .timeout(20000)
                        .get();

                int detailPageFallbacks = 0;
                for (Show show : extractShowsFromDocument(doc, true)) {
                    String animeKey = normalizeAnimeUrlKey(show.url);
                    String seriesId = seriesIdByAnimeUrl.get(animeKey);
                    // The calendar only includes its visible date range. If a
                    // newly released show is outside that range, read the
                    // stable series ID from its detail page as a fallback.
                    if (seriesId == null && detailPageFallbacks < 5) {
                        detailPageFallbacks++;
                        seriesId = fetchSeriesIdFromAnimePage(show.url);
                        if (seriesId != null) {
                            seriesIdByAnimeUrl.put(animeKey, seriesId);
                        }
                    }
                    if (seriesId != null && subscribed.contains(seriesId)) {
                        addShowIfNew(filtered, seen, show);
                    }
                }
            } catch (Exception e) {
                error = "Neue Folgen konnten nicht geladen werden: " + e.getMessage();
            }

            final String err = error;
            final List<Show> data = filtered;
            runOnUiThread(() -> {
                if (!requestUrl.equals(currentUrl)) return;
                catalog.removeAllViews();
                currentShows.clear();
                currentShows.addAll(data);
                if (err != null) {
                    addMessage(err);
                } else if (data.isEmpty()) {
                    addMessage("Keine neuen Folgen für deine abonnierten Anime.");
                } else {
                    renderShows(data);
                }
            });
        });
    }

    private String normalizeAnimeUrlKey(String url) {
        if (url == null) return "";
        String path = url.trim().replaceFirst("(?i)^https?://[^/]+", "");
        String canonical = canonicalizeAniWorldUrl(path)
                .replaceFirst("[?#].*$", "")
                .replaceAll("/+$", "");
        return canonical.toLowerCase(Locale.ROOT);
    }

    private String fetchSeriesIdFromAnimePage(String animeUrl) {
        if (animeUrl == null || animeUrl.isEmpty()) return null;
        try {
            Document animeDoc = Jsoup.connect(animeUrl)
                    .cookies(getCookiesFor(animeUrl))
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                    .timeout(8000)
                    .get();
            Matcher matcher = Pattern.compile(
                    "(?i)[\\\"']?seriesId[\\\"']?\\s*:\\s*[\\\"']?(\\d+)"
            ).matcher(animeDoc.html());
            if (matcher.find()) return matcher.group(1);
        } catch (Exception e) {
            Log.w("AniWorld", "Serien-ID konnte nicht von der Anime-Seite gelesen werden: " + animeUrl, e);
        }
        return null;
    }

    /*
     * Sucht den Anime-Link in der unmittelbaren Umgebung
     * eines Episoden-Links.
     */
    private Show findAnimeAroundEpisode(
            Element episodeLink,
            Document document
    ) {

        if (episodeLink == null) {
            return null;
        }

        Element current = episodeLink;

        for (int depth = 0; depth < 8 && current != null; depth++) {

            Elements animeLinks =
                    current.select("a[href*='/anime/']");

            for (Element animeLink : animeLinks) {

                String href = animeLink.attr("href").trim();

                if (href.isEmpty()
                        || !isAnimeDetailUrl(href)) {
                    continue;
                }

                String animeUrl = canonicalizeAniWorldUrl(animeLink.absUrl("href"));

                if (animeUrl.isEmpty()) {
                    animeUrl = canonicalizeAniWorldUrl(resolveUrl(href));
                }

                String title = extractAnimeTitle(animeLink);
                String poster = extractPosterUrl(animeLink);

                if (!animeUrl.isEmpty()) {

                    if (title.isEmpty()) {
                        title = titleFromAnimeUrl(animeUrl);
                    }

                    return new Show(title, animeUrl, poster);
                }
            }

            current = current.parent();
        }

        // Zusätzlich die Breadcrumb-Navigation prüfen.
        if (document != null) {

            Elements breadcrumbs = document.select(
                    ".breadcrumb a[href*='/anime/'], "
                            + ".breadcrumbs a[href*='/anime/'], "
                            + "nav a[href*='/anime/'], "
                            + "ol a[href*='/anime/']"
            );

            for (Element animeLink : breadcrumbs) {

                String animeUrl = canonicalizeAniWorldUrl(animeLink.absUrl("href"));

                if (animeUrl.isEmpty() || !isAnimeDetailUrl(animeUrl)) {
                    continue;
                }

                String title = extractAnimeTitle(animeLink);

                if (title.isEmpty()) {
                    title = titleFromAnimeUrl(animeUrl);
                }

                return new Show(
                        title,
                        animeUrl,
                        extractPosterUrl(animeLink)
                );
            }
        }

        // Bei URLs der Form /anime/slug/stream/episode-xxx
        // lässt sich der Anime direkt aus dem Pfad ableiten.
        String animeUrl =
                getAnimeUrlFromEpisodeUrl(
                        episodeLink.absUrl("href")
                );

        if (!animeUrl.isEmpty()) {

            return new Show(
                    titleFromAnimeUrl(animeUrl),
                    animeUrl,
                    ""
            );
        }

        return null;
    }

    private String titleFromAnimeUrl(String url) {

        if (url == null || url.isEmpty()) {
            return "Unbekannter Anime";
        }

        try {

            String path = new URL(url).getPath();

            String[] parts = path.split("/");

            for (int i = 0; i < parts.length; i++) {

                if ("anime".equals(parts[i])
                        && i + 1 < parts.length) {

                    String slug = parts[i + 1];

                    return slug.replace("-", " ")
                            .replace("_", " ")
                            .trim();
                }
            }

        } catch (Exception ignored) {
        }

        return "Unbekannter Anime";
    }

    /*
     * Lädt eine Anime-Seite nach, wenn der Anime zwar über
     * die Episoden-URL gefunden wurde, aber Titel oder Poster
     * noch fehlen.
     */
    private Show enrichAnimeShow(Show show) {

        if (show == null || show.url == null || show.url.isEmpty()) {
            return show;
        }

        if (show.posterUrl != null && !show.posterUrl.isEmpty()
                && show.title != null
                && !show.title.equals("Unbekannter Anime")) {
            return show;
        }

        try {

            Document animeDoc = Jsoup.connect(show.url)
                    .cookies(getCookiesFor(show.url))
                    .userAgent(
                            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                    )
                    .header(
                            "Accept-Language",
                            "de-DE,de;q=0.9,en;q=0.8"
                    )
                    .referrer(BASE + "/")
                    .timeout(12000)
                    .get();

            String title = show.title;
            String poster = show.posterUrl;

            Element heading = animeDoc.selectFirst(
                    "h1, .series-title, .anime-title"
            );

            if (heading != null
                    && !heading.text().trim().isEmpty()) {
                title = heading.text().trim();
            }

            if (poster == null || poster.isEmpty()) {
                poster = fetchPosterUrlFromDocument(animeDoc);
            }

            if (poster == null || poster.isEmpty()) {

                Element animeAnchor = animeDoc.selectFirst(
                        "a[href*='/anime/'] img"
                );

                if (animeAnchor != null) {
                    poster = firstNonEmpty(
                            animeAnchor.absUrl("data-src"),
                            animeAnchor.absUrl("src")
                    );
                }
            }

            return new Show(
                    cleanTitle(title),
                    show.url,
                    poster == null ? "" : poster
            );

        } catch (Exception e) {

            Log.w(
                    "AniWorld",
                    "Anime-Seite konnte nicht für Poster ausgewertet werden: "
                            + show.url,
                    e
            );

            return show;
        }
    }

    private String fetchPosterUrlFromDocument(Document doc) {
        if (doc == null) {
            return "";
        }

        // Metadaten sind meist stabiler als CSS-Klassen des Website-Layouts.
        Element meta = doc.selectFirst(
                "meta[property=og:image], meta[name=twitter:image], meta[property=twitter:image]"
        );
        if (meta != null) {
            String metaUrl = resolveImageUrl(meta, meta.attr("content"));
            if (isUsablePosterUrl(metaUrl)) {
                return metaUrl;
            }
        }

        // Alte und mögliche neue Cover-/Poster-Container.
        Element cover = doc.selectFirst(
                ".seriesCoverBox, .seriesCover, .anime-cover, .anime-poster, " +
                ".cover, .poster, [class*=cover], [class*=poster], " +
                "img[itemprop=image], img[itemprop=thumbnail]"
        );
        String imageUrl = extractPosterUrl(cover);
        if (!imageUrl.isEmpty()) {
            return imageUrl;
        }

        // Letzter Fallback: strukturierte Daten und sämtliche Bilder,
        // aber keine beliebigen Icons/Logos.
        Element jsonLd = doc.selectFirst("script[type=application/ld+json]");
        if (jsonLd != null) {
            Matcher matcher = Pattern.compile(
                    "(?i)(?:image|thumbnailUrl)\\s*:\\s*([^,}]+)"
            ).matcher(jsonLd.data());
            if (matcher.find()) {
                String imageValue = matcher.group(1).trim();
                if (imageValue.length() >= 2
                        && imageValue.charAt(0) == 34
                        && imageValue.charAt(imageValue.length() - 1) == 34) {
                    imageValue = imageValue.substring(1, imageValue.length() - 1);
                }
                String jsonImage = resolveImageUrl(doc, imageValue);
                if (isUsablePosterUrl(jsonImage)) {
                    return jsonImage;
                }
            }
        }

        for (Element img : doc.select("main img, article img, [class*=anime] img, [class*=series] img")) {
            imageUrl = extractPosterUrl(img);
            if (!imageUrl.isEmpty()) {
                return imageUrl;
            }
        }

        return "";
    }

    /*
     * Sammelt Anime aus normalen Anime-Links und aus
     * Episoden-Links. Episoden werden auf ihren Anime
     * zurückgeführt und anschließend dedupliziert.
     */
    private List<Show> extractShowsFromDocument(
            Document doc,
            boolean includeEpisodes
    ) {

        List<Show> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // Zuerst direkte Anime-Links verarbeiten.
        Elements animeLinks = doc.select(
                "a[href*='/anime/']"
        );

        for (Element a : animeLinks) {
            String href = a.attr("href").trim();
            if (href.isEmpty()
                    || !isAnimeDetailUrl(href)) {
                continue;
            }
            String animeUrl = canonicalizeAniWorldUrl(a.absUrl("href"));

            if (animeUrl.isEmpty()) {
                animeUrl = resolveUrl(href);
            }

            if (animeUrl.isEmpty()) {
                continue;
            }

            String title = extractAnimeTitle(a);

            if (title.isEmpty()) {
                title = titleFromAnimeUrl(animeUrl);
            }

            String poster = extractPosterUrl(a);
            if (poster.isEmpty()) {
                Element posterContainer = a.parent();
                for (int depth = 0; depth < 2 && posterContainer != null; depth++) {
                    poster = extractPosterUrl(posterContainer);
                    if (!poster.isEmpty()) {
                        break;
                    }
                    posterContainer = posterContainer.parent();
                }
            }

            addShowIfNew(
                    result,
                    seen,
                    new Show(title, animeUrl, poster)
            );
        }

        if (!includeEpisodes) {
            return result;
        }

        /*
         * Neue Folgen und Benachrichtigungen können statt
         * Anime-Links direkte Episoden-Links enthalten.
         */
        Elements episodeLinks = doc.select(
                "a[href*='/episode/'], a[href*='/episode-']"
        );

        int checkedEpisodeLinks = 0;

        for (Element episodeLink : episodeLinks) {
            String episodeUrl = canonicalizeAniWorldUrl(episodeLink.absUrl("href"));

            if (episodeUrl.isEmpty()) {
                episodeUrl = resolveUrl(
                        episodeLink.attr("href")
                );
            }

            if (episodeUrl.isEmpty()) {
                continue;
            }

            // Neue-Folgen-Zeilen verlinken direkt auf die Episode. Der
            // Serien-Slug ist bereits im URL-Pfad; die Linkbeschriftung
            // enthält auf dieser Seite den Anime-Namen. So sparen wir
            // einen Detailseitenabruf pro Episodeneintrag.
            String derivedAnimeUrl = getAnimeUrlFromEpisodeUrl(episodeUrl);
            String linkTitle = extractAnimeTitle(episodeLink);
            Show anime = null;
            if (!derivedAnimeUrl.isEmpty()) {
                String animeTitle = !linkTitle.isEmpty()
                        && !isEpisodeNumberOnly(linkTitle)
                        ? linkTitle
                        : titleFromAnimeUrl(derivedAnimeUrl);
                anime = new Show(animeTitle, derivedAnimeUrl, "");
            } else {
                anime = findAnimeAroundEpisode(episodeLink, doc);
            }

            /*
             * Falls nur eine numerische Episoden-ID vorliegt,
             * muss die Episodenseite selbst untersucht werden.
             * Das wird auf 30 Links begrenzt, damit die Seite
             * nicht unnötig viele Einzelabrufe auslöst.
             */
            if (anime == null
                    && checkedEpisodeLinks < 30) {

                checkedEpisodeLinks++;

                try {

                    Document episodeDoc = Jsoup.connect(episodeUrl)
                            .cookies(getCookiesFor(episodeUrl))
                            .userAgent(
                                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                            )
                            .referrer(BASE + "/")
                            .timeout(10000)
                            .get();

                    Elements episodeAnimeLinks =
                            episodeDoc.select(
                                    "a[href*='/anime/']"
                            );

                    for (Element animeLink : episodeAnimeLinks) {

                        String animeUrl =
                                animeLink.absUrl("href");

                        if (animeUrl.isEmpty()
                                || !isAnimeDetailUrl(animeUrl)) {
                            continue;
                        }

                        String title =
                                extractAnimeTitle(animeLink);

                        if (title.isEmpty()) {
                            title = titleFromAnimeUrl(animeUrl);
                        }

                        anime = new Show(
                                title,
                                animeUrl,
                                extractPosterUrl(animeLink)
                        );

                        break;
                    }

                    // Falls die Episodenseite einen Anime-Pfad
                    // enthält, diesen ebenfalls verwenden.
                    if (anime == null) {

                        String derivedUrl =
                                getAnimeUrlFromEpisodeUrl(episodeUrl);

                        if (!derivedUrl.isEmpty()) {
                            anime = new Show(
                                    titleFromAnimeUrl(derivedUrl),
                                    derivedUrl,
                                    ""
                            );
                        }
                    }

                } catch (Exception e) {

                    Log.w(
                            "AniWorld",
                            "Anime-Zuordnung für Episode fehlgeschlagen: "
                                    + episodeUrl,
                            e
                    );
                }
            }

            if (anime == null) {
                logDebug(
                        "Kein Anime für Episoden-Link gefunden: "
                                + episodeUrl
                );
                continue;
            }

            addShowIfNew(result, seen, anime);
        }

        return result;
    }

    private void addShowIfNew(
            List<Show> result,
            Set<String> seen,
            Show show
    ) {

        if (show == null
                || show.url == null
                || show.url.isEmpty()) {
            return;
        }

        String key = show.url
                .replaceAll("/+$", "")
                .toLowerCase(Locale.ROOT);

        if (seen.contains(key)) {
            return;
        }

        seen.add(key);
        result.add(show);
    }

    // ---------------------------------------------------------
    // POSTER DOWNLOAD UND CACHE
    // ---------------------------------------------------------


    private File getPosterFile(String imageUrl) throws Exception {

        File posterDirectory = new File(
                getFilesDir(),
                "posters"
        );

        if (!posterDirectory.exists()
                && !posterDirectory.mkdirs()) {

            throw new Exception(
                    "Poster-Cache-Ordner konnte nicht erstellt werden"
            );
        }

        MessageDigest digest =
                MessageDigest.getInstance("SHA-256");

        byte[] hash = digest.digest(
                imageUrl.getBytes("UTF-8")
        );

        StringBuilder hex = new StringBuilder();

        for (byte b : hash) {
            hex.append(String.format("%02x", b));
        }

        return new File(
                posterDirectory,
                hex.toString() + ".img"
        );
    }

    private void cancelPosterBatch() {

        PosterBatch batch = activePosterBatch;

        if (batch == null || batch.cancelled || batch.persistentDownload) {
            return;
        }

        batch.cancelled = true;

        logInfo("Poster-Verarbeitung wird abgebrochen: " + batch.finished.get() + "/" + batch.total);

        // Alle noch wartenden und laufenden Aufgaben abbrechen.
        synchronized (batch.tasks) {
            for (Future<?> task : batch.tasks) {
                task.cancel(true);
            }
            batch.tasks.clear();
        }

        // Aktive Bild-Downloads sofort unterbrechen.
        synchronized (batch.connections) {
            for (HttpURLConnection connection : batch.connections) {
                try {
                    connection.disconnect();
                } catch (Exception ignored) {
                }
            }
            batch.connections.clear();
        }

        // Abgebrochene Aufgaben aus der Executor-Warteschlange entfernen.
        imageExecutor.purge();

        activePosterBatch = null;
    }

    private Bitmap decodePoster(File file) {

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;

        BitmapFactory.decodeFile(
                file.getAbsolutePath(),
                bounds
        );

        int reqWidth = dp(165);
        int reqHeight = dp(248);

        int sampleSize = 1;

        while (
                bounds.outWidth / (sampleSize * 2) >= reqWidth
                        && bounds.outHeight / (sampleSize * 2) >= reqHeight
        ) {
            sampleSize *= 2;
        }

        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;

        // Spart gegenüber ARGB_8888 ungefähr die Hälfte des Bitmap-RAMs.
        options.inPreferredConfig = Bitmap.Config.RGB_565;

        return BitmapFactory.decodeFile(
                file.getAbsolutePath(),
                options
        );
    }

    private void loadPoster(
            ImageView imageView,
            TextView placeholder,
            Show show,
            PosterBatch batch
    ) {
        if (imageView != null) {
            imageView.setTag(show.url);
        }

        synchronized (batch.tasks) {

            if (batch.cancelled) {
                return;
            }

            Future<?> task = imageExecutor.submit(() -> {

                Bitmap bitmap = null;
                String imageUrl = show.posterUrl;
                String imageUrlSource = imageUrl == null || imageUrl.isEmpty()
                        ? "URL-Cache"
                        : "Seiten-HTML";

                boolean downloaded = false;

                try {

                    if (batch.cancelled
                            || Thread.currentThread().isInterrupted()) {
                        return;
                    }

                    // 1. Gespeicherten Poster-Link verwenden.
                    if (imageUrl == null || imageUrl.isEmpty()) {
                        imageUrl = getCachedPosterUrl(show.url);
                    }
                    if (!isUsablePosterUrl(imageUrl)) {
                        if (imageUrl != null && !imageUrl.isEmpty()) {
                            logPoster("Ungültiger Poster-Link verworfen | Anime="
                                    + show.title + " | Quelle=" + imageUrlSource
                                    + " | URL=" + imageUrl);
                        }
                        imageUrl = "";
                    }

                    // 2. Nur wenn kein Link gespeichert ist,
                    // die Anime-Detailseite abrufen.
                    if (imageUrl == null || imageUrl.isEmpty()) {
                        imageUrlSource = "Anime-Detailseite";
                        logPoster("Suche Poster-Link auf Anime-Detailseite | Anime="
                                + show.title + " | Seite=" + show.url);
                        imageUrl = fetchPosterUrl(show);
                    }

                    if (batch.cancelled
                            || Thread.currentThread().isInterrupted()) {
                        return;
                    }

                    if (imageUrl == null || imageUrl.isEmpty()) {
                        batch.failed.incrementAndGet();
                        logPoster("Kein gültiger Kanalbild-Link gefunden | Anime="
                                + show.title + " | URL-Quelle=" + imageUrlSource);

                        Log.w(
                                "AniWorld",
                                "Kein Poster verfügbar: " + show.title
                        );

                        return;
                    }

                    show.posterUrl = imageUrl;
                    saveCachedPosterUrl(show.url, imageUrl);
                    logPoster("Poster-Link ausgewählt | Anime=" + show.title
                            + " | Quelle=" + imageUrlSource
                            + " | URL=" + imageUrl);

                    // 3. RAM-Cache prüfen.
                    bitmap = posterCache.get(imageUrl);

                    if (bitmap != null) {
                        batch.memoryHits.incrementAndGet();
                        logPoster("Poster geladen | Anime=" + show.title
                                + " | Bildquelle=RAM-Cache | URL=" + imageUrl);
                    }

                    // 4. Festplatten-Cache prüfen.
                    if (bitmap == null) {

                        File posterFile = getPosterFile(imageUrl);

                        if (posterFile.exists() && posterFile.length() > 0) {

                            bitmap = decodePoster(posterFile);

                            if (bitmap != null) {
                                batch.diskHits.incrementAndGet();
                                posterCache.put(imageUrl, bitmap);
                                logPoster("Poster geladen | Anime=" + show.title
                                        + " | Bildquelle=Datei-Cache | URL=" + imageUrl);
                            }
                        }
                    }

                    // 5. Poster herunterladen, falls nicht im Cache.
                    if (bitmap == null) {

                        if (batch.cancelled
                                || Thread.currentThread().isInterrupted()) {
                            return;
                        }

                        URL url = new URL(imageUrl);
                        logPoster("Lade Poster über Netzwerk-Link | Anime="
                                + show.title + " | URL=" + imageUrl);

                        HttpURLConnection connection =
                                (HttpURLConnection) url.openConnection();

                        synchronized (batch.connections) {

                            if (batch.cancelled) {
                                connection.disconnect();
                                return;
                            }

                            batch.connections.add(connection);
                        }

                        try {

                            connection.setConnectTimeout(5000);
                            connection.setReadTimeout(5000);
                            connection.setRequestMethod("GET");
                            connection.setRequestProperty(
                                    "User-Agent",
                                    "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                            );
                            connection.setRequestProperty(
                                    "Accept",
                                    "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"
                            );
                            connection.setRequestProperty(
                                    "Referer",
                                    show.url == null || show.url.isEmpty()
                                            ? BASE + "/"
                                            : show.url
                            );

                            connection.connect();

                            if (connection.getResponseCode()
                                    != HttpURLConnection.HTTP_OK) {
                                throw new IOException(
                                        "HTTP-Fehler: "
                                                + connection.getResponseCode()
                                );
                            }

                            File posterFile = getPosterFile(imageUrl);

                            File parent = posterFile.getParentFile();

                            if (parent != null && !parent.exists()) {
                                parent.mkdirs();
                            }

                            try (
                                    InputStream input =
                                            connection.getInputStream();

                                    FileOutputStream output =
                                            new FileOutputStream(posterFile)
                            ) {

                                byte[] buffer = new byte[8192];
                                int length;

                                while ((length = input.read(buffer)) != -1) {

                                    if (batch.cancelled
                                            || Thread.currentThread()
                                            .isInterrupted()) {
                                        return;
                                    }

                                    output.write(buffer, 0, length);
                                }

                                output.flush();
                            }

                            if (batch.cancelled
                                    || Thread.currentThread().isInterrupted()) {
                                return;
                            }

                            bitmap = decodePoster(posterFile);

                            if (bitmap != null) {
                                downloaded = true;
                                posterCache.put(imageUrl, bitmap);
                                logPoster("Poster geladen | Anime=" + show.title
                                        + " | Bildquelle=Netzwerk-Link | URL=" + imageUrl);
                            }

                        } finally {

                            synchronized (batch.connections) {
                                batch.connections.remove(connection);
                            }

                            connection.disconnect();
                        }
                    }

                    if (bitmap == null) {
                        batch.failed.incrementAndGet();

                        Log.w(
                                "AniWorld",
                                "Poster konnte nicht geladen werden: "
                                        + show.title
                        );

                        return;
                    }

                    // 6. Nur dann UI aktualisieren, wenn der Batch noch aktiv ist.
                    if (batch.cancelled
                            || Thread.currentThread().isInterrupted()) {
                        return;
                    }

                    Bitmap finalBitmap = bitmap;

                    if (imageView != null) {
                        mainHandler.post(() -> {
                            if (batch.cancelled) {
                                return;
                            }
                            Object tag = imageView.getTag();

                            if (tag != null && tag.equals(show.url)) {
                                imageView.setImageBitmap(finalBitmap);
                                imageView.setVisibility(View.VISIBLE);

                                if (placeholder != null) {
                                    placeholder.setVisibility(View.GONE);
                                }
                            }
                        });
                    }

                    if (downloaded) {
                        batch.downloaded.incrementAndGet();
                    }

                } catch (Exception e) {

                    if (!batch.cancelled) {

                        batch.failed.incrementAndGet();

                        Log.e(
                                "AniWorld",
                                "Poster-Fehler bei "
                                        + show.title + " | " + show.url,
                                e
                        );
                    }

                } finally {

                    if (!batch.cancelled) {
                        finishPosterTask(batch);
                    }
                }
            });

            batch.tasks.add(task);
        }
    }


    private void finishPosterTask(PosterBatch batch) {

        int finished = batch.finished.incrementAndGet();

        if (finished % 25 == 0 || finished == batch.total) {

            logInfo("Poster-Fortschritt: "
                    + finished + "/" + batch.total
                    + " | Neu heruntergeladen: "
                    + batch.downloaded.get()
                    + " | Festplatten-Cache: "
                    + batch.diskHits.get()
                    + " | RAM-Cache: "
                    + batch.memoryHits.get()
                    + " | Fehler: "
                    + batch.failed.get()
            );
        }

        if (finished == batch.total) {

            logInfo("Poster-Verarbeitung abgeschlossen: "
                    + finished + "/" + batch.total
                    + " | Neu: " + batch.downloaded.get()
                    + " | Festplatten-Cache: "
                    + batch.diskHits.get()
                    + " | RAM-Cache: "
                    + batch.memoryHits.get()
                    + " | Fehler: " + batch.failed.get()
            );

            if (batch.persistentDownload) {
                if (activePosterBatch == batch) {
                    activePosterBatch = null;
                }
                mainHandler.post(() -> Toast.makeText(
                        MainActivity.this,
                        "Poster-Download fertig. Fehler: "
                                + batch.failed.get(),
                        Toast.LENGTH_LONG
                ).show());
            }
        }
    }

    private void downloadAllPosters() {
        PosterBatch currentBatch = activePosterBatch;
        if (currentBatch != null
                && currentBatch.persistentDownload
                && !currentBatch.cancelled) {
            Toast.makeText(this, "Poster-Download läuft bereits.", Toast.LENGTH_SHORT).show();
            return;
        }

        Toast.makeText(
                this,
                "Lade Anime-Katalog für den Poster-Download …",
                Toast.LENGTH_SHORT
        ).show();

        io.execute(() -> {
            try {
                String catalogUrl = BASE + "/animes";
                Document doc = Jsoup.connect(catalogUrl)
                        .cookies(getCookiesFor(catalogUrl))
                        .userAgent(
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                        )
                        .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
                        .referrer(BASE + "/")
                        .timeout(30000)
                        .get();
                List<Show> shows = extractShowsFromDocument(doc, false);

                runOnUiThread(() -> {
                    if (shows.isEmpty()) {
                        Toast.makeText(
                                MainActivity.this,
                                "Im Anime-Katalog wurden keine Poster gefunden.",
                                Toast.LENGTH_LONG
                        ).show();
                        return;
                    }

                    cancelPosterBatch();
                    PosterBatch batch = new PosterBatch(shows.size());
                    batch.persistentDownload = true;
                    activePosterBatch = batch;
                    Toast.makeText(
                            MainActivity.this,
                            "Lade " + shows.size()
                                    + " Poster dauerhaft herunter …",
                            Toast.LENGTH_LONG
                    ).show();
                    for (Show show : shows) {
                        loadPoster(null, null, show, batch);
                    }
                });
            } catch (Exception e) {
                Log.e("AniWorld", "Poster-Katalog konnte nicht geladen werden", e);
                runOnUiThread(() -> Toast.makeText(
                        MainActivity.this,
                        "Poster-Katalog konnte nicht geladen werden.",
                        Toast.LENGTH_LONG
                ).show());
            }
        });
    }

    // ---------------------------------------------------------
    // KATALOG LADEN
    // ---------------------------------------------------------

    private void loadCatalog(
            String url,
            String title
    ) {
        cancelPosterBatch();
        currentUrl = url;
        currentTitle = title;

        sectionTitle.setText(title);

        showCatalog();

        catalog.removeAllViews();

        addMessage("Lade Inhalte …");

        if (url.contains("/animekalender")) {
            notificationRequestUrl = url;
            player.stopLoading();
            player.setVisibility(View.GONE);
            player.loadUrl(url);
            return;
        }
        notificationRequestUrl = null;

        io.execute(() -> {

            List<Show> result = new ArrayList<>();
            String error = null;

            try {

                Document doc = Jsoup.connect(url)
                        .cookies(getCookiesFor(url))
                        .userAgent(
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                        )
                        .header(
                                "Accept-Language",
                                "de-DE,de;q=0.9,en;q=0.8"
                        )
                        .referrer(BASE + "/")
                        .timeout(20000)
                        .get();

                result = extractShowsFromDocument(
                        doc,
                        url.contains("/neue-episoden")
                );

                if (result.isEmpty()) {
                    error = "Auf der Seite wurden keine Anime gefunden. "
                            + "Möglicherweise ist eine Anmeldung erforderlich "
                            + "oder die Seitenstruktur hat sich geändert.";
                }

            } catch (Exception e) {

                error = "AniWorld konnte nicht geladen werden: "
                        + e.getMessage();
            }

            final String err = error;
            final List<Show> data = result;

            runOnUiThread(() -> {

                catalog.removeAllViews();

                currentShows.clear();
                currentShows.addAll(data);

                if (err != null) {
                    pendingFirstAnimeFocus = false;
                    addMessage(err);
                } else {
                    renderShows(data);
                }
            });
        });
    }

    // ---------------------------------------------------------
    // SUCHE
    // ---------------------------------------------------------

    private void search(String query) {
        cancelPosterBatch();

        String searchQuery = normalizeSearch(query);

        if (searchQuery.isEmpty()) {
            loadCatalog(BASE + "/animes", "Alle Anime");
            return;
        }

        rememberSearch(query);
        closeSearch();
        level = 0;

        currentUrl = BASE + "/animes";
        currentTitle = "Suche: " + query;

        sectionTitle.setText(currentTitle);

        showCatalog();

        catalog.removeAllViews();

        addMessage("Lade vollständigen Anime-Katalog …");

        io.execute(() -> {

            List<Show> results = new ArrayList<>();
            String error = null;

            try {

                Document doc = Jsoup.connect(BASE + "/animes")
                        .cookies(getCookiesFor(BASE + "/animes"))
                        .userAgent(
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                        )
                        .header(
                                "Accept-Language",
                                "de-DE,de;q=0.9,en;q=0.8"
                        )
                        .referrer(BASE + "/")
                        .timeout(30000)
                        .get();

                // Alle Anime von der alphabetischen Übersichtsseite laden.
                List<Show> allShows =
                        extractShowsFromDocument(doc, false);

                logInfo(
                        "Anime im vollständigen Katalog gefunden: "
                                + allShows.size()
                );

                for (Show show : allShows) {

                    String normalizedName =
                            normalizeSearch(show.title);

                    if (normalizedName.contains(searchQuery)) {
                        results.add(show);
                    }
                }

                if (results.isEmpty()) {
                    error = "Keine Anime für \"" + query + "\" gefunden.";
                }

            } catch (Exception e) {

                Log.e("AniWorld", "Suche fehlgeschlagen", e);

                error = "Suche fehlgeschlagen: " + e.getMessage();
            }

            final String err = error;
            final List<Show> data = results;

            runOnUiThread(() -> {

                catalog.removeAllViews();

                currentShows.clear();
                currentShows.addAll(data);

                if (err != null) {
                    addMessage(err);
                } else {
                    renderShows(data);
                }
            });
        });
    }

    private String normalizeSearch(String text) {

        if (text == null) {
            return "";
        }

        return java.text.Normalizer.normalize(
                        text.toLowerCase(Locale.ROOT),
                        java.text.Normalizer.Form.NFD
                )
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9]", "");
    }

    // ---------------------------------------------------------
    // POSTER KATALOG
    // ---------------------------------------------------------

    private void renderShows(List<Show> shows) {

        if (shows == null || shows.isEmpty()) {
            pendingFirstAnimeFocus = false;
            addMessage("Keine Anime gefunden.");
            return;
        }

        // Eventuell noch laufende Poster der vorherigen Ansicht abbrechen.
        cancelPosterBatch();

        logInfo(
                "Katalog wird schrittweise aufgebaut: " + shows.size()
                        + " Anime"
        );

        HorizontalScrollView horizontalScroll =
                new HorizontalScrollView(this);

        horizontalScroll.setHorizontalScrollBarEnabled(false);
        horizontalScroll.setVerticalScrollBarEnabled(false);
        horizontalScroll.setFillViewport(false);
        horizontalScroll.setClipChildren(false);
        horizontalScroll.setClipToPadding(false);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        row.setPadding(dp(12), 0, 0, 0);
        row.setClipChildren(false);
        row.setClipToPadding(false);

        horizontalScroll.addView(row);
        catalog.addView(horizontalScroll);

        PosterBatch posterBatch = new PosterBatch(shows.size());
        activePosterBatch = posterBatch;

        // Beim Scrollen werden nur sichtbare und unmittelbar benachbarte
        // Karten zum Laden ihrer Poster freigegeben.
        horizontalScroll.getViewTreeObserver().addOnScrollChangedListener(
                () -> loadVisiblePosters(
                        horizontalScroll,
                        row,
                        posterBatch
                )
        );

        final int[] nextIndex = {0};
        final int cardsPerBatch = 8;

        Runnable renderNextBatch = new Runnable() {
            @Override
            public void run() {

                if (posterBatch.cancelled
                        || activePosterBatch != posterBatch
                        || isFinishing()
                        || isDestroyed()) {
                    return;
                }

                int end = Math.min(
                        nextIndex[0] + cardsPerBatch,
                        shows.size()
                );

                while (nextIndex[0] < end) {

                    Show show = shows.get(nextIndex[0]);
                    LinearLayout card = createShowCard(show, horizontalScroll);

                    row.addView(
                            card,
                            createShowCardLayoutParams()
                    );

                    nextIndex[0]++;
                }

                // Nach jeder kleinen Gruppe das Layout aktualisieren und
                // Poster für den aktuellen sichtbaren Bereich starten.
                horizontalScroll.post(() ->
                        loadVisiblePosters(
                                horizontalScroll,
                                row,
                                posterBatch
                        )
                );

                if (pendingFirstAnimeFocus
                        && isViewInsideNavigation(getCurrentFocus())
                        && row.getChildCount() > 0) {
                    pendingFirstAnimeFocus = false;
                    horizontalScroll.post(() -> {
                        if (isViewInsideNavigation(getCurrentFocus())
                                && row.getChildCount() > 0) {
                            row.getChildAt(0).requestFocus();
                        }
                    });
                }

                if (nextIndex[0] < shows.size()) {
                    mainHandler.postDelayed(this, 16);
                } else {
                    View endSpacer = new View(MainActivity.this);
                    row.addView(endSpacer, new LinearLayout.LayoutParams(
                            horizontalScroll.getWidth(), 1
                    ));
                    logInfo("Alle Anime-Karten erstellt: " + shows.size());
                }
            }
        };

        mainHandler.post(renderNextBatch);
    }

    private LinearLayout createShowCard(Show show, HorizontalScrollView horizontalScroll) {

        LinearLayout card = new LinearLayout(this);

        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.TOP);
        card.setFocusable(true);
        card.setClickable(true);
        card.setClipChildren(false);
        card.setClipToPadding(false);

        card.setBackground(
                round(
                        CARD_BACKGROUND,
                        0xFF333333,
                        8
                )
        );

        // Feste Posterfläche im Seitenverhältnis 2:3.
        FrameLayout posterFrame = new FrameLayout(this);

        posterFrame.setBackground(
                round(
                        0xFF252525,
                        0xFF333333,
                        8
                )
        );

        posterFrame.setClipToOutline(true);

        ImageView poster = new ImageView(this);
        poster.setScaleType(ImageView.ScaleType.CENTER_CROP);
        poster.setBackgroundColor(0xFF252525);
        poster.setFocusable(false);

        posterFrame.addView(
                poster,
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                )
        );

        // Platzhalter bleibt sichtbar, bis das Poster erfolgreich geladen ist.
        TextView placeholder = new TextView(this);

        String initial = show.title == null
                ? "?"
                : show.title.trim();

        if (initial.length() > 2) {
            initial = initial.substring(0, 2);
        }

        placeholder.setText(initial.toUpperCase(Locale.ROOT));
        placeholder.setTextColor(0xFF777777);
        placeholder.setTextSize(30);
        placeholder.setTypeface(null, Typeface.BOLD);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setBackground(
                round(0xFF252525, 0xFF333333, 8)
        );

        posterFrame.addView(
                placeholder,
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                )
        );

        LinearLayout.LayoutParams imageParams =
                new LinearLayout.LayoutParams(
                        dp(165),
                        dp(248)
                );

        card.addView(posterFrame, imageParams);

        // PosterCard wird am Card-Tag gespeichert und erst bei Bedarf geladen.
        card.setTag(new PosterCard(poster, placeholder, show));

        TextView title = new TextView(this);
        title.setText(show.title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(14);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.TOP | Gravity.START);
        title.setPadding(
                dp(6),
                dp(8),
                dp(6),
                dp(6)
        );
        title.setMaxLines(3);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);

        LinearLayout.LayoutParams titleParams =
                new LinearLayout.LayoutParams(
                        dp(165),
                        dp(76)
                );

        card.addView(title, titleParams);

        card.setOnFocusChangeListener((v, hasFocus) -> {

            if (hasFocus) {
                card.setBackground(
                        round(
                                0xFF292019,
                                ORANGE,
                                8
                        )
                );
                card.setScaleX(1.12f);
                card.setScaleY(1.12f);
                card.setElevation(dp(8));
                card.post(() -> horizontalScroll.smoothScrollTo(
                        Math.max(0, card.getLeft() - dp(12)),
                        horizontalScroll.getScrollY()
                ));

            } else {
                card.setBackground(
                        round(
                                CARD_BACKGROUND,
                                0xFF333333,
                                8
                        )
                );
                card.setScaleX(1.0f);
                card.setScaleY(1.0f);
            }
        });

        card.setOnClickListener(v -> openSeries(show));

        return card;
    }

    private LinearLayout.LayoutParams createShowCardLayoutParams() {

        LinearLayout.LayoutParams cardParams =
                new LinearLayout.LayoutParams(
                        dp(165),
                        dp(324)
                );

        cardParams.setMargins(
                0,
                dp(4),
                dp(18),
                dp(12)
        );

        return cardParams;
    }

    private void loadVisiblePosters(
            HorizontalScrollView horizontalScroll,
            LinearLayout row,
            PosterBatch posterBatch
    ) {

        if (posterBatch.cancelled
                || activePosterBatch != posterBatch
                || horizontalScroll.getWidth() <= 0) {
            return;
        }

        int scrollLeft = horizontalScroll.getScrollX();
        int viewportWidth = horizontalScroll.getWidth();
        int preloadDistance = Math.max(viewportWidth, dp(450));

        int visibleLeft = Math.max(0, scrollLeft - preloadDistance);
        int visibleRight = scrollLeft + viewportWidth + preloadDistance;

        for (int i = 0; i < row.getChildCount(); i++) {

            View child = row.getChildAt(i);

            if (child.getRight() < visibleLeft) {
                continue;
            }

            if (child.getLeft() > visibleRight) {
                break;
            }

            Object tag = child.getTag();

            if (!(tag instanceof PosterCard)) {
                continue;
            }

            PosterCard posterCard = (PosterCard) tag;

            if (posterCard.requested) {
                continue;
            }

            posterCard.requested = true;

            loadPoster(
                    posterCard.imageView,
                    posterCard.placeholder,
                    posterCard.show,
                    posterBatch
            );
        }
    }

    // ---------------------------------------------------------
    // STAFFELN
    // ---------------------------------------------------------

    private void openSeries(Show show) {
        cancelPosterBatch();

        selectedAnime = show;
        level = 1;
        sectionTitle.setText(show.title);
        catalog.removeAllViews();
        addMessage("Lade Staffeln …");
        focusSelectedNavigationButtonWithoutLoading();

        io.execute(() -> {

            List<Show> items = new ArrayList<>();
            String error = null;

            try {

                Document doc = Jsoup.connect(show.url)
                        .cookies(getCookiesFor(show.url))
                        .userAgent(
                                "Mozilla/5.0 (Linux; Android 10; Fire TV) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                        )
                        .timeout(18000)
                        .get();

                Elements seasons =
                        doc.select(
                                ".hosterSiteDirectNav a[href], " +
                                "a[data-season-pill][href], a[href*=/staffel], " +
                                "a[href*=/filme], a[href*=/season-]"
                        );

                for (Element a : seasons) {

                    String href = a.attr("href").trim();
                    String seasonPill = a.attr("data-season-pill").trim();
                    String title = a.attr("title").trim();

                    if (title.isEmpty()) {
                        title = a.text().trim();
                    }
                    if (title.isEmpty() && "0".equals(seasonPill)) {
                        title = "Filme";
                    }

                    String lowerHref =
                            href.toLowerCase(Locale.ROOT);

                    if (!lowerHref.contains("/filme")) {
                        Matcher seasonMatcher = Pattern.compile(
                                "(?i)/(?:staffel-|season-)(\\d+)"
                        ).matcher(href);
                        String seasonNumber = seasonPill;
                        if (seasonNumber.isEmpty() && seasonMatcher.find()) {
                            seasonNumber = seasonMatcher.group(1);
                        }
                        if (!seasonNumber.isEmpty()
                                && (title.isEmpty()
                                || title.matches("\\d+")
                                || title.matches("(?i)^Staffel\\s+\\d+$"))) {
                            title = "Staffel " + seasonNumber;
                        }
                    }

                    boolean seasonLink =
                            !seasonPill.isEmpty()
                                    || lowerHref.matches(".*?/staffel-\\d+/?(?:[?#].*)?$")
                                    || lowerHref.contains("/filme")
                                    || lowerHref.matches(".*?/season-\\d+/?(?:[?#].*)?$");

                    if (href.isEmpty() || !seasonLink || isEpisodeUrl(href)) {
                        continue;
                    }

                    if (title.isEmpty()) {
                        title = "Staffel";
                    }

                    String fullUrl = canonicalizeAniWorldUrl(a.absUrl("href"));

                    if (!fullUrl.isEmpty()
                            && !containsUrl(items, fullUrl)) {

                        items.add(
                                new Show(title, fullUrl)
                        );
                    }
                }

                /*
                 * Neue AniWorld-Seiten zeigen die erste Staffel teilweise
                 * direkt auf der Anime-Detailseite statt über einen separaten
                 * Staffel-Link. In diesem Fall dieselbe Seite als Staffel
                 * öffnen, damit die Episodenliste weiterhin funktioniert.
                 */
                if (items.isEmpty()) {
                    boolean hasEpisodes =
                            !doc.select("table.seasonEpisodesList").isEmpty()
                                    || !doc.select(
                                            "a[href*=/episode/], a[href*=/episode-]"
                                    ).isEmpty();

                    if (hasEpisodes) {
                        items.add(new Show("Staffel 1", show.url));
                    }
                }

                if (items.isEmpty()) {
                    error = "Auf dieser Anime-Seite wurden keine Staffeln gefunden.";
                }

            } catch (Exception e) {

                error = "Staffeln konnten nicht geladen werden: "
                        + e.getMessage();
            }

            final String err = error;
            final List<Show> data = items;

            runOnUiThread(() -> {

                catalog.removeAllViews();

                if (err != null) {

                    addMessage(err);

                    addAction(
                            "Anime-Seite im Player öffnen",
                            () -> openPlayer(show.url)
                    );

                } else {

                    renderSeasons(data);
                }
            });
        });
    }

    private void renderSeasons(List<Show> seasons) {

        level = 1;

        for (Show season : seasons) {

            if (season.title != null
                    && !season.title.contains("Episode")) {

                addAction(
                        season.title,
                        () -> loadEpisodes(season)
                );
            }
        }
    }

    // ---------------------------------------------------------
    // EPISODEN
    // ---------------------------------------------------------

    private void loadEpisodes(Show season) {
        cancelPosterBatch();

        selectedSeason = season;
        selectedEpisode = null;
        level = 2;
        sectionTitle.setText(season.title);
        catalog.removeAllViews();
        addMessage("Lade Episoden …");
        focusSelectedNavigationButtonWithoutLoading();

        io.execute(() -> {

            List<Show> episodes = new ArrayList<>();
            String error = null;

            try {

                // A detail page contains only numbered links for its episode
                // navigation. Always load the season route for the full list
                // (which carries one episode-row per episode).
                String episodeListUrl = season.url.replaceFirst(
                        "(?i)/episode-\\d+/?(?:[?#].*)?$", "");
                if (episodeListUrl.isEmpty()) episodeListUrl = season.url;
                Log.i("AniWorldEpisode", "Lade Episodenübersicht"
                        + " | übergeben=" + season.url
                        + " | verwendet=" + episodeListUrl);

                Document doc = Jsoup.connect(episodeListUrl)
                        .cookies(getCookiesFor(episodeListUrl))
                        .userAgent(
                                "Mozilla/5.0 (Linux; Android 10; Fire TV) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                        )
                        .timeout(18000)
                        .get();

                Elements links = new Elements();
                links.addAll(doc.select("a[href*=/episode/], a[href*=/episode-]"));
                // AniWorld's current layout navigates from clickable rows;
                // episode URLs are stored in the row's onclick attribute.
                links.addAll(doc.select("tr.episode-row[onclick], tr[data-href], tr[data-url]"));

                int selectedSeasonNumber = getSeasonNumberFromUrl(episodeListUrl);

                for (Element a : links) {

                    String href = extractEpisodeHref(a);
                    Element debugRow = findEpisodeRow(a);
                    String rowClasses = debugRow == null ? "<none>" : debugRow.className();
                    Element debugTitle = debugRow == null
                            ? null : debugRow.selectFirst(".episode-title-ger");
                    String titleAttr = debugTitle == null ? "" : debugTitle.attr("title");
                    String titleText = debugTitle == null ? "" : debugTitle.text();
                    boolean upcoming = isEpisodeUpcoming(a);
                    if (upcoming) {
                        Log.i("AniWorldEpisode", "Übersprungen: upcoming"
                                + " | Klasse=" + rowClasses + " | URL=" + href);
                    }
                    if (href.isEmpty() || !isEpisodeUrl(href) || upcoming) {
                        continue;
                    }

                    String fullUrl = canonicalizeAniWorldUrl(
                            href.startsWith("http") ? href : BASE + (href.startsWith("/") ? href : "/" + href)
                    );

                    if (fullUrl.isEmpty()
                            || (selectedSeasonNumber >= 0
                            && getEpisodeSeasonNumber(fullUrl) != selectedSeasonNumber)
                            || containsUrl(episodes, fullUrl)) {
                        continue;
                    }

                    logEpisodeRowHtml(a, fullUrl);

                    String title = resolveEpisodeTitle(
                            a, fullUrl, episodes.size() + 1
                    );

                    Show episode = new Show(title, fullUrl);
                    episode.seen = isEpisodeSeen(a);
                    Log.i("AniWorldEpisode", "Episode gelesen"
                            + " | Klasse=" + rowClasses
                            + " | title-Attribut=" + titleAttr
                            + " | title-Text=" + titleText
                            + " | Zeilentext=" + a.text().replaceAll("\\s+", " ").trim()
                            + " | Ergebnis=" + title
                            + " | Gesehen=" + episode.seen
                            + " | URL=" + fullUrl);

                    episodes.add(episode);
                }

                if (episodes.isEmpty()) {

                    Elements fallback =
                            doc.select("a[href*=/episode/], a[href*=/episode-]");

                    for (Element a : fallback) {
                        if (isEpisodeUpcoming(a)) continue;

                        String href = extractEpisodeHref(a);
                        String fullUrl = canonicalizeAniWorldUrl(
                                href.startsWith("http") ? href : BASE + (href.startsWith("/") ? href : "/" + href)
                        );

                        if (fullUrl.isEmpty()
                                || (selectedSeasonNumber >= 0
                                && getEpisodeSeasonNumber(fullUrl) != selectedSeasonNumber)
                                || containsUrl(episodes, fullUrl)) {
                            continue;
                        }

                        logEpisodeRowHtml(a, fullUrl);

                        String title = resolveEpisodeTitle(
                                a, fullUrl, episodes.size() + 1
                        );

                        Show episode = new Show(title, fullUrl);
                        episode.seen = isEpisodeSeen(a);
                        Log.i("AniWorldEpisode", "Episode gelesen (Fallback)"
                                + " | Klasse=" + (findEpisodeRow(a) == null
                                ? "<none>" : findEpisodeRow(a).className())
                                + " | Ergebnis=" + title
                                + " | Gesehen=" + episode.seen
                                + " | URL=" + fullUrl);

                        episodes.add(episode);
                    }
                }

                if (episodes.isEmpty()) {
                    error = "In dieser Staffel wurden keine veröffentlichten Episoden gefunden.";
                } else {
                    Collections.sort(episodes, (left, right) -> Integer.compare(
                            getEpisodeNumberFromUrl(left.url),
                            getEpisodeNumberFromUrl(right.url)));
                }

            } catch (Exception e) {

                error = "Episoden konnten nicht geladen werden: "
                        + e.getMessage();
            }

            final String err = error;
            final List<Show> data = episodes;

            runOnUiThread(() -> {

                catalog.removeAllViews();

                if (err != null) {

                    addMessage(err);

                } else {

                    for (Show episode : data) {

                        String label = episode.seen
                                ? "✓  " + episode.title
                                : episode.title;
                        Log.i("AniWorldEpisode", "Beschriftung angezeigt | " + label);

                        addAction(
                                label,
                                () -> openEpisode(episode)
                        );
                    }
                }
            });
        });
    }

    private int getSeasonNumberFromUrl(String url) {
        if (url == null) {
            return -1;
        }
        Matcher matcher = Pattern.compile(
                "(?i)/staffel-(\\d+)(?:/|$)"
        ).matcher(url);
        if (matcher.find()) {
            try {
                return Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return -1;
    }

    private int getEpisodeSeasonNumber(String url) {
        return getSeasonNumberFromUrl(url);
    }

    private int getEpisodeNumberFromUrl(String url) {
        if (url == null) return Integer.MAX_VALUE;
        Matcher matcher = Pattern.compile(
                "(?i)/episode-(\\d+)(?:[/?#]|$)|/episode/(\\d+)(?:[/?#]|$)"
        ).matcher(url);
        if (!matcher.find()) return Integer.MAX_VALUE;
        try {
            return Integer.parseInt(firstNonEmpty(matcher.group(1), matcher.group(2)));
        } catch (NumberFormatException ignored) {
            return Integer.MAX_VALUE;
        }
    }

    private String extractEpisodeTitle(
            Element item,
            int fallbackNumber
    ) {
        Element row = findEpisodeRow(item);
        Element scope = row != null ? row : item;

        // Modern AniWorld markup: read only the German-title element from
        // this episode's own row. Never search a table/container for a title.
        Element titleElement = scope.selectFirst(".episode-title-ger");
        String title = titleElement == null
                ? ""
                : cleanEpisodeTitle(firstNonEmpty(
                        titleElement.attr("title"), titleElement.text()));
        if (!title.isEmpty() && !isEpisodeNumberOnly(title)) return title;

        // Legacy layouts have separate title elements; keep the lookup scoped
        // to the same row and exclude the English episode-number label.
        titleElement = scope.selectFirst(
                ".episodeTitle, .episode-title, .episodeName, .episode-name, "
                        + ".episode-title-de, [class*=episodeTitle], [class*=episodeName]"
        );
        if (titleElement != null) {
            title = cleanEpisodeTitle(firstNonEmpty(
                    titleElement.attr("data-title"),
                    titleElement.attr("title"),
                    titleElement.text()));
            if (!title.isEmpty() && !isEpisodeNumberOnly(title)) return title;
        }

        // Older links sometimes carry the actual episode title as metadata.
        title = cleanEpisodeTitle(firstNonEmpty(
                item.attr("data-title"), item.attr("title"), item.attr("aria-label")));
        if (!title.isEmpty() && !isEpisodeNumberOnly(title)) return title;

        Element numberElement = scope.selectFirst(".episode-number-cell");
        String number = numberElement == null ? "" : numberElement.text().trim();
        if (number.isEmpty()) {
            Matcher matcher = Pattern.compile("(?i)/episode-(\\d+)|/episode/(\\d+)")
                    .matcher(extractEpisodeHref(item));
            if (matcher.find()) number = firstNonEmpty(matcher.group(1), matcher.group(2));
        }
        if (number.isEmpty()) number = String.valueOf(fallbackNumber);
        return "Episode " + number;
    }

    private String resolveEpisodeTitle(Element item, String episodeUrl, int fallbackNumber) {
        String title = extractEpisodeTitle(item, fallbackNumber);
        if (!isEpisodeNumberOnly(title)) {
            return formatEpisodeListTitle(item, episodeUrl, title, fallbackNumber);
        }

        // A season episode-row is already a complete list entry, even when
        // AniWorld has not assigned its German title yet. Keep "Episode N"
        // visible instead of blocking the entire list on a detail-page fetch.
        if (findEpisodeRow(item) != null) {
            Log.i("AniWorldEpisode", "Kein Episodentitel in episode-row; zeige Nummer"
                    + " | Titel=" + title + " | URL=" + episodeUrl);
            return formatEpisodeListTitle(item, episodeUrl, title, fallbackNumber);
        }

        // The episode navigation on a detail page contains only episode
        // numbers. Fetch that exact episode page and read its own heading.
        String pageTitle = fetchEpisodePageTitle(episodeUrl);
        return formatEpisodeListTitle(
                item, episodeUrl, pageTitle.isEmpty() ? title : pageTitle, fallbackNumber);
    }

    private String formatEpisodeListTitle(
            Element item,
            String episodeUrl,
            String title,
            int fallbackNumber
    ) {
        Element row = findEpisodeRow(item);
        Element numberElement = row == null ? null : row.selectFirst(".episode-number-cell");
        String number = numberElement == null ? "" : numberElement.text().trim();
        if (number.isEmpty()) {
            Matcher matcher = Pattern.compile("(?i)/episode-(\\d+)|/episode/(\\d+)")
                    .matcher(episodeUrl == null ? "" : episodeUrl);
            if (matcher.find()) number = firstNonEmpty(matcher.group(1), matcher.group(2));
        }
        if (number.isEmpty()) number = String.valueOf(fallbackNumber);

        String prefix = "Episode " + number;
        String cleanedTitle = cleanEpisodeTitle(title);
        Matcher alreadyPrefixed = Pattern.compile(
                "(?i)^(?:episode|folge)\\s*\\d+\\s*(?:[-–—:]\\s*(.*))?$")
                .matcher(cleanedTitle);
        if (alreadyPrefixed.matches()) {
            String suffix = cleanEpisodeTitle(alreadyPrefixed.group(1));
            return suffix.isEmpty() ? prefix : prefix + " – " + suffix;
        }
        if (cleanedTitle.isEmpty() || isEpisodeNumberOnly(cleanedTitle)) return prefix;
        return prefix + " – " + cleanedTitle;
    }

    private String fetchEpisodePageTitle(String episodeUrl) {
        try {
            Document episodeDoc = Jsoup.connect(episodeUrl)
                    .cookies(getCookiesFor(episodeUrl))
                    .userAgent("Mozilla/5.0 (Linux; Android 10; Fire TV) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                    .timeout(8000)
                    .get();
            Element titleElement = episodeDoc.selectFirst(".episode-title__main");
            if (titleElement == null) {
                Log.w("AniWorldEpisode", "Kein .episode-title__main gefunden | URL=" + episodeUrl);
                return "";
            }
            String title = cleanEpisodeTitle(firstNonEmpty(
                    titleElement.attr("title"), titleElement.text()));
            Element heading = titleElement.parent();
            Log.i("AniWorldEpisodeHtml", "Titel aus .episode-title__main"
                    + " | Ergebnis=" + title
                    + " | URL=" + episodeUrl
                    + "\n" + (heading == null ? titleElement.outerHtml() : heading.outerHtml()));
            return title;
        } catch (Exception e) {
            Log.w("AniWorldEpisode", "Episodentitel konnte nicht von der Episodenseite gelesen werden"
                    + " | URL=" + episodeUrl + " | Fehler=" + e.getMessage());
            return "";
        }
    }

    private String cleanEpisodeTitle(String value) {
        return value == null ? "" : value.replaceAll("\\s+", " ").trim();
    }

    private String extractEpisodeHref(Element item) {
        String href = item.attr("href").trim();
        if (!href.isEmpty()) return href;
        href = firstNonEmpty(item.attr("data-href"), item.attr("data-url"));
        if (!href.isEmpty()) return href;
        Matcher matcher = Pattern.compile(
                "(?i)window\\.location(?:\\.href)?\\s*=\\s*['\\\"]([^'\\\"]+)['\\\"]"
        ).matcher(item.attr("onclick"));
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    private boolean isEpisodeSeen(Element item) {
        Element candidate = item;
        for (int depth = 0; candidate != null && depth < 7; depth++, candidate = candidate.parent()) {
            if (hasSeenMarker(candidate)) return true;

            String classes = candidate.className().toLowerCase(Locale.ROOT);
            boolean episodeContainer = "tr".equalsIgnoreCase(candidate.tagName())
                    || classes.contains("episode")
                    || candidate.hasAttr("data-href")
                    || candidate.hasAttr("data-url");
            if (episodeContainer
                    && !candidate.select(".seen, .watched, .viewed, .is-seen, .is-watched, "
                    + "[data-seen=true], [data-watched=true], [aria-checked=true]").isEmpty()) {
                return true;
            }
            if (episodeContainer && containsSeenLabel(candidate)) return true;
        }
        return false;
    }

    private boolean isEpisodeUpcoming(Element item) {
        Element current = item;
        for (int depth = 0; current != null && depth < 10; depth++, current = current.parent()) {
            String classes = current.className().toLowerCase(Locale.ROOT);
            for (String token : classes.split("\\s+")) {
                if ("upcoming".equals(token)) return true;
            }

            for (String attribute : new String[]{"data-status", "data-state", "data-release-status"}) {
                if ("upcoming".equalsIgnoreCase(current.attr(attribute).trim())) return true;
            }

            // Once we reach this episode's own row, don't inspect surrounding
            // page containers that may carry unrelated classes.
            if ("tr".equalsIgnoreCase(current.tagName())
                    && hasClassToken(classes, "episode-row")) break;
        }
        return false;
    }

    private boolean hasClassToken(String classes, String expected) {
        for (String token : classes.split("\\s+")) {
            if (expected.equals(token)) return true;
        }
        return false;
    }

    private Element findEpisodeRow(Element item) {
        Element row = item;
        for (int depth = 0; row != null && depth < 8; depth++, row = row.parent()) {
            String classes = row.className().toLowerCase(Locale.ROOT);
            if ("tr".equalsIgnoreCase(row.tagName()) && classes.contains("episode-row")) {
                return row;
            }
        }
        return null;
    }

    private void logEpisodeRowHtml(Element item, String episodeUrl) {
        Element row = findEpisodeRow(item);
        String html = (row != null ? row : item).outerHtml();
        int chunkSize = 2000;
        int partCount = Math.max(1, (html.length() + chunkSize - 1) / chunkSize);
        for (int part = 0; part < partCount; part++) {
            int start = part * chunkSize;
            int end = Math.min(html.length(), start + chunkSize);
            Log.i("AniWorldEpisodeHtml", "URL=" + episodeUrl
                    + " | HTML-Teil=" + (part + 1) + "/" + partCount
                    + "\n" + html.substring(start, end));
        }
    }

    private boolean hasSeenMarker(Element element) {
        String classes = element.className().toLowerCase(Locale.ROOT);
        for (String token : classes.split("\\s+")) {
            if (token.equals("seen") || token.equals("watched") || token.equals("viewed")
                    || token.equals("is-seen") || token.equals("is-watched")
                    || token.endsWith("-seen") || token.endsWith("-watched")
                    || token.endsWith("-viewed")) return true;
        }
        for (String attr : new String[]{"data-seen", "data-watched", "data-viewed", "data-status", "aria-checked"}) {
            String value = element.attr(attr).trim();
            if ("true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value)
                    || "seen".equalsIgnoreCase(value) || "watched".equalsIgnoreCase(value)
                    || "viewed".equalsIgnoreCase(value)) return true;
        }
        return false;
    }

    private boolean containsSeenLabel(Element container) {
        for (Element marker : container.select("[aria-label], [title]")) {
            String label = (marker.attr("aria-label") + " " + marker.attr("title"))
                    .toLowerCase(Locale.ROOT);
            if (label.contains("gesehen") || label.contains("watched") || label.contains("seen")) {
                return true;
            }
        }
        return false;
    }

    private String firstNonEmpty(String... values) {

        for (String value : values) {

            if (value != null
                    && !value.trim().isEmpty()) {

                return value.trim();
            }
        }

        return "";
    }

    private boolean isEpisodeNumberOnly(String value) {

        if (value == null) {
            return true;
        }

        return value.trim().matches(
                "(?i)^(episode|folge)?\\s*\\d+(\\s*[./-]\\s*\\d+)?$"
        );
    }

    // ---------------------------------------------------------
    // HOSTER
    // ---------------------------------------------------------

    private void openEpisode(Show episode) {
        cancelPosterBatch();
        cancelEpisodeWatchTimer();

        currentEpisodeId = null;
        currentSeriesId = "";
        currentEpisodeSeasonNo = "";
        currentEpisodeNo = "";
        currentCsrfToken = "";
        currentEpisodeMarked = false;
        selectedEpisode = episode;

        level = 3;

        catalog.removeAllViews();

        sectionTitle.setText(episode.title);

        addMessage("Suche Video-Hoster …");
        focusSelectedNavigationButtonWithoutLoading();

        io.execute(() -> {

            List<StreamHoster> hosters = new ArrayList<>();

            String error = null;
            String parsedEpisodeId = "";

            try {

                String canonicalEpisodeUrl =
                        canonicalizeAniWorldUrl(episode.url);

                Document doc = Jsoup.connect(canonicalEpisodeUrl)
                        .cookies(getCookiesFor(canonicalEpisodeUrl))
                        .userAgent(
                                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120 Safari/537.36"
                        )
                        .header(
                                "Accept-Language",
                                "de-DE,de;q=0.9,en;q=0.8"
                        )
                        .referrer(BASE + "/")
                        .timeout(20000)
                        .get();

                Element playerMeta = doc.getElementById("player-meta");
                if (playerMeta != null) {
                    currentEpisodeId = firstNonEmpty(playerMeta.attr("data-episode-id"));
                    currentSeriesId = playerMeta.attr("data-series-id").trim();
                    currentEpisodeSeasonNo = playerMeta.attr("data-season-no").trim();
                    currentEpisodeNo = playerMeta.attr("data-episode-no").trim();
                }
                Element csrfElement = doc.selectFirst("meta[name=csrf-token]");
                currentCsrfToken = csrfElement != null ? csrfElement.attr("content").trim() : "";

                Element episodeTitleElement =
                        doc.selectFirst(
                                ".hosterSiteTitle[data-episode-id], " +
                                "[aria-current=page][data-episode-id], " +
                                ".active[data-episode-id]"
                        );

                parsedEpisodeId =
                        episodeTitleElement != null
                                ? episodeTitleElement
                                .attr("data-episode-id")
                                .trim()
                                : "";
                if (parsedEpisodeId.isEmpty()) parsedEpisodeId = currentEpisodeId;

                /*
                 * AniWorld V2 (Dezember 2026) liefert Hoster als Buttons:
                 * button[data-provider-name][data-play-url]. Das Sprachlabel
                 * ist genauer als die alte numerische data-lang-key-Kennung.
                 */
                Elements providerButtons = doc.select(
                        "button[data-provider-name][data-play-url]"
                );

                for (Element button : providerButtons) {
                    String hosterName = button.attr("data-provider-name").trim();
                    String target = button.attr("data-play-url").trim();
                    String languageLabel = button.attr("data-language-label").trim();
                    String languageKey = button.attr("data-language-id").trim();

                    String language = getHosterLanguageName(languageLabel, languageKey);
                    int priority = getHosterLanguagePriority(languageLabel, languageKey);

                    if (hosterName.isEmpty() || target.isEmpty() || priority >= 99) {
                        continue;
                    }

                    addParsedHoster(
                            hosters,
                            hosterName,
                            target,
                            canonicalEpisodeUrl,
                            language,
                            priority
                    );
                }

                Elements languageRows = doc.select(
                        ".hosterSiteVideo ul li[data-lang-key], li.episodeLink[data-lang-key]"
                );

                // Legacy-Markup nur als Fallback verwenden.
                if (hosters.isEmpty()) {
                for (Element li : languageRows) {

                    String languageKey =
                            li.attr("data-lang-key").trim();

                    String language;
                    int priority;

                    switch (languageKey) {

                        case "1":
                            language = "Deutsch";
                            priority = 1;
                            break;

                        case "3":
                            language = "Deutsch mit Untertiteln";
                            priority = 2;
                            break;

                        case "2":
                            language = "Englisch mit Untertiteln";
                            priority = 3;
                            break;

                        default:
                            language = "Weitere Sprache";
                            priority = 99;
                            break;
                    }

                    String target =
                            li.attr("data-link-target").trim();

                    Element link = li.selectFirst("a[href]");

                    if (target.isEmpty() && link != null) {
                        target = link.attr("href").trim();
                    }

                    if (target.isEmpty()) {
                        continue;
                    }

                    String hosterName = "";

                    Element heading = li.selectFirst("h4");

                    if (heading != null) {
                        hosterName = heading.text().trim();
                    }

                    if (hosterName.isEmpty() && link != null) {
                        hosterName = link.text().trim();
                    }

                    if (hosterName.isEmpty()) {
                        hosterName = li.text().trim();
                    }

                    if (hosterName.isEmpty()) {
                        hosterName = "Hoster";
                    }

                    String absoluteUrl = new URL(
                            new URL(episode.url),
                            target
                    ).toString();

                    boolean duplicate = false;

                    for (StreamHoster existing : hosters) {

                        if (existing.url.equals(absoluteUrl)) {
                            duplicate = true;
                            break;
                        }
                    }

                    if (!duplicate) {

                        hosters.add(
                                new StreamHoster(
                                        hosterName,
                                        absoluteUrl,
                                        language,
                                        priority
                                )
                        );
                    }
                }
                }

                if (hosters.isEmpty()) {

                    for (Element li : doc.select(
                            "li.episodeLink, li[data-link-target]"
                    )) {

                        String target =
                                li.attr("data-link-target").trim();

                        Element link = li.selectFirst("a[href]");

                        if (target.isEmpty() && link != null) {
                            target = link.attr("href").trim();
                        }

                        if (target.isEmpty()) {
                            continue;
                        }

                        String name = "";

                        Element heading = li.selectFirst("h4");

                        if (heading != null) {
                            name = heading.text().trim();
                        }

                        if (name.isEmpty() && link != null) {
                            name = link.text().trim();
                        }

                        if (name.isEmpty()) {
                            name = "Hoster";
                        }

                        String absoluteUrl = new URL(
                                new URL(episode.url),
                                target
                        ).toString();

                        boolean duplicate = false;

                        for (StreamHoster existing : hosters) {

                            if (existing.url.equals(absoluteUrl)) {
                                duplicate = true;
                                break;
                            }
                        }

                        if (!duplicate) {

                            hosters.add(
                                    new StreamHoster(
                                            name,
                                            absoluteUrl,
                                            "Sprache unbekannt",
                                            99
                                    )
                            );
                        }
                    }
                }

                filterAndSortHosters(hosters);

                if (hosters.isEmpty()) {
                    error = "Auf der Episodenseite wurden keine Hoster-Links gefunden.";
                }

            } catch (Exception e) {

                error = "Hoster konnten nicht geladen werden: "
                        + e.getMessage();
            }

            final String err = error;
            final List<StreamHoster> data = hosters;
            final String episodeId = parsedEpisodeId;

            runOnUiThread(() -> {

                catalog.removeAllViews();

                sectionTitle.setText(episode.title);

                currentEpisodeId = episodeId;
                currentEpisodeMarked = false;

                if (err != null) {

                    addMessage(err);

                    addAction(
                            "Episodenseite im Browser öffnen",
                            () -> openPlayer(episode.url)
                    );

                } else {

                    String currentLanguage = null;

                    for (StreamHoster hoster : data) {

                        if (!hoster.language.equals(currentLanguage)) {

                            currentLanguage = hoster.language;

                            addMessage(currentLanguage);
                        }

                        addAction(
                                hoster.title + "  ·  Abspielen",
                                () -> {
                                    io.execute(() -> {
                                        try {
                                            String resolvedUrl = resolveRedirect(hoster.url);

                                            runOnUiThread(() -> {
                                                if (resolvedUrl.toLowerCase(Locale.ROOT).contains("vidmoly")) {
                                                    startEpisodeWatchTimer();
                                                    openVidmolyPlayer(resolvedUrl);
                                                } else if (hoster.title != null
                                                        && hoster.title.trim().equalsIgnoreCase("VOE")) {
                                                    startEpisodeWatchTimer();
                                                    openVOEPlayer(resolvedUrl);
                                                } else if (resolvedUrl.toLowerCase(Locale.ROOT).contains("voe.sx")
                                                        || resolvedUrl.toLowerCase(Locale.ROOT).contains("voe.to")) {
                                                    startEpisodeWatchTimer();
                                                    openVOEPlayer(resolvedUrl);
                                                } else {
                                                    startEpisodeWatchTimer();
                                                    openPlayer(resolvedUrl);
                                                }
                                            });

                                        } catch (Exception e) {
                                            Log.e("AniWorld", "Redirect-Auflösung fehlgeschlagen", e);

                                            runOnUiThread(() -> {
                                                startEpisodeWatchTimer();
                                                openPlayer(hoster.url);
                                            });
                                        }
                                    });
                                }
                        );
                    }
                }
            });
        });
    }

    private String resolveRedirect(String url) {
        try {
            Connection.Response response = Jsoup.connect(url)
                    .cookies(getCookiesFor(url))
                    .userAgent("Mozilla/5.0 (Linux; Android 10; Android TV) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
                    .referrer(BASE + "/")
                    .timeout(20000)
                    .followRedirects(true)
                    .ignoreContentType(true)
                    .execute();
            Log.i("AniWorld", "Resolved Url: " + response.url().toString());

            return response.url().toString();
        } catch (IOException e) {
            return url;
        }
    }

    // ---------------------------------------------------------
    // VIDMOLY -> NATIVER MEDIA3-PLAYER
    // ---------------------------------------------------------

    private void openVidmolyPlayer(String embedUrl) {
        if (nativeResolveInProgress) {
            return;
        }

        nativeResolveInProgress = true;
        cancelPosterBatch();
        cancelEpisodeWatchTimer();
        addMessage("Lade Vidmoly-Stream …");

        io.execute(() -> {
            String streamUrl = null;
            String error = null;

            try {
                streamUrl = resolveVidmolyStream(embedUrl);
                if (streamUrl == null || streamUrl.isEmpty()) {
                    error = "In der Vidmoly-Seite wurde keine direkte Videoquelle gefunden.";
                }
            } catch (Exception e) {
                error = "Vidmoly konnte nicht aufgelöst werden: " + e.getMessage();
                Log.e("AniWorld", "Vidmoly-Auflösung fehlgeschlagen", e);
            }

            final String resolved = streamUrl;
            final String failure = error;

            runOnUiThread(() -> {
                nativeResolveInProgress = false;

                if (isFinishing() || isDestroyed()) {
                    return;
                }

                if (failure != null) {
                    addMessage(failure);
                    addMessage("Der Hoster hat möglicherweise seine Einbettung geändert oder liefert die Stream-Adresse erst per JavaScript nach.");
                    return;
                }

                try {
                    startNativePlayback(resolved, embedUrl);
                } catch (Exception e) {
                    Log.e("AniWorld", "Native Wiedergabe konnte nicht gestartet werden", e);
                    addMessage("Native Wiedergabe fehlgeschlagen: " + e.getMessage());
                }
            });
        });
    }

    private String resolveVidmolyStream(String embedUrl) throws Exception {
        String cookieHeader = CookieManager.getInstance().getCookie(embedUrl);

        org.jsoup.Connection connection = Jsoup.connect(embedUrl)
                .userAgent("Mozilla/5.0 (Linux; Android 10; Android TV) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
                .referrer(BASE + "/")
                .timeout(20000)
                .followRedirects(true);

        if (cookieHeader != null && !cookieHeader.isEmpty()) {
            connection.header("Cookie", cookieHeader);
        }

        Document document = connection.get();
        String html = document.html();

        // Vidmoly verwendet je nach Player-Version unterschiedliche Schreibweisen.
        // Wir akzeptieren nur echte Medien-URLs, keine Poster-/Thumbnail-Bilder.
        String[] patterns = {
                "(?is)(?:file|src)\\s*[:=]\\s*['\"](https?:[^'\"]+?\\.(?:m3u8|mp4|mpd)(?:\\?[^'\"]*)?)['\"]",
                "(?is)['\"]file['\"]\\s*:\\s*['\"](https?:[^'\"]+?\\.(?:m3u8|mp4|mpd)(?:\\?[^'\"]*)?)['\"]",
                "(?is)(https?:\\/\\/[^'\"\\s<>]+?\\.(?:m3u8|mp4|mpd)(?:\\?[^'\"\\s<>]*)?)"
        };

        for (String expression : patterns) {
            Matcher matcher = Pattern.compile(expression).matcher(html);
            if (matcher.find()) {
                String candidate = matcher.group(1)
                        .replace("\\/", "/")
                        .replace("&amp;", "&")
                        .replace("\\u0026", "&")
                        .trim();

                if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
                    return candidate;
                }
            }
        }

        // Zweiter Durchlauf: JSON-/JS-escaped URLs mit kodierten Slashes.
        Matcher escaped = Pattern.compile("(?is)(https?:\\\\/\\\\/[^'\"\\s<>]+?\\.(?:m3u8|mp4|mpd)(?:\\?[^'\"\\s<>]*)?)").matcher(html);
        if (escaped.find()) {
            String candidate = escaped.group(1).replace("\\/", "/").replace("&amp;", "&");
            if (candidate.startsWith("http://") || candidate.startsWith("https://")) {
                return candidate;
            }
        }

        return null;
    }

    // ---------------------------------------------------------
    // VOE -> NATIVER MEDIA3-PLAYER
    // ---------------------------------------------------------

    /*
     * VOE verwendet wechselnde Embed-Domains. Deshalb ist der
     * AniWorld-Hostername ("VOE") das zuverlässigste Erkennungsmerkmal.
     * Die bekannte Hauptdomain dient nur als zusätzlicher Fallback.
     */

    private void openVOEPlayer(String embedUrl) {
        if (nativeResolveInProgress) {
            return;
        }

        nativeResolveInProgress = true;
        cancelPosterBatch();
        cancelEpisodeWatchTimer();
        addMessage("Lade VOE-Stream …");

        io.execute(() -> {
            String streamUrl = null;
            String error = null;

            try {
                streamUrl = resolveVOEStream(embedUrl);
                if (streamUrl == null || streamUrl.isEmpty()) {
                    error = "In der VOE-Seite wurde keine direkte HLS- oder Videoquelle gefunden.";
                }
            } catch (Exception e) {
                error = "VOE konnte nicht aufgelöst werden: " + e.getMessage();
                Log.e("AniWorld", "VOE-Auflösung fehlgeschlagen", e);
            }

            final String resolved = streamUrl;
            final String failure = error;

            runOnUiThread(() -> {
                nativeResolveInProgress = false;

                if (isFinishing() || isDestroyed()) {
                    return;
                }

                if (failure != null) {
                    addMessage(failure);
                    addMessage("VOE kann seine Stream-Adresse geändert haben oder sie erst nach JavaScript-Ausführung bereitstellen.");
                    addAction("VOE in WebView öffnen", () -> openPlayer(embedUrl));
                    return;
                }

                try {
                    startNativePlayback(resolved, embedUrl);
                } catch (Exception e) {
                    Log.e("AniWorld", "Native VOE-Wiedergabe konnte nicht gestartet werden", e);
                    addMessage("Native VOE-Wiedergabe fehlgeschlagen: " + e.getMessage());
                    addAction("VOE in WebView öffnen", () -> openPlayer(embedUrl));
                }
            });
        });
    }

    private String documentTitle(String html) {
        return Jsoup.parse(html).title();
    }

    private String resolveVOEStream(String embedUrl) throws Exception {
        String currentUrl = resolveRedirect(embedUrl);
        String html = null;
        String finalVOEUrl = null;

        // JavaScript-Weiterleitungen von VOE manuell verfolgen
        for (int i = 0; i < 5; i++) {

            Log.i("AniWorld", "VOE lade: " + currentUrl);

            String cookieHeader = CookieManager.getInstance().getCookie(currentUrl);

            org.jsoup.Connection connection = Jsoup.connect(currentUrl)
                    .userAgent("Mozilla/5.0 (Linux; Android 10; Android TV) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "de-DE,de;q=0.9,en;q=0.8")
                    .referrer(BASE + "/")
                    .timeout(20000)
                    .followRedirects(true);

            if (cookieHeader != null && !cookieHeader.isEmpty()) {
                connection.header("Cookie", cookieHeader);
            }

            Connection.Response response = connection.execute();

            finalVOEUrl = response.url().toString();
            html = response.body();

            Log.i("AniWorld", "VOE HTTP Status: " + response.statusCode());
            Log.i("AniWorld", "VOE Final URL: " + finalVOEUrl);
            Log.i("AniWorld", "VOE Titel: " + Jsoup.parse(html).title());

            // JavaScript-Weiterleitung erkennen
            Matcher redirectMatcher = Pattern.compile(
                    "window\\.location\\.href\\s*=\\s*['\"]([^'\"]+)['\"]"
            ).matcher(html);

            if (redirectMatcher.find()) {
                String redirectUrl = redirectMatcher.group(1);

                if (redirectUrl.startsWith("http://")
                        || redirectUrl.startsWith("https://")) {

                    Log.i("AniWorld", "VOE JavaScript-Redirect: " + redirectUrl);
                    currentUrl = redirectUrl;
                    continue;
                }
            }

            // Keine weitere Weiterleitung gefunden
            break;
        }

        if (html == null) {
            throw new Exception("VOE-Seite konnte nicht geladen werden");
        }

        Log.i("AniWorld", "VOE endgültige Seite: " + finalVOEUrl);

        /*
         * Ab hier bleibt die bisherige Stream-Erkennung erhalten.
         */

        /*
         * VOE-Konfiguration aus den application/json-Scripten lesen.
         * Die eigentliche Stream-Adresse steckt in einem verschlüsselten
         * JSON-Array und darf nicht durch eine globale URL-Suche ersetzt werden.
         */
        Document voeDocument = Jsoup.parse(html);

        Elements configScripts = voeDocument.select(
                "script[type=application/json]"
        );

        Log.i("AniWorld", "VOE JSON-Konfigurationen gefunden: "
                + configScripts.size());

        for (Element script : configScripts) {
            String scriptContent = script.data();

            if (scriptContent == null || scriptContent.trim().isEmpty()) {
                scriptContent = script.html();
            }

            scriptContent = scriptContent.trim();

            try {
                // VOE liefert normalerweise ein JSON-Array,
                // dessen erstes Element der verschlüsselte String ist.
                org.json.JSONArray array =
                        new org.json.JSONArray(scriptContent);

                if (array.length() == 0 || !(array.opt(0) instanceof String)) {
                    continue;
                }

                String encoded = array.optString(0);

                JSONObject config = decodeVOEConfig(encoded);

                Log.i("AniWorld", "VOE-Konfiguration erfolgreich entschlüsselt");

                String streamUrl = extractVOEStreamFromConfig(
                        config,
                        finalVOEUrl
                );

                if (streamUrl != null && isSupportedNativeStream(streamUrl)) {
                    Log.i("AniWorld", "VOE-Stream aus Konfiguration gefunden: "
                            + streamUrl);
                    return streamUrl;
                }

                Log.w("AniWorld",
                        "VOE-Konfiguration enthält keine unterstützte Stream-Adresse");

            } catch (Exception e) {
                Log.w("AniWorld",
                        "VOE-Konfiguration konnte nicht entschlüsselt werden", e);
            }
        }

        Log.e("AniWorld",
                "Kein gültiger Stream in der VOE-Konfiguration gefunden.");

        return null;
    }

    /** Entschlüsselt exakt die von loader.a40897e.js verwendete Konfiguration. */
    private JSONObject decodeVOEConfig(String encoded) throws Exception {
        if (encoded == null || encoded.isEmpty()) {
            throw new IllegalArgumentException("Leere VOE-Konfiguration");
        }

        // Schritt 1: ROT13
        StringBuilder rot13 = new StringBuilder(encoded.length());
        for (int i = 0; i < encoded.length(); i++) {
            char c = encoded.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                c = (char) ((c - 'A' + 13) % 26 + 'A');
            } else if (c >= 'a' && c <= 'z') {
                c = (char) ((c - 'a' + 13) % 26 + 'a');
            }
            rot13.append(c);
        }

        // Schritt 2: die sieben Trenner durch '_' ersetzen; Schritt 3: '_' entfernen.
        String cleaned = rot13.toString()
                .replace("@$", "_")
                .replace("^^", "_")
                .replace("~@", "_")
                .replace("%?", "_")
                .replace("*~", "_")
                .replace("!!", "_")
                .replace("#&", "_")
                .replace("_", "");

        // Schritt 4: erstes atob(). atob liefert Byte-Zeichen, daher ISO-8859-1.
        byte[] firstBytes = android.util.Base64.decode(
                cleaned, android.util.Base64.DEFAULT);
        String first = new String(firstBytes, java.nio.charset.StandardCharsets.ISO_8859_1);

        // Schritt 5: jedes Zeichen um 3 reduzieren.
        StringBuilder shifted = new StringBuilder(first.length());
        for (int i = 0; i < first.length(); i++) {
            shifted.append((char) (first.charAt(i) - 3));
        }

        // Schritt 6: umdrehen; Schritt 7: zweites atob(); Schritt 8: JSON parsen.
        String reversed = shifted.reverse().toString();
        byte[] jsonBytes = android.util.Base64.decode(
                reversed, android.util.Base64.DEFAULT);
        String json = new String(jsonBytes, java.nio.charset.StandardCharsets.UTF_8);

        return new JSONObject(json);
    }

    private String extractVOEStreamFromConfig(JSONObject config, String pageUrl) {
        if (config == null) return null;

        // 1. Bevorzugt den HLS-Stream verwenden
        String source = normalizeVOEStreamUrl(
                config.optString("source", ""),
                pageUrl
        );

        if (isSupportedNativeStream(source)) {
            return source;
        }

        // 2. Fallback: MP4-Streams durchgehen
        org.json.JSONArray fallback = config.optJSONArray("fallback");

        if (fallback != null) {
            // Höhere Qualität zuerst
            for (int i = 0; i < fallback.length(); i++) {
                JSONObject item = fallback.optJSONObject(i);
                if (item == null) continue;

                String file = normalizeVOEStreamUrl(
                        item.optString("file", ""),
                        pageUrl
                );

                if (isSupportedNativeStream(file)) {
                    Log.i("AniWorld", "VOE Fallback gefunden: "
                            + item.optString("label", "unbekannt")
                            + " - " + file);

                    return file;
                }
            }
        }

        // 3. Zusätzliche mögliche Felder
        String primary = normalizeVOEStreamUrl(
                config.optString("file", ""),
                pageUrl
        );

        if (isSupportedNativeStream(primary)) {
            return primary;
        }

        return null;
    }

    private String normalizeVOEStreamUrl(String value, String embedUrl) {
        if (value == null) {
            return "";
        }

        String candidate = value.trim()
                .replace("\\/", "/")
                .replace("\\u0026", "&")
                .replace("\\x26", "&")
                .replace("&amp;", "&")
                .replace("\\u002F", "/")
                .replace("\\x2F", "/");

        if (candidate.startsWith("//")) {
            candidate = "https:" + candidate;
        }

        try {
            if (!candidate.startsWith("http://")
                    && !candidate.startsWith("https://")) {
                candidate = new URL(new URL(embedUrl), candidate).toString();
            }
        } catch (Exception ignored) {
            return "";
        }

        return candidate;
    }

    private boolean isSupportedNativeStream(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }

        String lower = url.toLowerCase(Locale.ROOT);
        return (lower.startsWith("http://") || lower.startsWith("https://"))
                && (lower.contains(".m3u8")
                || lower.contains(".mp4")
                || lower.contains(".mpd"));
    }

    @UnstableApi
    private void startNativePlayback(String streamUrl, String referer) {
        cancelEpisodeWatchTimer();

        if (nativePlayer != null) {
            nativePlayer.release();
            nativePlayer = null;
        }

        player.stopLoading();
        player.setVisibility(View.GONE);

        DefaultHttpDataSource.Factory dataSourceFactory =
                new DefaultHttpDataSource.Factory()
                        .setUserAgent("Mozilla/5.0 (Linux; Android 10; Android TV) AppleWebKit/537.36 Chrome/120 Safari/537.36")
                        .setConnectTimeoutMs(15000)
                        .setReadTimeoutMs(20000)
                        .setAllowCrossProtocolRedirects(true);

        Map<String, String> requestHeaders = new HashMap<>();
        requestHeaders.put("Referer", referer);
        try {
            URL embed = new URL(referer);
            requestHeaders.put("Origin", embed.getProtocol() + "://" + embed.getHost());
        } catch (Exception ignored) {
        }
        // Cookies nur für die tatsächliche Stream-Domain übernehmen.
        String cookies = CookieManager.getInstance().getCookie(streamUrl);
        if (cookies != null && !cookies.isEmpty()) {
            requestHeaders.put("Cookie", cookies);
        }
        dataSourceFactory.setDefaultRequestProperties(requestHeaders);

        MediaItem.Builder mediaItemBuilder = new MediaItem.Builder().setUri(streamUrl);
        String lower = streamUrl.toLowerCase(Locale.ROOT);
        if (lower.contains(".m3u8")) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
        } else if (lower.contains(".mpd")) {
            mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD);
        }
        MediaItem mediaItem = mediaItemBuilder.build();

        nativePlayer = new ExoPlayer.Builder(this).build();
        nativePlayerView.setPlayer(nativePlayer);
        nativePlayerView.setVisibility(View.VISIBLE);
        nativePlayerView.bringToFront();
        mainContent.setVisibility(View.GONE);

        nativePlayer.addListener(new androidx.media3.common.Player.Listener() {
            private boolean watchTimerStarted = false;

            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                if (isPlaying && !watchTimerStarted) {
                    watchTimerStarted = true;
                    startEpisodeWatchTimer();
                }
            }

            @Override
            public void onPlayerError(PlaybackException error) {
                cancelEpisodeWatchTimer();
                Log.e("AniWorld", "Media3-Wiedergabefehler: " + error.getErrorCodeName(), error);
                runOnUiThread(() -> {
                    if (nativePlayerView.getVisibility() == View.VISIBLE) {
                        Toast.makeText(MainActivity.this,
                                "Stream kann nicht abgespielt werden: " + error.getErrorCodeName(),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });

        MediaSource mediaSource = new DefaultMediaSourceFactory(dataSourceFactory)
                .createMediaSource(mediaItem);
        nativePlayer.setMediaSource(mediaSource);
        nativePlayer.prepare();
        nativePlayer.setPlayWhenReady(true);
        nativePlayerView.requestFocus();
    }

    private void releaseNativePlayer() {
        if (nativePlayer != null) {
            nativePlayerView.setPlayer(null);
            nativePlayer.release();
            nativePlayer = null;
        }
        nativePlayerView.setVisibility(View.GONE);
    }


    private int getHosterPriority(String title, String url) {
        String value = ((title == null ? "" : title) + " "
                + (url == null ? "" : url))
                .toLowerCase(Locale.ROOT);

        if (value.contains("voe")
                || value.contains("arianathankspecial")) {
            return 0;
        }

        if (value.contains("vidmoly")) {
            return 1;
        }

        if (value.contains("doodstream")
                || value.contains("dood.")) {
            return 2;
        }

        if (value.contains("filemoon")) {
            return 3;
        }

        return 99;
    }

    private String getHosterLanguageName(String label, String key) {
        String value = label == null ? "" : label.toLowerCase(Locale.ROOT);

        if (value.contains("deutsch") || value.contains("german") || value.startsWith("ger")) {
            return (value.contains("untertitel") || value.contains("sub"))
                    ? "Deutsch mit Untertiteln" : "Deutsch";
        }
        if (value.contains("englisch") || value.contains("english") || value.startsWith("eng")) {
            return (value.contains("untertitel") || value.contains("sub"))
                    ? "Englisch mit Untertiteln" : "Englisch";
        }

        switch (key == null ? "" : key.trim()) {
            case "1": return "Deutsch";
            case "3": return "Deutsch mit Untertiteln";
            case "2": return "Englisch mit Untertiteln";
            default: return "Weitere Sprache";
        }
    }

    private int getHosterLanguagePriority(String label, String key) {
        String language = getHosterLanguageName(label, key);
        if ("Deutsch".equals(language)) return 1;
        if ("Deutsch mit Untertiteln".equals(language)) return 2;
        if ("Englisch mit Untertiteln".equals(language)) return 3;
        return 99;
    }

    private void addParsedHoster(
            List<StreamHoster> hosters,
            String name,
            String target,
            String pageUrl,
            String language,
            int priority
    ) {
        try {
            String absoluteUrl = new URL(new URL(pageUrl), target).toString();
            for (StreamHoster existing : hosters) {
                if (existing.url.equals(absoluteUrl)) {
                    return;
                }
            }
            hosters.add(new StreamHoster(name, absoluteUrl, language, priority));
        } catch (Exception e) {
            Log.w("AniWorld", "Ungültiger Hoster-Link: " + target, e);
        }
    }

    private void filterAndSortHosters(List<StreamHoster> hosters) {
        // Nur die gewünschten vier Hoster behalten.
        java.util.Iterator<StreamHoster> iterator = hosters.iterator();

        while (iterator.hasNext()) {
            StreamHoster hoster = iterator.next();

            if (getHosterPriority(hoster.title, hoster.url) >= 99) {
                iterator.remove();
            }
        }

        // Erst nach Sprache, anschließend nach Hoster sortieren.
        hosters.sort((a, b) -> {
            int languageCompare = Integer.compare(
                    a.languagePriority,
                    b.languagePriority
            );

            if (languageCompare != 0) {
                return languageCompare;
            }

            return Integer.compare(
                    getHosterPriority(a.title, a.url),
                    getHosterPriority(b.title, b.url)
            );
        });
    }


    // ---------------------------------------------------------
    // WEBVIEW FULLSCREEN
    // ---------------------------------------------------------

    private class PlayerWebChromeClient extends WebChromeClient {

        @Override
        public void onShowCustomView(
                View view,
                CustomViewCallback callback
        ) {

            if (customView != null) {
                callback.onCustomViewHidden();
                return;
            }

            customView = view;
            customViewCallback = callback;

            FrameLayout content =
                    findViewById(android.R.id.content);

            content.addView(
                    customView,
                    new FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.MATCH_PARENT
                    )
            );

            player.setVisibility(View.GONE);

            hideSystemBars();
        }

        @Override
        public void onHideCustomView() {

            if (customView == null) {
                return;
            }

            FrameLayout content =
                    findViewById(android.R.id.content);

            content.removeView(customView);

            customView = null;

            player.setVisibility(View.VISIBLE);

            WebChromeClient.CustomViewCallback callback =
                    customViewCallback;

            customViewCallback = null;

            if (callback != null) {
                callback.onCustomViewHidden();
            }

            hideSystemBars();
        }

        @Override
        public boolean onCreateWindow(
                WebView view,
                boolean isDialog,
                boolean isUserGesture,
                Message resultMsg
        ) {

            logDebug("Pop-up blockiert");

            return false;
        }
    }

    private void dispatchEnterKey() {

        long downTime = SystemClock.uptimeMillis();

        KeyEvent downEvent = new KeyEvent(
                downTime,
                downTime,
                KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_ENTER,
                0
        );

        player.dispatchKeyEvent(downEvent);

        long upTime = SystemClock.uptimeMillis();

        KeyEvent upEvent = new KeyEvent(
                downTime,
                upTime,
                KeyEvent.ACTION_UP,
                KeyEvent.KEYCODE_ENTER,
                0
        );

        player.dispatchKeyEvent(upEvent);
    }

    // ---------------------------------------------------------
    // PLAYER ÖFFNEN / SCHLIESSEN
    // ---------------------------------------------------------

    private void openPlayer(String url) {

        cancelPosterBatch();
        releaseNativePlayer();

        mainContent.setVisibility(View.GONE);

        player.setVisibility(View.VISIBLE);

        player.bringToFront();

        player.onResume();

        player.loadUrl(url);
    }

    private boolean isAniWorldUrl(String url) {
        String baseHost = Uri.parse(BASE).getHost();
        String host = Uri.parse(url).getHost();

        if (baseHost == null || host == null) {
            return false;
        }

        String normalizedBaseHost = baseHost.toLowerCase(Locale.ROOT);
        String normalizedHost = host.toLowerCase(Locale.ROOT);

        return normalizedHost.equals(normalizedBaseHost)
                || normalizedHost.endsWith("." + normalizedBaseHost);
    }

    private void showCatalog() {

        cancelEpisodeWatchTimer();

        if (playerStartSequence != null) {

            watchHandler.removeCallbacks(playerStartSequence);

            playerStartSequence = null;
        }

        releaseNativePlayer();

        if (customView != null
                && playerChromeClient != null) {

            playerChromeClient.onHideCustomView();
        }

        player.evaluateJavascript(
                "(function() {" +
                        "document.querySelectorAll('video, audio').forEach(function(media) {" +
                        "try {" +
                        "media.pause();" +
                        "media.removeAttribute('src');" +
                        "media.querySelectorAll('source').forEach(function(source) {" +
                        "source.removeAttribute('src');" +
                        "});" +
                        "media.load();" +
                        "} catch(e) {}" +
                        "});" +
                        "})();",
                null
        );

        player.stopLoading();

        player.setVisibility(View.GONE);

        mainContent.setVisibility(View.VISIBLE);
    }

    // ---------------------------------------------------------
    // MELDUNGEN UND AKTIONEN
    // ---------------------------------------------------------

    private void addMessage(String message) {

        TextView t = new TextView(this);

        t.setText(message);
        t.setTextColor(0xFFAAAAAA);
        t.setTextSize(16);

        t.setPadding(
                dp(8),
                dp(20),
                dp(8),
                dp(20)
        );

        catalog.addView(t);
    }

    private void addAction(
            String label,
            Runnable action
    ) {

        Button b = new Button(this);

        b.setFocusable(true);

        b.setOnFocusChangeListener((v, hasFocus) -> {

            if (hasFocus) {

                v.setBackground(
                        round(
                                ORANGE,
                                ORANGE,
                                8
                        )
                );

            } else {

                v.setBackground(
                        round(
                                0xFF252525,
                                0xFF444444,
                                8
                        )
                );
            }
        });

        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);

        b.setGravity(
                Gravity.START | Gravity.CENTER_VERTICAL
        );

        b.setPadding(
                dp(18),
                0,
                dp(18),
                0
        );

        b.setBackground(
                round(
                        0xFF252525,
                        0xFF444444,
                        10
                )
        );

        b.setFocusable(true);

        b.setOnClickListener(v -> action.run());

        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        -1,
                        dp(54)
                );

        lp.setMargins(
                0,
                0,
                0,
                dp(9)
        );

        catalog.addView(b, lp);
    }

    // ---------------------------------------------------------
    // APP BEENDEN
    // ---------------------------------------------------------

    @Override
    protected void onDestroy() {

        cancelEpisodeWatchTimer();

        io.shutdownNow();
        updateExecutor.shutdownNow();
        cancelPosterBatch();
        imageExecutor.shutdownNow();

        if (playerStartSequence != null) {

            watchHandler.removeCallbacks(playerStartSequence);

            playerStartSequence = null;
        }

        releaseNativePlayer();
        player.destroy();

        super.onDestroy();
    }
}
