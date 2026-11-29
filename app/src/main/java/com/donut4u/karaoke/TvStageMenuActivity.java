
package com.donut4u.karaoke;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

public class TvStageMenuActivity extends Activity {

    public static final String EXTRA_TV_MODE =
            "com.donut4u.karaoke.EXTRA_TV_MODE";

    public static final String EXTRA_TV_STAGE1 =
            "com.donut4u.karaoke.EXTRA_TV_STAGE1";

    public static final String EXTRA_TV_PHONE_CONTROLLED =
            "com.donut4u.karaoke.EXTRA_TV_PHONE_CONTROLLED";

    private static final int BG = Color.rgb(5, 10, 15);
    private static final int PANEL = Color.rgb(20, 35, 42);
    private static final int GREEN = Color.rgb(50, 220, 130);
    private static final int WHITE = Color.WHITE;
    private static final int MUTED = Color.rgb(185, 200, 205);

    private LinearLayout choiceContainer;
    private LinearLayout pairingContainer;
    private LinearLayout stageButtonsContainer;

    private TextView tvPairingCodeText;
    private TextView tvPairingStatusText;

    private Button pairPhoneButton;
    private Button tvRemoteButton;

    private TvSessionController sessionController;

    private boolean phonePairingMode = false;
    private boolean phonePaired = false;
    private boolean openingStage = false;
    private boolean waitingForStageReturn = false;

    private int lastOpenedStage = -1;

    private final TvSessionController.Observer sessionObserver =
            new TvSessionController.Observer() {

        @Override
        public void onPairingCodeReady(String code) {
            runOnUiThread(() -> {
                if (tvPairingCodeText != null) {
                    tvPairingCodeText.setText(
                            code == null || code.isEmpty()
                                    ? "------"
                                    : code
                    );
                }

                if (!phonePaired
                        && tvPairingStatusText != null) {
                    tvPairingStatusText.setText(
                            "READY - ENTER THIS CODE ON YOUR PHONE"
                    );
                }
            });
        }

        @Override
        public void onStatusChanged(String message) {
            runOnUiThread(() ->
                    handleConnectionStatus(message)
            );
        }

        @Override
        public void onError(String message) {
            runOnUiThread(() -> {
                if (tvPairingStatusText != null) {
                    tvPairingStatusText.setText(
                            "CONNECTION ERROR: " + message
                    );
                }
            });
        }

        @Override
        public void onPhoneSearchRequested(String songTitle) {
            // The active TV screen handles phone search.
        }

        @Override
        public void onPhoneTextInput(
                String target,
                String text,
                String action
        ) {
            // The active TV screen handles phone keyboard input.
        }

        @Override
        public void onPhoneStateReceived(
                JSONObject state,
                long sequence
        ) {
            runOnUiThread(() ->
                    handlePhoneState(state)
            );
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        sessionController =
                TvSessionController.getInstance(
                        getApplicationContext()
                );

        buildMenu();
        showModeChoices();
    }

    private void showModeChoices() {
        phonePairingMode = false;
        phonePaired = false;

        choiceContainer.setVisibility(View.VISIBLE);
        pairingContainer.setVisibility(View.GONE);
        stageButtonsContainer.setVisibility(View.GONE);

        if (tvPairingCodeText != null) {
            tvPairingCodeText.setText("------");
        }

        if (tvPairingStatusText != null) {
            tvPairingStatusText.setText(
                    "Choose how you want to control karaoke."
            );
        }
    }

    private void choosePhonePairing() {
        if (phonePairingMode) {
            return;
        }

        phonePairingMode = true;
        phonePaired = false;
        openingStage = false;
        lastOpenedStage = -1;

        choiceContainer.setVisibility(View.GONE);
        pairingContainer.setVisibility(View.VISIBLE);
        stageButtonsContainer.setVisibility(View.GONE);

        tvPairingCodeText.setText("------");
        tvPairingStatusText.setText(
                "STARTING PHONE CONNECTION..."
        );

        startTvSession();
    }

    private void chooseTvRemoteOnly() {
        phonePairingMode = false;
        phonePaired = false;
        openingStage = false;
        lastOpenedStage = -1;

        choiceContainer.setVisibility(View.GONE);
        pairingContainer.setVisibility(View.GONE);
        stageButtonsContainer.setVisibility(View.VISIBLE);

        if (sessionController != null
                && sessionController.isSessionStarted()) {
            sessionController.endSession();
        }
    }

    private void startTvSession() {
        if (sessionController == null) {
            sessionController =
                    TvSessionController.getInstance(
                            getApplicationContext()
                    );
        }

        sessionController.startSession(sessionObserver);
        sessionController.setObserver(sessionObserver);

        String currentCode =
                sessionController.getPairingCode();

        if (currentCode != null
                && !currentCode.isEmpty()) {
            tvPairingCodeText.setText(currentCode);
        }
    }

    private void handleConnectionStatus(String message) {
        if (message == null) {
            return;
        }

        if (tvPairingStatusText != null
                && phonePairingMode) {
            tvPairingStatusText.setText(message);
        }

        if (message.contains("Phone controller connected.")) {
            phonePaired = true;
            lastOpenedStage = -1;

            if (tvPairingCodeText != null) {
                tvPairingCodeText.setText("CONNECTED");
            }

            if (tvPairingStatusText != null) {
                tvPairingStatusText.setText(
                        "PHONE CONNECTED - OPENING KARAOKE"
                );
            }

            openPhoneMonitor();
            return;
        }

        if (message.contains("Phone disconnected.")
                || message.contains("Phone connection ended.")) {

            phonePaired = false;
            openingStage = false;
            lastOpenedStage = -1;

            if (phonePairingMode) {
                pairingContainer.setVisibility(View.VISIBLE);
                stageButtonsContainer.setVisibility(View.GONE);

                String currentCode =
                        sessionController == null
                                ? ""
                                : sessionController.getPairingCode();

                if (tvPairingCodeText != null
                        && currentCode != null
                        && !currentCode.isEmpty()) {
                    tvPairingCodeText.setText(currentCode);
                }

                if (tvPairingStatusText != null) {
                    tvPairingStatusText.setText(
                            "PHONE DISCONNECTED - READY TO CONNECT AGAIN"
                    );
                }
            }
        }
    }

    private void openPhoneMonitor() {
        if (openingStage || isFinishing()) {
            return;
        }

        openingStage = true;
        waitingForStageReturn = true;

        Intent monitorIntent = new Intent(
                TvStageMenuActivity.this,
                TvMonitorActivity.class
        );

        monitorIntent.putExtra(
                TvMonitorActivity.EXTRA_TV_MODE,
                true
        );

        startActivity(monitorIntent);
    }

    private void handlePhoneState(JSONObject state) {
        if (state == null || !phonePaired) {
            return;
        }

        int stage = state.optInt("stage", -1);

        if (stage < 1 || stage > 4) {
            return;
        }

        if (openingStage || lastOpenedStage == stage) {
            return;
        }

        lastOpenedStage = stage;

        if (sessionController != null) {
            sessionController.setActiveStage(stage);
        }
    }

    private void buildMenu() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(
                dp(36),
                dp(28),
                dp(36),
                dp(28)
        );

        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("DONUT4U KARAOKE");
        title.setTextColor(GREEN);
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);

        root.addView(title, matchWrap());

        TextView subtitle = new TextView(this);
        subtitle.setText(
                "CHOOSE HOW TO CONTROL YOUR TV"
        );
        subtitle.setTextColor(WHITE);
        subtitle.setTextSize(18);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(10), 0, dp(26));

        root.addView(subtitle, matchWrap());

        choiceContainer = new LinearLayout(this);
        choiceContainer.setOrientation(LinearLayout.VERTICAL);
        choiceContainer.setGravity(Gravity.CENTER_HORIZONTAL);

        pairPhoneButton = createButton(
                "PAIR PHONE",
                GREEN
        );

        pairPhoneButton.setOnClickListener(v ->
                choosePhonePairing()
        );

        LinearLayout.LayoutParams choiceParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(82)
                );

        choiceParams.bottomMargin = dp(18);

        choiceContainer.addView(
                pairPhoneButton,
                choiceParams
        );

        tvRemoteButton = createButton(
                "TV REMOTE ONLY",
                Color.rgb(55, 75, 88)
        );

        tvRemoteButton.setOnClickListener(v ->
                chooseTvRemoteOnly()
        );

        LinearLayout.LayoutParams remoteParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(82)
                );

        choiceContainer.addView(
                tvRemoteButton,
                remoteParams
        );

        root.addView(choiceContainer, matchWrap());

        pairingContainer = new LinearLayout(this);
        pairingContainer.setOrientation(LinearLayout.VERTICAL);
        pairingContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        pairingContainer.setPadding(
                dp(20),
                dp(18),
                dp(20),
                dp(18)
        );
        pairingContainer.setBackground(background(PANEL));

        TextView pairingLabel = new TextView(this);
        pairingLabel.setText("ENTER THIS CODE ON YOUR PHONE");
        pairingLabel.setTextColor(WHITE);
        pairingLabel.setTextSize(18);
        pairingLabel.setTypeface(
                Typeface.DEFAULT,
                Typeface.BOLD
        );
        pairingLabel.setGravity(Gravity.CENTER);

        pairingContainer.addView(
                pairingLabel,
                matchWrap()
        );

        tvPairingCodeText = new TextView(this);
        tvPairingCodeText.setText("------");
        tvPairingCodeText.setTextColor(GREEN);
        tvPairingCodeText.setTextSize(48);
        tvPairingCodeText.setTypeface(
                Typeface.DEFAULT,
                Typeface.BOLD
        );
        tvPairingCodeText.setGravity(Gravity.CENTER);
        tvPairingCodeText.setLetterSpacing(0.20f);
        tvPairingCodeText.setPadding(
                0,
                dp(12),
                0,
                dp(12)
        );

        pairingContainer.addView(
                tvPairingCodeText,
                matchWrap()
        );

        tvPairingStatusText = new TextView(this);
        tvPairingStatusText.setText(
                "STARTING PHONE CONNECTION..."
        );
        tvPairingStatusText.setTextColor(MUTED);
        tvPairingStatusText.setTextSize(15);
        tvPairingStatusText.setGravity(Gravity.CENTER);
        tvPairingStatusText.setPadding(
                0,
                dp(4),
                0,
                dp(12)
        );

        pairingContainer.addView(
                tvPairingStatusText,
                matchWrap()
        );

        Button backButton = createButton(
                "BACK",
                Color.rgb(55, 75, 88)
        );

        backButton.setOnClickListener(v -> {
            if (sessionController != null) {
                sessionController.endSession();
            }

            showModeChoices();
        });

        pairingContainer.addView(
                backButton,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(60)
                )
        );

        root.addView(pairingContainer, matchWrap());

        stageButtonsContainer = new LinearLayout(this);
        stageButtonsContainer.setOrientation(
                LinearLayout.VERTICAL
        );
        stageButtonsContainer.setGravity(
                Gravity.CENTER_HORIZONTAL
        );

        addStageButton(
                stageButtonsContainer,
                "STAGE 1 - YOUTUBE KARAOKE",
                1
        );

        addStageButton(
                stageButtonsContainer,
                "STAGE 2 - KARAOKE STUDIO",
                2
        );

        addStageButton(
                stageButtonsContainer,
                "STAGE 3 - MIDI / KAR SONGBOOK",
                3
        );

        addStageButton(
                stageButtonsContainer,
                "STAGE 4 - TV SONGBOOK",
                4
        );

        Button changeModeButton = createButton(
                "CHANGE CONTROL MODE",
                Color.rgb(55, 75, 88)
        );

        changeModeButton.setOnClickListener(v ->
                showModeChoices()
        );

        LinearLayout.LayoutParams changeParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(62)
                );

        changeParams.topMargin = dp(12);

        stageButtonsContainer.addView(
                changeModeButton,
                changeParams
        );

        root.addView(stageButtonsContainer, matchWrap());

        setContentView(scroll);
    }

    private void addStageButton(
            LinearLayout root,
            String label,
            int stage
    ) {
        Button button = createButton(label, PANEL);

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(76)
                );

        params.bottomMargin = dp(14);

        root.addView(button, params);

        button.setOnClickListener(v ->
                openStage(stage, false)
        );
    }

    private Button createButton(
            String label,
            int color
    ) {
        Button button = new Button(this);

        button.setText(label);
        button.setTextColor(WHITE);
        button.setTextSize(17);
        button.setAllCaps(false);
        button.setTypeface(
                Typeface.DEFAULT,
                Typeface.BOLD
        );
        button.setBackground(background(color));
        button.setPadding(
                dp(18),
                dp(14),
                dp(18),
                dp(14)
        );
        button.setFocusable(true);
        button.setFocusableInTouchMode(true);

        return button;
    }

    private void openStage(
            int stage,
            boolean phoneControlled
    ) {
        Class<?> target;

        switch (stage) {
            case 1:
                target = Stage1TvActivity.class;
                break;

            case 2:
                target = KaraokeStudioActivity.class;
                break;

            case 3:
                target = Stage3SongbookActivity.class;
                break;

            case 4:
            default:
                target = Stage4TvActivity.class;
                break;
        }

        if (sessionController != null) {
            sessionController.setActiveStage(stage);
        }

        Intent intent = new Intent(this, target);

        intent.putExtra(EXTRA_TV_MODE, true);
        intent.putExtra(
                EXTRA_TV_PHONE_CONTROLLED,
                phoneControlled
        );

        if (stage == 1) {
            intent.putExtra(EXTRA_TV_STAGE1, true);
        }

        waitingForStageReturn = true;

        startActivity(intent);
    }

    private GradientDrawable background(int color) {
        GradientDrawable drawable =
                new GradientDrawable();

        drawable.setColor(color);
        drawable.setCornerRadius(dp(14));
        drawable.setStroke(dp(2), GREEN);

        return drawable;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
    }

    private int dp(int value) {
        return Math.round(
                value * getResources()
                        .getDisplayMetrics()
                        .density
        );
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (sessionController != null
                && phonePairingMode) {
            sessionController.setObserver(sessionObserver);
        }

        if (waitingForStageReturn) {
            waitingForStageReturn = false;
            openingStage = false;
            lastOpenedStage = -1;
        }
    }

    @Override
    protected void onDestroy() {
        if (sessionController != null
                && phonePairingMode) {
            sessionController.setObserver(null);
        }

        super.onDestroy();
    }
}
