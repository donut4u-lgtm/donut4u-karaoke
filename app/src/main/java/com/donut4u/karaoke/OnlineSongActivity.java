
package com.donut4u.karaoke;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.MobileAds;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class OnlineSongActivity extends Activity {

    private static final int GREEN = Color.rgb(0, 220, 105);
    private static final int BG = Color.rgb(10, 12, 15);
    private static final int PANEL = Color.rgb(27, 32, 35);
    private static final int WHITE = Color.WHITE;
    private static final int MUTED = Color.LTGRAY;

    private static final String EXTRA_TV_MODE =
            "com.donut4u.karaoke.EXTRA_TV_MODE";

    private static final String DATABASE_URL =
            "https://donut4u-karaoke-39967-default-rtdb.asia-southeast1.firebasedatabase.app/";

    private static final String DEVICE_PREFS =
            "donut4u_device_session";

    private static final String DEVICE_ID_KEY =
            "installation_id";

    private static final String OFFLINE_SESSION_PREFS =
            "donut4u_verified_offline_session";

    private static final String OFFLINE_UID_KEY =
            "verified_uid";

    private static final String OFFLINE_DEVICE_KEY =
            "verified_device_id";

    private static final String CACHE_NAME =
            "donut4u_song_search_cache";

    private static final String FACEBOOK_URL =
            "https://www.facebook.com/share/17zkgf3o8j/";

    private static final String AD_UNIT_ID =
            "ca-app-pub-5625332026157890/2970292504";

    /*
     * YouTube requires an app identifier as the Referer when
     * its IFrame Player API is loaded inside an Android WebView.
     *
     * This is the reverse-DNS application identifier, not the
     * YouTube website domain.
     */
    private static final String YOUTUBE_APP_ORIGIN =
            "https://com.donut4u.karaoke";

    private static final String YOUTUBE_APP_BASE_URL =
            YOUTUBE_APP_ORIGIN + "/";

    private static final long CACHE_DURATION =
            24L * 60L * 60L * 1000L;

    private static final int REQUEST_STAGE12_MICROPHONE = 1201;

    private Stage3MicrophoneMonitor microphoneMonitor;

    private final Stage12PerformanceScorer performanceScorer =
            new Stage12PerformanceScorer();

    private Button microphoneButton;
    private TextView microphoneStatus;
    private TextView microphoneLevelText;
    private TextView microphoneScoreText;
    private TextView microphonePitchText;
    private TextView microphoneStreakText;
    private TextView microphoneRatingText;
    private View microphoneLevelFill;

    private boolean microphoneWasStoppedByLifecycle = false;

    private EditText searchBox;
    private Button searchButton;
    private Button phoneKeyboardButton;

    private TextView status;
    private LinearLayout resultsContainer;

    private View searchScreen;
    private FrameLayout playbackScreen;
    private FrameLayout playerHost;
    private WebView player;

    /*
     * This message is displayed while the YouTube IFrame API
     * initializes, and when YouTube reports a playback error.
     */
    private TextView playerMessage;

    private AdView adView;

    private boolean donationScreenVisible = false;
    private boolean playbackVisible = false;

    private final ExecutorService executor =
            Executors.newSingleThreadExecutor();

    private final Handler sessionHandler =
            new Handler(Looper.getMainLooper());

    private volatile boolean closing = false;

    private int searchGeneration = 0;

    private FirebaseAuth auth;

    private DatabaseReference sessionRef;
    private ValueEventListener sessionListener;

    private DatabaseReference connectionRef;
    private ValueEventListener connectionListener;

    private String installationId = "";

    private boolean sessionValid = false;
    private boolean signingOutForSessionChange = false;
    private boolean databaseConnected = false;
    private boolean offlineAccess = false;

    private Runnable pendingSessionMismatch;

    private Video currentPlayingVideo;

    private static class Video {
        String id;
        String title;
        String channel;
    }

    /*
     * JavaScript bridge used by the YouTube IFrame Player API.
     *
     * YouTube player states:
     *  1 = playing
     *  2 = paused
     *  0 = ended
     *
     * The bridge also receives player-ready and player-error
     * callbacks so a failed player does not remain a black screen.
     */
    private final class Stage1PlayerBridge {

        @JavascriptInterface
        public void onPlayerReady() {
            sessionHandler.post(() -> {
                if (closing || !playbackVisible) {
                    return;
                }

                showPlayerLoadingMessage(
                        "YouTube player ready. Loading video...",
                        false);
            });
        }

        @JavascriptInterface
        public void onPlayerError(int errorCode) {
            sessionHandler.post(() -> {
                if (closing
                        || !playbackVisible
                        || currentPlayingVideo == null) {
                    return;
                }

                showPlayerError(errorCode);
            });
        }

        @JavascriptInterface
        public void onPlayerStateChange(int state) {
            sessionHandler.post(() -> {
                if (closing
                        || !playbackVisible
                        || currentPlayingVideo == null) {
                    return;
                }

                if (state == 1) {
                    showPlayerLoadingMessage("", false);

                    publishPhoneTvState(
                            currentPlayingVideo,
                            "playing",
                            "play");

                } else if (state == 2) {
                    publishPhoneTvState(
                            currentPlayingVideo,
                            "paused",
                            "pause");

                } else if (state == 0) {
                    publishPhoneTvState(
                            currentPlayingVideo,
                            "stopped",
                            "ended");
                }
            });
        }
    }

    /*
     * OnlineSongActivity is a PHONE activity.
     *
     * Android TV has its own Stage4TvActivity. This prevents the
     * old Stage 1 search screen, phone keyboard panel, microphone
     * controls, Firebase login, and advertisements from appearing
     * as the TV interface.
     */
    private boolean isAndroidTv() {
        if (getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_TV_MODE, false)) {
            return true;
        }

        return getPackageManager().hasSystemFeature(
                PackageManager.FEATURE_LEANBACK);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        if (isAndroidTv()) {
            Intent tvIntent = new Intent(
                    OnlineSongActivity.this,
                    Stage4TvActivity.class);

            tvIntent.putExtra(EXTRA_TV_MODE, true);

            tvIntent.addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_CLEAR_TOP);

            startActivity(tvIntent);
            finish();
            return;
        }

        auth = FirebaseAuth.getInstance();

        FirebaseUser user = auth.getCurrentUser();

        if (user == null || !user.isEmailVerified()) {
            openAuthentication();
            return;
        }

        AppUpdateChecker.checkForUpdates(this);

        installationId = getInstallationId();

        showSessionLoadingScreen();

        listenForConnection(user);
    }

    private String getInstallationId() {
        SharedPreferences prefs = getSharedPreferences(
                DEVICE_PREFS, MODE_PRIVATE);

        String id = prefs.getString(DEVICE_ID_KEY, null);

        if (id == null || id.trim().isEmpty()) {
            id = UUID.randomUUID().toString();

            prefs.edit()
                    .putString(DEVICE_ID_KEY, id)
                    .apply();
        }

        return id;
    }

    private boolean hasSavedOfflineSession(FirebaseUser user) {
        if (user == null || installationId == null) {
            return false;
        }

        SharedPreferences prefs = getSharedPreferences(
                OFFLINE_SESSION_PREFS, MODE_PRIVATE);

        String savedUid = prefs.getString(OFFLINE_UID_KEY, "");
        String savedDevice = prefs.getString(OFFLINE_DEVICE_KEY, "");

        return user.getUid().equals(savedUid)
                && installationId.equals(savedDevice);
    }

    private void saveVerifiedOfflineSession(FirebaseUser user) {
        if (user == null || installationId == null) {
            return;
        }

        getSharedPreferences(
                OFFLINE_SESSION_PREFS, MODE_PRIVATE)
                .edit()
                .putString(OFFLINE_UID_KEY, user.getUid())
                .putString(OFFLINE_DEVICE_KEY, installationId)
                .apply();
    }

    private void clearSavedOfflineSession() {
        getSharedPreferences(
                OFFLINE_SESSION_PREFS, MODE_PRIVATE)
                .edit()
                .clear()
                .apply();
    }

    private void allowOfflineAccess(FirebaseUser user) {
        if (closing || isFinishing() || sessionValid) {
            return;
        }

        if (!hasSavedOfflineSession(user)) {
            showSessionError(
                    "Internet is unavailable and this phone has no previously verified offline session. Connect to the internet and retry.");
            return;
        }

        offlineAccess = true;
        sessionValid = true;

        buildSearchScreen();

        toast(
                "Offline mode: previously verified session. Connect to the internet to verify your account again.");
    }

    private void listenForConnection(FirebaseUser user) {
        connectionRef = FirebaseDatabase.getInstance(DATABASE_URL)
                .getReference(".info")
                .child("connected");

        connectionListener = new ValueEventListener() {
            @Override
            public void onDataChange(DataSnapshot snapshot) {
                if (closing || isFinishing()) {
                    return;
                }

                Boolean connected =
                        snapshot.getValue(Boolean.class);

                databaseConnected = Boolean.TRUE.equals(connected);

                if (databaseConnected) {
                    if (sessionListener == null) {
                        listenForActiveSession(user);
                    }
                } else {
                    if (sessionRef != null
                            && sessionListener != null) {

                        sessionRef.removeEventListener(
                                sessionListener);

                        sessionListener = null;
                    }

                    if (!sessionValid) {
                        allowOfflineAccess(user);
                    }
                    // A Firebase Realtime Database disconnect does not prove
                    // that the device has lost internet access. Keep a session
                    // that was already verified online usable for YouTube.

                }
            }

            @Override
            public void onCancelled(DatabaseError error) {
                if (closing || isFinishing()) {
                    return;
                }

                if (!sessionValid) {
                    allowOfflineAccess(user);
                }
            }
        };

        connectionRef.addValueEventListener(connectionListener);
    }

    private void showSessionLoadingScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));
        root.setBackgroundColor(BG);

        TextView heading = new TextView(this);
        heading.setText("DONUT4U KARAOKE");
        heading.setTextColor(GREEN);
        heading.setTextSize(24);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        root.addView(heading, fullWidthWrap());

        TextView message = new TextView(this);
        message.setText("Checking your active phone session...");
        message.setTextColor(WHITE);
        message.setTextSize(15);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, dp(16), 0, dp(16));
        root.addView(message, fullWidthWrap());

        setContentView(root);
    }

    private void showSessionError(String messageText) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));
        root.setBackgroundColor(BG);

        TextView heading = new TextView(this);
        heading.setText("SESSION CHECK FAILED");
        heading.setTextColor(GREEN);
        heading.setTextSize(21);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        root.addView(heading, fullWidthWrap());

        TextView message = new TextView(this);
        message.setText(messageText);
        message.setTextColor(WHITE);
        message.setTextSize(14);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, dp(16), 0, dp(16));
        root.addView(message, fullWidthWrap());

        Button retryButton = makeButton("RETRY SESSION CHECK");

        LinearLayout.LayoutParams retryParams = fullWidth(dp(50));
        retryParams.topMargin = dp(8);
        root.addView(retryButton, retryParams);

        retryButton.setOnClickListener(v -> {
            FirebaseUser user = auth.getCurrentUser();

            if (user == null || !user.isEmailVerified()) {
                openAuthentication();
                return;
            }

            if (sessionRef != null && sessionListener != null) {
                sessionRef.removeEventListener(sessionListener);
                sessionListener = null;
            }

            sessionValid = false;
            offlineAccess = false;

            showSessionLoadingScreen();

            listenForConnection(user);
        });

        Button signOutButton = makeButton("SIGN OUT");

        LinearLayout.LayoutParams signOutParams =
                fullWidth(dp(50));

        signOutParams.topMargin = dp(10);
        root.addView(signOutButton, signOutParams);

        signOutButton.setOnClickListener(
                v -> signOutAndSwitchAccount());

        setContentView(root);
    }

    private void listenForActiveSession(FirebaseUser user) {
        if (closing || isFinishing() || !databaseConnected) {
            return;
        }

        if (sessionRef != null && sessionListener != null) {
            sessionRef.removeEventListener(sessionListener);
            sessionListener = null;
        }

        sessionRef = FirebaseDatabase.getInstance(DATABASE_URL)
                .getReference("activeSessions")
                .child(user.getUid());

        sessionListener = new ValueEventListener() {
            @Override
            public void onDataChange(DataSnapshot snapshot) {
                if (closing || isFinishing()) {
                    return;
                }

                String activeId = snapshot.child("sessionId")
                        .getValue(String.class);

                if (activeId == null
                        || activeId.trim().isEmpty()
                        || !installationId.equals(activeId)) {

                    scheduleSessionMismatch(
                            activeId == null
                                    || activeId.trim().isEmpty()
                                    ? "Your active session could not be found. Please sign in again."
                                    : "Your account was signed in on another phone. Please sign in again."
                    );

                    return;
                }

                cancelPendingSessionMismatch();

                offlineAccess = false;
                sessionValid = true;

                saveVerifiedOfflineSession(user);

                if (searchScreen == null) {
                    buildSearchScreen();

                    String initialQuery =
                            getIntent().getStringExtra("search_query");

                    if (initialQuery != null
                            && !initialQuery.trim().isEmpty()) {

                        searchBox.setText(initialQuery);
                        searchVideos();
                    }
                }
            }

            @Override
            public void onCancelled(DatabaseError error) {
                if (closing || isFinishing()) {
                    return;
                }

                if (!sessionValid) {
                    allowOfflineAccess(user);
                } else {
                    toast(
                            "Live session verification was interrupted. Your previously verified offline session remains available.");
                }
            }
        };

        sessionRef.addValueEventListener(sessionListener);
    }

    private void scheduleSessionMismatch(String message) {
        cancelPendingSessionMismatch();

        pendingSessionMismatch = () -> {
            pendingSessionMismatch = null;

            if (closing || isFinishing() || !databaseConnected) {
                return;
            }

            handleSessionLost(message);
        };

        sessionHandler.postDelayed(
                pendingSessionMismatch, 3000);
    }

    private void cancelPendingSessionMismatch() {
        if (pendingSessionMismatch != null) {
            sessionHandler.removeCallbacks(
                    pendingSessionMismatch);

            pendingSessionMismatch = null;
        }
    }

    private void handleSessionLost(String messageText) {
        if (signingOutForSessionChange || closing) {
            return;
        }

        signingOutForSessionChange = true;
        sessionValid = false;
        offlineAccess = false;

        cancelPendingSessionMismatch();

        destroyPlayer();

        if (sessionRef != null && sessionListener != null) {
            sessionRef.removeEventListener(sessionListener);
            sessionListener = null;
        }

        if (connectionRef != null && connectionListener != null) {
            connectionRef.removeEventListener(connectionListener);
            connectionListener = null;
        }

        clearSavedOfflineSession();

        if (auth != null) {
            auth.signOut();
        }

        Toast.makeText(
                getApplicationContext(),
                messageText,
                Toast.LENGTH_LONG
        ).show();

        Intent intent = new Intent(this, AuthActivity.class);

        intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TASK);

        startActivity(intent);
        finish();
    }

    private void openAuthentication() {
        Intent intent = new Intent(this, AuthActivity.class);

        intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TASK);

        startActivity(intent);
        finish();
    }

    private void signOutAndSwitchAccount() {
        if (auth == null) {
            auth = FirebaseAuth.getInstance();
        }

        sessionValid = false;
        offlineAccess = false;
        signingOutForSessionChange = true;

        cancelPendingSessionMismatch();

        if (sessionRef != null && sessionListener != null) {
            sessionRef.removeEventListener(sessionListener);
            sessionListener = null;
        }

        if (connectionRef != null && connectionListener != null) {
            connectionRef.removeEventListener(connectionListener);
            connectionListener = null;
        }

        destroyPlayer();

        clearSavedOfflineSession();

        auth.signOut();

        Intent intent = new Intent(this, AuthActivity.class);

        intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TASK);

        startActivity(intent);
        finish();
    }

    private void openFacebookFeedback() {
        try {
            startActivity(new Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(FACEBOOK_URL)));

        } catch (Exception e) {
            toast("Unable to open Facebook. Please try again.");
        }
    }

    private void buildSearchScreen() {
        ScrollView outer = new ScrollView(this);
        outer.setFillViewport(true);
        outer.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(20));
        outer.addView(root);

        TextView heading = new TextView(this);
        heading.setText("🎤 STAGE 1 - YOUTUBE KARAOKE");
        heading.setTextColor(GREEN);
        heading.setTextSize(24);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(8), 0, dp(8));
        root.addView(heading, fullWidthWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText("YOUR SONG. YOUR STAGE.");
        subtitle.setTextColor(MUTED);
        subtitle.setTextSize(12);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLetterSpacing(0.12f);
        subtitle.setPadding(0, 0, 0, dp(20));
        root.addView(subtitle, fullWidthWrap());

        phoneKeyboardButton =
                makeButton("CONNECT TO TV");

        LinearLayout.LayoutParams phoneKeyboardParams =
                fullWidth(dp(50));

        phoneKeyboardParams.bottomMargin = dp(10);
        root.addView(phoneKeyboardButton, phoneKeyboardParams);

        phoneKeyboardButton.setOnClickListener(v -> {
            if (!sessionValid || closing) {
                toast("Please wait while your session is checked.");
                return;
            }

            startActivity(new Intent(
                    OnlineSongActivity.this,
                    PhoneRemoteActivity.class));
        });

        searchBox = new EditText(this);
        searchBox.setSingleLine(true);
        searchBox.setHint("Song title or artist");
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchBox.setFocusable(true);
        searchBox.setFocusableInTouchMode(true);
        searchBox.setShowSoftInputOnFocus(true);

        styleEdit(searchBox);

        searchBox.setOnClickListener(v -> showSearchKeyboard());

        searchBox.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                searchBox.postDelayed(
                        this::showSearchKeyboard, 150);
            }
        });

        root.addView(searchBox, fullWidth(dp(56)));

        searchButton = makeButton("FIND MY SONG");

        LinearLayout.LayoutParams searchParams =
                fullWidth(dp(52));

        searchParams.topMargin = dp(10);
        root.addView(searchButton, searchParams);

        searchButton.setOnClickListener(v -> searchVideos());

        LinearLayout donationCard = new LinearLayout(this);
        donationCard.setOrientation(LinearLayout.HORIZONTAL);
        donationCard.setGravity(Gravity.CENTER_VERTICAL);
        donationCard.setPadding(dp(12), dp(8), dp(8), dp(8));
        donationCard.setBackground(round(PANEL, dp(12)));

        LinearLayout.LayoutParams donationCardParams =
                fullWidthWrap();

        donationCardParams.topMargin = dp(14);
        root.addView(donationCard, donationCardParams);

        LinearLayout donationTextContainer =
                new LinearLayout(this);

        donationTextContainer.setOrientation(
                LinearLayout.VERTICAL);

        donationCard.addView(
                donationTextContainer,
                new LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f));

        TextView donationTitle = new TextView(this);
        donationTitle.setText("SUPPORT DONUT4U KARAOKE");
        donationTitle.setTextColor(GREEN);
        donationTitle.setTextSize(12);
        donationTitle.setTypeface(null, Typeface.BOLD);

        donationTextContainer.addView(
                donationTitle, fullWidthWrap());

        TextView donationSubtitle = new TextView(this);
        donationSubtitle.setText(
                "Help keep it running and growing!");

        donationSubtitle.setTextColor(MUTED);
        donationSubtitle.setTextSize(10);
        donationSubtitle.setPadding(0, dp(3), 0, 0);

        donationTextContainer.addView(
                donationSubtitle, fullWidthWrap());

        Button donateNowButton = makeButton("DONATE NOW");
        donateNowButton.setTextSize(11);
        donateNowButton.setPadding(dp(8), 0, dp(8), 0);

        LinearLayout.LayoutParams donateButtonParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(42));

        donateButtonParams.leftMargin = dp(8);
        donationCard.addView(
                donateNowButton, donateButtonParams);

        donateNowButton.setOnClickListener(
                v -> showDonationScreen());

        Button studioButton =
                makeButton("🎤 KARAOKE STUDIO — PAGE 2");

        LinearLayout.LayoutParams studioParams =
                fullWidth(dp(50));

        studioParams.topMargin = dp(12);
        root.addView(studioButton, studioParams);

        studioButton.setOnClickListener(v -> {
            if (!sessionValid || closing) {
                toast("Please wait while your session is checked.");
                return;
            }

            Intent intent = new Intent(
                    OnlineSongActivity.this,
                    KaraokeStudioActivity.class);

            startActivity(intent);
        });

        Button stage3Button =
                makeButton("🎤 STAGE 3 — SONGBOOK");

        LinearLayout.LayoutParams stage3Params =
                fullWidth(dp(50));

        stage3Params.topMargin = dp(10);
        root.addView(stage3Button, stage3Params);

        stage3Button.setOnClickListener(v -> {
            if (!sessionValid || closing) {
                toast("Please wait while your session is checked.");
                return;
            }

            Intent intent = new Intent(
                    OnlineSongActivity.this,
                    Stage3SongbookActivity.class);

            startActivity(intent);
        });

        Button switchAccountButton =
                makeButton("LOG OUT / SWITCH ACCOUNT");

        LinearLayout.LayoutParams switchParams =
                fullWidth(dp(50));

        switchParams.topMargin = dp(10);
        root.addView(switchAccountButton, switchParams);

        switchAccountButton.setOnClickListener(
                v -> signOutAndSwitchAccount());

        Button feedbackButton =
                makeButton("💬 QUESTIONS & SUGGESTIONS");

        LinearLayout.LayoutParams feedbackParams =
                fullWidth(dp(50));

        feedbackParams.topMargin = dp(10);
        root.addView(feedbackButton, feedbackParams);

        feedbackButton.setOnClickListener(
                v -> openFacebookFeedback());

        status = new TextView(this);

        status.setText(offlineAccess
                ? "Offline mode: saved songs and local features may be available."
                : "Search for a song to see karaoke videos.");

        status.setTextColor(MUTED);
        status.setTextSize(14);
        status.setPadding(0, dp(16), 0, dp(12));

        root.addView(status, fullWidthWrap());

        resultsContainer = new LinearLayout(this);
        resultsContainer.setOrientation(
                LinearLayout.VERTICAL);

        root.addView(resultsContainer, fullWidthWrap());

        LinearLayout pageLayout = new LinearLayout(this);
        pageLayout.setOrientation(LinearLayout.VERTICAL);
        pageLayout.setBackgroundColor(BG);

        pageLayout.addView(
                outer,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f));

        addAdMobBanner(pageLayout);

        searchScreen = pageLayout;
        setContentView(searchScreen);

        searchBox.setOnEditorActionListener(
                (view, actionId, event) -> {

                    if (actionId == EditorInfo.IME_ACTION_SEARCH
                            || (event != null
                            && event.getAction()
                            == KeyEvent.ACTION_UP
                            && (event.getKeyCode()
                            == KeyEvent.KEYCODE_ENTER
                            || event.getKeyCode()
                            == KeyEvent.KEYCODE_NUMPAD_ENTER))) {

                        searchVideos();
                        return true;
                    }

                    return false;
                });

        searchBox.requestFocus();
    }

    private void showSearchKeyboard() {
        if (searchBox == null || closing) {
            return;
        }

        searchBox.requestFocus();

        InputMethodManager keyboard =
                (InputMethodManager) getSystemService(
                        Context.INPUT_METHOD_SERVICE);

        if (keyboard != null) {
            searchBox.post(() ->
                    keyboard.showSoftInput(
                            searchBox,
                            InputMethodManager.SHOW_IMPLICIT));
        }
    }

    private void addAdMobBanner(LinearLayout parent) {
        try {
            MobileAds.initialize(
                    this,
                    initializationStatus -> {});

            AdView view = new AdView(this);
            adView = view;

            adView.setAdUnitId(AD_UNIT_ID);
            adView.setAdSize(AdSize.BANNER);

            LinearLayout.LayoutParams params =
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);

            params.gravity = Gravity.CENTER_HORIZONTAL;

            parent.addView(adView, params);

            adView.loadAd(
                    new AdRequest.Builder().build());

        } catch (Exception e) {
            if (adView != null) {
                adView.destroy();
                adView = null;
            }
        }
    }

    private void showDonationScreen() {
        if (!sessionValid || closing) {
            return;
        }

        donationScreenVisible = true;
        showSystemBars();

        ScrollView outer = new ScrollView(this);
        outer.setFillViewport(true);
        outer.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(20));
        outer.addView(root);

        TextView heading = new TextView(this);
        heading.setText("SUPPORT DONUT4U KARAOKE");
        heading.setTextColor(GREEN);
        heading.setTextSize(22);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(8), 0, dp(16));
        root.addView(heading, fullWidthWrap());

        TextView message = new TextView(this);
        message.setText(
                "Help keep Donut4U Karaoke running and growing!");

        message.setTextColor(WHITE);
        message.setTextSize(15);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, 0, 0, dp(18));

        root.addView(message, fullWidthWrap());

        TextView scanHeading = new TextView(this);
        scanHeading.setText("SCAN TO DONATE VIA GCASH");
        scanHeading.setTextColor(GREEN);
        scanHeading.setTextSize(17);
        scanHeading.setTypeface(null, Typeface.BOLD);
        scanHeading.setGravity(Gravity.CENTER);
        scanHeading.setPadding(0, dp(8), 0, dp(12));

        root.addView(scanHeading, fullWidthWrap());

        ImageView qrImage = new ImageView(this);
        qrImage.setImageResource(R.drawable.gcash_qr);
        qrImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrImage.setAdjustViewBounds(true);
        qrImage.setBackgroundColor(Color.WHITE);
        qrImage.setPadding(dp(6), dp(6), dp(6), dp(6));
        qrImage.setContentDescription(
                "GCash donation QR code");

        LinearLayout.LayoutParams qrParams =
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(300));

        qrParams.gravity = Gravity.CENTER_HORIZONTAL;
        qrParams.bottomMargin = dp(18);

        root.addView(qrImage, qrParams);

        TextView instruction = new TextView(this);
        instruction.setText(
                "Open GCash on another phone and scan the QR code.");

        instruction.setTextColor(MUTED);
        instruction.setTextSize(13);
        instruction.setGravity(Gravity.CENTER);
        instruction.setPadding(0, 0, 0, dp(18));

        root.addView(instruction, fullWidthWrap());

        Button backButton = makeButton("BACK TO KARAOKE");

        LinearLayout.LayoutParams backParams =
                fullWidth(dp(50));

        backParams.topMargin = dp(6);
        root.addView(backButton, backParams);

        backButton.setOnClickListener(
                v -> returnFromDonation());

        setContentView(outer);
    }

    private void returnFromDonation() {
        donationScreenVisible = false;
        showSystemBars();

        if (searchScreen != null) {
            setContentView(searchScreen);
        }
    }

    private String normalizedQuery(String query) {
        String result = query.trim().toLowerCase();

        if (!result.contains("karaoke")) {
            result += " karaoke";
        }

        return result;
    }

    private void saveSearchCache(
            String query,
            ArrayList<Video> videos) {

        try {
            SharedPreferences prefs =
                    getSharedPreferences(
                            CACHE_NAME, MODE_PRIVATE);

            JSONObject root = new JSONObject();
            JSONArray array = new JSONArray();

            for (Video video : videos) {
                JSONObject item = new JSONObject();

                item.put("id", video.id);
                item.put("title", video.title);
                item.put("channel", video.channel);

                array.put(item);
            }

            root.put("time", System.currentTimeMillis());
            root.put("videos", array);

            prefs.edit()
                    .putString(query, root.toString())
                    .apply();

        } catch (Exception ignored) {
        }
    }

    private ArrayList<Video> loadSearchCache(String query) {
        try {
            SharedPreferences prefs =
                    getSharedPreferences(
                            CACHE_NAME, MODE_PRIVATE);

            String saved = prefs.getString(query, null);

            if (saved == null) {
                return null;
            }

            JSONObject root = new JSONObject(saved);

            long savedTime = root.optLong("time", 0);
            long now = System.currentTimeMillis();

            if (savedTime <= 0
                    || now < savedTime
                    || now - savedTime > CACHE_DURATION) {

                prefs.edit().remove(query).apply();
                return null;
            }

            JSONArray array = root.optJSONArray("videos");

            if (array == null || array.length() == 0) {
                return null;
            }

            ArrayList<Video> videos = new ArrayList<>();

            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);

                if (item == null) {
                    continue;
                }

                Video video = new Video();

                video.id = item.optString("id", "");

                video.title = item.optString(
                        "title",
                        "YouTube karaoke video");

                video.channel = item.optString(
                        "channel",
                        "YouTube channel");

                if (isValidYouTubeVideoId(video.id)) {
                    videos.add(video);
                }
            }

            return videos.isEmpty() ? null : videos;

        } catch (Exception e) {
            return null;
        }
    }

    private boolean isValidYouTubeVideoId(String videoId) {
        return videoId != null
                && videoId.matches("[A-Za-z0-9_-]{11}");
    }

    private void searchVideos() {
        if (!sessionValid || closing) {
            return;
        }

        if (offlineAccess) {
            toast(
                    "YouTube search requires an internet connection. Your downloaded songs may still be available in Stage 3.");
            return;
        }

        if (searchBox == null
                || searchButton == null
                || resultsContainer == null
                || status == null) {
            return;
        }

        String query =
                searchBox.getText().toString().trim();

        if (query.isEmpty()) {
            toast("Enter a song title or artist.");
            return;
        }

        Object service = getSystemService(
                Context.INPUT_METHOD_SERVICE);

        if (service instanceof InputMethodManager) {
            ((InputMethodManager) service)
                    .hideSoftInputFromWindow(
                            searchBox.getWindowToken(), 0);
        }

        final int generation = ++searchGeneration;

        final String searchQuery =
                normalizedQuery(query);

        searchButton.setEnabled(false);
        resultsContainer.removeAllViews();

        ArrayList<Video> cached =
                loadSearchCache(searchQuery);

        if (cached != null && !cached.isEmpty()) {
            status.setText("Showing saved search results.");

            displayVideos(cached, generation, true);
            return;
        }

        String apiKey = BuildConfig.YOUTUBE_API_KEY;

        if (apiKey == null || apiKey.trim().isEmpty()) {
            searchButton.setEnabled(true);

            status.setText(
                    "YouTube API key is missing. Check the YOUTUBE_API_KEY GitHub secret.");

            return;
        }

        status.setText("Searching YouTube...");

        final String encodedQuery;
        final String encodedKey;

        try {
            encodedQuery =
                    URLEncoder.encode(searchQuery, "UTF-8");

            encodedKey =
                    URLEncoder.encode(apiKey, "UTF-8");

        } catch (Exception e) {
            searchButton.setEnabled(true);
            status.setText("Unable to prepare the search.");
            return;
        }

        executor.execute(() -> {
            ArrayList<Video> videos = new ArrayList<>();
            String error = null;

            HttpURLConnection connection = null;

            try {
                String requestUrl =
                        "https://www.googleapis.com/youtube/v3/search"
                        + "?part=snippet&type=video"
                        + "&videoEmbeddable=true&maxResults=25"
                        + "&regionCode=PH&q=" + encodedQuery
                        + "&key=" + encodedKey;

                connection = (HttpURLConnection)
                        new URL(requestUrl).openConnection();

                connection.setRequestMethod("GET");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);

                int responseCode =
                        connection.getResponseCode();

                InputStream stream =
                        responseCode >= 200
                                && responseCode < 300
                                ? connection.getInputStream()
                                : connection.getErrorStream();

                String response = readAll(stream);

                if (responseCode < 200
                        || responseCode >= 300) {

                    JSONObject errorJson =
                            new JSONObject(response);

                    JSONObject errorObject =
                            errorJson.optJSONObject("error");

                    String message = errorObject == null
                            ? ""
                            : errorObject.optString(
                                    "message", "");

                    throw new Exception(
                            message.isEmpty()
                                    ? "YouTube API error: HTTP "
                                    + responseCode
                                    : message);
                }

                JSONObject json = new JSONObject(response);

                JSONArray items = json.optJSONArray("items");

                if (items != null) {
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item =
                                items.optJSONObject(i);

                        if (item == null) {
                            continue;
                        }

                        JSONObject idObject =
                                item.optJSONObject("id");

                        JSONObject snippet =
                                item.optJSONObject("snippet");

                        if (idObject == null || snippet == null) {
                            continue;
                        }

                        String videoId =
                                idObject.optString(
                                        "videoId", "");

                        if (!isValidYouTubeVideoId(videoId)) {
                            continue;
                        }

                        Video video = new Video();

                        video.id = videoId;

                        video.title = snippet.optString(
                                "title",
                                "YouTube karaoke video");

                        video.channel = snippet.optString(
                                "channelTitle",
                                "YouTube channel");

                        videos.add(video);
                    }
                }

                if (!videos.isEmpty()) {
                    saveSearchCache(searchQuery, videos);
                }

            } catch (Exception e) {
                error = e.getMessage() == null
                        ? "Unable to search YouTube."
                        : e.getMessage();

            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }

            final String finalError = error;
            final ArrayList<Video> found = videos;

            runOnUiThread(() -> {
                if (closing
                        || isFinishing()
                        || !sessionValid
                        || generation != searchGeneration) {
                    return;
                }

                searchButton.setEnabled(true);

                if (finalError != null) {
                    status.setText(
                            "YouTube search failed: "
                                    + finalError);
                    return;
                }

                if (found.isEmpty()) {
                    status.setText(
                            "No embeddable videos found. Try another song title or artist.");

                    resultsContainer.removeAllViews();
                    return;
                }

                displayVideos(found, generation, false);
            });
        });
    }

    private void displayVideos(
            ArrayList<Video> videos,
            int generation,
            boolean fromCache) {

        if (closing
                || isFinishing()
                || !sessionValid
                || generation != searchGeneration) {
            return;
        }

        searchButton.setEnabled(true);
        resultsContainer.removeAllViews();

        status.setText(
                "Found " + videos.size() + " videos. "
                        + (fromCache ? "Saved results. " : "")
                        + "Tap a song to play.");

        for (Video video : videos) {
            addVideoResult(video);
        }
    }

    private void addVideoResult(Video video) {
        LinearLayout card = new LinearLayout(this);

        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(round(PANEL, dp(12)));
        card.setClickable(true);
        card.setFocusable(true);

        LinearLayout.LayoutParams cardParams =
                fullWidthWrap();

        cardParams.bottomMargin = dp(10);

        resultsContainer.addView(card, cardParams);

        TextView title = new TextView(this);
        title.setText(video.title);
        title.setTextColor(WHITE);
        title.setTextSize(17);
        title.setTypeface(null, Typeface.BOLD);

        card.addView(title, fullWidthWrap());

        TextView channel = new TextView(this);
        channel.setText(video.channel);
        channel.setTextColor(MUTED);
        channel.setTextSize(13);
        channel.setPadding(0, dp(7), 0, 0);

        card.addView(channel, fullWidthWrap());

        TextView tapLabel = new TextView(this);
        tapLabel.setText("▶  TAP TO PLAY");
        tapLabel.setTextColor(GREEN);
        tapLabel.setTextSize(13);
        tapLabel.setTypeface(null, Typeface.BOLD);
        tapLabel.setPadding(0, dp(12), 0, 0);

        card.addView(tapLabel, fullWidthWrap());

        card.setOnClickListener(v -> playVideo(video));
    }

    private void playVideo(Video video) {
        if (!sessionValid || closing || offlineAccess) {
            toast("Video playback requires an internet connection.");
            return;
        }

        if (video == null || !isValidYouTubeVideoId(video.id)) {
            toast("This YouTube video has an invalid video ID.");
            return;
        }

        donationScreenVisible = false;
        playbackVisible = true;

        destroyPlayer();

        currentPlayingVideo = video;

        hideSystemBars();

        performanceScorer.reset();

        playbackScreen = new FrameLayout(this);
        playbackScreen.setBackgroundColor(Color.BLACK);

        playerHost = new FrameLayout(this);
        playerHost.setBackgroundColor(Color.BLACK);

        FrameLayout.LayoutParams playerHostParams =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);

        /*
         * Reserve space for the song title above and the compact
         * microphone panel and back button below. This keeps the
         * YouTube video centered in the usable playback area.
         */
        playerHostParams.setMargins(
                0, dp(62), 0, dp(160));

        playbackScreen.addView(
                playerHost, playerHostParams);

        TextView title = new TextView(this);
        title.setText(video.title);
        title.setTextColor(WHITE);
        title.setTextSize(14);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(12), dp(8), dp(12), dp(8));
        title.setMaxLines(2);
        title.setBackground(
                round(Color.argb(205, 10, 12, 15), dp(8)));

        FrameLayout.LayoutParams titleParams =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP);

        titleParams.setMargins(
                dp(10), dp(10), dp(10), 0);

        playbackScreen.addView(title, titleParams);

        addMicrophonePanel();

        Button backButton =
                makeButton("‹  BACK TO SONGS");

        backButton.setTextSize(13);

        FrameLayout.LayoutParams backParams =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(46),
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);

        backParams.setMargins(
                dp(12), 0, dp(12), dp(12));

        playbackScreen.addView(backButton, backParams);

        backButton.setOnClickListener(
                v -> returnToResults());

        setContentView(playbackScreen);

        player = new WebView(this);
        player.setBackgroundColor(Color.BLACK);

        WebSettings settings = player.getSettings();

        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);

        /*
         * The user has already tapped a song in the native app.
         * Allow the YouTube player to begin playback from its
         * onReady callback instead of being blocked by WebView's
         * separate media-gesture requirement.
         */
        settings.setMediaPlaybackRequiresUserGesture(false);

        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);

        player.setWebChromeClient(new WebChromeClient());

        player.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(
                    WebView view,
                    String url,
                    android.graphics.Bitmap favicon) {

                super.onPageStarted(view, url, favicon);

                if (!closing && playbackVisible) {
                    showPlayerLoadingMessage(
                            "Connecting to YouTube...",
                            true);
                }
            }

            @Override
            public void onPageFinished(
                    WebView view,
                    String url) {

                super.onPageFinished(view, url);
            }

            @Override
            public void onReceivedError(
                    WebView view,
                    android.webkit.WebResourceRequest request,
                    android.webkit.WebResourceError error) {

                super.onReceivedError(view, request, error);

                if (request != null && request.isForMainFrame()) {
                    sessionHandler.post(() -> {
                        if (!closing && playbackVisible) {
                            showPlayerLoadingMessage(
                                    "Unable to load the YouTube player. Check your internet connection and try again.",
                                    true);
                        }
                    });
                }
            }
        });

        player.addJavascriptInterface(
                new Stage1PlayerBridge(),
                "DonutStage1");

        playerHost.addView(
                player,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        showPlayerLoadingMessage(
                "Connecting to YouTube...",
                true);

        /*
         * The app origin is explicitly supplied to the IFrame API.
         * The WebView base URL below also identifies the app as the
         * Referer, as required for Android WebView playback.
         *
         * autoplay is enabled because the user selected the song
         * by tapping its result card in the native application.
         */
        String html = "<!doctype html>"
                + "<html><head>"
                + "<meta name=\"viewport\" content=\"width=device-width,"
                + " initial-scale=1, maximum-scale=1, user-scalable=no\">"
                + "<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"
                + "<style>"
                + "html,body{margin:0;padding:0;background:#000;"
                + "width:100%;height:100%;overflow:hidden;}"
                + "#player{position:absolute;top:0;left:0;"
                + "width:100%;height:100%;}"
                + "</style>"
                + "</head><body>"
                + "<div id=\"player\"></div>"
                + "<script>"
                + "var donutPlayer;"
                + "function onYouTubeIframeAPIReady(){"
                + "donutPlayer=new YT.Player('player',{"
                + "width:'100%',height:'100%',"
                + "videoId:'" + video.id + "',"
                + "playerVars:{"
                + "playsinline:1,"
                + "autoplay:1,"
                + "controls:1,"
                + "rel:0,"
                + "modestbranding:1,"
                + "enablejsapi:1,"
                + "origin:'" + YOUTUBE_APP_ORIGIN + "'"
                + "},"
                + "events:{"
                + "onReady:function(event){"
                + "if(window.DonutStage1){"
                + "window.DonutStage1.onPlayerReady();"
                + "}"
                + "event.target.playVideo();"
                + "},"
                + "onError:function(event){"
                + "if(window.DonutStage1){"
                + "window.DonutStage1.onPlayerError(event.data);"
                + "}"
                + "},"
                + "onStateChange:function(event){"
                + "if(window.DonutStage1){"
                + "window.DonutStage1.onPlayerStateChange(event.data);"
                + "}"
                + "}"
                + "}"
                + "});"
                + "}"
                + "</script>"
                + "<script src=\"https://www.youtube.com/iframe_api\"></script>"
                + "</body></html>";

        player.loadDataWithBaseURL(
                YOUTUBE_APP_BASE_URL,
                html,
                "text/html",
                "UTF-8",
                null);

        publishPhoneTvState(video, "loading", "load");
    }

    /*
     * Shows player loading information or a playback error
     * over the black player background.
     */
    private void showPlayerLoadingMessage(
            String message,
            boolean visible) {

        if (playerHost == null || closing) {
            return;
        }

        if (!visible) {
            if (playerMessage != null) {
                playerHost.removeView(playerMessage);
                playerMessage = null;
            }
            return;
        }

        if (playerMessage == null) {
            playerMessage = new TextView(this);

            playerMessage.setTextColor(WHITE);
            playerMessage.setTextSize(15);
            playerMessage.setGravity(Gravity.CENTER);
            playerMessage.setPadding(
                    dp(28), dp(18), dp(28), dp(18));

            playerMessage.setBackground(
                    round(Color.argb(225, 10, 12, 15), dp(12)));

            FrameLayout.LayoutParams params =
                    new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.CENTER);

            params.setMargins(
                    dp(28), dp(60), dp(28), dp(100));

            playerHost.addView(playerMessage, params);
        }

        playerMessage.setText(message);
        playerMessage.setVisibility(View.VISIBLE);
        playerMessage.bringToFront();
    }

    private void showPlayerError(int errorCode) {
        String message;

        switch (errorCode) {
            case 2:
                message =
                        "YouTube rejected this video ID. Go back and choose another video.";
                break;

            case 5:
                message =
                        "This video cannot be played by the HTML5 player on this device.";
                break;

            case 100:
                message =
                        "This video is unavailable, private, or has been removed. Choose another video.";
                break;

            case 101:
            case 150:
                message =
                        "The owner does not allow this video to play inside Donut4U Karaoke. Choose another karaoke video.";
                break;

            case 153:
                message =
                        "YouTube could not verify the app's playback identity. Check the app version and internet connection.";
                break;

            default:
                message =
                        "YouTube playback failed (error "
                                + errorCode
                                + "). Go back and try another video.";
                break;
        }

        showPlayerLoadingMessage(message, true);

        publishPhoneTvState(
                currentPlayingVideo,
                "error",
                "error_" + errorCode);
    }

    /**
     * Publishes Stage 1 playback information to the paired TV.
     *
     * This runs on the phone. The TV receives song information
     * and playback state only, not microphone controls, score
     * information, or advertisements.
     *
     * Network communication runs on a background thread.
     */
    private void publishPhoneTvState(
            Video video,
            String playback,
            String action) {

        if (closing) {
            return;
        }

        PhoneTvConnectionManager manager =
                PhoneTvConnectionManager.getInstance();

        if (manager == null || !manager.isConnected()) {
            return;
        }

        JSONObject state = new JSONObject();

        try {
            String title =
                    video == null || video.title == null
                            ? "" : video.title;

            String channel =
                    video == null || video.channel == null
                            ? "" : video.channel;

            String videoId =
                    video == null || video.id == null
                            ? "" : video.id;

            state.put("stage", 1);
            state.put("songTitle", title);
            state.put("title", title);
            state.put("singer", channel);
            state.put("composer", "");
            state.put("videoId", videoId);
            state.put("mediaUrl", "");
            state.put("lyrics", "");
            state.put(
                    "playback",
                    playback == null ? "" : playback);
            state.put(
                    "action",
                    action == null ? "" : action);

        } catch (Exception ignored) {
            return;
        }

        Thread sender = new Thread(() -> {
            try {
                manager.publishState(state);

            } catch (Exception ignored) {
                // TV connection failures must not interrupt
                // playback on the phone.
            }
        }, "Donut4U-TV-Stage1-State");

        sender.setDaemon(true);
        sender.start();
    }

    /*
     * Compact microphone panel:
     * - Microphone button and score share one horizontal row.
     * - Detailed microphone information is hidden initially.
     * - MIC DETAILS expands or collapses the diagnostic details.
     * - Existing microphone scoring and monitoring remain intact.
     */
    private void addMicrophonePanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(10), dp(7), dp(10), dp(7));
        panel.setBackground(
                round(Color.argb(235, 10, 20, 16), dp(12)));

        FrameLayout.LayoutParams panelParams =
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM);

        panelParams.setMargins(
                dp(10), 0, dp(10), dp(68));

        playbackScreen.addView(panel, panelParams);

        LinearLayout mainRow = new LinearLayout(this);
        mainRow.setOrientation(LinearLayout.HORIZONTAL);
        mainRow.setGravity(Gravity.CENTER_VERTICAL);

        panel.addView(mainRow, fullWidthWrap());

        microphoneButton = makeButton("🎤 MIC ON");
        microphoneButton.setTextSize(12);

        LinearLayout.LayoutParams buttonParams =
                new LinearLayout.LayoutParams(
                        0, dp(42), 1f);

        buttonParams.rightMargin = dp(8);

        mainRow.addView(
                microphoneButton, buttonParams);

        microphoneButton.setOnClickListener(
                v -> toggleMicrophoneMonitoring());

        microphoneScoreText = new TextView(this);
        microphoneScoreText.setText("0%");
        microphoneScoreText.setTextColor(GREEN);
        microphoneScoreText.setTextSize(23);
        microphoneScoreText.setTypeface(null, Typeface.BOLD);
        microphoneScoreText.setGravity(Gravity.CENTER);
        microphoneScoreText.setMinWidth(dp(62));

        mainRow.addView(
                microphoneScoreText,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(42)));

        TextView detailsToggle = new TextView(this);
        detailsToggle.setText("MIC DETAILS  +");
        detailsToggle.setTextColor(GREEN);
        detailsToggle.setTextSize(11);
        detailsToggle.setGravity(Gravity.CENTER);
        detailsToggle.setPadding(0, dp(5), 0, dp(2));
        detailsToggle.setClickable(true);

        panel.addView(
                detailsToggle, fullWidthWrap());

        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        details.setVisibility(View.GONE);

        panel.addView(
                details, fullWidthWrap());

        detailsToggle.setOnClickListener(v -> {
            boolean show =
                    details.getVisibility() != View.VISIBLE;

            details.setVisibility(
                    show ? View.VISIBLE : View.GONE);

            detailsToggle.setText(
                    show
                            ? "MIC DETAILS  −"
                            : "MIC DETAILS  +");
        });

        microphoneStatus = new TextView(this);
        microphoneStatus.setText("Microphone is OFF");
        microphoneStatus.setTextColor(WHITE);
        microphoneStatus.setTextSize(11);
        microphoneStatus.setGravity(Gravity.CENTER);

        details.addView(
                microphoneStatus, fullWidthWrap());

        microphoneLevelText = new TextView(this);
        microphoneLevelText.setText("MIC LEVEL: 0%");
        microphoneLevelText.setTextColor(MUTED);
        microphoneLevelText.setTextSize(10);

        details.addView(
                microphoneLevelText, fullWidthWrap());

        FrameLayout meter = new FrameLayout(this);
        meter.setBackground(round(Color.DKGRAY, dp(8)));

        LinearLayout.LayoutParams meterParams =
                fullWidth(dp(7));

        meterParams.topMargin = dp(3);

        details.addView(meter, meterParams);

        microphoneLevelFill = new View(this);
        microphoneLevelFill.setBackground(
                round(GREEN, dp(8)));

        FrameLayout.LayoutParams fillParams =
                new FrameLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        Gravity.LEFT);

        meter.addView(
                microphoneLevelFill, fillParams);

        microphonePitchText = new TextView(this);
        microphonePitchText.setText(
                "PITCH: Waiting for singing");

        microphonePitchText.setTextColor(WHITE);
        microphonePitchText.setTextSize(10);
        microphonePitchText.setPadding(0, dp(4), 0, 0);

        details.addView(
                microphonePitchText, fullWidthWrap());

        microphoneStreakText = new TextView(this);
        microphoneStreakText.setText("BEST STREAK: 0");
        microphoneStreakText.setTextColor(WHITE);
        microphoneStreakText.setTextSize(10);
        microphoneStreakText.setGravity(Gravity.CENTER);

        details.addView(
                microphoneStreakText, fullWidthWrap());

        microphoneRatingText = new TextView(this);
        microphoneRatingText.setText("WAITING FOR SINGING");
        microphoneRatingText.setTextColor(GREEN);
        microphoneRatingText.setTextSize(11);
        microphoneRatingText.setTypeface(null, Typeface.BOLD);
        microphoneRatingText.setGravity(Gravity.CENTER);

        details.addView(
                microphoneRatingText, fullWidthWrap());
    }

    private void toggleMicrophoneMonitoring() {
        if (!playbackVisible || closing) {
            return;
        }

        if (microphoneMonitor != null
                && microphoneMonitor.isRunning()) {

            stopMicrophoneMonitoring(true);
            return;
        }

        if (checkSelfPermission(
                Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {

            requestPermissions(
                    new String[]{
                            Manifest.permission.RECORD_AUDIO
                    },
                    REQUEST_STAGE12_MICROPHONE);

            return;
        }

        startMicrophoneMonitoring();
    }

    private void startMicrophoneMonitoring() {
        if (!playbackVisible || closing) {
            return;
        }

        if (checkSelfPermission(
                Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {

            toast("Microphone permission is required.");
            return;
        }

        if (microphoneMonitor != null
                && microphoneMonitor.isRunning()) {
            return;
        }

        performanceScorer.reset();
        microphoneWasStoppedByLifecycle = false;

        updateMicrophoneDisplay(0, -1, 0.0);

        microphoneStatus.setText(
                "Starting microphone...");

        microphoneButton.setText(
                "🎤 MIC OFF");

        microphoneMonitor = new Stage3MicrophoneMonitor(
                new Stage3MicrophoneMonitor.Listener() {

                    @Override
                    public void onUpdate(
                            int levelPercent,
                            int midiNote,
                            double confidence) {

                        if (closing || !playbackVisible) {
                            return;
                        }

                        performanceScorer.update(
                                levelPercent,
                                midiNote,
                                confidence);

                        updateMicrophoneDisplay(
                                levelPercent,
                                midiNote,
                                confidence);
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (closing || !playbackVisible) {
                                return;
                            }

                            stopMicrophoneMonitoring(false);

                            microphoneStatus.setText(
                                    "Microphone error");

                            toast(message);
                        });
                    }
                });

        boolean started = microphoneMonitor.start();

        if (!started) {
            microphoneMonitor = null;

            microphoneButton.setText(
                    "🎤 MIC ON");

            microphoneStatus.setText(
                    "Unable to start microphone.");

            toast(
                    "Please check microphone permission and try again.");

        } else {
            microphoneStatus.setText(
                    "MICROPHONE ON — START SINGING");
        }
    }

    private void updateMicrophoneDisplay(
            int level,
            int note,
            double confidence) {

        if (Looper.myLooper() != Looper.getMainLooper()) {
            runOnUiThread(() ->
                    updateMicrophoneDisplay(
                            level, note, confidence));
            return;
        }

        if (microphoneStatus == null
                || microphoneLevelText == null
                || microphoneScoreText == null) {
            return;
        }

        microphoneLevelText.setText(
                "MIC LEVEL: " + level + "%");

        if (microphoneLevelFill != null
                && microphoneLevelFill.getLayoutParams() != null) {

            ViewGroup.LayoutParams params =
                    microphoneLevelFill.getLayoutParams();

            int availableWidth = dp(300);

            if (microphoneLevelFill.getParent() instanceof View) {
                View parent =
                        (View) microphoneLevelFill.getParent();

                if (parent.getWidth() > 0) {
                    availableWidth = parent.getWidth();
                }
            }

            params.width = Math.max(
                    0,
                    availableWidth * Math.max(
                            0, Math.min(100, level)) / 100);

            microphoneLevelFill.setLayoutParams(params);
        }

        if (note >= 0 && confidence >= 0.72) {
            microphonePitchText.setText(
                    "PITCH NOTE: " + midiNoteName(note));

        } else {
            microphonePitchText.setText(
                    "PITCH: Listening for a clear voice");
        }

        microphoneScoreText.setText(
                performanceScorer.getScorePercent() + "%");

        microphoneStreakText.setText(
                "BEST STREAK: "
                        + performanceScorer.getBestStreak());

        microphoneRatingText.setText(
                performanceScorer.getRating());
    }

    private String midiNoteName(int midiNote) {
        String[] names = {
                "C", "C#", "D", "D#", "E", "F",
                "F#", "G", "G#", "A", "A#", "B"
        };

        int noteIndex = Math.floorMod(midiNote, 12);
        int octave = Math.floorDiv(midiNote, 12) - 1;

        return names[noteIndex] + octave;
    }

    private void stopMicrophoneMonitoring(boolean showResult) {
        Stage3MicrophoneMonitor active = microphoneMonitor;
        microphoneMonitor = null;

        if (active != null) {
            active.stop();
        }

        if (microphoneButton != null) {
            microphoneButton.setText(
                    "🎤 MIC ON");
        }

        if (microphoneStatus != null) {
            microphoneStatus.setText(
                    "Microphone is OFF");
        }

        if (showResult && playbackVisible) {
            showFinalPerformanceResult();
        }
    }

    private void showFinalPerformanceResult() {
        if (microphoneScoreText == null) {
            return;
        }

        int score =
                performanceScorer.getScorePercent();

        microphoneScoreText.setText(
                "FINAL SCORE: " + score + "%");

        microphoneStreakText.setText(
                "BEST STREAK: "
                        + performanceScorer.getBestStreak());

        microphoneRatingText.setText(
                performanceScorer.getRating());

        if (!performanceScorer.hasScored()) {
            microphoneStatus.setText(
                    "No reliable singing pitch was recorded.");

        } else {
            microphoneStatus.setText(
                    "Performance finished. Tap microphone to sing again.");
        }

        String details =
                "FINAL SINGING PERFORMANCE\n\n"
                + "Overall score: " + score + "%\n"
                + "Pitch stability: "
                + performanceScorer.getPitchStabilityPercent()
                + "%\n"
                + "Vocal control: "
                + performanceScorer.getVocalControlPercent()
                + "%\n"
                + "Best streak: "
                + performanceScorer.getBestStreak()
                + "\n\n"
                + performanceScorer.getRating()
                + "\n\n"
                + "This is a pitch-stability and vocal-control score. "
                + "It does not measure exact melody accuracy.";

        new android.app.AlertDialog.Builder(this)
                .setTitle("💚 YOUR KARAOKE RESULT")
                .setMessage(details)
                .setPositiveButton(
                        "CONTINUE",
                        (dialog, which) -> dialog.dismiss())
                .show();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults) {

        super.onRequestPermissionsResult(
                requestCode, permissions, grantResults);

        if (requestCode != REQUEST_STAGE12_MICROPHONE) {
            return;
        }

        if (grantResults.length > 0
                && grantResults[0]
                == PackageManager.PERMISSION_GRANTED) {

            if (playbackVisible && !closing) {
                startMicrophoneMonitoring();
            }

        } else {
            if (microphoneButton != null) {
                microphoneButton.setText(
                        "🎤 MIC ON");
            }

            if (microphoneStatus != null) {
                microphoneStatus.setText(
                        "Microphone permission denied.");
            }

            toast(
                    "Allow microphone access to use singing score.");
        }
    }

    private void returnToResults() {
        publishPhoneTvState(null, "stop", "back");
        currentPlayingVideo = null;

        stopMicrophoneMonitoring(false);

        destroyPlayer();

        playbackScreen = null;
        playerHost = null;
        playerMessage = null;
        playbackVisible = false;

        clearMicrophoneViews();

        showSystemBars();

        if (searchScreen != null) {
            setContentView(searchScreen);
        }
    }

    private void clearMicrophoneViews() {
        microphoneButton = null;
        microphoneStatus = null;
        microphoneLevelText = null;
        microphoneScoreText = null;
        microphonePitchText = null;
        microphoneStreakText = null;
        microphoneRatingText = null;
        microphoneLevelFill = null;
    }

    private void hideSystemBars() {
        Window window = getWindow();

        window.addFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN);

        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void showSystemBars() {
        Window window = getWindow();

        window.clearFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN);

        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE);

        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
    }

    private void destroyPlayer() {
        stopMicrophoneMonitoring(false);

        currentPlayingVideo = null;

        if (player != null) {
            try {
                player.removeJavascriptInterface("DonutStage1");
                player.stopLoading();
                player.loadUrl("about:blank");

                if (playerHost != null) {
                    playerHost.removeView(player);
                }

                player.destroy();

            } catch (Exception ignored) {
            }

            player = null;
        }

        if (playerHost != null && playerMessage != null) {
            playerHost.removeView(playerMessage);
        }

        playerMessage = null;
    }

    private String readAll(InputStream input) throws Exception {
        if (input == null) {
            return "";
        }

        StringBuilder result = new StringBuilder();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(
                        input, StandardCharsets.UTF_8))) {

            String line;

            while ((line = reader.readLine()) != null) {
                result.append(line);
            }
        }

        return result.toString();
    }

    private void styleEdit(EditText edit) {
        edit.setTextColor(WHITE);
        edit.setHintTextColor(MUTED);
        edit.setTextSize(16);
        edit.setPadding(dp(12), 0, dp(12), 0);
        edit.setBackground(round(PANEL, dp(8)));
    }

    private Button makeButton(String text) {
        Button button = new Button(this);

        button.setText(text);
        button.setTextColor(Color.BLACK);
        button.setTextSize(15);
        button.setTypeface(null, Typeface.BOLD);
        button.setAllCaps(false);
        button.setMinHeight(dp(48));
        button.setPadding(dp(12), dp(6), dp(12), dp(6));
        button.setBackground(round(GREEN, dp(10)));
        button.setStateListAnimator(null);

        return button;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable =
                new GradientDrawable();

        drawable.setColor(color);
        drawable.setCornerRadius(radius);

        return drawable;
    }

    private LinearLayout.LayoutParams fullWidth(int height) {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                height);
    }

    private LinearLayout.LayoutParams fullWidthWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int value) {
        return (int) (value * getResources()
                .getDisplayMetrics().density + 0.5f);
    }

    private void toast(String message) {
        Toast.makeText(
                this,
                message,
                Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onPause() {
        if (adView != null) {
            adView.pause();
        }

        if (microphoneMonitor != null
                && microphoneMonitor.isRunning()) {

            microphoneWasStoppedByLifecycle = true;

            stopMicrophoneMonitoring(false);
        }

        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (adView != null) {
            adView.resume();
        }

        if (microphoneWasStoppedByLifecycle) {
            microphoneWasStoppedByLifecycle = false;

            if (playbackVisible
                    && microphoneStatus != null) {

                microphoneStatus.setText(
                        "Microphone stopped. Tap ON to resume.");
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (player != null || playbackVisible) {
            returnToResults();
            return;
        }

        if (donationScreenVisible) {
            returnFromDonation();
            return;
        }

        if (searchBox != null) {
            Object service = getSystemService(
                    Context.INPUT_METHOD_SERVICE);

            if (service instanceof InputMethodManager
                    && searchBox.hasFocus()) {

                InputMethodManager keyboard =
                        (InputMethodManager) service;

                if (keyboard.isAcceptingText()) {
                    keyboard.hideSoftInputFromWindow(
                            searchBox.getWindowToken(), 0);

                    searchBox.clearFocus();
                    return;
                }
            }
        }

        toast(
                "You're in Donut4U Karaoke. Search for another song!");
    }

    @Override
    protected void onDestroy() {
        closing = true;
        searchGeneration++;

        cancelPendingSessionMismatch();

        stopMicrophoneMonitoring(false);

        if (connectionRef != null
                && connectionListener != null) {

            connectionRef.removeEventListener(
                    connectionListener);

            connectionListener = null;
        }

        if (sessionRef != null
                && sessionListener != null) {

            sessionRef.removeEventListener(
                    sessionListener);

            sessionListener = null;
        }

        destroyPlayer();

        if (adView != null) {
            adView.destroy();
            adView = null;
        }

        executor.shutdownNow();

        super.onDestroy();
    }
}
