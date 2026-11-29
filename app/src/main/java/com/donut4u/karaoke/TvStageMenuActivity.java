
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

    private static final int BG = Color.rgb(5, 12, 18);
    private static final int PANEL = Color.rgb(18, 42, 48);
    private static final int PANEL_DARK = Color.rgb(10, 25, 32);
    private static final int GREEN = Color.rgb(50, 220, 130);
    private static final int WHITE = Color.WHITE;
    private static final int MUTED = Color.rgb(190, 205, 210);

    private LinearLayout root;
    private LinearLayout modeChoiceContainer;
    private LinearLayout pairingContainer;
    private LinearLayout stageButtonsContainer;

    private TextView tvPairingCodeText;
    private TextView tvPairingStatusText;
    private Button stage4TvButton;

    private TvSessionController sessionController;

    private boolean pairingMode = false;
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
                            code == null ? "------" : code
                    );
                }

                if (!phonePaired && tvPairingStatusText != null) {
                    tvPairingStatusText.setText(
                            "READY - ENTER THIS CODE ON YOUR PHONE"
                    );
                }
            });
        }

        @Override
        public void onStatusChanged(String message) {
            runOnUiThread(() -> handleConnectionStatus(message));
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
            // The active stage handles phone search commands.
        }

        @Override
        public void onPhoneTextInput(
                String target,
                String text,
                String action
        ) {
            // The active stage handles phone keyboard commands.
        }

        @Override
        public void onPhoneStateReceived(
                JSONObject state,
                long sequence
        ) {
            runOnUiThread(() -> handlePhoneState(state));
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        buildMenu();
        showModeChoice();
    }

    private void showModeChoice() {
        pairingMode = false;
        phonePaired = false;

        if (modeChoiceContainer != null) {
            modeChoiceContainer.setVisibility(View.VISIBLE);
        }

        if (pairingContainer != null) {
            pairingContainer.setVisibility(View.GONE);
        }

        updateStageMenuVisibility();
    }

    private void selectPhonePairing() {
        pairingMode = true;
        phonePaired = false;

        if (modeChoiceContainer != null) {
            modeChoiceContainer.setVisibility(View.GONE);
        }

        if (pairingContainer != null) {
            pairingContainer.setVisibility(View.VISIBLE);
        }

        if (tvPairingCodeText != null) {
            tvPairingCodeText.setText("------");
        }

        if (tvPairingStatusText != null) {
            tvPairingStatusText.setText(
                    "STARTING PHONE CONNECTION..."
            );
        }

        updateStageMenuVisibility();
        startTvSession();
    }

    private void selectTvRemoteOnly() {
        pairingMode = false;
        phonePaired = false;

        if (modeChoiceContainer != null) {
            modeChoiceContainer.setVisibility(View.GONE);
        }

        if (pairingContainer != null) {
            pairingContainer.setVisibility(View.GONE);
        }

        updateStageMenuVisibility();

        if (stageButtonsContainer != null) {
            stageButtonsContainer.setVisibility(View.VISIBLE);
        }

        if (stage4TvButton != null) {
            stage4TvButton.setVisibility(View.VISIBLE);
        }

        if (stageButtonsContainer != null
                && stageButtonsContainer.getChildCount() > 0) {
            stageButtonsContainer.getChildAt(0).requestFocus();
        }
    }

    private void startTvSession() {
        sessionController =
                TvSessionController.getInstance(
                        getApplicationContext()
                );

        sessionController.startSession(sessionObserver);
        sessionController.setObserver(sessionObserver);

        String currentCode =
                sessionController.getPairingCode();

        if (currentCode != null
                && !currentCode.isEmpty()
                && tvPairingCodeText != null) {

            tvPairingCodeText.setText(currentCode);
        }
    }

    private void handleConnectionStatus(String message) {
        if (tvPairingStatusText != null && message != null) {
            tvPairingStatusText.setText(message);
        }

        if (message == null) return;

        if (message.contains("Phone controller connected.")) {
            phonePaired = true;
            lastOpenedStage = -1;

            updateStageMenuVisibility();
            openPhoneMonitor();
            return;
        }

        if (message.contains("Phone disconnected.")
                || message.contains("Phone connection ended.")) {

            phonePaired = false;
            openingStage = false;
            lastOpenedStage = -1;

            if (tvPairingCodeText != null
                    && sessionController != null) {

                String code = sessionController.getPairingCode();

                tvPairingCodeText.setText(
                        code == null || code.isEmpty()
                                ? "------" : code
                );
            }

            updateStageMenuVisibility();

            if (pairingMode && tvPairingStatusText != null) {
                tvPairingStatusText.setText(
                        "PHONE DISCONNECTED - WAITING FOR RECONNECTION"
                );
            }
        }
    }

    private void openPhoneMonitor() {
        if (openingStage || isFinishing()) return;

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
        if (state == null || !phonePaired) return;

        int stage = state.optInt("stage", -1);

        if (stage < 1 || stage > 4) return;

        if (openingStage || lastOpenedStage == stage) return;

        lastOpenedStage = stage;

        if (sessionController != null) {
            sessionController.setActiveStage(stage);
        }
    }

    private void updateStageMenuVisibility() {
        boolean showLocalStages = !pairingMode && !phonePaired;

        if (stageButtonsContainer != null) {
            stageButtonsContainer.setVisibility(
                    showLocalStages ? View.VISIBLE : View.GONE
            );
        }

        if (stage4TvButton != null) {
            stage4TvButton.setVisibility(
                    showLocalStages ? View.VISIBLE : View.GONE
            );
        }
    }

    private void buildMenu() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);

        root = new LinearLayout(this);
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
        subtitle.setText("CHOOSE HOW TO USE YOUR TV");
        subtitle.setTextColor(WHITE);
        subtitle.setTextSize(18);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, dp(10), 0, dp(24));
        root.addView(subtitle, matchWrap());

        buildModeChoices();
        buildPairingPanel();
        buildStageButtons();

        setContentView(scroll);
        showModeChoice();
    }

    private void buildModeChoices() {
        modeChoiceContainer = new LinearLayout(this);
        modeChoiceContainer.setOrientation(LinearLayout.VERTICAL);
        modeChoiceContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        modeChoiceContainer.setPadding(
                dp(18), dp(18), dp(18), dp(18)
        );
        modeChoiceContainer.setBackground(background(PANEL_DARK));

        TextView prompt = new TextView(this);
        prompt.setText("SELECT YOUR CONTROL METHOD");
        prompt.setTextColor(WHITE);
        prompt.setTextSize(17);
        prompt.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        prompt.setGravity(Gravity.CENTER);
        prompt.setPadding(0, 0, 0, dp(18));
        modeChoiceContainer.addView(prompt, matchWrap());

        Button phoneButton = createMenuButton(
                "PHONE PAIRING\nControl karaoke using your phone"
        );
        phoneButton.setOnClickListener(v -> selectPhonePairing());

        LinearLayout.LayoutParams phoneParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(86)
                );
        phoneParams.bottomMargin = dp(14);
        modeChoiceContainer.addView(phoneButton, phoneParams);

        Button remoteButton = createMenuButton(
                "TV REMOTE ONLY\nUse the TV remote and TV keyboard"
        );
        remoteButton.setOnClickListener(v -> selectTvRemoteOnly());

        LinearLayout.LayoutParams remoteParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(86)
                );
        modeChoiceContainer.addView(remoteButton, remoteParams);

        root.addView(modeChoiceContainer, matchWrap());
    }

    private void buildPairingPanel() {
        pairingContainer = new LinearLayout(this);
        pairingContainer.setOrientation(LinearLayout.VERTICAL);
        pairingContainer.setGravity(Gravity.CENTER_HORIZONTAL);
        pairingContainer.setPadding(
                dp(20), dp(18), dp(20), dp(18)
        );
        pairingContainer.setBackground(background(PANEL_DARK));

        TextView pairingLabel = new TextView(this);
        pairingLabel.setText("PHONE PAIRING CODE");
        pairingLabel.setTextColor(WHITE);
        pairingLabel.setTextSize(16);
        pairingLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        pairingLabel.setGravity(Gravity.CENTER);
        pairingLabel.setPadding(0, 0, 0, dp(8));
        pairingContainer.addView(pairingLabel, matchWrap());

        tvPairingCodeText = new TextView(this);
        tvPairingCodeText.setText("------");
        tvPairingCodeText.setTextColor(GREEN);
        tvPairingCodeText.setTextSize(42);
        tvPairingCodeText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tvPairingCodeText.setGravity(Gravity.CENTER);
        tvPairingCodeText.setLetterSpacing(0.18f);
        tvPairingCodeText.setPadding(0, dp(4), 0, dp(8));
        pairingContainer.addView(tvPairingCodeText, matchWrap());

        tvPairingStatusText = new TextView(this);
        tvPairingStatusText.setText(
                "STARTING PHONE CONNECTION..."
        );
        tvPairingStatusText.setTextColor(MUTED);
        tvPairingStatusText.setTextSize(14);
        tvPairingStatusText.setGravity(Gravity.CENTER);
        tvPairingStatusText.setPadding(0, 0, 0, dp(14));
        pairingContainer.addView(tvPairingStatusText, matchWrap());

        Button backButton = createMenuButton("BACK TO CONTROL CHOICE");
        backButton.setOnClickListener(v -> {
            if (sessionController != null) {
                sessionController.endSession();
                sessionController = null;
            }

            showModeChoice();
        });

        pairingContainer.addView(backButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(64)
        ));

        root.addView(pairingContainer, matchWrap());
    }

    private void buildStageButtons() {
        stageButtonsContainer = new LinearLayout(this);
        stageButtonsContainer.setOrientation(
                LinearLayout.VERTICAL
        );
        stageButtonsContainer.setGravity(
                Gravity.CENTER_HORIZONTAL
        );

        addStageButton(
                stageButtonsContainer,
                "STAGE 1  -  YOUTUBE KARAOKE",
                1
        );

        addStageButton(
                stageButtonsContainer,
                "STAGE 2  -  KARAOKE STUDIO",
                2
        );

        addStageButton(
                stageButtonsContainer,
                "STAGE 3  -  MIDI / KAR SONGBOOK",
                3
        );

        root.addView(stageButtonsContainer, matchWrap());

        stage4TvButton = createStageButton(
                "STAGE 4  -  TV SONGBOOK",
                4
        );

        LinearLayout.LayoutParams stage4Params = matchWrap();
        stage4Params.topMargin = dp(10);
        root.addView(stage4TvButton, stage4Params);
    }

    private void addStageButton(
            LinearLayout container,
            String label,
            int stage
    ) {
        Button button = createStageButton(label, stage);

        LinearLayout.LayoutParams lp =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(76)
                );

        lp.bottomMargin = dp(14);
        container.addView(button, lp);
    }

    private Button createStageButton(String label, int stage) {
        Button button = createMenuButton(label);

        button.setOnClickListener(v -> {
            if (!pairingMode && !phonePaired) {
                openStage(stage, false);
            }
        });

        return button;
    }

    private Button createMenuButton(String label) {
        Button button = new Button(this);

        button.setText(label);
        button.setTextColor(WHITE);
        button.setTextSize(17);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackground(background(PANEL));
        button.setPadding(
                dp(18), dp(12), dp(18), dp(12)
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
        GradientDrawable drawable = new GradientDrawable();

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

        if (sessionController != null && pairingMode) {
            sessionController.setObserver(sessionObserver);
        }

        if (waitingForStageReturn) {
            waitingForStageReturn = false;
            openingStage = false;
            lastOpenedStage = -1;
        }

        updateStageMenuVisibility();
    }

    @Override
    protected void onDestroy() {
        if (sessionController != null && pairingMode) {
            sessionController.setObserver(null);
        }

        super.onDestroy();
    }
}
