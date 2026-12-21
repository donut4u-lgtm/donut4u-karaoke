
package com.donut4u.karaoke;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;

public class Stage3SongbookActivity extends Activity {

    private static final String PREFS = "donut4u_stage3_songbook";
    private static final String SONGS_KEY = "songs_json";
    private static final String SELECTED_SOUNDFONT_KEY =
            "selected_soundfont_uri";

    private static final String EXTRA_TV_MODE =
            "com.donut4u.karaoke.EXTRA_TV_MODE";

    private static final int REQUEST_IMPORT_SONGS = 3103;
    private static final int REQUEST_IMPORT_SONGLIST = 3104;
    private static final int REQUEST_IMPORT_SONGHUB_FOLDER = 3105;

    private static final int TV_STAGE_NUMBER = 3;

    private final ArrayList<Song> songs = new ArrayList<>();

    private LinearLayout songList;
    private EditText searchInput;
    private TextView countLabel;
    private SharedPreferences preferences;
    private int nextNumber = 10000;

    private boolean tvMode = false;
    private boolean activityDestroyed = false;

    private TvSessionController tvSessionController;
    private TvSessionController.TvCommandHandler tvCommandHandler;

    private TextView tvKeyboardCodeText;
    private TextView tvKeyboardStatusText;

    private static class Song {
        String number;
        String title;
        String uri;
        String type;

        Song(String number, String title, String uri, String type) {
            this.number = number;
            this.title = title;
            this.uri = uri;
            this.type = type;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        tvMode = getIntent().getBooleanExtra(EXTRA_TV_MODE, false);

        if (!tvMode) {
            Stage3SongQueue.initialize(this);
        }
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);

        loadSongs();
        buildScreen();
        renderSongs("");
    }

    private int dp(float value) {
        return (int) (value *
                getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildScreen() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(12));
        root.setBackgroundColor(Color.rgb(10, 20, 15));

        TextView title = new TextView(this);
        title.setText("DONUT4U KARAOKE");
        title.setTextColor(Color.rgb(80, 255, 150));
        title.setTextSize(25);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title, new LinearLayout.LayoutParams(-1, dp(42)));

        TextView subtitle = new TextView(this);
        subtitle.setText("STAGE 3 • SONGBOOK");
        subtitle.setTextColor(Color.WHITE);
        subtitle.setTextSize(16);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setPadding(0, 0, 0, dp(12));
        root.addView(subtitle);

        Button importButton = makeButton("IMPORT SONGS FROM DEVICE");
        importButton.setOnClickListener(v -> chooseSongs());
        root.addView(importButton, buttonParams());

        Button mediaFireButton =
                makeButton("SEARCH / DOWNLOAD MIDI/KAR (MEDIAFIRE)");

        mediaFireButton.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(
                        Stage3SongbookActivity.this,
                        Stage3MediaFireActivity.class);
                intent.putExtra(EXTRA_TV_MODE, tvMode);
                startActivity(intent);
            } catch (Exception e) {
                android.util.Log.e("Stage3Songbook",
                        "Could not open MediaFire search.", e);

                Toast.makeText(
                        Stage3SongbookActivity.this,
                        "Could not open MediaFire search.",
                        Toast.LENGTH_LONG).show();
            }
        });

        root.addView(mediaFireButton, buttonParams());

        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint("Search song number, title or singer");
        searchInput.setHintTextColor(Color.LTGRAY);
        searchInput.setTextColor(Color.WHITE);
        searchInput.setTextSize(16);
        searchInput.setPadding(dp(12), 0, dp(12), 0);

        if (tvMode) {
            searchInput.setBackground(createTvSearchBackground());
            searchInput.setFocusable(true);
            searchInput.setFocusableInTouchMode(true);
            searchInput.setShowSoftInputOnFocus(false);
            searchInput.setSelectAllOnFocus(false);
            searchInput.setImeOptions(
                    android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        } else {
            searchInput.setBackgroundColor(Color.rgb(35, 48, 40));
        }

        root.addView(searchInput,
                new LinearLayout.LayoutParams(-1, dp(52)));

        // TV-only Stage 3 is controlled with the physical TV remote.
        // Do not show the phone-keyboard pairing panel on the TV.
        if (!tvMode) {
            Button phoneKeyboardButton =
                    makeButton("PAIR / CONTROL TV");

            phoneKeyboardButton.setOnClickListener(v -> {
                try {
                    if (PhoneTvConnectionManager.getInstance().isConnected()) {
                        Stage4PhoneControlDialog.show(
                                Stage3SongbookActivity.this);
                    } else {
                        startActivity(new Intent(
                                Stage3SongbookActivity.this,
                                PhoneRemoteActivity.class));
                    }
                } catch (Exception e) {
                    android.util.Log.e(
                            "Stage3Songbook",
                            "Could not open TV controls.",
                            e);

                    Toast.makeText(
                            Stage3SongbookActivity.this,
                            "Could not open TV controls.",
                            Toast.LENGTH_LONG).show();
                }
            });

            root.addView(phoneKeyboardButton, buttonParams());
        }

        countLabel = new TextView(this);
        countLabel.setTextColor(Color.rgb(140, 255, 180));
        countLabel.setTextSize(13);
        countLabel.setPadding(0, dp(10), 0, dp(8));
        root.addView(countLabel);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        songList = new LinearLayout(this);
        songList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(songList);

        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        Button backButton = makeButton("BACK");
        backButton.setOnClickListener(v -> finish());
        root.addView(backButton, buttonParams());

        setContentView(root);

        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(
                    CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(
                    CharSequence s, int start, int before, int count) {
                renderSongs(s.toString());
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
            }
        });
    }

    private void addTvPhoneKeyboardPanel(LinearLayout root) {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12), dp(8), dp(12), dp(8));
        panel.setBackgroundColor(Color.rgb(18, 38, 27));

        TextView heading = new TextView(this);
        heading.setText("PHONE KEYBOARD CONNECTION");
        heading.setTextColor(Color.rgb(80, 255, 150));
        heading.setTextSize(15);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        heading.setGravity(Gravity.CENTER);
        panel.addView(heading);

        TextView instructions = new TextView(this);
        instructions.setText(
                "Connect your phone and TV to the same Wi-Fi or hotspot.\n"
                        + "Open Donut4U Phone Remote on your phone and enter this code:");
        instructions.setTextColor(Color.WHITE);
        instructions.setTextSize(13);
        instructions.setGravity(Gravity.CENTER);
        instructions.setPadding(0, dp(5), 0, dp(5));
        panel.addView(instructions);

        tvKeyboardCodeText = new TextView(this);
        tvKeyboardCodeText.setText("------");
        tvKeyboardCodeText.setTextColor(Color.rgb(80, 255, 150));
        tvKeyboardCodeText.setTextSize(30);
        tvKeyboardCodeText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tvKeyboardCodeText.setGravity(Gravity.CENTER);
        tvKeyboardCodeText.setLetterSpacing(0.18f);
        panel.addView(tvKeyboardCodeText);

        tvKeyboardStatusText = new TextView(this);
        tvKeyboardStatusText.setText(
                "Phone connection is managed by the TV session.");
        tvKeyboardStatusText.setTextColor(Color.LTGRAY);
        tvKeyboardStatusText.setTextSize(12);
        tvKeyboardStatusText.setGravity(Gravity.CENTER);
        tvKeyboardStatusText.setPadding(0, dp(3), 0, dp(3));
        panel.addView(tvKeyboardStatusText);

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        params.bottomMargin = dp(8);

        root.addView(panel, params);
    }

    private StateListDrawable createTvSearchBackground() {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.rgb(0, 0, 0));
        focused.setCornerRadius(dp(6));
        focused.setStroke(dp(3), Color.rgb(40, 255, 125));

        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.rgb(25, 35, 29));
        normal.setCornerRadius(dp(6));
        normal.setStroke(dp(1), Color.rgb(125, 150, 130));

        GradientDrawable selected = new GradientDrawable();
        selected.setColor(Color.rgb(0, 0, 0));
        selected.setCornerRadius(dp(6));
        selected.setStroke(dp(3), Color.rgb(40, 255, 125));

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{android.R.attr.state_selected}, selected);
        states.addState(new int[]{}, normal);

        return states;
    }

    // ------------------------------------------------
    // SHARED PHONE-TV SESSION
    // ------------------------------------------------

    private void createTvCommandHandler() {
        tvCommandHandler =
                new TvSessionController.TvCommandHandler() {

                    @Override
                    public void onPhoneSearchRequested(String songTitle) {
                        if (activityDestroyed || !tvMode
                                || searchInput == null) {
                            return;
                        }

                        String text = songTitle == null
                                ? "" : songTitle.trim();

                        searchInput.setText(text);
                        searchInput.setSelection(
                                searchInput.getText().length());
                    }

                    @Override
                    public void onPhoneTextInput(
                            String target,
                            String text,
                            String action
                    ) {
                        if (activityDestroyed) {
                            return;
                        }

                        applyTvTextInput(target, text, action);
                    }

                    @Override
                    public JSONObject onPhoneRemoteRequest(
                            JSONObject request
                    ) {
                        if (activityDestroyed || !tvMode
                                || request == null) {
                            return null;
                        }

                        String type = request.optString(
                                "type", "").trim().toLowerCase(Locale.ROOT);

                        if ("get_results".equals(type)) {
                            return createPhoneSearchResults();
                        }

                        if ("select_song".equals(type)) {
                            return handlePhoneSongSelection(request);
                        }

                        return null;
                    }
                };
    }

    private void registerTvCommandHandler() {
        if (!tvMode || activityDestroyed) {
            return;
        }

        if (tvSessionController == null) {
            tvSessionController =
                    TvSessionController.getInstance(this);
        }

        if (tvCommandHandler == null) {
            createTvCommandHandler();
        }

        tvSessionController.registerStageHandler(tvCommandHandler);
        tvSessionController.setActiveStage(TV_STAGE_NUMBER);

        updateTvPairingCode();
    }

    private void unregisterTvCommandHandler() {
        if (tvSessionController != null
                && tvCommandHandler != null) {

            tvSessionController.unregisterStageHandler(
                    tvCommandHandler);
        }
    }

    private void updateTvPairingCode() {
        if (!tvMode || tvKeyboardCodeText == null) {
            return;
        }

        if (tvSessionController == null) {
            tvSessionController =
                    TvSessionController.getInstance(this);
        }

        String code = tvSessionController.getPairingCode();

        if (code != null && !code.trim().isEmpty()) {
            tvKeyboardCodeText.setText(code);
        } else {
            tvKeyboardCodeText.setText("------");
        }
    }

    private JSONObject createPhoneSearchResults() {
        JSONObject response = new JSONObject();
        JSONArray results = new JSONArray();

        try {
            String query = searchInput == null
                    ? ""
                    : searchInput.getText().toString();

            ArrayList<Song> filtered = getFilteredSongs(query);
            ArrayList<Song> matches = new ArrayList<>();

            // Companion files remain in the TV Songbook for lyric matching,
            // but phone search must return playable songs only.
            for (Song song : filtered) {
                if (isPlayableSong(song)) {
                    matches.add(song);
                }
            }

            int maximumResults = Math.min(matches.size(), 100);

            for (int i = 0; i < maximumResults; i++) {
                Song song = matches.get(i);

                JSONObject item = new JSONObject();
                item.put("number", song.number);
                item.put("title", song.title);
                item.put("type", song.type);
                item.put("uri", song.uri);

                JSONObject songObject = new JSONObject();
                songObject.put("number", song.number);
                songObject.put("title", song.title);
                songObject.put("uri", song.uri);
                songObject.put("type", song.type);

                item.put("song", songObject);

                results.put(item);
            }

            response.put("songs", results);
            response.put("count", matches.size());
            response.put("returned", maximumResults);
            response.put("limit", 100);

        } catch (JSONException e) {
            android.util.Log.e(
                    "Stage3Songbook",
                    "Could not prepare phone search results.",
                    e);
        }

        return response;
    }

    private JSONObject handlePhoneSongSelection(JSONObject request) {
        String requestedNumber =
                request.optString("number", "").trim();

        String requestedTitle =
                request.optString("title", "").trim();

        JSONObject suppliedSong =
                request.optJSONObject("song");

        String requestedUri = "";

        if (suppliedSong != null) {
            requestedUri = suppliedSong.optString(
                    "uri", "").trim();

            if (requestedNumber.isEmpty()) {
                requestedNumber = suppliedSong.optString(
                        "number", "").trim();
            }

            if (requestedTitle.isEmpty()) {
                requestedTitle = suppliedSong.optString(
                        "title", "").trim();
            }
        }

        Song selectedSong = null;

        if (!requestedUri.isEmpty()) {
            for (Song song : songs) {
                if (requestedUri.equals(song.uri)) {
                    selectedSong = song;
                    break;
                }
            }
        }

        if (selectedSong == null && requestedUri.isEmpty()
                && !requestedNumber.isEmpty()
                && !requestedTitle.isEmpty()) {

            for (Song song : songs) {
                if (requestedNumber.equals(song.number)
                        && requestedTitle.equals(song.title)) {

                    if (selectedSong != null) {
                        return createSelectionResponse(
                                false,
                                "The song selection is ambiguous.");
                    }

                    selectedSong = song;
                }
            }
        }

        if (selectedSong == null) {
            return createSelectionResponse(
                    false,
                    "The selected song is no longer in the TV songbook.");
        }

        if (!isPlayableSong(selectedSong)) {
            return createSelectionResponse(
                    false,
                    "This entry has no playable media. "
                            + "Import its matching media file first.");
        }

        try {
            playInDonutStage(selectedSong);

            return createSelectionResponse(
                    true,
                    "Song selected. Opening Stage 3 player on TV.");

        } catch (Exception e) {
            android.util.Log.e(
                    "Stage3Songbook",
                    "Phone song selection could not launch playback.",
                    e);

            return createSelectionResponse(
                    false,
                    "Could not open the selected song.");
        }
    }

    private JSONObject createSelectionResponse(
            boolean selected,
            String message
    ) {
        JSONObject response = new JSONObject();

        try {
            response.put("selected", selected);
            response.put("message", message);
        } catch (JSONException ignored) {
        }

        return response;
    }

    private boolean isPlayableSong(Song song) {
        if (song == null
                || song.uri == null
                || song.uri.trim().isEmpty()) {
            return false;
        }

        if ("CATALOG".equalsIgnoreCase(song.type)
                || "SOUNDFONT".equalsIgnoreCase(song.type)
                || "LYRICS".equalsIgnoreCase(song.type)) {
            return false;
        }

        String lowerTitle = song.title == null
                ? ""
                : song.title.toLowerCase(Locale.ROOT);

        return !lowerTitle.endsWith(".sf2")
                && !lowerTitle.endsWith(".lrc");
    }

    // ------------------------------------------------
    // PHONE TEXT INPUT
    // ------------------------------------------------

    private void applyTvTextInput(
            String target,
            String text,
            String action
    ) {
        if (activityDestroyed || !tvMode || searchInput == null) {
            return;
        }

        String inputTarget = target == null
                ? "" : target.trim().toLowerCase(Locale.ROOT);

        if (!inputTarget.isEmpty()
                && !"active".equals(inputTarget)
                && !"search".equals(inputTarget)
                && !"searchinput".equals(inputTarget)) {
            return;
        }

        String inputAction = action == null
                ? "" : action.trim().toLowerCase(Locale.ROOT);

        String value = text == null ? "" : text;

        searchInput.requestFocus();

        android.text.Editable editable = searchInput.getText();

        int start = searchInput.getSelectionStart();
        int end = searchInput.getSelectionEnd();

        if (start < 0) {
            start = editable.length();
        }

        if (end < 0) {
            end = start;
        }

        start = Math.min(start, editable.length());
        end = Math.min(end, editable.length());

        if (start > end) {
            int temporary = start;
            start = end;
            end = temporary;
        }

        switch (inputAction) {
            case "replace":
                searchInput.setText(value);
                searchInput.setSelection(
                        searchInput.getText().length());
                break;

            case "append":
                editable.replace(start, end, value);
                searchInput.setSelection(start + value.length());
                break;

            case "backspace":
                if (start != end) {
                    editable.delete(start, end);
                    searchInput.setSelection(start);
                } else if (start > 0) {
                    int deleteStart = start - 1;

                    if (deleteStart > 0
                            && Character.isLowSurrogate(
                                    editable.charAt(deleteStart))
                            && Character.isHighSurrogate(
                                    editable.charAt(deleteStart - 1))) {
                        deleteStart--;
                    }

                    editable.delete(deleteStart, start);
                    searchInput.setSelection(deleteStart);
                }
                break;

            case "clear":
                searchInput.setText("");
                searchInput.setSelection(0);
                break;

            case "submit":
                renderSongs(searchInput.getText().toString());
                searchInput.setSelection(
                        searchInput.getText().length());
                break;

            default:
                android.util.Log.w(
                        "Stage3Songbook",
                        "Ignored unknown phone keyboard action: "
                                + inputAction);
                return;
        }
    }

    // ------------------------------------------------
    // BUTTONS AND LAYOUT
    // ------------------------------------------------

    private Button makeButton(String text) {
        Button button = new Button(this);
        button.setText(text);
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setAllCaps(false);
        if (tvMode) {
            StateListDrawable states = new StateListDrawable();

            GradientDrawable focused = new GradientDrawable();
            focused.setColor(Color.rgb(5, 12, 9));
            focused.setCornerRadius(dp(8));
            focused.setStroke(dp(4), Color.rgb(80, 255, 150));

            GradientDrawable pressed = new GradientDrawable();
            pressed.setColor(Color.rgb(15, 35, 24));
            pressed.setCornerRadius(dp(8));
            pressed.setStroke(dp(2), Color.rgb(80, 255, 150));

            GradientDrawable normal = new GradientDrawable();
            normal.setColor(Color.rgb(20, 125, 65));
            normal.setCornerRadius(dp(8));

            states.addState(
                    new int[]{android.R.attr.state_focused}, focused);
            states.addState(
                    new int[]{android.R.attr.state_pressed}, pressed);
            states.addState(new int[]{}, normal);
            button.setBackground(states);
        } else {
            button.setBackgroundTintList(
                    ColorStateList.valueOf(Color.rgb(20, 125, 65)));
        }
        return button;
    }

    private Button makeDeleteButton() {
        Button button = makeButton("DELETE FROM LIST");
        button.setTextSize(12);
        button.setBackgroundTintList(
                ColorStateList.valueOf(Color.rgb(170, 45, 45)));
        return button;
    }

    private LinearLayout.LayoutParams buttonParams() {
        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(-1, dp(48));
        params.bottomMargin = dp(8);
        return params;
    }

    // ------------------------------------------------
    // SONGHUB FOLDER IMPORT
    // ------------------------------------------------

    private void chooseSongHubFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);

        try {
            startActivityForResult(
                    intent, REQUEST_IMPORT_SONGHUB_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this,
                    "Unable to open folder picker.",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(
            int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (resultCode != RESULT_OK || data == null) {
            return;
        }

        if (requestCode == REQUEST_IMPORT_SONGHUB_FOLDER) {
            Uri treeUri = data.getData();
            if (treeUri == null) {
                return;
            }

            try {
                getContentResolver().takePersistableUriPermission(
                        treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception error) {
                android.util.Log.e(
                        "Stage3Songbook",
                        "Could not preserve SongHub folder access.",
                        error
                );
            }

            if (!hasPersistedTreeReadPermission(treeUri)) {
                Toast.makeText(
                        this,
                        "Android did not preserve access to the selected SongHub folder.",
                        Toast.LENGTH_LONG
                ).show();
                return;
            }

            int imported = scanSongHubFolder(treeUri, treeUri);

            saveSongs();
            renderSongs(searchInput == null
                    ? "" : searchInput.getText().toString());

            Toast.makeText(this,
                    imported + " SongHub catalog/media item(s) imported.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (requestCode == REQUEST_IMPORT_SONGLIST) {
            Uri spreadsheet = data.getData();
            if (spreadsheet != null) {
                importSongbookSpreadsheet(spreadsheet);
            }
            return;
        }

        if (requestCode != REQUEST_IMPORT_SONGS) {
            return;
        }

        int imported = 0;

        if (data.getClipData() != null) {
            android.content.ClipData clip = data.getClipData();

            for (int i = 0; i < clip.getItemCount(); i++) {
                if (importSong(clip.getItemAt(i).getUri(), data.getFlags())) {
                    imported++;
                }
            }
        } else if (data.getData() != null) {
            if (importSong(data.getData(), data.getFlags())) {
                imported++;
            }
        }

        saveSongs();
        renderSongs(searchInput == null
                ? "" : searchInput.getText().toString());

        Toast.makeText(this,
                imported + " media file(s) imported.",
                Toast.LENGTH_LONG).show();
    }

    private int scanSongHubFolder(Uri treeUri, Uri folderUri) {
        int imported = 0;

        try {
            String documentId =
                    DocumentsContract.getDocumentId(folderUri);

            Uri childrenUri =
                    DocumentsContract.buildChildDocumentsUriUsingTree(
                            treeUri, documentId);

            String[] columns = {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
            };

            try (Cursor cursor = getContentResolver().query(
                    childrenUri, columns, null, null, null)) {

                if (cursor == null) {
                    return 0;
                }

                int idColumn = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                int nameColumn = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                int mimeColumn = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_MIME_TYPE);

                if (idColumn < 0 || nameColumn < 0 || mimeColumn < 0) {
                    return 0;
                }

                while (cursor.moveToNext()) {
                    String childId = cursor.getString(idColumn);
                    String name = cursor.getString(nameColumn);
                    String mime = cursor.getString(mimeColumn);

                    Uri childUri =
                            DocumentsContract.buildDocumentUriUsingTree(
                                    treeUri, childId);

                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        imported += scanSongHubFolder(treeUri, childUri);
                        continue;
                    }

                    if (name == null) {
                        continue;
                    }

                    if ("shubidx".equalsIgnoreCase(name)) {
                        Uri blobUri = findSiblingBlob(treeUri, folderUri);
                        imported += importSongHubIndex(childUri, blobUri);
                    } else if (isSupported(getExtension(name))) {
                        if (importSong(
                                childUri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                                treeUri
                        )) {
                            imported++;
                        }
                    }
                }
            }
        } catch (Exception e) {
            android.util.Log.e("Stage3Songbook",
                    "Could not scan folder: " + folderUri, e);
        }

        return imported;
    }

    private Uri findSiblingBlob(Uri treeUri, Uri folderUri) {
        try {
            String documentId =
                    DocumentsContract.getDocumentId(folderUri);

            Uri childrenUri =
                    DocumentsContract.buildChildDocumentsUriUsingTree(
                            treeUri, documentId);

            String[] columns = {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
            };

            try (Cursor cursor = getContentResolver().query(
                    childrenUri, columns, null, null, null)) {

                if (cursor == null) {
                    return null;
                }

                int idColumn = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID);
                int nameColumn = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME);
                int mimeColumn = cursor.getColumnIndex(
                        DocumentsContract.Document.COLUMN_MIME_TYPE);

                if (idColumn < 0 || nameColumn < 0 || mimeColumn < 0) {
                    return null;
                }

                while (cursor.moveToNext()) {
                    String name = cursor.getString(nameColumn);
                    String mime = cursor.getString(mimeColumn);

                    if (name != null
                            && "shubblob".equalsIgnoreCase(name)
                            && !DocumentsContract.Document.MIME_TYPE_DIR
                            .equals(mime)) {
                        return DocumentsContract.buildDocumentUriUsingTree(
                                treeUri, cursor.getString(idColumn));
                    }
                }
            }
        } catch (Exception e) {
            android.util.Log.w("Stage3Songbook",
                    "Could not find sibling shubblob.", e);
        }

        return null;
    }

    private int importSongHubIndex(Uri indexUri, Uri blobUri) {
        int imported = 0;

        try (InputStream input =
                     getContentResolver().openInputStream(indexUri)) {

            if (input == null) {
                throw new Exception("Cannot read shubidx.");
            }

            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int count;

            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }

            ArrayList<Stage3SongHubIndex.Entry> entries =
                    new ArrayList<>(Stage3SongHubIndex.parse(
                            output.toByteArray()));

            if (entries.isEmpty()) {
                Toast.makeText(this,
                        "No catalog records found in shubidx.",
                        Toast.LENGTH_LONG).show();
                return 0;
            }

            for (Stage3SongHubIndex.Entry entry : entries) {
                String displayTitle = entry.title
                        + " — " + entry.artist
                        + " [" + entry.genre + "]";

                String catalogUri;

                if (blobUri != null
                        && entry.blobOffsetSectors >= 0
                        && entry.blobLengthSectors > 0) {

                    catalogUri = new Uri.Builder()
                            .scheme("songhub-midi")
                            .authority("play")
                            .appendQueryParameter(
                                    "blob", blobUri.toString())
                            .appendQueryParameter(
                                    "offset",
                                    String.valueOf(
                                            entry.blobOffsetSectors))
                            .appendQueryParameter(
                                    "length",
                                    String.valueOf(
                                            entry.blobLengthSectors))
                            .build()
                            .toString();
                } else {
                    catalogUri = "songhub-index://catalog/"
                            + Uri.encode(entry.number) + "/"
                            + Uri.encode(entry.title) + "/"
                            + Uri.encode(entry.artist);
                }

                boolean exists = false;
                for (Song song : songs) {
                    if (catalogUri.equals(song.uri)) {
                        exists = true;
                        break;
                    }
                }

                if (!exists) {
                    songs.add(new Song(
                            entry.number,
                            displayTitle,
                            catalogUri,
                            blobUri == null ? "CATALOG" : "MIDI/KAR"));
                    imported++;
                }
            }

        } catch (Exception e) {
            android.util.Log.e("Stage3Songbook",
                    "Could not import SongHub index.", e);

            Toast.makeText(this,
                    "SongHub index import failed: "
                            + (e.getMessage() == null
                            ? "Unknown error" : e.getMessage()),
                    Toast.LENGTH_LONG).show();
        }

        return imported;
    }

    // ------------------------------------------------
    // FILE PICKERS AND SPREADSHEET IMPORT
    // ------------------------------------------------

    private void chooseSongs() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);

        try {
            startActivityForResult(intent, REQUEST_IMPORT_SONGS);
        } catch (Exception e) {
            Toast.makeText(this,
                    "Unable to open the file picker.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void chooseSongbookFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/vnd.ms-excel",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "application/octet-stream"
        });
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

        try {
            startActivityForResult(intent, REQUEST_IMPORT_SONGLIST);
        } catch (Exception e) {
            Toast.makeText(this,
                    "Unable to open the spreadsheet picker.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void importSongbookSpreadsheet(Uri uri) {
        int imported = 0;
        int duplicates = 0;

        try (InputStream input =
                     getContentResolver().openInputStream(uri)) {

            if (input == null) {
                throw new Exception("Cannot read the selected file.");
            }

            ArrayList<Stage3XlsImporter.Entry> entries =
                    Stage3XlsImporter.read(input);

            for (Stage3XlsImporter.Entry entry : entries) {
                String number = clean(entry.number);
                String title = clean(entry.title);
                String artist = clean(entry.artist);

                if (title.isEmpty()) {
                    continue;
                }

                if (number.isEmpty()) {
                    number = generateNumber();
                }

                if (catalogEntryExists(number, title, artist)) {
                    duplicates++;
                    continue;
                }

                String displayTitle = artist.isEmpty()
                        ? title : title + " — " + artist;

                String catalogUri = "songbook-xls://catalog/"
                        + Uri.encode(number) + "/"
                        + Uri.encode(title) + "/"
                        + Uri.encode(artist);

                songs.add(new Song(
                        number, displayTitle, catalogUri, "CATALOG"));
                imported++;
            }

            saveSongs();
            renderSongs(searchInput.getText().toString());

            new AlertDialog.Builder(this)
                    .setTitle("Songbook import finished")
                    .setMessage("Imported: " + imported
                            + "\nDuplicates skipped: " + duplicates
                            + "\n\nSpreadsheet entries contain song "
                            + "information only, not the actual music.")
                    .setPositiveButton("OK", null)
                    .show();

        } catch (Exception e) {
            new AlertDialog.Builder(this)
                    .setTitle("Spreadsheet import failed")
                    .setMessage("Could not read this XLS/XLSX file.\n\n"
                            + (e.getMessage() == null
                            ? "Unknown error" : e.getMessage()))
                    .setPositiveButton("OK", null)
                    .show();
        }
    }

    private String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private boolean catalogEntryExists(
            String number, String title, String artist) {

        String wantedNumber = clean(number).toLowerCase(Locale.ROOT);
        String wantedTitle = clean(title).toLowerCase(Locale.ROOT);
        String wantedArtist = clean(artist).toLowerCase(Locale.ROOT);

        for (Song song : songs) {
            if (!"CATALOG".equalsIgnoreCase(song.type)) {
                continue;
            }

            if (!song.number.trim().toLowerCase(Locale.ROOT)
                    .equals(wantedNumber)) {
                continue;
            }

            String savedTitle = song.title.trim();
            String savedArtist = "";
            int separator = savedTitle.lastIndexOf(" — ");

            if (separator >= 0) {
                savedArtist = savedTitle.substring(separator + 3).trim();
                savedTitle = savedTitle.substring(0, separator).trim();
            }

            if (savedTitle.toLowerCase(Locale.ROOT).equals(wantedTitle)
                    && savedArtist.toLowerCase(Locale.ROOT)
                    .equals(wantedArtist)) {
                return true;
            }
        }

        return false;
    }

    private boolean importSong(Uri uri, int flags) {
        return importSong(uri, flags, null);
    }

    private boolean hasPersistedTreeReadPermission(Uri treeUri) {
        if (treeUri == null || !DocumentsContract.isTreeUri(treeUri)) {
            return false;
        }

        try {
            for (android.content.UriPermission permission
                    : getContentResolver().getPersistedUriPermissions()) {
                if (treeUri.equals(permission.getUri())
                        && permission.isReadPermission()) {
                    return true;
                }
            }
        } catch (Exception error) {
            android.util.Log.w(
                    "Stage3Songbook",
                    "Could not inspect persisted SongHub permissions.",
                    error
            );
        }

        return false;
    }

    private boolean importSong(
            Uri uri,
            int flags,
            Uri inheritedTreeUri
    ) {
        if (uri == null) {
            return false;
        }

        String uriString = uri.toString();

        for (Song song : songs) {
            if (song.uri.equals(uriString)) {
                return false;
            }
        }

        String fileName = getFileName(uri);
        String extension = getExtension(fileName);

        if (!isSupported(extension)) {
            Toast.makeText(this,
                    "Unsupported file: " + fileName,
                    Toast.LENGTH_SHORT).show();
            return false;
        }

        int permissionFlags = flags
                & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);

        boolean hasReadGrant =
                (permissionFlags
                        & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0;

        /*
         * Files selected through ACTION_OPEN_DOCUMENT must have a
         * persistable read grant. SongHub child documents are different:
         * their parent tree grant was persisted before the folder scan.
         *
         * Never save an ordinary document URI after silently losing its
         * permission, because it would remain visible in the Songbook
         * but fail later when playback opens the file.
         */
        boolean treeDocument = DocumentsContract.isTreeUri(uri);
        boolean inheritedTreeGrant =
                inheritedTreeUri != null
                        && hasPersistedTreeReadPermission(inheritedTreeUri);

        if (!hasReadGrant) {
            Toast.makeText(this,
                    "Android did not grant read access to: " + fileName,
                    Toast.LENGTH_LONG).show();
            return false;
        }

        if (!treeDocument && !inheritedTreeGrant) {
            boolean persistableGrant =
                    (flags & Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0;

            if (!persistableGrant) {
                Toast.makeText(this,
                        "Android did not provide permanent access to: "
                                + fileName,
                        Toast.LENGTH_LONG).show();
                return false;
            }

            try {
                getContentResolver().takePersistableUriPermission(
                        uri, permissionFlags);
            } catch (Exception e) {
                android.util.Log.w(
                        "Stage3Songbook",
                        "Could not preserve access to " + uri,
                        e);

                Toast.makeText(this,
                        "Could not save permanent access to: " + fileName,
                        Toast.LENGTH_LONG).show();
                return false;
            }

            boolean savedReadPermission = false;

            for (android.content.UriPermission saved
                    : getContentResolver().getPersistedUriPermissions()) {
                if (uri.equals(saved.getUri()) && saved.isReadPermission()) {
                    savedReadPermission = true;
                    break;
                }
            }

            if (!savedReadPermission) {
                Toast.makeText(this,
                        "Android could not keep access to: " + fileName,
                        Toast.LENGTH_LONG).show();
                return false;
            }
        }

        songs.add(new Song(
                generateNumber(),
                fileName,
                uriString,
                getType(extension)));
        return true;
    }

    private String getFileName(Uri uri) {
        String name = null;
        Cursor cursor = null;

        try {
            cursor = getContentResolver().query(
                    uri, null, null, null, null);

            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(
                        OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    name = cursor.getString(index);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }

        if (name == null || name.trim().isEmpty()) {
            name = uri.getLastPathSegment();
        }

        return name == null || name.trim().isEmpty()
                ? "Untitled song" : name;
    }

    private String getExtension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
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

    private String generateNumber() {
        String candidate;

        do {
            candidate = String.format(Locale.US, "%05d", nextNumber++);
            if (nextNumber > 99999) {
                nextNumber = 10000;
            }
        } while (numberExists(candidate));

        return candidate;
    }

    private boolean numberExists(String number) {
        for (Song song : songs) {
            if (song.number.equals(number)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------
    // SONGBOOK STORAGE
    // ------------------------------------------------

    private void loadSongs() {
        songs.clear();

        try {
            JSONArray array = new JSONArray(
                    preferences.getString(SONGS_KEY, "[]"));

            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i);

                String number = object.optString("number", "");
                String title = object.optString("title", "");
                String uri = object.optString("uri", "");
                String type = object.optString("type", "AUDIO");

                if (!number.isEmpty() && !title.isEmpty()
                        && !uri.isEmpty()) {
                    songs.add(new Song(number, title, uri, type));

                    try {
                        int numeric = Integer.parseInt(number);
                        if (numeric >= nextNumber) {
                            nextNumber = numeric + 1;
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        } catch (Exception e) {
            Toast.makeText(this,
                    "The saved songbook could not be read.",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void saveSongs() {
        JSONArray array = new JSONArray();

        try {
            for (Song song : songs) {
                JSONObject object = new JSONObject();
                object.put("number", song.number);
                object.put("title", song.title);
                object.put("uri", song.uri);
                object.put("type", song.type);
                array.put(object);
            }

            preferences.edit()
                    .putString(SONGS_KEY, array.toString())
                    .apply();

        } catch (Exception e) {
            Toast.makeText(this,
                    "Could not save the songbook.",
                    Toast.LENGTH_LONG).show();
        }
    }

    // ------------------------------------------------
    // SONG LIST DISPLAY
    // ------------------------------------------------

    private ArrayList<Song> getFilteredSongs(String query) {
        ArrayList<Song> filtered = new ArrayList<>();

        String search = query == null
                ? "" : query.trim().toLowerCase(Locale.ROOT);

        for (Song song : songs) {
            String searchable = (
                    song.number + " " + song.title + " " + song.type
            ).toLowerCase(Locale.ROOT);

            if (search.isEmpty() || searchable.contains(search)) {
                filtered.add(song);
            }
        }

        return filtered;
    }

    private void renderSongs(String query) {
        if (songList == null || countLabel == null) {
            return;
        }

        songList.removeAllViews();

        String search = query == null
                ? "" : query.trim().toLowerCase(Locale.ROOT);

        int shown = 0;
        int catalogOnly = 0;

        for (Song song : songs) {
            if ("CATALOG".equalsIgnoreCase(song.type)) {
                catalogOnly++;
            }

            String searchable = (
                    song.number + " " + song.title + " " + song.type
            ).toLowerCase(Locale.ROOT);

            if (!search.isEmpty() && !searchable.contains(search)) {
                continue;
            }

            shown++;
            songList.addView(createSongCard(song));
        }

        countLabel.setText(
                "ENTRIES: " + songs.size()
                        + "  |  SHOWING: " + shown
                        + "  |  INFORMATION ONLY: " + catalogOnly);

        if (shown == 0) {
            TextView empty = new TextView(this);
            empty.setText(songs.isEmpty()
                    ? "No songs imported yet."
                    : "No matching songs found.");
            empty.setTextColor(Color.LTGRAY);
            empty.setTextSize(15);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(24), dp(12), dp(24));
            songList.addView(empty);
        }

        // On TV, place the remote focus on the first playable result.
        // Never leave focus trapped in the search field after a list refresh.
        if (tvMode) {
            songList.post(this::focusFirstPlayableTvResult);
        }
    }

    private void focusFirstPlayableTvResult() {
        if (!tvMode || songList == null || activityDestroyed) {
            return;
        }

        for (int i = 0; i < songList.getChildCount(); i++) {
            View result = songList.getChildAt(i);
            if (result != null && result.isFocusable()
                    && result.isEnabled()) {
                result.requestFocus();
                return;
            }
        }
    }

    private void confirmDeleteFromList(Song song) {
        if (song == null) {
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("DELETE FROM LIST?")
                .setMessage(
                        "Remove \"" + song.title
                                + "\" from the Stage 3 song list?\n\n"
                                + "Only the songbook entry will be removed.\n\n"
                                + "The original MIDI/KAR, audio, video, "
                                + "lyrics or SoundFont file will NOT "
                                + "be deleted.")
                .setNegativeButton("CANCEL", null)
                .setPositiveButton("DELETE FROM LIST",
                        (dialog, which) -> {

                            if (!songs.remove(song)) {
                                return;
                            }

                            if ("SOUNDFONT".equalsIgnoreCase(song.type)
                                    || song.title.toLowerCase(Locale.ROOT)
                                    .endsWith(".sf2")) {

                                String selectedUri = preferences.getString(
                                        SELECTED_SOUNDFONT_KEY, "");

                                if (song.uri.equals(selectedUri)) {
                                    preferences.edit()
                                            .remove(SELECTED_SOUNDFONT_KEY)
                                            .apply();
                                }
                            }

                            saveSongs();

                            renderSongs(searchInput == null
                                    ? ""
                                    : searchInput.getText().toString());

                            Toast.makeText(
                                    Stage3SongbookActivity.this,
                                    "Entry removed from Stage 3 list. "
                                            + "Original file preserved.",
                                    Toast.LENGTH_LONG).show();
                        })
                .show();
    }

    private View createSongCard(Song song) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));

        boolean catalog = "CATALOG".equalsIgnoreCase(song.type);
        boolean soundFont = "SOUNDFONT".equalsIgnoreCase(song.type)
                || song.title.toLowerCase(Locale.ROOT).endsWith(".sf2");
        boolean lyricsFile = "LYRICS".equalsIgnoreCase(song.type)
                || song.title.toLowerCase(Locale.ROOT).endsWith(".lrc");

        card.setBackgroundColor(Color.rgb(25, 39, 30));

        // On TV, make the entire playable song result a selectable remote target.
        // Users should not have to navigate into the small PLAY button.
        if (tvMode && !catalog && !soundFont && !lyricsFile) {
            card.setFocusable(true);
            card.setFocusableInTouchMode(true);
            card.setClickable(true);
            card.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            card.setBackground(createTvSongCardBackground());
            // Explicitly repaint the card when Android TV remote focus changes.
            // Do not rely only on StateListDrawable state propagation.
            card.setOnFocusChangeListener((v, hasFocus) -> {
                v.setBackground(hasFocus
                        ? createTvSongCardFocusedBackground()
                        : createTvSongCardNormalBackground());
            });
            card.setOnClickListener(v -> playInDonutStage(song));
            card.setOnKeyListener((v, keyCode, event) -> {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP
                        && (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER
                        || keyCode == android.view.KeyEvent.KEYCODE_ENTER
                        || keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                    v.performClick();
                    return true;
                }
                return false;
            });
        }

        LinearLayout.LayoutParams cardParams =
                new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = dp(8);
        card.setLayoutParams(cardParams);

        TextView number = new TextView(this);
        number.setText(song.number + "  •  " + song.type);
        number.setTextColor(Color.rgb(90, 255, 155));
        number.setTextSize(14);
        number.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        card.addView(number);

        TextView title = new TextView(this);
        title.setText(song.title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        title.setPadding(0, dp(4), 0, dp(8));
        card.addView(title);

        if (catalog) {
            addNote(card, "SONG INFORMATION ONLY • NO MEDIA LINK",
                    Color.rgb(255, 210, 110));
        } else if (soundFont) {
            addNote(card, "SOUNDFONT • MIDI/KAR INSTRUMENT BANK",
                    Color.rgb(140, 255, 180));
        } else if (lyricsFile) {
            addNote(card, "LYRICS FILE • IMPORT THE MATCHING SONG",
                    Color.rgb(255, 210, 110));
        }

        boolean playable = !catalog && !soundFont && !lyricsFile;

        if (soundFont) {
            String selectedUri = preferences.getString(
                    SELECTED_SOUNDFONT_KEY, "");

            boolean selected = song.uri.equals(selectedUri);

            TextView selectedStatus = new TextView(this);
            selectedStatus.setText(selected
                    ? "CURRENTLY SELECTED FOR MIDI/KAR"
                    : "AVAILABLE SOUNDFONT");
            selectedStatus.setTextColor(selected
                    ? Color.rgb(80, 255, 150)
                    : Color.LTGRAY);
            selectedStatus.setTextSize(12);
            selectedStatus.setTypeface(
                    Typeface.DEFAULT, Typeface.BOLD);
            selectedStatus.setPadding(0, dp(8), 0, dp(6));
            card.addView(selectedStatus);

            Button selectButton = makeButton(
                    selected ? "SELECTED ✓" : "SELECT FOR MIDI/KAR");
            selectButton.setTextSize(12);
            selectButton.setEnabled(!selected);

            selectButton.setOnClickListener(v -> {
                preferences.edit()
                        .putString(SELECTED_SOUNDFONT_KEY, song.uri)
                        .apply();

                Toast.makeText(this,
                        "SoundFont selected for MIDI/KAR.",
                        Toast.LENGTH_LONG).show();

                renderSongs(searchInput == null
                        ? "" : searchInput.getText().toString());
            });

            card.addView(selectButton,
                    new LinearLayout.LayoutParams(-1, dp(44)));

            Button deleteButton = makeDeleteButton();
            deleteButton.setOnClickListener(v ->
                    confirmDeleteFromList(song));

            LinearLayout.LayoutParams deleteParams =
                    new LinearLayout.LayoutParams(-1, dp(44));
            deleteParams.topMargin = dp(6);
            card.addView(deleteButton, deleteParams);

        } else {
            LinearLayout buttons = new LinearLayout(this);
            buttons.setOrientation(LinearLayout.HORIZONTAL);

            Button deleteButton = makeDeleteButton();
            deleteButton.setOnClickListener(v ->
                    confirmDeleteFromList(song));

            Button openButton = makeButton(
                    catalog ? "SONG INFO"
                            : lyricsFile ? "LYRICS FILE"
                            : "PLAY IN DONUT4U");

            openButton.setTextSize(12);
            openButton.setEnabled(playable);

            openButton.setOnClickListener(v -> {
                if (!playable) {
                    showCatalogNotice();
                    return;
                }

                playInDonutStage(song);
            });

            LinearLayout.LayoutParams half =
                    new LinearLayout.LayoutParams(0, dp(44), 1f);
            half.setMargins(0, 0, dp(6), 0);

            buttons.addView(deleteButton, half);

            buttons.addView(openButton,
                    new LinearLayout.LayoutParams(0, dp(44), 1f));

            card.addView(buttons);
        }

        return card;
    }

    private GradientDrawable createTvSongCardFocusedBackground() {
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.rgb(0, 0, 0));
        focused.setCornerRadius(dp(8));
        focused.setStroke(dp(4), Color.rgb(80, 255, 150));
        return focused;
    }

    private GradientDrawable createTvSongCardNormalBackground() {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.rgb(25, 39, 30));
        normal.setCornerRadius(dp(8));
        normal.setStroke(dp(1), Color.rgb(45, 75, 55));
        return normal;
    }

    private StateListDrawable createTvSongCardBackground() {
        StateListDrawable states = new StateListDrawable();
        states.addState(
                new int[]{android.R.attr.state_focused},
                createTvSongCardFocusedBackground()
        );
        states.addState(
                new int[]{android.R.attr.state_pressed},
                createTvSongCardFocusedBackground()
        );
        states.addState(new int[]{},
                createTvSongCardNormalBackground());
        return states;
    }

    private void addNote(LinearLayout card, String text, int color) {
        TextView note = new TextView(this);
        note.setText(text);
        note.setTextColor(color);
        note.setTextSize(11);
        note.setPadding(0, 0, 0, dp(8));
        card.addView(note);
    }

    private void showCatalogNotice() {
        new AlertDialog.Builder(this)
                .setTitle("Songbook entry")
                .setMessage(
                        "This entry contains song information only. "
                                + "Import a matching playable media file. "
                                + "SoundFonts are instruments for MIDI/KAR; "
                                + "LRC files contain lyrics.")
                .setPositiveButton("OK", null)
                .show();
    }

    // ------------------------------------------------
    // TV LRC MATCHING
    // ------------------------------------------------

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

        name = name.replaceAll("[^a-z0-9]+", "");

        return name;
    }

    private String findMatchingLyricsUri(Song mediaSong) {
        if (mediaSong == null) {
            return "";
        }

        // Use the same validated title-and-filename matcher as the
        // phone Stage 3 player so TV-only playback can find the same
        // matching LRC file.
        Stage3LrcMatcher.Match match =
                Stage3LrcMatcher.findMatchingLyrics(
                        this,
                        mediaSong.title,
                        mediaSong.uri
                );

        return match == null ? "" : match.uri;
    }

    // ------------------------------------------------
    // STAGE 3 PLAYBACK LAUNCH
    // ------------------------------------------------

    private void playInDonutStage(Song song) {
        if (song == null || song.uri == null
                || song.uri.trim().isEmpty()) {
            Toast.makeText(this,
                    "This song has no playable media file.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        try {
            Uri selectedUri = Uri.parse(song.uri);

            if (tvMode) {
                String lrcUri = findMatchingLyricsUri(song);

                // All TV-only Stage 3 selections use the dedicated TV
                // player. SongHub MIDI is extracted first and must not
                // fall through to the phone player or its queue handoff.
                if ("songhub-midi".equalsIgnoreCase(selectedUri.getScheme())) {
                    playSongHubMidiOnTv(song, lrcUri);
                } else {
                    launchTvSongPlayer(song, song.uri, lrcUri);
                }
                return;
            }

            // The phone player retains its existing internal handoff.
            Stage3SongQueue.initialize(this);
            Stage3SongQueue.setNowPlaying(
                    new Stage3SongQueue.QueuedSong(
                            song.number,
                            song.title,
                            song.uri,
                            song.type));

            Intent intent = new Intent(
                    Stage3SongbookActivity.this,
                    Stage3PlayerActivity.class);
            intent.putExtra(EXTRA_TV_MODE, false);
            startActivity(intent);

        } catch (Exception e) {
            android.util.Log.e(
                    "Stage3Songbook",
                    "Could not launch built-in player.",
                    e);
            Toast.makeText(
                    Stage3SongbookActivity.this,
                    "Could not open Stage 3. "
                            + (e.getMessage() == null
                            ? "Please check the selected song."
                            : e.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void launchTvSongPlayer(
            Song song,
            String playableUri,
            String lrcUri) {
        if (activityDestroyed || song == null) {
            return;
        }

        Intent intent = new Intent(
                Stage3SongbookActivity.this,
                Stage4TvPlayerActivity.class);
        intent.putExtra("stage4_song_title", song.title);
        intent.putExtra("stage4_song_uri", playableUri);
        intent.putExtra("stage4_song_type",
                song.type == null ? "AUDIO" : song.type);
        intent.putExtra("stage4_song_lrc_uri", lrcUri == null ? "" : lrcUri);
        startActivity(intent);
    }

    private void playSongHubMidiOnTv(Song song, String lrcUri) {
        Toast.makeText(
                this,
                "Preparing MIDI song for TV...",
                Toast.LENGTH_SHORT).show();

        Thread worker = new Thread(() -> {
            try {
                java.io.File midiFile = extractSongHubRawMidiForTv(
                        song.uri,
                        song.number
                );
                String playableUri = midiFile.toURI().toString();

                runOnUiThread(() -> {
                    if (!activityDestroyed && !isFinishing()) {
                        launchTvSongPlayer(song, playableUri, lrcUri);
                    }
                });
            } catch (Exception error) {
                android.util.Log.e(
                        "Stage3Songbook",
                        "Could not prepare SongHub MIDI for TV.",
                        error
                );
                runOnUiThread(() -> {
                    if (!activityDestroyed && !isFinishing()) {
                        String message = error.getMessage();
                        Toast.makeText(
                                Stage3SongbookActivity.this,
                                message == null || message.trim().isEmpty()
                                        ? "Could not prepare this SongHub MIDI song."
                                        : message,
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "Stage3-TV-SongHub-MIDI");
        worker.setDaemon(true);
        worker.start();
    }

    private java.io.File extractSongHubRawMidiForTv(
            String songUri,
            String songNumber) throws java.io.IOException {

        Uri songHubUri = Uri.parse(songUri);
        String blobString = songHubUri.getQueryParameter("blob");
        String offsetString = songHubUri.getQueryParameter("offset");
        String lengthString = songHubUri.getQueryParameter("length");

        if (blobString == null || offsetString == null
                || lengthString == null || blobString.trim().isEmpty()) {
            throw new java.io.IOException(
                    "This SongHub entry has no linked blob file. Reconnect the SongHub library.");
        }

        final long byteOffset;
        final long byteLength;
        try {
            long sectorOffset = Long.parseLong(offsetString);
            long sectorLength = Long.parseLong(lengthString);
            if (sectorOffset < 0 || sectorLength <= 0) {
                throw new NumberFormatException("Invalid range");
            }
            byteOffset = Math.multiplyExact(sectorOffset, 2048L);
            byteLength = Math.multiplyExact(sectorLength, 2048L);
        } catch (Exception error) {
            throw new java.io.IOException(
                    "Invalid SongHub MIDI data range.", error);
        }

        if (byteLength <= 0 || byteLength > 64L * 1024L * 1024L) {
            throw new java.io.IOException(
                    "SongHub MIDI data exceeds the 64 MB supported limit.");
        }

        Uri blobUri = Uri.parse(blobString);
        if (!"content".equalsIgnoreCase(blobUri.getScheme())) {
            throw new java.io.IOException("Unsupported SongHub blob location.");
        }

        java.io.File directory = new java.io.File(
                getCacheDir(), "stage3_songhub_tv");
        if (!directory.exists() && !directory.mkdirs()) {
            throw new java.io.IOException(
                    "Cannot create the SongHub MIDI cache folder.");
        }

        String safeNumber = songNumber == null
                ? "song"
                : songNumber.replaceAll("[^A-Za-z0-9_-]", "_");
        if (safeNumber.isEmpty()) safeNumber = "song";

        java.io.File destination = new java.io.File(
                directory, safeNumber + ".mid");
        java.io.File temporary = new java.io.File(
                directory, safeNumber + ".tmp");
        if (temporary.exists()) temporary.delete();

        try (InputStream input = getContentResolver().openInputStream(blobUri)) {
            if (input == null) {
                throw new java.io.IOException("Cannot open the SongHub blob file.");
            }

            long skipRemaining = byteOffset;
            while (skipRemaining > 0) {
                long skipped = input.skip(skipRemaining);
                if (skipped <= 0) {
                    if (input.read() == -1) {
                        throw new java.io.IOException(
                                "The SongHub blob ended before the indexed MIDI song.");
                    }
                    skipped = 1;
                }
                skipRemaining -= skipped;
            }

            try (java.io.FileOutputStream output =
                         new java.io.FileOutputStream(temporary)) {
                byte[] buffer = new byte[8192];
                long remaining = byteLength;
                while (remaining > 0) {
                    int read = input.read(
                            buffer, 0,
                            (int) Math.min(buffer.length, remaining));
                    if (read == -1) break;
                    output.write(buffer, 0, read);
                    remaining -= read;
                }
                if (remaining != 0) {
                    throw new java.io.IOException(
                            "The SongHub blob ended before the indexed MIDI song.");
                }
                output.flush();
                output.getFD().sync();
            }
        } catch (Exception error) {
            temporary.delete();
            if (error instanceof java.io.IOException) {
                throw (java.io.IOException) error;
            }
            throw new java.io.IOException(
                    "Could not read the SongHub MIDI data range.", error);
        }

        byte[] header = new byte[4];
        try (InputStream check = new java.io.FileInputStream(temporary)) {
            if (temporary.length() < 14 || check.read(header) != 4
                    || header[0] != 'M' || header[1] != 'T'
                    || header[2] != 'h' || header[3] != 'd') {
                temporary.delete();
                throw new java.io.IOException(
                        "The selected SongHub data is not a standard MIDI file.");
            }
        }

        if (destination.exists() && !destination.delete()) {
            temporary.delete();
            throw new java.io.IOException(
                    "Cannot replace the cached SongHub MIDI file.");
        }
        if (!temporary.renameTo(destination)) {
            temporary.delete();
            throw new java.io.IOException(
                    "Cannot save the cached SongHub MIDI file.");
        }
        return destination;
    }

    // ------------------------------------------------
    // ACTIVITY LIFECYCLE
    // ------------------------------------------------

    @Override
    protected void onResume() {
        super.onResume();

        if (preferences != null
                && songList != null
                && searchInput != null) {

            if (!tvMode) {
                Stage3SongQueue.initialize(this);
            }

            loadSongs();
            renderSongs(searchInput.getText().toString());
        }

        if (tvMode) {
            registerTvCommandHandler();

            if (songList != null) {
                songList.post(this::focusFirstPlayableTvResult);
            }
        }
    }

    @Override
    protected void onPause() {
        unregisterTvCommandHandler();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        activityDestroyed = true;
        unregisterTvCommandHandler();
        super.onDestroy();
    }
}
