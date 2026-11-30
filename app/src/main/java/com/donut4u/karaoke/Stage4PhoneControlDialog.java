
package com.donut4u.karaoke;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Stage 4 phone controls.
 *
 * This dialog is displayed over the existing phone songbook.
 * Search results come from the Stage 4 songbook stored on the TV.
 * Selecting a result asks the TV to play that TV-side song.
 *
 * All socket requests run on a background thread.
 */
public final class Stage4PhoneControlDialog {

    private static final int BACKGROUND =
            Color.rgb(10, 16, 13);

    private static final int PANEL =
            Color.rgb(25, 39, 30);

    private static final int GREEN =
            Color.rgb(0, 210, 100);

    private static final int WHITE =
            Color.WHITE;

    private static final int MUTED =
            Color.LTGRAY;

    private static final int MAX_RESULTS = 100;

    private static final Handler MAIN =
            new Handler(Looper.getMainLooper());

    private static final ExecutorService NETWORK =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(
                        runnable,
                        "Donut4U-Stage4-Phone-Control"
                );
                thread.setDaemon(true);
                return thread;
            });

    private Stage4PhoneControlDialog() {
    }

    public static void show(Activity activity) {
        if (activity == null
                || activity.isFinishing()
                || activity.isDestroyed()) {
            return;
        }

        if (!PhoneTvConnectionManager.getInstance().isConnected()) {
            Toast.makeText(
                    activity,
                    "Connect your phone to Donut4U TV first.",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(
                dp(activity, 18),
                dp(activity, 16),
                dp(activity, 18),
                dp(activity, 14)
        );
        root.setBackgroundColor(BACKGROUND);

        TextView heading = new TextView(activity);
        heading.setText("STAGE 4 TV CONTROL");
        heading.setTextColor(GREEN);
        heading.setTextSize(21);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        root.addView(
                heading,
                new LinearLayout.LayoutParams(
                        -1,
                        dp(activity, 42)
                )
        );

        TextView instructions = new TextView(activity);
        instructions.setText(
                "Search the songs saved on your TV. "
                        + "Tap a result to play it on the TV."
        );
        instructions.setTextColor(WHITE);
        instructions.setTextSize(14);
        instructions.setGravity(Gravity.CENTER);
        instructions.setPadding(
                dp(activity, 4),
                dp(activity, 4),
                dp(activity, 4),
                dp(activity, 12)
        );
        root.addView(instructions);

        EditText searchInput = new EditText(activity);
        searchInput.setSingleLine(true);
        searchInput.setTextColor(WHITE);
        searchInput.setHintTextColor(MUTED);
        searchInput.setHint("Song title, number or file type");
        searchInput.setTextSize(16);
        searchInput.setPadding(
                dp(activity, 12),
                0,
                dp(activity, 12),
                0
        );
        searchInput.setBackground(
                rounded(activity, PANEL, dp(activity, 8))
        );

        root.addView(
                searchInput,
                new LinearLayout.LayoutParams(
                        -1,
                        dp(activity, 52)
                )
        );

        Button searchButton = makeButton(
                activity,
                "SEARCH TV SONGBOOK"
        );

        LinearLayout.LayoutParams searchParams =
                new LinearLayout.LayoutParams(
                        -1,
                        dp(activity, 46)
                );

        searchParams.topMargin = dp(activity, 8);

        root.addView(searchButton, searchParams);

        TextView status = new TextView(activity);
        status.setText("Loading songs from TV...");
        status.setTextColor(MUTED);
        status.setTextSize(13);
        status.setPadding(
                0,
                dp(activity, 10),
                0,
                dp(activity, 8)
        );
        root.addView(status);

        ScrollView resultScroll = new ScrollView(activity);
        resultScroll.setFillViewport(true);

        LinearLayout results = new LinearLayout(activity);
        results.setOrientation(LinearLayout.VERTICAL);
        resultScroll.addView(results);

        LinearLayout.LayoutParams resultsParams =
                new LinearLayout.LayoutParams(
                        -1,
                        0,
                        1f
                );

        root.addView(resultScroll, resultsParams);

        Button closeButton = makeButton(activity, "CLOSE");
        LinearLayout.LayoutParams closeParams =
                new LinearLayout.LayoutParams(
                        -1,
                        dp(activity, 46)
                );

        closeParams.topMargin = dp(activity, 8);

        root.addView(closeButton, closeParams);

        dialog.setContentView(root);
        dialog.setCancelable(true);

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(
                    android.R.color.transparent
            );
        }

        closeButton.setOnClickListener(v -> dialog.dismiss());

        searchButton.setOnClickListener(v -> {
            String query = searchInput.getText() == null
                    ? ""
                    : searchInput.getText().toString().trim();

            searchTvSongbook(
                    activity,
                    dialog,
                    query,
                    status,
                    results,
                    searchButton
            );
        });

        searchInput.setOnEditorActionListener(
                (view, actionId, event) -> {
                    String query = searchInput.getText() == null
                            ? ""
                            : searchInput.getText().toString().trim();

                    searchTvSongbook(
                            activity,
                            dialog,
                            query,
                            status,
                            results,
                            searchButton
                    );

                    return true;
                }
        );

        dialog.show();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(
                    (int) (activity.getResources()
                            .getDisplayMetrics().widthPixels * 0.94f),
                    (int) (activity.getResources()
                            .getDisplayMetrics().heightPixels * 0.82f)
            );
        }

        searchTvSongbook(
                activity,
                dialog,
                "",
                status,
                results,
                searchButton
        );
    }

    private static void searchTvSongbook(
            Activity activity,
            Dialog dialog,
            String query,
            TextView status,
            LinearLayout results,
            Button searchButton
    ) {
        if (!isScreenAvailable(activity, dialog)) {
            return;
        }

        if (!PhoneTvConnectionManager.getInstance().isConnected()) {
            status.setText(
                    "TV disconnected. Reconnect your phone to the TV."
            );
            results.removeAllViews();
            return;
        }

        searchButton.setEnabled(false);
        status.setText("Searching the Stage 4 TV songbook...");
        results.removeAllViews();

        NETWORK.execute(() -> {
            JSONObject response;

            try {
                JSONObject request = new JSONObject();
                request.put("type", "get_results");
                request.put("query", query);

                response = PhoneTvConnectionManager
                        .getInstance()
                        .request(request);

            } catch (Exception error) {
                MAIN.post(() -> {
                    if (!isScreenAvailable(activity, dialog)) {
                        return;
                    }

                    searchButton.setEnabled(true);
                    status.setText(
                            "TV search failed: "
                                    + safeMessage(error)
                    );
                });
                return;
            }

            JSONArray songs = response.optJSONArray("songs");
            int total = response.optInt(
                    "count",
                    songs == null ? 0 : songs.length()
            );

            MAIN.post(() -> {
                if (!isScreenAvailable(activity, dialog)) {
                    return;
                }

                searchButton.setEnabled(true);
                results.removeAllViews();

                if (songs == null || songs.length() == 0) {
                    status.setText(
                            total == 0
                                    ? "No matching songs found on the TV."
                                    : "No results were returned. Search again."
                    );
                    return;
                }

                int shown = Math.min(
                        songs.length(),
                        MAX_RESULTS
                );

                status.setText(
                        "TV SONGS FOUND: " + total
                                + "  |  SHOWING: " + shown
                );

                for (int i = 0; i < shown; i++) {
                    JSONObject song;

                    try {
                        song = songs.getJSONObject(i);
                    } catch (Exception ignored) {
                        continue;
                    }

                    addSongResult(
                            activity,
                            dialog,
                            results,
                            status,
                            song
                    );
                }
            });
        });
    }

    private static void addSongResult(
            Activity activity,
            Dialog dialog,
            LinearLayout results,
            TextView status,
            JSONObject song
    ) {
        String number = song.optString("number", "").trim();
        String title = song.optString("title", "").trim();
        String type = song.optString("type", "").trim();

        if (title.isEmpty()) {
            title = "Untitled song";
        }

        // Keep the value immutable for use inside click callbacks.
        final String selectedTitle = title;

        String label = number.isEmpty()
                ? selectedTitle
                : number + "  •  " + selectedTitle;

        if (!type.isEmpty()) {
            label += "\n" + type;
        }

        Button resultButton = makeButton(activity, label);
        resultButton.setGravity(Gravity.CENTER_VERTICAL);
        resultButton.setTextSize(13);
        resultButton.setPadding(
                dp(activity, 12),
                dp(activity, 8),
                dp(activity, 12),
                dp(activity, 8)
        );

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        -1,
                        dp(activity, 58)
                );

        params.bottomMargin = dp(activity, 7);

        results.addView(resultButton, params);

        resultButton.setOnClickListener(v -> {
            if (!isScreenAvailable(activity, dialog)) {
                return;
            }

            if (!PhoneTvConnectionManager.getInstance().isConnected()) {
                status.setText(
                        "TV disconnected. Reconnect your phone to the TV."
                );
                return;
            }

            setResultButtonsEnabled(results, false);
            status.setText("Sending song selection to TV...");

            JSONObject selectedSong = new JSONObject();

            try {
                selectedSong.put("number", number);
                selectedSong.put("title", selectedTitle);
                selectedSong.put("type", type);
                selectedSong.put(
                        "uri",
                        song.optString("uri", "")
                );

                JSONObject request = new JSONObject();
                request.put("type", "select_song");
                request.put("song", selectedSong);

                NETWORK.execute(() -> {
                    try {
                        JSONObject response =
                                PhoneTvConnectionManager
                                        .getInstance()
                                        .request(request);

                        boolean selected =
                                response.optBoolean("selected", false);

                        String message = response.optString(
                                "message",
                                selected
                                        ? "Song selected on TV."
                                        : "TV could not select this song."
                        );

                        MAIN.post(() -> {
                            if (!isScreenAvailable(activity, dialog)) {
                                return;
                            }

                            setResultButtonsEnabled(results, true);
                            status.setText(message);

                            if (selected) {
                                Toast.makeText(
                                        activity,
                                        "Playing on Donut4U TV: " + selectedTitle,
                                        Toast.LENGTH_LONG
                                ).show();
                            }
                        });

                    } catch (Exception error) {
                        MAIN.post(() -> {
                            if (!isScreenAvailable(activity, dialog)) {
                                return;
                            }

                            setResultButtonsEnabled(results, true);
                            status.setText(
                                    "Could not send song to TV: "
                                            + safeMessage(error)
                            );
                        });
                    }
                });

            } catch (Exception error) {
                setResultButtonsEnabled(results, true);
                status.setText("Could not prepare the song selection.");
            }
        });
    }

    private static void setResultButtonsEnabled(
            LinearLayout results,
            boolean enabled
    ) {
        if (results == null) {
            return;
        }

        for (int i = 0; i < results.getChildCount(); i++) {
            View child = results.getChildAt(i);
            child.setEnabled(enabled);
        }
    }

    private static boolean isScreenAvailable(
            Activity activity,
            Dialog dialog
    ) {
        return activity != null
                && !activity.isFinishing()
                && !activity.isDestroyed()
                && dialog != null
                && dialog.isShowing();
    }

    private static Button makeButton(
            Activity activity,
            String text
    ) {
        Button button = new Button(activity);
        button.setText(text);
        button.setTextColor(WHITE);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackground(
                rounded(activity, Color.rgb(20, 125, 65), dp(activity, 8))
        );
        return button;
    }

    private static GradientDrawable rounded(
            Activity activity,
            int color,
            int radius
    ) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private static int dp(Activity activity, float value) {
        return (int) (
                value * activity.getResources()
                        .getDisplayMetrics().density + 0.5f
        );
    }

    private static String safeMessage(Exception error) {
        if (error == null
                || error.getMessage() == null
                || error.getMessage().trim().isEmpty()) {
            return "Connection error";
        }

        return error.getMessage();
    }
}
