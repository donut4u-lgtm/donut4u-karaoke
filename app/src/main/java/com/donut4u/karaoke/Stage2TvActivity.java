
package com.donut4u.karaoke;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

public class Stage2TvActivity extends Activity
        implements TvSessionController.TvCommandHandler {

    private static final int BG = Color.rgb(7, 12, 18);
    private static final int PANEL = Color.rgb(20, 34, 42);
    private static final int GREEN = Color.rgb(50, 220, 130);
    private static final int WHITE = Color.WHITE;
    private static final int MUTED = Color.rgb(180, 195, 200);

    private static final String YOUTUBE_BASE_URL =
            "https://donut4u-karaoke.onrender.com/";

    private TvSessionController sessionController;

    private LinearLayout root;
    private TextView titleText;
    private TextView artistText;
    private TextView statusText;
    private WebView player;

    private String currentVideoId = "";
    private long lastSequence = 0L;

    private boolean destroyed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        );

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        hideSystemUi();
        buildScreen();

        sessionController =
                TvSessionController.getInstance(this);

        sessionController.registerStageHandler(this);
        sessionController.setActiveStage(2);

        JSONObject previous =
                sessionController.getLastPhoneState();

        if (previous != null
                && previous.optInt("stage", 0) == 2) {

            onPhoneStateReceived(
                    previous,
                    sessionController.getLastStateSequence()
            );
        }
    }

    private int dp(float value) {
        return (int) (
                value * getResources()
                        .getDisplayMetrics().density + 0.5f
        );
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }

    private GradientDrawable rounded(int color, int stroke) {
        GradientDrawable drawable =
                new GradientDrawable();

        drawable.setColor(color);
        drawable.setCornerRadius(dp(14));

        if (stroke != Color.TRANSPARENT) {
            drawable.setStroke(dp(2), stroke);
        }

        return drawable;
    }

    private LinearLayout.LayoutParams match(int height) {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                height
        );
    }

    private void buildScreen() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(BG);
        root.setPadding(
                dp(30),
                dp(20),
                dp(30),
                dp(20)
        );

        TextView brand = new TextView(this);
        brand.setText("DONUT4U KARAOKE");
        brand.setTextColor(GREEN);
        brand.setTextSize(21);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setGravity(Gravity.CENTER);

        root.addView(brand, match(dp(38)));

        TextView heading = new TextView(this);
        heading.setText("STAGE 2 — KARAOKE STUDIO");
        heading.setTextColor(WHITE);
        heading.setTextSize(27);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(8), 0, dp(8));

        root.addView(heading, match(dp(52)));

        titleText = new TextView(this);
        titleText.setText("Waiting for a song");
        titleText.setTextColor(WHITE);
        titleText.setTextSize(21);
        titleText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleText.setGravity(Gravity.CENTER);
        titleText.setMaxLines(2);

        root.addView(titleText, match(dp(58)));

        artistText = new TextView(this);
        artistText.setText("Choose a song using the paired phone.");
        artistText.setTextColor(MUTED);
        artistText.setTextSize(15);
        artistText.setGravity(Gravity.CENTER);

        root.addView(artistText, match(dp(34)));

        player = new WebView(this);
        player.setBackgroundColor(Color.BLACK);

        WebSettings settings = player.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);

        player.setWebViewClient(new WebViewClient());

        LinearLayout.LayoutParams playerParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                );

        playerParams.topMargin = dp(12);
        playerParams.bottomMargin = dp(12);

        root.addView(player, playerParams);

        statusText = new TextView(this);
        statusText.setText(
                "CONNECTED — WAITING FOR PHONE PLAYBACK"
        );
        statusText.setTextColor(GREEN);
        statusText.setTextSize(15);
        statusText.setGravity(Gravity.CENTER);
        statusText.setPadding(
                dp(8),
                dp(8),
                dp(8),
                dp(8)
        );

        root.addView(statusText, match(dp(42)));

        Button back = new Button(this);
        back.setText("BACK TO TV STAGE MENU");
        back.setTextColor(WHITE);
        back.setTextSize(16);
        back.setAllCaps(false);
        back.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        back.setBackground(rounded(PANEL, GREEN));
        back.setFocusable(true);

        LinearLayout.LayoutParams backParams =
                match(dp(54));

        backParams.topMargin = dp(8);

        root.addView(back, backParams);

        back.setOnClickListener(v -> finish());

        setContentView(root);
    }

    @Override
    public void onPhoneStateReceived(
            JSONObject state,
            long sequence
    ) {
        if (destroyed || state == null || sequence <= 0L) {
            return;
        }

        final JSONObject copy;

        try {
            copy = new JSONObject(state.toString());
        } catch (Exception e) {
            return;
        }

        runOnUiThread(() -> {
            if (destroyed || isFinishing()) {
                return;
            }

            if (sequence <= lastSequence) {
                return;
            }

            lastSequence = sequence;
            handlePhoneState(copy);
        });
    }

    private void handlePhoneState(JSONObject state) {
        if (state == null
                || state.optInt("stage", 0) != 2) {
            return;
        }

        String videoId =
                state.optString("videoId", "").trim();

        String title =
                state.optString(
                        "songTitle",
                        state.optString("title", "Karaoke")
                );

        String artist =
                state.optString("singer", "YouTube");

        String playback =
                state.optString("playback", "")
                        .trim()
                        .toLowerCase();

        String action =
                state.optString("action", "")
                        .trim()
                        .toLowerCase();

        if ("stop".equals(playback)
                || "stopped".equals(playback)
                || "back".equals(action)
                || "ended".equals(action)) {

            stopTvPlayback();
            return;
        }

        if ("error".equals(playback)
                || action.startsWith("error")) {

            statusText.setText(
                    "PHONE PLAYBACK ERROR"
            );
            return;
        }

        if (!videoId.matches("[A-Za-z0-9_-]{11}")) {
            return;
        }

        titleText.setText(title);
        artistText.setText(artist);

        if ("paused".equals(playback)
                || "pause".equals(action)) {

            executePlayerCommand("pauseVideo");
            statusText.setText("PAUSED BY PHONE");
            return;
        }

        if (!videoId.equals(currentVideoId)) {
            loadVideo(videoId);
            return;
        }

        if ("playing".equals(playback)
                || "play".equals(action)) {

            executePlayerCommand("playVideo");
            statusText.setText("PLAYING — CONTROLLED BY PHONE");
        }
    }

    private void loadVideo(String videoId) {
        if (destroyed || player == null) {
            return;
        }

        currentVideoId = videoId;
        statusText.setText("LOADING PHONE-SELECTED SONG...");

        String html =
                "<!DOCTYPE html>"
                        + "<html><head>"
                        + "<meta name='viewport' "
                        + "content='width=device-width,"
                        + "initial-scale=1,maximum-scale=1'>"
                        + "<meta name='referrer' "
                        + "content='strict-origin-when-cross-origin'>"
                        + "<style>"
                        + "html,body,#player{"
                        + "margin:0;padding:0;width:100%;height:100%;"
                        + "background:#000;overflow:hidden;}"
                        + "</style>"
                        + "</head><body>"
                        + "<div id='player'></div>"
                        + "<script>"
                        + "var donutPlayer;"
                        + "function onYouTubeIframeAPIReady(){"
                        + "donutPlayer=new YT.Player('player',{"
                        + "width:'100%',height:'100%',"
                        + "videoId:'" + videoId + "',"
                        + "playerVars:{"
                        + "autoplay:1,"
                        + "playsinline:1,"
                        + "controls:1,"
                        + "rel:0,"
                        + "modestbranding:1,"
                        + "enablejsapi:1,"
                        + "origin:'https://donut4u-karaoke.onrender.com'"
                        + "},"
                        + "events:{"
                        + "onReady:function(e){"
                        + "e.target.playVideo();"
                        + "document.title='DONUT_STAGE2_READY';"
                        + "}"
                        + "}"
                        + "});"
                        + "}"
                        + "</script>"
                        + "<script "
                        + "src='https://www.youtube.com/iframe_api'>"
                        + "</script>"
                        + "</body></html>";

        player.stopLoading();

        player.loadDataWithBaseURL(
                YOUTUBE_BASE_URL,
                html,
                "text/html",
                "UTF-8",
                null
        );

        statusText.setText(
                "PLAYING — CONTROLLED BY PHONE"
        );
    }

    private void executePlayerCommand(String command) {
        if (destroyed || player == null) {
            return;
        }

        player.evaluateJavascript(
                "if(window.donutPlayer){"
                        + "window.donutPlayer."
                        + command
                        + "();}",
                null
        );
    }

    private void stopTvPlayback() {
        currentVideoId = "";

        if (player != null) {
            try {
                player.stopLoading();
                player.loadUrl("about:blank");
            } catch (Exception ignored) {
            }
        }

        titleText.setText("Waiting for a song");
        artistText.setText(
                "Choose another song using the paired phone."
        );
        statusText.setText(
                "CONNECTED — WAITING FOR PHONE PLAYBACK"
        );
    }

    @Override
    public void onBackPressed() {
        finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemUi();

        if (player != null) {
            player.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (player != null) {
            player.onPause();
        }

        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;

        if (sessionController != null) {
            sessionController.unregisterStageHandler(this);
        }

        if (player != null) {
            try {
                player.stopLoading();
                player.loadUrl("about:blank");
                player.removeAllViews();
                player.destroy();
            } catch (Exception ignored) {
            }

            player = null;
        }

        super.onDestroy();
    }
}
