package com.donut4u.karaoke;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class Stage4TvActivity extends Activity {

    private static final String SONGBOOK_PREFS =
            "donut4u_stage4_tv_songbook";

    private static final String STAGE3_PREFS =
            "donut4u_stage3_songbook";

    private static final String SONGS_KEY = "songs_json";

    private static final int REQUEST_IMPORT_TV_SONGS = 4101;

    private static final String EXTRA_NUMBER = "stage4_song_number";
    private static final String EXTRA_TITLE = "stage4_song_title";
    private static final String EXTRA_URI = "stage4_song_uri";
    private static final String EXTRA_TYPE = "stage4_song_type";
    private static final String EXTRA_LRC_URI = "stage4_song_lrc_uri";

    private static final int SONGHUB_SECTOR_SIZE = 2048;
    private static final long MAX_SONGHUB_SLICE_BYTES =
            64L * 1024L * 1024L;

    private static final int BACKGROUND = Color.rgb(8, 20, 25);
    private static final int PANEL = Color.rgb(20, 39, 42);
    private static final int GREEN = Color.rgb(0, 220, 115);
    private static final int WHITE = Color.rgb(245, 250, 247);
    private static final int MUTED = Color.rgb(175, 193, 187);

    private final ArrayList<TvSong> songs = new ArrayList<>();
    private final Set<String> loadedUris = new HashSet<>();

    private SharedPreferences preferences;
    private SharedPreferences stage3Preferences;

    private ListView songList;
    private TextView countLabel;
    private TextView emptyLabel;
    private Button importButton;
    private SongAdapter adapter;

    // Complete songbook, separate from the filtered TV list.
    private final ArrayList<TvSong> allSongs = new ArrayList<>();

    private TvSessionController tvSessionController;
    private TvSessionController.TvCommandHandler tvCommandHandler;

    private final ExecutorService importExecutor =
            Executors.newSingleThreadExecutor();
    private final Handler mainHandler =
            new Handler(Looper.getMainLooper());

    private volatile boolean importInProgress;
    private boolean phoneControlled;
    private boolean activityDestroyed;

    private String phoneSearchQuery = "";

    private int nextNumber = 10000;
    private int totalSavedEntries;
    private int stage3Entries;

    private static final class TvSong {
        final String number;
        final String title;
        final String uri;
        final String type;

        TvSong(String number, String title, String uri, String type) {
            this.number = number;
            this.title = title;
            this.uri = uri;
            this.type = type;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        getWindow().addFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        );

        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );

        preferences = getSharedPreferences(
                SONGBOOK_PREFS,
                MODE_PRIVATE
        );

        stage3Preferences = getSharedPreferences(
                STAGE3_PREFS,
                MODE_PRIVATE
        );

        phoneControlled = getIntent() != null
                && getIntent().getBooleanExtra(
                        TvStageMenuActivity.EXTRA_TV_PHONE_CONTROLLED,
                        false
                );

        loadSongs();
        buildScreen();
        registerPhoneControl();
        saveStage3FilesIntoStage4();
    }

    private int dp(float value) {
        return (int) (
                value * getResources()
                        .getDisplayMetrics().density + 0.5f
        );
    }

    /*
     * Stage 3 and Stage 4 are separate songbooks. When Stage 4 opens,
     * copy accessible local Stage 3 media into Stage 4's private storage.
     * Stage 4 then plays its own durable file:// copy rather than depending
     * on the original document-provider URI remaining available.
     *
     * SongHub virtual MIDI and network URLs are left in the Stage 3 list;
     * they need their own source-specific download/extraction path.
     */
    private void saveStage3FilesIntoStage4() {
        if (activityDestroyed || importInProgress) {
            return;
        }

        final String stage3Json = stage3Preferences.getString(
                SONGS_KEY, "[]"
        );

        importInProgress = true;

        try {
            importExecutor.execute(() -> {
                int saved = 0;
                int skipped = 0;

                try {
                    JSONArray stage3Array = new JSONArray(stage3Json);

                    for (int i = 0; i < stage3Array.length(); i++) {
                        if (Thread.currentThread().isInterrupted()) {
                            break;
                        }

                        JSONObject item = stage3Array.optJSONObject(i);
                        if (item == null) {
                            skipped++;
                            continue;
                        }

                        String source = item.optString("uri", "").trim();
                        String type = item.optString("type", "").trim();
                        String title = item.optString("title", "").trim();

                        if (source.isEmpty()
                                || !isPlayableEntry(title, type, source)) {
                            continue;
                        }

                        Uri uri = Uri.parse(source);
                        String scheme = uri.getScheme();

                        if (!"content".equalsIgnoreCase(scheme)
                                && !"file".equalsIgnoreCase(scheme)) {
                            // SongHub MIDI and web media remain accessible
                            // through their existing Stage 3 source handlers.
                            skipped++;
                            continue;
                        }

                        if (importSong(uri, 0)) {
                            saved++;
                        }
                    }
                } catch (Exception error) {
                    android.util.Log.e(
                            "Stage4TV",
                            "Could not transfer Stage 3 songs into Stage 4.",
                            error
                    );
                }

                final int savedCount = saved;
                final int skippedCount = skipped;

                mainHandler.post(() -> {
                    importInProgress = false;

                    if (activityDestroyed) {
                        return;
                    }

                    loadSongs();

                    if (adapter != null) {
                        adapter.notifyDataSetChanged();
                    }

                    updateCount();

                    if (savedCount > 0) {
                        Toast.makeText(
                                Stage4TvActivity.this,
                                savedCount + " Stage 3 song(s) copied into permanent Stage 4 storage.",
                                Toast.LENGTH_LONG
                        ).show();
                    }

                    android.util.Log.i(
                            "Stage4TV",
                            "Stage 3 to Stage 4 transfer complete. saved="
                                    + savedCount + " skipped=" + skippedCount
                    );
                });
            });
        } catch (Exception error) {
            importInProgress = false;
            android.util.Log.e(
                    "Stage4TV",
                    "Could not start Stage 3 to Stage 4 transfer.",
                    error
            );
        }
    }

    private void loadSongs() {
        songs.clear();
        loadedUris.clear();

        totalSavedEntries = 0;
        stage3Entries = 0;
        nextNumber = 10000;

        loadSongbookArray(
                preferences.getString(SONGS_KEY, "[]"),
                false
        );

        loadSongbookArray(
                stage3Preferences.getString(SONGS_KEY, "[]"),
                true
        );

        allSongs.clear();
        allSongs.addAll(songs);

        applyPhoneSearchFilter(phoneSearchQuery);
    }

    private void loadSongbookArray(String json, boolean fromStage3) {
        try {
            JSONArray array = new JSONArray(
                    json == null ? "[]" : json
            );

            if (fromStage3) {
                stage3Entries = array.length();
            } else {
                totalSavedEntries = array.length();
            }

            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);

                if (object == null) continue;

                String number = object.optString("number", "").trim();
                String title = object.optString("title", "").trim();
                String uriString = object.optString("uri", "").trim();
                String type = object.optString("type", "AUDIO").trim();
                String sourceUri = object.optString("sourceUri", "").trim();

                // A Stage 4 private copy replaces its Stage 3 source entry
                // in the visible list, preventing duplicate song cards.
                if (!fromStage3 && !sourceUri.isEmpty()) {
                    loadedUris.add(sourceUri);
                }

                if (number.isEmpty()
                        || title.isEmpty()
                        || uriString.isEmpty()) {
                    continue;
                }

                updateNextNumber(number);

                if (!isPlayableEntry(title, type, uriString)) {
                    continue;
                }

                if (!loadedUris.add(uriString)) {
                    continue;
                }

                Uri uri;

                try {
                    uri = Uri.parse(uriString);
                } catch (Exception ignored) {
                    continue;
                }

                if (!canReadUri(uri)) {
                    android.util.Log.w(
                            "Stage4TV",
                            "Skipping inaccessible songbook file: " + title
                    );
                    continue;
                }

                songs.add(new TvSong(
                        number,
                        title,
                        uriString,
                        normalizeType(title, type)
                ));
            }

        } catch (Exception e) {
            android.util.Log.e(
                    "Stage4TV",
                    fromStage3
                            ? "Could not load Stage 3 songbook entries."
                            : "Could not load Stage 4 TV songbook.",
                    e
            );
        }
    }

    private boolean canReadUri(Uri uri) {
        if (uri == null) return false;

        String scheme = uri.getScheme();

        if (scheme == null) return false;

        if ("songhub-index".equalsIgnoreCase(scheme)) {
            return false;
        }

        if ("songhub-midi".equalsIgnoreCase(scheme)) {
            return canReadSongHubMidi(uri);
        }

        // Network-backed media is opened by the player itself. Do not
        // reject these Songbook entries merely because they are not
        // local content:// or file:// URIs.
        if ("http".equalsIgnoreCase(scheme)
                || "https".equalsIgnoreCase(scheme)) {
            return true;
        }

        try {
            if ("content".equalsIgnoreCase(scheme)) {
                try (java.io.InputStream input =
                             getContentResolver().openInputStream(uri)) {
                    return input != null;
                }
            }

            if ("file".equalsIgnoreCase(scheme)) {
                java.io.File file = new java.io.File(uri.getPath());
                return file.isFile() && file.canRead();
            }

        } catch (Exception e) {
            android.util.Log.w(
                    "Stage4TV",
                    "File access check failed: " + uri,
                    e
            );
        }

        return false;
    }

    private String normalizeType(String title, String type) {
        String safeType = type == null
                ? ""
                : type.toUpperCase(Locale.ROOT);

        String extension = getExtension(title);

        if ("mid".equals(extension)
                || "midi".equals(extension)
                || "kar".equals(extension)
                || safeType.contains("MIDI")
                || "KAR".equals(safeType)) {
            return "MIDI/KAR";
        }

        if ("mp4".equals(extension)
                || "mkv".equals(extension)
                || "webm".equals(extension)
                || "VIDEO".equals(safeType)) {
            return "VIDEO";
        }

        return "AUDIO";
    }

    private void updateNextNumber(String number) {
        try {
            int value = Integer.parseInt(number);

            if (value >= nextNumber && value < 99999) {
                nextNumber = value + 1;
            }
        } catch (Exception ignored) {
        }
    }

    private String generateNumber() {
        String candidate;

        do {
            candidate = String.format(
                    Locale.US,
                    "%05d",
                    nextNumber++
            );

            if (nextNumber > 99999) {
                nextNumber = 10000;
            }

        } while (numberExists(candidate));

        return candidate;
    }

    private boolean numberExists(String number) {
        try {
            JSONArray array = new JSONArray(
                    preferences.getString(SONGS_KEY, "[]")
            );

            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.optJSONObject(i);

                if (object != null
                        && number.equals(
                                object.optString("number", ""))) {
                    return true;
                }
            }
        } catch (Exception ignored) {
        }

        return false;
    }

    private boolean isPlayableEntry(
            String title,
            String type,
            String uriString
    ) {
        String safeTitle = title == null
                ? ""
                : title.toLowerCase(Locale.ROOT);

        String safeType = type == null
                ? ""
                : type.toUpperCase(Locale.ROOT);

        String safeUri = uriString == null
                ? ""
                : uriString.toLowerCase(Locale.ROOT);

        if ("CATALOG".equals(safeType)
                || "SOUNDFONT".equals(safeType)
                || "LYRICS".equals(safeType)
                || safeTitle.endsWith(".sf2")
                || safeTitle.endsWith(".lrc")) {
            return false;
        }

        return !safeUri.startsWith("songhub-index://");
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.setPadding(
                dp(54),
                dp(18),
                dp(54),
                dp(16)
        );

        TextView brand = new TextView(this);
        brand.setText("DONUT4U KARAOKE");
        brand.setTextColor(GREEN);
        brand.setTextSize(19);
        brand.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brand.setGravity(Gravity.CENTER);

        root.addView(
                brand,
                new LinearLayout.LayoutParams(-1, dp(32))
        );

        TextView heading = new TextView(this);
        heading.setText("STAGE 4 • TV SONGBOOK");
        heading.setTextColor(WHITE);
        heading.setTextSize(29);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, dp(5), 0, dp(5));

        root.addView(
                heading,
                new LinearLayout.LayoutParams(-1, dp(54))
        );

        countLabel = new TextView(this);
        countLabel.setTextColor(MUTED);
        countLabel.setTextSize(15);
        countLabel.setGravity(Gravity.CENTER);
        countLabel.setPadding(0, dp(2), 0, dp(8));

        root.addView(
                countLabel,
                new LinearLayout.LayoutParams(-1, dp(38))
        );

        importButton = new Button(this);
        importButton.setText("IMPORT SONGS FROM THIS TV");
        importButton.setTextSize(17);
        importButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        importButton.setTextColor(Color.BLACK);
        importButton.setAllCaps(false);
        importButton.setBackground(createImportBackground());
        importButton.setFocusable(true);
        importButton.setFocusableInTouchMode(true);
        importButton.setOnClickListener(v -> chooseSongsFromTv());

        LinearLayout.LayoutParams importParams =
                new LinearLayout.LayoutParams(-1, dp(54));

        importParams.bottomMargin = dp(10);
        root.addView(importButton, importParams);

        emptyLabel = new TextView(this);
        emptyLabel.setText(
                "NO PLAYABLE SONG FILES FOUND.\n\n"
                        + "Import MIDI, KAR, audio or video files "
                        + "from this TV."
        );
        emptyLabel.setTextColor(MUTED);
        emptyLabel.setTextSize(18);
        emptyLabel.setGravity(Gravity.CENTER);
        emptyLabel.setPadding(
                dp(20), dp(20), dp(20), dp(20)
        );

        songList = new ListView(this);
        songList.setBackgroundColor(BACKGROUND);
        songList.setDivider(
                new android.graphics.drawable.ColorDrawable(
                        Color.rgb(35, 55, 57)
                )
        );
        songList.setDividerHeight(dp(5));
        songList.setPadding(dp(8), dp(5), dp(8), dp(5));
        songList.setClipToPadding(false);
        songList.setFocusable(true);
        songList.setFocusableInTouchMode(true);
        songList.setItemsCanFocus(false);
        songList.setSelector(createListSelector());

        adapter = new SongAdapter();
        songList.setAdapter(adapter);
        songList.setEmptyView(emptyLabel);

        songList.setOnItemClickListener(
                (parent, view, position, id) -> {
                    if (position >= 0 && position < songs.size()) {
                        playSong(songs.get(position));
                    }
                }
        );

        root.addView(
                songList,
                new LinearLayout.LayoutParams(-1, 0, 1f)
        );

        root.addView(
                emptyLabel,
                new LinearLayout.LayoutParams(-1, 0, 1f)
        );

        TextView instructions = new TextView(this);
        instructions.setText(
                "REMOTE: UP / DOWN to choose  •  OK to select  •  BACK to exit"
        );
        instructions.setTextColor(MUTED);
        instructions.setTextSize(14);
        instructions.setGravity(Gravity.CENTER);
        instructions.setPadding(0, dp(8), 0, 0);

        root.addView(
                instructions,
                new LinearLayout.LayoutParams(-1, dp(30))
        );

        setContentView(root);
        updateCount();

        if (songs.isEmpty()) {
            importButton.requestFocus();
        } else {
            songList.setSelection(0);
            songList.requestFocus();
        }
    }

    private GradientDrawable createImportBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(GREEN);
        background.setCornerRadius(dp(10));
        return background;
    }

    private StateListDrawable createListSelector() {
        StateListDrawable selector = new StateListDrawable();

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.rgb(5, 12, 9));
        focused.setCornerRadius(dp(10));
        focused.setStroke(dp(4), GREEN);

        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(Color.rgb(35, 75, 55));
        pressed.setCornerRadius(dp(10));
        pressed.setStroke(dp(3), GREEN);

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.rgb(18, 34, 37));
        normal.setCornerRadius(dp(10));
        normal.setStroke(dp(1), Color.rgb(40, 65, 65));

        selector.addState(
                new int[]{android.R.attr.state_pressed},
                pressed
        );

        selector.addState(
                new int[]{android.R.attr.state_focused},
                focused
        );

        selector.addState(new int[]{}, normal);

        return selector;
    }

    private void updateCount() {
        if (countLabel == null) return;

        String text = "AVAILABLE SONGS: " + songs.size()
                + "   •   STAGE 4 FILES: " + totalSavedEntries
                + "   •   STAGE 3 ENTRIES: " + stage3Entries;

        if (phoneControlled && !phoneSearchQuery.isEmpty()) {
            text += "   •   PHONE SEARCH: " + phoneSearchQuery;
        }

        countLabel.setText(text);
    }

    /*
     * PHONE SEARCH
     *
     * The full songbook remains in allSongs.
     * The TV ListView displays only the filtered songs list.
     */

    private void applyPhoneSearchFilter(String query) {
        phoneSearchQuery = query == null ? "" : query.trim();

        String needle = phoneSearchQuery.toLowerCase(Locale.ROOT);

        songs.clear();

        for (TvSong song : allSongs) {
            if (song == null) continue;

            if (needle.isEmpty()
                    || song.title.toLowerCase(Locale.ROOT).contains(needle)
                    || song.number.toLowerCase(Locale.ROOT).contains(needle)
                    || song.type.toLowerCase(Locale.ROOT).contains(needle)) {
                songs.add(song);
            }
        }

        if (emptyLabel != null) {
            if (!needle.isEmpty() && songs.isEmpty()) {
                emptyLabel.setText(
                        "NO MATCHING SONGS FOR: " + phoneSearchQuery
                                + "\n\nTry another title or song number from your phone."
                );
            } else {
                emptyLabel.setText(
                        "NO PLAYABLE SONG FILES FOUND.\n\n"
                                + "Import MIDI, KAR, audio or video files "
                                + "from this TV."
                );
            }
        }

        if (adapter != null) {
            adapter.notifyDataSetChanged();
        }

        updateCount();

        if (songList != null && !songs.isEmpty()) {
            songList.setSelection(0);
        }
    }

    private void registerPhoneControl() {
        if (!phoneControlled || activityDestroyed) return;

        if (tvSessionController == null) {
            tvSessionController = TvSessionController.getInstance(this);
        }

        if (tvCommandHandler == null) {
            tvCommandHandler = new TvSessionController.TvCommandHandler() {

                @Override
                public void onPhoneSearchRequested(String songTitle) {
                    if (activityDestroyed) return;

                    runOnUiThread(() -> {
                        if (!activityDestroyed) {
                            applyPhoneSearchFilter(songTitle);
                        }
                    });
                }

                @Override
                public void onPhoneTextInput(
                        String target,
                        String text,
                        String action
                ) {
                    if (activityDestroyed) return;

                    String safeTarget = target == null
                            ? ""
                            : target.toLowerCase(Locale.ROOT);

                    if (safeTarget.isEmpty()
                            || safeTarget.contains("search")
                            || safeTarget.contains("song")) {

                        runOnUiThread(() -> {
                            if (!activityDestroyed) {
                                applyPhoneSearchFilter(text);
                            }
                        });
                    }
                }

                @Override
                public void onPhoneStateReceived(
                        JSONObject state,
                        long sequence
                ) {
                    if (activityDestroyed || state == null) return;

                    int requestedStage = state.optInt("stage", 0);

                    if (requestedStage >= 1 && requestedStage <= 3) {
                        runOnUiThread(() -> {
                            if (!activityDestroyed && !isFinishing()) {
                                Intent monitorIntent = new Intent(
                                        Stage4TvActivity.this,
                                        TvMonitorActivity.class
                                );

                                monitorIntent.addFlags(
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                                );

                                try {
                                    startActivity(monitorIntent);
                                } catch (Exception error) {
                                    android.util.Log.e(
                                            "Stage4TV",
                                            "Could not return to the TV monitor after a phone stage change.",
                                            error
                                    );
                                }
                            }
                        });
                    }
                }

                @Override
                public JSONObject onPhoneRemoteRequest(JSONObject request) {
                    if (activityDestroyed || request == null) return null;

                    String type = request.optString("type", "")
                            .trim()
                            .toLowerCase(Locale.ROOT);

                    if ("get_results".equals(type)) {
                        String query = request.optString(
                                "query",
                                request.optString("search", phoneSearchQuery)
                        );

                        runOnUiThread(() -> {
                            if (!activityDestroyed) {
                                applyPhoneSearchFilter(query);
                            }
                        });

                        return createPhoneSearchResults(query);
                    }

                    if ("select_song".equals(type)) {
                        return handlePhoneSongSelection(request);
                    }

                    return null;
                }
            };
        }

        tvSessionController.registerStageHandler(tvCommandHandler);
        tvSessionController.setActiveStage(4);
    }

    private JSONObject createPhoneSearchResults(String query) {
        JSONObject response = new JSONObject();
        JSONArray resultSongs = new JSONArray();

        String needle = query == null
                ? ""
                : query.trim().toLowerCase(Locale.ROOT);

        try {
            int limit = 100;
            int matched = 0;

            for (TvSong song : allSongs) {
                if (song == null) continue;

                boolean matches = needle.isEmpty()
                        || song.title.toLowerCase(Locale.ROOT).contains(needle)
                        || song.number.toLowerCase(Locale.ROOT).contains(needle)
                        || song.type.toLowerCase(Locale.ROOT).contains(needle);

                if (!matches) continue;

                matched++;

                if (resultSongs.length() >= limit) {
                    continue;
                }

                JSONObject item = new JSONObject();
                item.put("number", song.number);
                item.put("title", song.title);
                item.put("type", song.type);
                item.put("uri", song.uri);

                JSONObject nestedSong = new JSONObject();
                nestedSong.put("number", song.number);
                nestedSong.put("title", song.title);
                nestedSong.put("type", song.type);
                nestedSong.put("uri", song.uri);

                item.put("song", nestedSong);
                resultSongs.put(item);
            }

            response.put("songs", resultSongs);
            response.put("count", matched);
            response.put("returned", resultSongs.length());
            response.put("limit", limit);
            response.put("query", query == null ? "" : query.trim());

        } catch (Exception e) {
            android.util.Log.e(
                    "Stage4TV",
                    "Could not create phone search results.",
                    e
            );
        }

        return response;
    }

    private JSONObject handlePhoneSongSelection(JSONObject request) {
        JSONObject response = new JSONObject();

        try {
            JSONObject nested = request.optJSONObject("song");

            String number = request.optString("number", "").trim();
            String title = request.optString("title", "").trim();
            String uri = request.optString("uri", "").trim();

            if (nested != null) {
                if (number.isEmpty()) {
                    number = nested.optString("number", "").trim();
                }

                if (title.isEmpty()) {
                    title = nested.optString("title", "").trim();
                }

                if (uri.isEmpty()) {
                    uri = nested.optString("uri", "").trim();
                }
            }

            TvSong selected = null;

            // Prefer the exact media URI.
            if (!uri.isEmpty()) {
                for (TvSong song : allSongs) {
                    if (uri.equals(song.uri)) {
                        selected = song;
                        break;
                    }
                }
            }

            // Otherwise match the song number and, when supplied, title.
            if (selected == null && !number.isEmpty()) {
                for (TvSong song : allSongs) {
                    if (number.equals(song.number)
                            && (title.isEmpty()
                            || title.equalsIgnoreCase(song.title))) {
                        selected = song;
                        break;
                    }
                }
            }

            // Title-only selection is accepted only when it is unambiguous.
            if (selected == null && !title.isEmpty()) {
                TvSong titleMatch = null;
                boolean ambiguous = false;

                for (TvSong song : allSongs) {
                    if (title.equalsIgnoreCase(song.title)) {
                        if (titleMatch != null) {
                            ambiguous = true;
                            break;
                        }

                        titleMatch = song;
                    }
                }

                if (!ambiguous) {
                    selected = titleMatch;
                }
            }

            if (selected == null) {
                response.put("selected", false);
                response.put(
                        "message",
                        "Song not found in the Stage 4 TV songbook. Refresh the phone search."
                );
                return response;
            }

            final TvSong songToPlay = selected;

            runOnUiThread(() -> {
                if (!activityDestroyed && !isFinishing()) {
                    playSong(songToPlay);
                }
            });

            response.put("selected", true);
            response.put("number", selected.number);
            response.put("title", selected.title);
            response.put(
                    "message",
                    "Song selected. Opening Stage 4 player on TV."
            );

        } catch (Exception e) {
            android.util.Log.e(
                    "Stage4TV",
                    "Could not handle phone song selection.",
                    e
            );

            try {
                response.put("selected", false);
                response.put(
                        "message",
                        "Could not open the selected TV song."
                );
            } catch (Exception ignored) {
            }
        }

        return response;
    }

    @Override
    protected void onDestroy() {
        activityDestroyed = true;
        importInProgress = false;
        importExecutor.shutdownNow();

        if (tvSessionController != null && tvCommandHandler != null) {
            tvSessionController.unregisterStageHandler(tvCommandHandler);
        }

        // Do not stop the shared TV session or clear the monitor observer.
        super.onDestroy();
    }

    private void chooseSongsFromTv() {
        if (importInProgress || activityDestroyed) {
            return;
        }

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);

        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);

        intent.addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION
                        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        );

        try {
            startActivityForResult(intent, REQUEST_IMPORT_TV_SONGS);
        } catch (Exception e) {
            android.util.Log.e(
                    "Stage4TV",
                    "Could not open TV file picker.",
                    e
            );

            Toast.makeText(
                    this,
                    "Cannot open the TV file picker.",
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    @Override
    protected void onActivityResult(
            int requestCode,
            int resultCode,
            Intent data
    ) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != REQUEST_IMPORT_TV_SONGS
                || resultCode != RESULT_OK
                || data == null) {
            return;
        }

        ArrayList<Uri> selectedUris = new ArrayList<>();
        ClipData clip = data.getClipData();

        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) {
                    selectedUris.add(uri);
                }
            }
        } else if (data.getData() != null) {
            selectedUris.add(data.getData());
        }

        if (selectedUris.isEmpty() || importInProgress) {
            return;
        }

        final int permissionFlags = data.getFlags();
        importInProgress = true;

        if (importButton != null) {
            importButton.setEnabled(false);
            importButton.setText("SAVING FILES...");
        }

        if (songList != null) {
            songList.setVisibility(View.INVISIBLE);
        }

        if (countLabel != null) {
            countLabel.setText("COPYING SONG FILES TO TV STORAGE...");
        }

        try {
            importExecutor.execute(() -> {
                int imported = 0;
                int skipped = 0;

                for (Uri uri : selectedUris) {
                    if (Thread.currentThread().isInterrupted()) {
                        skipped++;
                        continue;
                    }

                    if (importSong(uri, permissionFlags)) {
                        imported++;
                    } else {
                        skipped++;
                    }
                }

                final int importedCount = imported;
                final int skippedCount = skipped;

                mainHandler.post(() -> {
                    if (activityDestroyed) {
                        return;
                    }

                    importInProgress = false;

                    if (importButton != null) {
                        importButton.setEnabled(true);
                        importButton.setText(
                                "IMPORT SONGS FROM THIS TV"
                        );
                    }

                    if (songList != null) {
                        songList.setVisibility(View.VISIBLE);
                    }

                    loadSongs();

                    if (adapter != null) {
                        adapter.notifyDataSetChanged();
                    }

                    updateCount();

                    Toast.makeText(
                            this,
                            "Imported: " + importedCount
                                    + "   Skipped: " + skippedCount,
                            Toast.LENGTH_LONG
                    ).show();

                    if (!songs.isEmpty() && songList != null) {
                        songList.setSelection(0);
                        songList.requestFocus();
                    } else if (importButton != null) {
                        importButton.requestFocus();
                    }
                });
            });

        } catch (RuntimeException error) {
            importInProgress = false;

            if (importButton != null) {
                importButton.setEnabled(true);
                importButton.setText("IMPORT SONGS FROM THIS TV");
            }

            if (songList != null) {
                songList.setVisibility(View.VISIBLE);
            }

            updateCount();

            android.util.Log.e(
                    "Stage4TV",
                    "Could not start background TV Songbook import.",
                    error
            );
        }
    }

    private boolean importSong(Uri uri, int flags) {
        if (uri == null) return false;

        String sourceUri = uri.toString();

        if (sourceUri.trim().isEmpty()) {
            return false;
        }

        // Remember the source URI separately from the private copied file.
        // Re-importing the same provider item should not create duplicates.
        try {
            JSONArray savedSongs = new JSONArray(
                    preferences.getString(SONGS_KEY, "[]")
            );

            for (int i = 0; i < savedSongs.length(); i++) {
                JSONObject item = savedSongs.optJSONObject(i);
                if (item != null
                        && sourceUri.equals(
                                item.optString("sourceUri", "")
                        )) {
                    return false;
                }
            }
        } catch (Exception error) {
            android.util.Log.w(
                    "Stage4TV",
                    "Could not check for an existing imported source.",
                    error
            );
        }

        String fileName = getFileName(uri);
        String extension = getExtension(fileName);

        if (!isSupported(extension)) {
            android.util.Log.w(
                    "Stage4TV",
                    "Skipped unsupported TV import: " + fileName
            );
            return false;
        }

        String number = generateNumber();
        File copiedFile = null;
        File temporaryFile = null;

        try {
            File directory = new File(
                    getFilesDir(),
                    "stage4_tv_songbook"
            );

            if (!directory.exists() && !directory.mkdirs()) {
                throw new IOException(
                        "Could not create permanent TV Songbook storage."
                );
            }

            String safeName = fileName.replaceAll(
                    "[^A-Za-z0-9._-]",
                    "_"
            );

            if (safeName.length() > 120) {
                safeName = safeName.substring(
                        safeName.length() - 120
                );
            }

            if (safeName.trim().isEmpty()) {
                safeName = "song." + extension;
            }

            copiedFile = new File(
                    directory,
                    number + "_" + safeName
            );

            temporaryFile = new File(
                    directory,
                    number + "_" + safeName + ".partial"
            );

            if (temporaryFile.exists()) temporaryFile.delete();
            if (copiedFile.exists()) {
                throw new IOException(
                        "The TV Songbook file name already exists."
                );
            }

            InputStream sourceInput;

            String sourceScheme = uri.getScheme();
            if ("file".equalsIgnoreCase(sourceScheme)) {
                String localPath = uri.getPath();
                if (localPath == null || localPath.trim().isEmpty()) {
                    throw new IOException(
                            "The selected local file has no readable path."
                    );
                }

                File localFile = new File(localPath);
                if (!localFile.isFile() || !localFile.canRead()) {
                    throw new IOException(
                            "The selected local file cannot be read."
                    );
                }

                sourceInput = new java.io.FileInputStream(localFile);
            } else if ("content".equalsIgnoreCase(sourceScheme)) {
                sourceInput = getContentResolver().openInputStream(uri);
            } else {
                throw new IOException(
                        "Unsupported source file location: " + sourceScheme
                );
            }

            try (InputStream input = sourceInput;
                 FileOutputStream output =
                         new FileOutputStream(temporaryFile)) {

                if (input == null) {
                    throw new IOException(
                            "Android could not open the selected source file."
                    );
                }

                byte[] buffer = new byte[64 * 1024];
                int read;

                while ((read = input.read(buffer)) != -1) {
                    if (Thread.currentThread().isInterrupted()) {
                        throw new IOException("TV import was cancelled.");
                    }
                    output.write(buffer, 0, read);
                }

                output.flush();
                output.getFD().sync();
            }

            if (!temporaryFile.isFile()
                    || temporaryFile.length() <= 0L) {
                throw new IOException(
                        "The selected file is empty or could not be copied."
                );
            }

            if (!temporaryFile.renameTo(copiedFile)) {
                throw new IOException(
                        "Could not finalize the copied TV Songbook file."
                );
            }

            String copiedUri = Uri.fromFile(copiedFile).toString();

            JSONArray array = new JSONArray(
                    preferences.getString(SONGS_KEY, "[]")
            );

            JSONObject object = new JSONObject();
            object.put("number", number);
            object.put("title", fileName);
            object.put("uri", copiedUri);
            object.put("sourceUri", sourceUri);
            object.put("type", getType(extension));
            object.put("storedBytes", copiedFile.length());

            array.put(object);

            boolean saved = preferences.edit()
                    .putString(SONGS_KEY, array.toString())
                    .commit();

            if (!saved) {
                throw new IOException(
                        "Could not save the TV Songbook entry."
                );
            }

            android.util.Log.i(
                    "Stage4TV",
                    "Imported permanent TV Songbook file: "
                            + fileName
                            + " bytes="
                            + copiedFile.length()
            );

            return true;

        } catch (Exception error) {
            if (temporaryFile != null && temporaryFile.exists()) {
                temporaryFile.delete();
            }

            if (copiedFile != null && copiedFile.exists()) {
                copiedFile.delete();
            }

            android.util.Log.e(
                    "Stage4TV",
                    "Could not permanently import TV song file: " + fileName,
                    error
            );

            return false;
        }
    }

    private String getFileName(Uri uri) {
        String name = null;

        try (Cursor cursor = getContentResolver().query(
                uri,
                null,
                null,
                null,
                null
        )) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(
                        OpenableColumns.DISPLAY_NAME
                );

                if (index >= 0) {
                    name = cursor.getString(index);
                }
            }
        } catch (Exception e) {
            android.util.Log.w(
                    "Stage4TV",
                    "Could not read file name.",
                    e
            );
        }

        if (name == null || name.trim().isEmpty()) {
            name = uri.getLastPathSegment();
        }

        return name == null || name.trim().isEmpty()
                ? "Untitled song"
                : name;
    }

    private String getExtension(String name) {
        if (name == null) return "";

        int dot = name.lastIndexOf('.');

        if (dot < 0 || dot == name.length() - 1) return "";

        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private boolean isSupported(String extension) {
        switch (extension) {
            case "mid":
            case "midi":
            case "kar":
            case "mp3":
            case "wav":
            case "ogg":
            case "m4a":
            case "aac":
            case "lrc":
            case "mp4":
            case "mkv":
            case "webm":
            case "sf2":
                return true;

            default:
                return false;
        }
    }

    private String getType(String extension) {
        switch (extension) {
            case "mid":
            case "midi":
            case "kar":
                return "MIDI/KAR";

            case "lrc":
                return "LYRICS";

            case "sf2":
                return "SOUNDFONT";

            case "mp4":
            case "mkv":
            case "webm":
                return "VIDEO";

            default:
                return "AUDIO";
        }
    }

    private String fileNameWithoutExtension(String name) {
        if (name == null) return "";

        String clean = name.trim().toLowerCase(Locale.ROOT);
        int dot = clean.lastIndexOf('.');

        return dot > 0 ? clean.substring(0, dot) : clean;
    }

    private String normalizeLyricsName(String value) {
        if (value == null) {
            return "";
        }

        String name = value.trim().toLowerCase(Locale.ROOT);

        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            name = name.substring(0, dot);
        }

        name = name.replaceAll(
                "^[\\s\\-_]*\\d{1,8}[\\s\\-_.)]+",
                "");

        return name.replaceAll("[^a-z0-9]+", "");
    }

    private String findMatchingLyricsUri(TvSong mediaSong) {
        if (mediaSong == null) return "";

        String wanted = normalizeLyricsName(mediaSong.title);
        if (wanted.isEmpty()) return "";

        String exactMatch = "";
        String partialMatch = "";
        int partialMatches = 0;

        String[] sources = new String[]{
                preferences.getString(SONGS_KEY, "[]"),
                stage3Preferences.getString(SONGS_KEY, "[]")
        };

        for (String source : sources) {
            try {
                JSONArray saved = new JSONArray(source);

                for (int i = 0; i < saved.length(); i++) {
                    JSONObject item = saved.optJSONObject(i);
                    if (item == null) continue;

                    String type = item.optString("type", "");
                    String title = item.optString("title", "");
                    String uri = item.optString("uri", "");

                    boolean lyricsType =
                            "LYRICS".equalsIgnoreCase(type)
                                    || title.toLowerCase(Locale.ROOT)
                                    .endsWith(".lrc");

                    if (!lyricsType || uri.trim().isEmpty()) {
                        continue;
                    }

                    String candidate = normalizeLyricsName(title);
                    if (candidate.isEmpty()
                            || !canReadUri(Uri.parse(uri))) {
                        continue;
                    }

                    if (wanted.equals(candidate)) {
                        exactMatch = uri;
                        break;
                    }

                    if (candidate.length() >= 5
                            && wanted.length() >= 5
                            && (wanted.contains(candidate)
                            || candidate.contains(wanted))) {
                        partialMatch = uri;
                        partialMatches++;
                    }
                }

                if (!exactMatch.isEmpty()) {
                    break;
                }

            } catch (Exception e) {
                android.util.Log.e(
                        "Stage4TV",
                        "Could not match TV LRC lyrics file.",
                        e
                );
            }
        }

        if (!exactMatch.isEmpty()) {
            return exactMatch;
        }

        // A partial filename match is safe only when it is unique.
        return partialMatches == 1 ? partialMatch : "";
    }

    private void playSong(TvSong song) {
        if (song == null
                || song.uri == null
                || song.uri.trim().isEmpty()) {
            Toast.makeText(
                    this,
                    "This song has no playable media file.",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        final Uri sourceUri;

        try {
            sourceUri = Uri.parse(song.uri);
        } catch (Exception e) {
            Toast.makeText(
                    this,
                    "This song has an invalid media reference.",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        if (!canReadUri(sourceUri)) {
            Toast.makeText(
                    this,
                    "TV cannot access this song file. Reconnect the SongHub library or import the file again.",
                    Toast.LENGTH_LONG
            ).show();
            return;
        }

        if (isSongHubMidi(sourceUri)) {
            extractAndPlaySongHubMidi(song);
            return;
        }

        launchSongPlayer(song, song.uri);
    }

    private void launchSongPlayer(TvSong song, String playableUri) {
        try {
            Intent intent = new Intent(
                    Stage4TvActivity.this,
                    Stage4TvPlayerActivity.class
            );

            intent.putExtra(EXTRA_NUMBER, song.number);
            intent.putExtra(EXTRA_TITLE, song.title);
            intent.putExtra(EXTRA_URI, playableUri);
            intent.putExtra(EXTRA_TYPE, song.type);
            intent.putExtra(
                    EXTRA_LRC_URI,
                    findMatchingLyricsUri(song)
            );

            startActivity(intent);

        } catch (Exception e) {
            android.util.Log.e(
                    "Stage4TV",
                    "Could not open Stage 4 TV player.",
                    e
            );

            Toast.makeText(
                    this,
                    "Could not open the TV karaoke player.",
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private boolean isSongHubMidi(Uri uri) {
        return uri != null
                && "songhub-midi".equalsIgnoreCase(uri.getScheme());
    }

    private boolean canReadSongHubMidi(Uri songHubUri) {
        if (!isSongHubMidi(songHubUri)) {
            return false;
        }

        String blobString = songHubUri.getQueryParameter("blob");
        String offsetString = songHubUri.getQueryParameter("offset");
        String lengthString = songHubUri.getQueryParameter("length");

        if (blobString == null
                || offsetString == null
                || lengthString == null
                || blobString.trim().isEmpty()) {
            return false;
        }

        try {
            long sectorOffset = Long.parseLong(offsetString);
            long sectorLength = Long.parseLong(lengthString);

            if (sectorOffset < 0 || sectorLength <= 0) {
                return false;
            }

            long byteOffset = Math.multiplyExact(
                    sectorOffset,
                    (long) SONGHUB_SECTOR_SIZE
            );

            long byteLength = Math.multiplyExact(
                    sectorLength,
                    (long) SONGHUB_SECTOR_SIZE
            );

            if (byteOffset < 0
                    || byteLength <= 0
                    || byteLength > MAX_SONGHUB_SLICE_BYTES) {
                return false;
            }

            Uri blobUri = Uri.parse(blobString);

            if (!"content".equalsIgnoreCase(blobUri.getScheme())) {
                return false;
            }

            try (InputStream input =
                         getContentResolver().openInputStream(blobUri)) {
                return input != null;
            }

        } catch (Exception e) {
            android.util.Log.w(
                    "Stage4TV",
                    "SongHub MIDI blob is not accessible.",
                    e
            );
            return false;
        }
    }

    private void extractAndPlaySongHubMidi(TvSong song) {
        Toast.makeText(
                this,
                "Preparing MIDI song…",
                Toast.LENGTH_SHORT
        ).show();

        Thread worker = new Thread(() -> {
            try {
                File midiFile = extractSongHubRawMidi(song.uri, song.number);
                String playableUri = midiFile.toURI().toString();

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    launchSongPlayer(song, playableUri);
                });

            } catch (Exception e) {
                android.util.Log.e(
                        "Stage4TV",
                        "Could not extract SongHub MIDI data.",
                        e
                );

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }

                    String message = e.getMessage();
                    if (message == null || message.trim().isEmpty()) {
                        message = "Could not prepare this SongHub MIDI song.";
                    }

                    Toast.makeText(
                            Stage4TvActivity.this,
                            message,
                            Toast.LENGTH_LONG
                    ).show();
                });
            }
        }, "Stage4-SongHub-MIDI");

        worker.setDaemon(true);
        worker.start();
    }

    private File extractSongHubRawMidi(
            String songUri,
            String songNumber
    ) throws IOException {

        Uri songHubUri = Uri.parse(songUri);

        String blobString = songHubUri.getQueryParameter("blob");
        String offsetString = songHubUri.getQueryParameter("offset");
        String lengthString = songHubUri.getQueryParameter("length");

        if (blobString == null
                || offsetString == null
                || lengthString == null
                || blobString.trim().isEmpty()) {
            throw new IOException(
                    "This SongHub entry has no linked blob file. Reconnect the SongHub library."
            );
        }

        long sectorOffset;
        long sectorLength;

        try {
            sectorOffset = Long.parseLong(offsetString);
            sectorLength = Long.parseLong(lengthString);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid SongHub MIDI sector reference.", e);
        }

        if (sectorOffset < 0 || sectorLength <= 0) {
            throw new IOException("Invalid SongHub MIDI data range.");
        }

        final long byteOffset;
        final long byteLength;

        try {
            byteOffset = Math.multiplyExact(
                    sectorOffset,
                    (long) SONGHUB_SECTOR_SIZE
            );
            byteLength = Math.multiplyExact(
                    sectorLength,
                    (long) SONGHUB_SECTOR_SIZE
            );
        } catch (ArithmeticException e) {
            throw new IOException("SongHub MIDI data range is too large.", e);
        }

        if (byteLength > MAX_SONGHUB_SLICE_BYTES) {
            throw new IOException(
                    "SongHub MIDI data exceeds the 64 MB supported limit."
            );
        }

        Uri blobUri = Uri.parse(blobString);

        if (!"content".equalsIgnoreCase(blobUri.getScheme())) {
            throw new IOException("Unsupported SongHub blob location.");
        }

        File directory = new File(getCacheDir(), "stage4_songhub");

        if (!directory.exists() && !directory.mkdirs()) {
            throw new IOException("Cannot create the SongHub MIDI cache folder.");
        }

        String safeNumber = songNumber == null
                ? "song"
                : songNumber.replaceAll("[^A-Za-z0-9_-]", "_");

        if (safeNumber.isEmpty()) {
            safeNumber = "song";
        }

        File destination = new File(directory, safeNumber + ".mid");
        File temporary = new File(directory, safeNumber + ".tmp");

        try (InputStream input =
                     getContentResolver().openInputStream(blobUri)) {

            if (input == null) {
                throw new IOException("Cannot open the SongHub blob file.");
            }

            skipFully(input, byteOffset);

            try (FileOutputStream output = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                long remaining = byteLength;
                int read;

                while (remaining > 0
                        && (read = input.read(
                                buffer,
                                0,
                                (int) Math.min(buffer.length, remaining))) != -1) {
                    output.write(buffer, 0, read);
                    remaining -= read;
                }

                if (remaining != 0) {
                    throw new IOException(
                            "The SongHub blob ended before the indexed MIDI song."
                    );
                }

                output.flush();
            }

        } catch (Exception e) {
            if (temporary.exists()) {
                temporary.delete();
            }

            if (e instanceof IOException) {
                throw (IOException) e;
            }

            throw new IOException(
                    "Could not read the SongHub MIDI data range.",
                    e
            );
        }

        if (temporary.length() < 14) {
            temporary.delete();
            throw new IOException("The selected SongHub data is too short for MIDI.");
        }

        byte[] header = new byte[4];

        try (InputStream check = new FileInputStream(temporary)) {
            if (check.read(header) != 4
                    || header[0] != 'M'
                    || header[1] != 'T'
                    || header[2] != 'h'
                    || header[3] != 'd') {
                temporary.delete();
                throw new IOException(
                        "The selected SongHub data is not a standard MIDI file."
                );
            }
        }

        if (destination.exists() && !destination.delete()) {
            temporary.delete();
            throw new IOException("Cannot replace the cached SongHub MIDI file.");
        }

        if (!temporary.renameTo(destination)) {
            temporary.delete();
            throw new IOException("Cannot save the cached SongHub MIDI file.");
        }

        return destination;
    }

    private void skipFully(InputStream input, long bytes) throws IOException {
        long remaining = bytes;

        while (remaining > 0) {
            long skipped = input.skip(remaining);

            if (skipped > 0) {
                remaining -= skipped;
            } else {
                if (input.read() == -1) {
                    throw new IOException(
                            "The SongHub blob ended before the MIDI song data."
                    );
                }
                remaining--;
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        if (adapter != null && !importInProgress) {
            loadSongs();
            adapter.notifyDataSetChanged();
            updateCount();
        }
    }

    private final class SongAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return songs.size();
        }

        @Override
        public Object getItem(int position) {
            return songs.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(
                int position,
                View convertView,
                android.view.ViewGroup parent
        ) {
            TextView row;

            if (convertView instanceof TextView) {
                row = (TextView) convertView;
            } else {
                row = new TextView(Stage4TvActivity.this);

                row.setTextColor(WHITE);
                row.setTextSize(19);
                row.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(22), dp(8), dp(22), dp(8));
                row.setMinHeight(dp(66));
                row.setMaxLines(2);
                row.setEllipsize(
                        android.text.TextUtils.TruncateAt.END
                );
            }

            TvSong song = songs.get(position);

            row.setText(
                    song.number
                            + "   •   "
                            + song.title
                            + "\n"
                            + song.type.toUpperCase(Locale.ROOT)
            );

            return row;
        }
    }
}
