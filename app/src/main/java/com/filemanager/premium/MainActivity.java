package com.filemanager.premium;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaScannerConnection;
import android.media.PlaybackParams;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {

    private static final int REQ_STORAGE_PERMS = 1001;
    private static final int REQ_PICK_FILE = 1002;

    private static class FileEntry {
        final boolean isDir;
        final boolean isVirtualApps;
        final File file;
        final String name;
        final String key;

        FileEntry(boolean isDir, File file, String name, String key) {
            this(isDir, false, file, name, key);
        }

        FileEntry(boolean isDir, boolean isVirtualApps, File file, String name, String key) {
            this.isDir = isDir;
            this.isVirtualApps = isVirtualApps;
            this.file = file;
            this.name = name;
            this.key = key;
        }
    }

    private static class MediaItem {
        final String name;
        final String path;

        MediaItem(String name, String path) {
            this.name = name;
            this.path = path;
        }
    }

    private List<FileHelper.StorageItem> availableStorages = new ArrayList<>();
    private FileHelper.StorageItem selectedStorage;
    private int selectedStorageIndex = 0;
    private String currentDir = "/storage/emulated/0";
    private final List<String> navStack = new ArrayList<>();
    private final List<String> navLastKeyStack = new ArrayList<>();
    private String pendingBackFocusKey = null;
    private boolean pendingSearchFocus = false;
    private List<FileEntry> currentEntries = new ArrayList<>();
    private final Map<String, Boolean> selectedMap = new HashMap<>();
    private final Map<String, String> appDisplayNames = new HashMap<>();

    private boolean inAppsFolder = false;
    private boolean selectionMode = false;
    private boolean updatingSelectAll = false;
    private boolean updatingSearchText = false;

    private String transferMode = null; // "copy" or "move"
    private final List<String> transferPaths = new ArrayList<>();

    // UI references
    private EditText searchEdit;
    private CheckBox selectAllCheck;
    private LinearLayout actionRow;
    private LinearLayout pasteRow;
    private ListView listView;
    private final ArrayList<String> adapterItems = new ArrayList<>();
    private ArrayAdapter<String> adapter;

    // Media player state
    private final List<MediaItem> mediaList = new ArrayList<>();
    private int mediaIndex = 0;
    private boolean repeatEnabled = false;
    private long sleepEndElapsedMs = 0L;
    private Runnable sleepTimerRunnable;
    private int abStartMs = -1;
    private int abEndMs = -1;
    private MediaPlayer mediaPlayer;
    private Equalizer equalizerFx;
    private BassBoost bassBoostFx;
    private LoudnessEnhancer localLoudnessFx;
    private Dialog playerDialog;
    private final Handler playerHandler = new Handler(Looper.getMainLooper());
    private Runnable playerTickRunnable;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private AudioFocusRequest audioFocusRequest;
    private boolean hasAudioFocus = false;

    private TextView titleTvRef;
    private TextView progressTvRef;
    private Button playPauseBtnRef;
    private Button repeatBtnRef;

    private final float[] pitchValues = {0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f, 1.6f, 1.7f, 1.8f, 1.9f, 1.10f};
    private final String[] pitchLabels = {"0 (Normal)", "1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7", "1.8", "1.9", "1.10"};
    private int pitchIndex = 0;

    private final float[] speedValues = {1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f, 1.6f, 1.7f, 1.8f, 1.9f, 1.10f};
    private final String[] speedLabels = {"0 (Normal)", "1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7", "1.8", "1.9", "1.10"};
    private int speedIndex = 0;

    private final float[] eqValues = {1.0f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f, 1.6f, 1.7f, 1.8f, 1.9f, 1.10f};
    private final String[] eqLabels = {"0 (Normal)", "1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7", "1.8", "1.9", "1.10"};
    private int eqIndex = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ErrorLogManager.installCrashHandler(this);

        availableStorages = FileHelper.getAvailableStorages(this);
        selectedStorageIndex = 0;
        selectedStorage = availableStorages.get(0);
        currentDir = FileHelper.normalizePath(selectedStorage.path);

        buildUi();
        if (BassBoosterService.isEnabled(this)) {
            BassBoosterService.startOrUpdate(this);
        }
        ensureStoragePermissions();
        loadFolder(currentDir, "", null);
    }

    private void buildUi() {
        LinearLayout rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(Color.WHITE);

        // Top Bar
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(12, 16, 12, 16);
        topRow.setBackgroundColor(Color.parseColor("#1565C0"));

        TextView titleView = new TextView(this);
        titleView.setText("File Manager Premium");
        titleView.setContentDescription("File Manager Premium");
        titleView.setTextSize(15);
        titleView.setTextColor(Color.WHITE);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setSingleLine(true);
        titleView.setPadding(6, 0, 8, 0);

        searchEdit = new EditText(this);
        searchEdit.setHint("Enter keyword");
        searchEdit.setContentDescription("Enter keyword search edit box");
        searchEdit.setSingleLine(true);
        searchEdit.setTextSize(14);
        searchEdit.setMinimumWidth(110);
        searchEdit.setTextColor(Color.parseColor("#111111"));
        searchEdit.setHintTextColor(Color.parseColor("#666666"));
        searchEdit.setBackgroundColor(Color.WHITE);
        searchEdit.setPadding(12, 8, 12, 8);

        Button openFileBtn = new Button(this);
        openFileBtn.setText("Open File");
        openFileBtn.setContentDescription("Open File");
        openFileBtn.setTextSize(12);
        openFileBtn.setTextColor(Color.WHITE);
        openFileBtn.setBackgroundColor(Color.parseColor("#1976D2"));
        openFileBtn.setPadding(12, 8, 12, 8);

        selectAllCheck = new CheckBox(this);
        selectAllCheck.setText("Select All");
        selectAllCheck.setContentDescription("Select All");
        selectAllCheck.setTextSize(12);
        selectAllCheck.setTextColor(Color.WHITE);
        selectAllCheck.setVisibility(View.GONE);

        topRow.addView(titleView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        editLp.setMargins(6, 0, 6, 0);
        topRow.addView(searchEdit, editLp);
        LinearLayout.LayoutParams openLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        openLp.setMargins(0, 0, 6, 0);
        Button favoritesBtn = new Button(this);
        favoritesBtn.setText("Favorites");
        favoritesBtn.setContentDescription("Favorites");
        favoritesBtn.setTextSize(12);
        favoritesBtn.setTextColor(Color.WHITE);
        favoritesBtn.setBackgroundColor(Color.parseColor("#1976D2"));
        favoritesBtn.setPadding(10, 8, 10, 8);
        LinearLayout.LayoutParams favLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        favLp.setMargins(0, 0, 6, 0);

        topRow.addView(openFileBtn, openLp);
        topRow.addView(favoritesBtn, favLp);
        topRow.addView(selectAllCheck);

        // Action Bar (Share, Move, Copy, Delete)
        actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER);
        actionRow.setPadding(10, 8, 10, 8);
        actionRow.setBackgroundColor(Color.parseColor("#E3F2FD"));
        actionRow.setVisibility(View.GONE);

        Button shareBtn = makeActionBtn(actionRow, "Share");
        Button moveBtn = makeActionBtn(actionRow, "Move");
        Button copyBtn = makeActionBtn(actionRow, "Copy");
        Button deleteBtn = makeActionBtn(actionRow, "Delete");

        // Paste Bar
        pasteRow = new LinearLayout(this);
        pasteRow.setOrientation(LinearLayout.HORIZONTAL);
        pasteRow.setGravity(Gravity.CENTER);
        pasteRow.setPadding(10, 8, 10, 8);
        pasteRow.setBackgroundColor(Color.parseColor("#FFF8E1"));
        pasteRow.setVisibility(View.GONE);

        Button pasteBtn = new Button(this);
        pasteBtn.setText("Paste");
        pasteBtn.setContentDescription("Paste");
        pasteBtn.setTextSize(14);
        pasteBtn.setTextColor(Color.WHITE);
        pasteBtn.setBackgroundColor(Color.parseColor("#2E7D32"));

        Button cancelTransferBtn = new Button(this);
        cancelTransferBtn.setText("Cancel");
        cancelTransferBtn.setContentDescription("Cancel transfer");
        cancelTransferBtn.setTextSize(14);
        cancelTransferBtn.setTextColor(Color.WHITE);
        cancelTransferBtn.setBackgroundColor(Color.parseColor("#C62828"));

        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        pLp.setMargins(4, 0, 4, 0);
        pasteRow.addView(pasteBtn, pLp);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cLp.setMargins(4, 0, 4, 0);
        pasteRow.addView(cancelTransferBtn, cLp);

        // File List
        listView = new ListView(this);
        listView.setBackgroundColor(Color.WHITE);
        listView.setDividerHeight(1);
        adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, adapterItems);
        listView.setAdapter(adapter);

        // Bottom Bar
        LinearLayout bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(14, 10, 14, 14);
        bottomBar.setBackgroundColor(Color.parseColor("#F5F5F5"));

        Button moreOptionBtn = new Button(this);
        moreOptionBtn.setText("More option");
        moreOptionBtn.setContentDescription("More option");
        moreOptionBtn.setTextSize(15);
        moreOptionBtn.setTextColor(Color.WHITE);
        moreOptionBtn.setBackgroundColor(Color.parseColor("#1976D2"));
        moreOptionBtn.setPadding(16, 14, 16, 14);

        Button backButton = new Button(this);
        backButton.setText("Back");
        backButton.setContentDescription("Back");
        backButton.setTextSize(15);
        backButton.setTextColor(Color.WHITE);
        backButton.setBackgroundColor(Color.parseColor("#0D47A1"));
        backButton.setPadding(16, 14, 16, 14);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        backLp.setMargins(0, 8, 0, 0);

        bottomBar.addView(moreOptionBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        bottomBar.addView(backButton, backLp);

        rootLayout.addView(topRow);
        rootLayout.addView(actionRow);
        rootLayout.addView(pasteRow);
        rootLayout.addView(listView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        rootLayout.addView(bottomBar);

        setContentView(rootLayout);

        // Listeners
        searchEdit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (!updatingSearchText) {
                    String q = s == null ? "" : s.toString();
                    if (inAppsFolder) {
                        loadAppsFolder(q, null);
                    } else {
                        loadFolder(currentDir, q, null);
                    }
                }
            }
        });

        openFileBtn.setOnClickListener(v -> showStorageSwitcherDialog());
        favoritesBtn.setOnClickListener(v -> showFavoritesDialog());

        selectAllCheck.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSelectAll) return;
            selectedMap.clear();
            if (isChecked) {
                for (FileEntry entry : currentEntries) {
                    if (!entry.isVirtualApps) {
                        selectedMap.put(entry.key, true);
                    }
                }
            }
            refreshAdapter(isChecked ? "All selected" : "Selection cleared");
        });

        shareBtn.setOnClickListener(v -> shareSelectedFiles());
        moveBtn.setOnClickListener(v -> startTransfer("move"));
        copyBtn.setOnClickListener(v -> startTransfer("copy"));
        deleteBtn.setOnClickListener(v -> confirmDeleteSelected());

        pasteBtn.setOnClickListener(v -> performPaste());
        cancelTransferBtn.setOnClickListener(v -> {
            transferMode = null;
            transferPaths.clear();
            syncBars();
            announce(listView, "Transfer cancelled");
        });

        moreOptionBtn.setOnClickListener(v -> showMoreOptionDialog());
        backButton.setOnClickListener(v -> handleBackAction());

        listView.setOnItemLongClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= currentEntries.size()) return true;
            FileEntry item = currentEntries.get(position);
            if (item.isVirtualApps) return true;
            selectionMode = true;
            boolean next = !Boolean.TRUE.equals(selectedMap.get(item.key));
            selectedMap.put(item.key, next);
            refreshAdapter((next ? "Checked " : "Not checked ") + item.name);
            return true;
        });

        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= currentEntries.size()) return;
            FileEntry item = currentEntries.get(position);
            if (selectionMode) {
                if (item.isVirtualApps) return;
                boolean next = !Boolean.TRUE.equals(selectedMap.get(item.key));
                selectedMap.put(item.key, next);
                refreshAdapter((next ? "Checked " : "Not checked ") + item.name);
                return;
            }
            if (item.isVirtualApps) {
                navStack.add(currentDir);
                navLastKeyStack.add(item.key);
                inAppsFolder = true;
                selectionMode = false;
                selectedMap.clear();
                setSearchTextQuiet("");
                pendingBackFocusKey = null;
                pendingSearchFocus = true;
                loadAppsFolder("", null);
                return;
            }
            if (item.isDir) {
                navStack.add(currentDir);
                navLastKeyStack.add(item.key);
                inAppsFolder = false;
                selectionMode = false;
                selectedMap.clear();
                setSearchTextQuiet("");
                pendingBackFocusKey = null;
                pendingSearchFocus = true;
                loadFolder(FileHelper.normalizePath(item.file.getAbsolutePath()), "", null);
            } else if (FileHelper.isMediaFile(item.name)) {
                openPlayerDialog(item.file);
            } else if (FeatureHelper.isImageFile(item.name)) {
                openImageViewerDialog(item.file);
            } else if (FeatureHelper.isZipFile(item.name)) {
                showZipClickDialog(item.file);
            } else {
                openExternalFile(item.file);
            }
        });
    }

    private Button makeActionBtn(LinearLayout parent, String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setContentDescription(label);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor("#1565C0"));
        b.setPadding(8, 10, 8, 10);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(4, 0, 4, 0);
        parent.addView(b, lp);
        return b;
    }

    private void safeToast(String msg) {
        runOnUiThread(() -> {
            try {
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            } catch (Exception ignored) {
            }
        });
    }

    private void announce(View view, String msg) {
        try {
            if (view != null && msg != null) {
                view.announceForAccessibility(msg);
            }
        } catch (Exception ignored) {
        }
    }

    private void ensureStoragePermissions() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (!Environment.isExternalStorageManager()) {
                    new AlertDialog.Builder(this)
                            .setTitle("Storage Access Required")
                            .setMessage("Files ko dekhne aur manage karne ke liye All Files Access permission allow karein.")
                            .setPositiveButton("Allow", (d, w) -> {
                                try {
                                    Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                                    intent.setData(Uri.parse("package:" + getPackageName()));
                                    startActivity(intent);
                                } catch (Exception e) {
                                    try {
                                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                                    } catch (Exception ex) {
                                        ErrorLogManager.logError(this, "AllFilesAccess", ex);
                                    }
                                }
                            })
                            .setNegativeButton("Later", null)
                            .show();
                }
            }

            List<String> needed = new ArrayList<>();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.READ_MEDIA_AUDIO);
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.READ_MEDIA_VIDEO);
                }
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.READ_MEDIA_IMAGES);
                }
            } else {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.READ_EXTERNAL_STORAGE);
                }
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                        needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    needed.add(Manifest.permission.POST_NOTIFICATIONS);
                }
            }
            if (!needed.isEmpty()) {
                ActivityCompat.requestPermissions(this, needed.toArray(new String[0]), REQ_STORAGE_PERMS);
            }
        } catch (Exception e) {
            ErrorLogManager.logError(this, "ensureStoragePermissions", e);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE_PERMS) {
            if (inAppsFolder) {
            loadAppsFolder(getSearchText(), null);
        } else {
            loadFolder(currentDir, getSearchText(), null);
        }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (sleepEndElapsedMs > 0 && SystemClock.elapsedRealtime() >= sleepEndElapsedMs) {
            cancelSleepTimer();
            safeToast("Sleep Timer finished");
            stopPlayer(true);
        }
        availableStorages = FileHelper.getAvailableStorages(this);
        String prevPath = (selectedStorage != null) ? FileHelper.normalizePath(selectedStorage.path) : "";
        int matchedIndex = 0;
        for (int i = 0; i < availableStorages.size(); i++) {
            if (FileHelper.normalizePath(availableStorages.get(i).path).equals(prevPath)) {
                matchedIndex = i;
                break;
            }
        }
        selectedStorageIndex = matchedIndex;
        selectedStorage = availableStorages.get(selectedStorageIndex);
        if (inAppsFolder) {
            loadAppsFolder(getSearchText(), null);
        } else {
            loadFolder(currentDir, getSearchText(), null);
        }
    }

    private String getSearchText() {
        return (searchEdit != null && searchEdit.getText() != null)
                ? searchEdit.getText().toString() : "";
    }

    private void setSearchTextQuiet(String txt) {
        updatingSearchText = true;
        try {
            searchEdit.setText(txt == null ? "" : txt);
        } catch (Exception ignored) {
        }
        updatingSearchText = false;
    }

    private List<File> getSelectedFiles() {
        List<File> list = new ArrayList<>();
        for (Map.Entry<String, Boolean> entry : selectedMap.entrySet()) {
            if (Boolean.TRUE.equals(entry.getValue())) {
                File f = new File(entry.getKey());
                if (f.exists()) list.add(f);
            }
        }
        return list;
    }

    private int countSelected() {
        int c = 0;
        for (Boolean v : selectedMap.values()) {
            if (Boolean.TRUE.equals(v)) c++;
        }
        return c;
    }

    private void syncBars() {
        int count = countSelected();
        selectAllCheck.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
        actionRow.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        pasteRow.setVisibility((transferMode != null && !transferPaths.isEmpty()) ? View.VISIBLE : View.GONE);

        updatingSelectAll = true;
        int selectableCount = 0;
        for (FileEntry e : currentEntries) {
            if (!e.isVirtualApps) selectableCount++;
        }
        selectAllCheck.setChecked(selectableCount > 0 && count == selectableCount);
        updatingSelectAll = false;
    }

    private void refreshAdapter(String announcement) {
        adapterItems.clear();
        for (FileEntry item : currentEntries) {
            if (selectionMode) {
                if (item.isVirtualApps) {
                    adapterItems.add(item.name);
                } else {
                    boolean checked = Boolean.TRUE.equals(selectedMap.get(item.key));
                    adapterItems.add((checked ? "Checked: " : "Not checked: ") + item.name);
                }
            } else {
                adapterItems.add(item.name);
            }
        }
        adapter.notifyDataSetChanged();
        syncBars();
        if (announcement != null) {
            announce(listView, announcement);
        }

        if (pendingBackFocusKey != null) {
            final String targetKey = pendingBackFocusKey;
            pendingBackFocusKey = null;
            pendingSearchFocus = false;
            focusListItemByKey(targetKey);
        } else if (pendingSearchFocus) {
            pendingSearchFocus = false;
            focusViewForAccessibility(searchEdit);
        }
    }

    private void focusViewForAccessibility(final View view) {
        if (view == null) return;
        view.postDelayed(() -> {
            try {
                view.requestFocus();
                view.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
                view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
            } catch (Exception ignored) {
            }
        }, 120);
    }

    private void focusListItemByKey(final String targetKey) {
        int foundIndex = -1;
        for (int i = 0; i < currentEntries.size(); i++) {
            if (targetKey.equals(currentEntries.get(i).key)) {
                foundIndex = i;
                break;
            }
        }
        if (foundIndex < 0) return;
        final int idx = foundIndex;
        listView.post(() -> {
            try {
                listView.setSelection(idx);
            } catch (Exception ignored) {
            }
            listView.postDelayed(() -> {
                try {
                    int firstVisible = listView.getFirstVisiblePosition();
                    int childPos = idx - firstVisible;
                    View child = (childPos >= 0 && childPos < listView.getChildCount())
                            ? listView.getChildAt(childPos) : null;
                    if (child != null) {
                        child.requestFocus();
                        child.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED);
                        child.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null);
                    }
                } catch (Exception ignored) {
                }
            }, 140);
        });
    }

    private void loadFolder(String dirPath, String filterText, String announcement) {
        String normDir = FileHelper.normalizePath(dirPath);
        if (!FileHelper.isReadableDir(normDir)) {
            normDir = FileHelper.normalizePath(selectedStorage.path);
            navStack.clear();
                    navLastKeyStack.clear();
        }
        List<FileEntry> nextEntries = new ArrayList<>();
        List<File> dirs = new ArrayList<>();
        List<File> files = new ArrayList<>();
        String query = (filterText == null ? "" : filterText).toLowerCase(Locale.US);

        try {
            File[] children = new File(normDir).listFiles();
            boolean showHidden = FeatureHelper.isShowHidden(this);
            if (children != null) {
                for (File f : children) {
                    String name = f.getName();
                    if (!showHidden && name.startsWith(".")) continue;
                    if (query.isEmpty() || name.toLowerCase(Locale.US).contains(query)) {
                        if (f.isDirectory()) dirs.add(f);
                        else files.add(f);
                    }
                }
            }
        } catch (Exception e) {
            ErrorLogManager.logError(this, "loadFolder", e);
        }

        Comparator<File> cmp = (a, b) -> a.getName().toLowerCase(Locale.US)
                .compareTo(b.getName().toLowerCase(Locale.US));
        Collections.sort(dirs, cmp);
        Collections.sort(files, cmp);

        boolean isRoot = normDir.equals(FileHelper.normalizePath(selectedStorage.path));
        if (isRoot && (query.isEmpty() || "apps".contains(query))) {
            nextEntries.add(new FileEntry(true, true, null, "Apps", "__VIRTUAL_APPS__"));
        }

        boolean hasWhatsAppAtRoot = false;
        boolean hasWhatsAppBizAtRoot = false;
        for (File d : dirs) {
            String dn = d.getName();
            if ("WhatsApp".equalsIgnoreCase(dn)) hasWhatsAppAtRoot = true;
            if ("WhatsApp Business".equalsIgnoreCase(dn)) hasWhatsAppBizAtRoot = true;
        }

        if (isRoot) {
            if (!hasWhatsAppAtRoot) {
                File waDir = new File(normDir, "Android/media/com.whatsapp/WhatsApp");
                if (!waDir.exists()) {
                    waDir = new File(normDir, "Android/media/com.whatsapp");
                }
                if (waDir.exists() && waDir.isDirectory() && (query.isEmpty() || "whatsapp".contains(query))) {
                    dirs.add(waDir);
                }
            }
            if (!hasWhatsAppBizAtRoot) {
                File waBizDir = new File(normDir, "Android/media/com.whatsapp.w4b/WhatsApp Business");
                if (!waBizDir.exists()) {
                    waBizDir = new File(normDir, "Android/media/com.whatsapp.w4b");
                }
                if (waBizDir.exists() && waBizDir.isDirectory() && (query.isEmpty() || "whatsapp business".contains(query))) {
                    dirs.add(waBizDir);
                }
            }
            Collections.sort(dirs, cmp);
        }

        for (File d : dirs) {
            String displayName = d.getName();
            String abs = d.getAbsolutePath();
            if (isRoot && abs.endsWith("/Android/media/com.whatsapp")) {
                displayName = "WhatsApp";
            } else if (isRoot && abs.endsWith("/Android/media/com.whatsapp.w4b")) {
                displayName = "WhatsApp Business";
            }
            nextEntries.add(new FileEntry(true, d, displayName, FileHelper.makeItemKey(d)));
        }
        for (File f : files) {
            nextEntries.add(new FileEntry(false, f, f.getName(), FileHelper.makeItemKey(f)));
        }

        currentDir = normDir;
        currentEntries = nextEntries;
        refreshAdapter(announcement);
    }

    private static class ApkCandidate {
        final File file;
        final String displayName;
        final long versionCode;
        final long lastModified;

        ApkCandidate(File file, String displayName, long versionCode, long lastModified) {
            this.file = file;
            this.displayName = displayName;
            this.versionCode = versionCode;
            this.lastModified = lastModified;
        }
    }

    private void loadAppsFolder(final String filterText, final String announcement) {
        final String query = (filterText == null ? "" : filterText).toLowerCase(Locale.US);
        final List<FileHelper.StorageItem> storages = FileHelper.getAvailableStorages(this);
        new Thread(() -> {
            final PackageManager pm = getPackageManager();
            final Map<String, ApkCandidate> bestByPkg = new HashMap<>();

            // 1. ALL user-installed apps ONLY (skip built-in/default system apps completely)
            try {
                Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
                mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> resolved = pm.queryIntentActivities(mainIntent, 0);
                if (resolved != null) {
                    for (ResolveInfo ri : resolved) {
                        if (ri == null || ri.activityInfo == null || ri.activityInfo.applicationInfo == null) {
                            continue;
                        }
                        ApplicationInfo ai = ri.activityInfo.applicationInfo;

                        // Exclude built-in default system apps and updated system apps
                        boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                        boolean isUpdatedSystem = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                        if (isSystem || isUpdatedSystem) {
                            continue;
                        }

                        String pkgName = ai.packageName;
                        String srcDir = ai.sourceDir;
                        if (pkgName == null || pkgName.isEmpty() || srcDir == null || srcDir.isEmpty()) {
                            continue;
                        }
                        File apkFile = new File(srcDir);
                        if (!apkFile.exists() || !apkFile.canRead()) continue;

                        long vCode = -1L;
                        try {
                            PackageInfo pi = pm.getPackageInfo(pkgName, 0);
                            if (pi != null) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                    vCode = pi.getLongVersionCode();
                                } else {
                                    vCode = pi.versionCode;
                                }
                            }
                        } catch (Exception ignored) {
                        }

                        CharSequence labelCs = ri.loadLabel(pm);
                        String label = (labelCs != null && labelCs.length() > 0)
                                ? labelCs.toString().trim()
                                : pkgName;
                        if (!label.toLowerCase(Locale.US).endsWith(".apk")) {
                            label = label + ".apk";
                        }

                        long mod = apkFile.lastModified();
                        ApkCandidate existing = bestByPkg.get(pkgName);
                        if (existing == null
                                || vCode > existing.versionCode
                                || (vCode == existing.versionCode && mod > existing.lastModified)) {
                            bestByPkg.put(pkgName, new ApkCandidate(apkFile, label, vCode, mod));
                        }
                    }
                }
            } catch (Exception e) {
                ErrorLogManager.logError(MainActivity.this, "loadUserApps", e);
            }

            // 2. Also include downloaded .apk files on storage, deduplicated by package name (latest version only)
            final Map<String, String> rawApks = new HashMap<>();
            for (FileHelper.StorageItem storage : storages) {
                if (storage != null && storage.path != null) {
                    scanApkFiles(new File(storage.path), rawApks, 0);
                }
            }
            for (Map.Entry<String, String> entry : rawApks.entrySet()) {
                File apkFile = new File(entry.getKey());
                if (!apkFile.exists() || !apkFile.isFile()) continue;

                String dedupKey = null;
                long vCode = -1L;
                String label = entry.getValue();

                try {
                    PackageInfo pi = pm.getPackageArchiveInfo(apkFile.getAbsolutePath(), 0);
                    if (pi != null && pi.packageName != null && !pi.packageName.isEmpty()) {
                        dedupKey = pi.packageName;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            vCode = pi.getLongVersionCode();
                        } else {
                            vCode = pi.versionCode;
                        }
                        if (pi.applicationInfo != null) {
                            pi.applicationInfo.sourceDir = apkFile.getAbsolutePath();
                            pi.applicationInfo.publicSourceDir = apkFile.getAbsolutePath();
                            CharSequence cs = pm.getApplicationLabel(pi.applicationInfo);
                            if (cs != null && cs.length() > 0) {
                                String cleanLabel = cs.toString().trim();
                                if (!cleanLabel.toLowerCase(Locale.US).endsWith(".apk")) {
                                    cleanLabel = cleanLabel + ".apk";
                                }
                                label = cleanLabel;
                            }
                        }
                    }
                } catch (Exception ignored) {
                }

                if (dedupKey == null) {
                    dedupKey = normalizeApkNameKey(entry.getValue());
                }

                long mod = apkFile.lastModified();
                ApkCandidate existing = bestByPkg.get(dedupKey);
                if (existing == null
                        || vCode > existing.versionCode
                        || (vCode == existing.versionCode && mod > existing.lastModified)) {
                    bestByPkg.put(dedupKey, new ApkCandidate(apkFile, label, vCode, mod));
                }
            }

            final Map<String, String> displayMap = new HashMap<>();
            final List<FileEntry> nextEntries = new ArrayList<>();
            for (ApkCandidate cand : bestByPkg.values()) {
                String normPath = FileHelper.normalizePath(cand.file.getAbsolutePath());
                displayMap.put(normPath, cand.displayName);
                if (query.isEmpty() || cand.displayName.toLowerCase(Locale.US).contains(query)) {
                    nextEntries.add(new FileEntry(false, cand.file, cand.displayName, normPath));
                }
            }

            Collections.sort(nextEntries, (a, b) ->
                    a.name.toLowerCase(Locale.US).compareTo(b.name.toLowerCase(Locale.US)));

            runOnUiThread(() -> {
                if (!inAppsFolder) return;
                appDisplayNames.clear();
                appDisplayNames.putAll(displayMap);
                currentEntries = nextEntries;
                String msg = announcement != null
                        ? (nextEntries.isEmpty() ? "No user apps found" : nextEntries.size() + " apps found")
                        : null;
                refreshAdapter(msg);
            });
        }).start();
    }

    private String normalizeApkNameKey(String fileName) {
        String lower = (fileName == null ? "" : fileName).toLowerCase(Locale.US);
        if (lower.endsWith(".apk")) lower = lower.substring(0, lower.length() - 4);
        lower = lower.replaceAll("[_\\-\\s]*v?\\d+(\\.\\d+)*$", "");
        lower = lower.replaceAll("[^a-z0-9]", "");
        return lower.isEmpty() ? (fileName == null ? "" : fileName.toLowerCase(Locale.US)) : lower;
    }

    private void scanApkFiles(File dir, Map<String, String> out, int depth) {
        if (dir == null || depth > 8 || !dir.exists() || !dir.isDirectory()) return;
        String lowerPath = dir.getAbsolutePath().toLowerCase(Locale.US);
        if (lowerPath.endsWith("/android/data") || lowerPath.endsWith("/android/obb")) return;
        File[] children;
        try {
            children = dir.listFiles();
        } catch (Exception e) {
            return;
        }
        if (children == null) return;
        for (File f : children) {
            if (f.isDirectory()) {
                scanApkFiles(f, out, depth + 1);
            } else {
                String name = f.getName();
                if (name != null && name.toLowerCase(Locale.US).endsWith(".apk")) {
                    String key = FileHelper.normalizePath(f.getAbsolutePath());
                    if (!out.containsKey(key)) {
                        out.put(key, name);
                    }
                }
            }
        }
    }

    private void openSystemFilePicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            startActivityForResult(intent, REQ_PICK_FILE);
        } catch (Exception e) {
            ErrorLogManager.logError(this, "openSystemFilePicker", e);
            safeToast("File picker open nahi ho saka");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                Intent viewIntent = new Intent(Intent.ACTION_VIEW);
                viewIntent.setDataAndType(uri, getContentResolver().getType(uri));
                viewIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(viewIntent);
            } catch (Exception e) {
                ErrorLogManager.logError(this, "openPickedFile", e);
                safeToast("File open nahi ho saki");
            }
        }
    }

    private void openExternalFile(File fileObj) {
        try {
            String absPath = FileHelper.normalizePath(fileObj.getAbsolutePath());
            String customExtName = appDisplayNames.get(absPath);
            File target = fileObj;

            // Only copy to cache when opening an installed APK inside /data/app/ (never copy huge videos on UI thread)
            if (inAppsFolder && customExtName != null && absPath.startsWith("/data/")) {
                target = FileHelper.copyToCacheForShare(this, fileObj, customExtName);
            }

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(FileHelper.buildShareUri(this, target), FileHelper.detectMimeType(target));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception e) {
            ErrorLogManager.logError(this, "openExternalFile", e);
            safeToast("Is file ke liye koi app available nahi");
        }
    }

    private void shareSelectedFiles() {
        List<File> files = getSelectedFiles();
        if (files.isEmpty()) return;
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            for (File f : files) {
                if (f.isFile()) {
                    String key = FileHelper.normalizePath(f.getAbsolutePath());
                    String customName = appDisplayNames.get(key);
                    File target = f;
                    if (key.startsWith("/data/") && customName != null) {
                        target = FileHelper.copyToCacheForShare(this, f, customName);
                    }
                    uris.add(FileHelper.buildShareUri(this, target));
                }
            }
            if (uris.isEmpty()) {
                safeToast("Sirf files share ki ja sakti hain");
                return;
            }
            Intent shareIntent;
            if (uris.size() == 1) {
                shareIntent = new Intent(Intent.ACTION_SEND);
                shareIntent.setType(FileHelper.detectMimeType(files.get(0)));
                shareIntent.putExtra(Intent.EXTRA_STREAM, uris.get(0));
            } else {
                shareIntent = new Intent(Intent.ACTION_SEND_MULTIPLE);
                shareIntent.setType("*/*");
                shareIntent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            }
            shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(shareIntent, "Share via"));
        } catch (Exception e) {
            ErrorLogManager.logError(this, "shareSelectedFiles", e);
            safeToast("Share karne mein masla aaya");
        }
    }

    private void startTransfer(String mode) {
        List<File> files = getSelectedFiles();
        if (files.isEmpty()) return;
        transferMode = mode;
        transferPaths.clear();
        for (File f : files) {
            transferPaths.add(f.getAbsolutePath());
        }
        selectionMode = false;
        selectedMap.clear();
        refreshAdapter(mode.equals("move") ? "Move mode active. Select folder and press Paste."
                : "Copy mode active. Select folder and press Paste.");
    }

    private void performPaste() {
        if (transferMode == null || transferPaths.isEmpty()) return;
        final String mode = transferMode;
        final List<String> paths = new ArrayList<>(transferPaths);
        final File destDir = new File(currentDir);

        new Thread(() -> {
            int success = 0;
            int fail = 0;
            for (String p : paths) {
                File src = new File(p);
                if (!src.exists()) {
                    fail++;
                    continue;
                }
                File dst = FileHelper.resolveNonConflictingDestination(destDir, src.getName());
                try {
                    if ("move".equals(mode)) {
                        if (src.renameTo(dst)) {
                            success++;
                        } else if (FileHelper.copyRecursively(src, dst) && FileHelper.deleteRecursively(src)) {
                            success++;
                        } else {
                            fail++;
                        }
                    } else {
                        if (FileHelper.copyRecursively(src, dst)) success++;
                        else fail++;
                    }
                } catch (Exception e) {
                    ErrorLogManager.logError(MainActivity.this, "performPaste", e);
                    fail++;
                }
            }
            final int okCount = success;
            final int errCount = fail;
            runOnUiThread(() -> {
                transferMode = null;
                transferPaths.clear();
                String msg = ("move".equals(mode) ? "Moved: " : "Copied: ") + okCount
                        + (errCount > 0 ? ", Failed: " + errCount : "");
                safeToast(msg);
                loadFolder(currentDir, getSearchText(), msg);
            });
        }).start();
    }

    private void confirmDeleteSelected() {
        final List<File> files = getSelectedFiles();
        if (files.isEmpty()) return;
        new AlertDialog.Builder(this)
                .setTitle("Delete")
                .setMessage(files.size() + " item(s) ko Recycle Bin mein bhejna hai ya permanently delete karna hai?")
                .setPositiveButton("Move to Recycle Bin", (d, w) -> {
                    int moved = 0;
                    for (File f : files) {
                        if (FeatureHelper.moveToTrash(this, f, selectedStorage.path)) moved++;
                    }
                    selectionMode = false;
                    selectedMap.clear();
                    String msg = "Moved " + moved + " item(s) to Recycle Bin";
                    safeToast(msg);
                    if (inAppsFolder) loadAppsFolder(getSearchText(), msg);
                    else loadFolder(currentDir, getSearchText(), msg);
                })
                .setNeutralButton("Delete Permanently", (d, w) -> {
                    int deleted = 0;
                    for (File f : files) {
                        if (FileHelper.deleteRecursively(f)) deleted++;
                    }
                    selectionMode = false;
                    selectedMap.clear();
                    String msg = "Deleted " + deleted + " item(s)";
                    safeToast(msg);
                    if (inAppsFolder) loadAppsFolder(getSearchText(), msg);
                    else loadFolder(currentDir, getSearchText(), msg);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRenameSingleDialog(final File targetFile) {
        final String currentName = targetFile.getName();
        final boolean isFile = targetFile.isFile();
        String baseName = currentName;
        String ext = "";
        if (isFile) {
            int dot = currentName.lastIndexOf('.');
            if (dot > 0 && dot < currentName.length() - 1) {
                baseName = currentName.substring(0, dot);
                ext = currentName.substring(dot);
            } else {
                // Auto-detect real extension (.mp4, .mp3, .wav, etc.) if file previously lost it
                ext = FileHelper.detectExtensionFromHeader(targetFile);
            }
        }
        final String originalExt = ext;
        final String originalBase = baseName;

        final EditText input = new EditText(this);
        input.setText(originalBase);
        input.setSelection(originalBase.length());
        input.setSingleLine(true);
        input.setHint("Default: " + originalBase);
        input.setContentDescription("Rename edit box. Default name " + originalBase);

        String title = originalExt.isEmpty() ? "Rename" : ("Rename (" + originalExt + ")");
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(input)
                .setNeutralButton("Default Name", null)
                .setPositiveButton("OK", null)
                .setNegativeButton("Cancel", null)
                .create();

        dialog.setOnShowListener(d -> {
            Button defaultBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            Button okBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);

            defaultBtn.setContentDescription("Restore default name " + originalBase);
            defaultBtn.setOnClickListener(v -> {
                input.setText(originalBase);
                input.setSelection(originalBase.length());
                announce(input, "Restored default name " + originalBase);
            });

            okBtn.setOnClickListener(v -> {
                String typed = input.getText().toString().trim();
                if (typed.isEmpty()) {
                    // If user cleared the box and tapped OK, automatically restore the default name
                    input.setText(originalBase);
                    input.setSelection(originalBase.length());
                    announce(input, "Restored default name " + originalBase);
                    return;
                }

                // Prevent invalid filename characters
                typed = typed.replaceAll("[\\\\/:*?\"<>|]", "_");

                String finalName = typed;
                if (isFile && !originalExt.isEmpty()) {
                    String lowerTyped = typed.toLowerCase(Locale.US);
                    String lowerExt = originalExt.toLowerCase(Locale.US);
                    if (!lowerTyped.endsWith(lowerExt)) {
                        finalName = typed + originalExt;
                    }
                }

                if (!finalName.equals(currentName)) {
                    File parent = targetFile.getParentFile();
                    File dst = new File(parent, finalName);
                    if (dst.exists()) {
                        safeToast("Is naam ki file pehle se maujood hai");
                        return;
                    }
                    if (targetFile.renameTo(dst)) {
                        try {
                            MediaScannerConnection.scanFile(
                                    MainActivity.this,
                                    new String[]{targetFile.getAbsolutePath(), dst.getAbsolutePath()},
                                    null,
                                    null
                            );
                        } catch (Exception ignored) {
                        }
                        selectionMode = false;
                        selectedMap.clear();
                        dialog.dismiss();
                        if (inAppsFolder) {
                            loadAppsFolder(getSearchText(), "Renamed to " + finalName);
                        } else {
                            loadFolder(currentDir, getSearchText(), "Renamed to " + finalName);
                        }
                    } else {
                        safeToast("Rename nahi ho saka");
                    }
                } else {
                    dialog.dismiss();
                }
            });
        });

        dialog.show();
    }

    private void showCreateFolderDialog() {
        final EditText input = new EditText(this);
        input.setHint("Folder name");
        input.setSingleLine(true);

        new AlertDialog.Builder(this)
                .setTitle("Create Folder")
                .setView(input)
                .setPositiveButton("OK", (d, w) -> {
                    String rawName = input.getText().toString().trim();
                    if (!rawName.isEmpty()) {
                        File newDir = new File(currentDir, rawName);
                        if (newDir.mkdirs()) {
                            setSearchTextQuiet("");
                            loadFolder(currentDir, "", "Folder created");
                        } else {
                            safeToast("Folder nahi ban saka");
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showStorageSwitcherDialog() {
        availableStorages = FileHelper.getAvailableStorages(this);
        String currentRoot = (selectedStorage != null) ? FileHelper.normalizePath(selectedStorage.path) : "";
        int checkedIndex = 0;
        String[] labels = new String[availableStorages.size()];
        for (int i = 0; i < availableStorages.size(); i++) {
            FileHelper.StorageItem item = availableStorages.get(i);
            labels[i] = item.label;
            if (FileHelper.normalizePath(item.path).equals(currentRoot)) {
                checkedIndex = i;
            }
        }
        selectedStorageIndex = checkedIndex;

        new AlertDialog.Builder(this)
                .setTitle("Open File - Select Storage")
                .setSingleChoiceItems(labels, checkedIndex, (dlg, which) -> {
                    selectedStorageIndex = which;
                    selectedStorage = availableStorages.get(which);
                    inAppsFolder = false;
                    navStack.clear();
                    navLastKeyStack.clear();
                    selectionMode = false;
                    selectedMap.clear();
                    setSearchTextQuiet("");
                    dlg.dismiss();
                    loadFolder(selectedStorage.path, "", "Opened " + selectedStorage.label);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showMoreOptionDialog() {
        final List<File> selectedFiles = getSelectedFiles();
        boolean hasSelection = selectionMode || !selectedFiles.isEmpty();
        boolean isRoot = FileHelper.normalizePath(currentDir)
                .equals(FileHelper.normalizePath(selectedStorage.path));
        final boolean showHidden = FeatureHelper.isShowHidden(this);

        List<String> optionList = new ArrayList<>();
        if (hasSelection && !selectedFiles.isEmpty()) {
            if (selectedFiles.size() == 1) {
                File single = selectedFiles.get(0);
                optionList.add("Rename");
                optionList.add("Details");
                if (FeatureHelper.isFavorite(this, single.getAbsolutePath())) {
                    optionList.add("Remove from Favorites");
                } else {
                    optionList.add("Add to Favorites");
                }
                if (single.isFile()) {
                    optionList.add("Open With");
                }
            } else {
                optionList.add("Details");
            }
            optionList.add("Compress to ZIP");
        } else {
            optionList.add("Create Folder");
            optionList.add("Storage Info");
            optionList.add(showHidden ? "Hidden Files: On" : "Hidden Files: Off");
            optionList.add("Recycle Bin");
            if (isRoot && !inAppsFolder) {
                optionList.add(FileHelper.getFormatStorageLabel(selectedStorage));
            }
            optionList.add("Settings");
            optionList.add("About & Support");
        }

        final String[] options = optionList.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("More option")
                .setItems(options, (dlg, which) -> {
                    String chosen = options[which];
                    if ("Rename".equals(chosen) && !selectedFiles.isEmpty()) {
                        showRenameSingleDialog(selectedFiles.get(0));
                    } else if ("Details".equals(chosen) && !selectedFiles.isEmpty()) {
                        showDetailsDialog(selectedFiles);
                    } else if ("Add to Favorites".equals(chosen) && !selectedFiles.isEmpty()) {
                        File f = selectedFiles.get(0);
                        FeatureHelper.addFavorite(this, f);
                        safeToast("Added to Favorites: " + f.getName());
                        announce(listView, "Added to Favorites");
                    } else if ("Remove from Favorites".equals(chosen) && !selectedFiles.isEmpty()) {
                        File f = selectedFiles.get(0);
                        FeatureHelper.removeFavorite(this, f.getAbsolutePath());
                        safeToast("Removed from Favorites");
                        announce(listView, "Removed from Favorites");
                    } else if ("Compress to ZIP".equals(chosen) && !selectedFiles.isEmpty()) {
                        performCompressZip(selectedFiles);
                    } else if ("Open With".equals(chosen) && !selectedFiles.isEmpty()) {
                        openExternalFile(selectedFiles.get(0));
                    } else if ("Create Folder".equals(chosen)) {
                        showCreateFolderDialog();
                    } else if ("Storage Info".equals(chosen)) {
                        showStorageInfoDialog();
                    } else if (chosen.startsWith("Hidden Files:")) {
                        boolean next = !showHidden;
                        FeatureHelper.setShowHidden(this, next);
                        String msg = next ? "Hidden Files: On" : "Hidden Files: Off";
                        safeToast(msg);
                        loadFolder(currentDir, getSearchText(), msg);
                    } else if ("Recycle Bin".equals(chosen)) {
                        showRecycleBinDialog();
                    } else if (chosen.startsWith("Format ")) {
                        confirmFormatStorage(selectedStorage);
                    } else if ("About & Support".equals(chosen)) {
                        showAboutSupportDialog();
                    } else if ("Settings".equals(chosen)) {
                        showAppSettingsDialog();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showAppSettingsDialog() {
        final Dialog settingsDlg = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
        settingsDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 40, 28, 30);
        root.setBackgroundColor(Color.parseColor("#FFFFFF"));

        // 1. Heading: Settings
        TextView headingTv = new TextView(this);
        headingTv.setText("Settings");
        headingTv.setContentDescription("Settings");
        headingTv.setTextSize(22);
        headingTv.setTextColor(Color.parseColor("#0D47A1"));
        headingTv.setTypeface(Typeface.DEFAULT_BOLD);
        headingTv.setPadding(0, 0, 0, 24);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            headingTv.setAccessibilityHeading(true);
        }

        // 2. Single clean feature button: Bass Booster
        Button bassFeatureBtn = new Button(this);
        bassFeatureBtn.setText("Bass Booster");
        bassFeatureBtn.setContentDescription("Bass Booster");
        bassFeatureBtn.setTextSize(17);
        bassFeatureBtn.setTextColor(Color.WHITE);
        bassFeatureBtn.setBackgroundColor(Color.parseColor("#1976D2"));
        bassFeatureBtn.setPadding(16, 20, 16, 20);
        bassFeatureBtn.setOnClickListener(v -> showBassBoosterDialog());

        // 3. Back button
        Button backBtn = new Button(this);
        backBtn.setText("Back");
        backBtn.setContentDescription("Back");
        backBtn.setTextSize(16);
        backBtn.setTextColor(Color.WHITE);
        backBtn.setBackgroundColor(Color.parseColor("#0D47A1"));
        backBtn.setPadding(16, 18, 16, 18);
        backBtn.setOnClickListener(v -> settingsDlg.dismiss());

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.setMargins(0, 0, 0, 16);

        root.addView(headingTv);
        root.addView(bassFeatureBtn, btnLp);
        root.addView(backBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        settingsDlg.setContentView(root);
        settingsDlg.show();
    }

    private void showBassBoosterDialog() {
        final Dialog bassDlg = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
        bassDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 40, 28, 30);
        root.setBackgroundColor(Color.parseColor("#FFFFFF"));

        // 1. Heading: Bass Booster
        TextView headingTv = new TextView(this);
        headingTv.setText("Bass Booster");
        headingTv.setContentDescription("Bass Booster");
        headingTv.setTextSize(22);
        headingTv.setTextColor(Color.parseColor("#0D47A1"));
        headingTv.setTypeface(Typeface.DEFAULT_BOLD);
        headingTv.setPadding(0, 0, 0, 24);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            headingTv.setAccessibilityHeading(true);
        }

        // 2. On / Off button + "Booster: X%" heading (non-scrollable)
        final Button bassToggleBtn = new Button(this);
        bassToggleBtn.setTextSize(16);
        bassToggleBtn.setTextColor(Color.WHITE);
        bassToggleBtn.setPadding(16, 18, 16, 18);

        final TextView boosterHeadingTv = new TextView(this);
        boosterHeadingTv.setTextSize(17);
        boosterHeadingTv.setTextColor(Color.parseColor("#212121"));
        boosterHeadingTv.setTypeface(Typeface.DEFAULT_BOLD);
        boosterHeadingTv.setPadding(20, 0, 8, 0);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            boosterHeadingTv.setAccessibilityHeading(true);
        }

        // 3. Accessible Slider (TalkBack/Jieshuo announces "Slider X percent", swipe up/down moves ±5%)
        final SeekBar bassSeekBar = new SeekBar(this) {
            @Override
            public boolean performAccessibilityAction(int action, Bundle arguments) {
                if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
                    int current = getProgress();
                    int snapped = (current / 5) * 5;
                    int next = (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                            ? Math.min(100, snapped + 5)
                            : Math.max(0, snapped - 5);
                    setProgress(next);
                    BassBoosterService.setLevel(MainActivity.this, next);
                    String headTxt = "Booster: " + next + "%";
                    boosterHeadingTv.setText(headTxt);
                    boosterHeadingTv.setContentDescription(headTxt);
                    String sliderTxt = "Slider " + next + " percent";
                    setContentDescription(sliderTxt);
                    if (BassBoosterService.isEnabled(MainActivity.this)) {
                        BassBoosterService.applyLiveIfRunning(MainActivity.this, next);
                    }
                    if (mediaPlayer != null) {
                        applyEqualizer(mediaPlayer.getAudioSessionId());
                    }
                    announce(this, sliderTxt);
                    return true;
                }
                return super.performAccessibilityAction(action, arguments);
            }
        };
        bassSeekBar.setMax(100);
        bassSeekBar.setKeyProgressIncrement(5);
        bassSeekBar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        bassSeekBar.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_NONE);
        bassSeekBar.setPadding(12, 22, 12, 28);
        bassSeekBar.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                int p = bassSeekBar.getProgress();
                info.setClassName(SeekBar.class.getName());
                info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                        AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, 100, p));
                info.setStateDescription("");
                info.setContentDescription("Slider " + p + " percent");
            }
        });

        final Runnable syncUi = () -> {
            boolean enabled = BassBoosterService.isEnabled(this);
            int level = BassBoosterService.getLevel(this);
            String toggleText = enabled ? "On" : "Off";
            bassToggleBtn.setText(toggleText);
            bassToggleBtn.setContentDescription("Bass Booster " + toggleText);
            bassToggleBtn.setBackgroundColor(Color.parseColor(enabled ? "#2E7D32" : "#546E7A"));

            String headTxt = "Booster: " + level + "%";
            boosterHeadingTv.setText(headTxt);
            boosterHeadingTv.setContentDescription(headTxt);

            bassSeekBar.setProgress(level);
            bassSeekBar.setContentDescription("Slider " + level + " percent");

            int vis = enabled ? View.VISIBLE : View.GONE;
            boosterHeadingTv.setVisibility(vis);
            bassSeekBar.setVisibility(vis);
        };

        bassToggleBtn.setOnClickListener(v -> {
            boolean next = !BassBoosterService.isEnabled(this);
            BassBoosterService.setEnabled(this, next);
            if (next) {
                BassBoosterService.setLevel(this, 0);
                BassBoosterService.startOrUpdate(this);
                announce(bassToggleBtn, "On");
            } else {
                BassBoosterService.stopService(this);
                announce(bassToggleBtn, "Off");
            }
            if (mediaPlayer != null) {
                applyEqualizer(mediaPlayer.getAudioSessionId());
            }
            syncUi.run();
        });

        bassSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                BassBoosterService.setLevel(MainActivity.this, progress);
                String headTxt = "Booster: " + progress + "%";
                boosterHeadingTv.setText(headTxt);
                boosterHeadingTv.setContentDescription(headTxt);
                seekBar.setContentDescription("Slider " + progress + " percent");
                if (fromUser && BassBoosterService.isEnabled(MainActivity.this)) {
                    BassBoosterService.applyLiveIfRunning(MainActivity.this, progress);
                    if (mediaPlayer != null) {
                        applyEqualizer(mediaPlayer.getAudioSessionId());
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                // Handled once cleanly without duplicate readout
            }
        });

        // 4. Back button
        Button backBtn = new Button(this);
        backBtn.setText("Back");
        backBtn.setContentDescription("Back");
        backBtn.setTextSize(16);
        backBtn.setTextColor(Color.WHITE);
        backBtn.setBackgroundColor(Color.parseColor("#0D47A1"));
        backBtn.setPadding(16, 18, 16, 18);
        backBtn.setOnClickListener(v -> bassDlg.dismiss());

        LinearLayout toggleRow = new LinearLayout(this);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        toggleRow.addView(bassToggleBtn, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        toggleRow.addView(boosterHeadingTv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View spacer = new View(this);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        backLp.setMargins(0, 20, 0, 0);

        root.addView(headingTv);
        root.addView(toggleRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(bassSeekBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(backBtn, backLp);

        syncUi.run();
        bassDlg.setContentView(root);
        bassDlg.show();
    }

    private void showAboutSupportDialog() {
        final Dialog aboutDlg = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
        aboutDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(28, 40, 28, 30);
        root.setBackgroundColor(Color.parseColor("#FFFFFF"));

        ScrollView scrollView = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView headingTv = new TextView(this);
        headingTv.setText("About & Support");
        headingTv.setContentDescription("About and Support");
        headingTv.setTextSize(22);
        headingTv.setTextColor(Color.parseColor("#0D47A1"));
        headingTv.setTypeface(Typeface.DEFAULT_BOLD);
        headingTv.setPadding(0, 0, 0, 18);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            headingTv.setAccessibilityHeading(true);
        }

        String aboutText = "File Manager Premium (Version 1.0)\n\n"
                + "Ek tez, aasaan aur mukammal screen-reader friendly (TalkBack / Jieshuo) Android File Manager jo aap ke rozmarra ke tamam kaamon ke liye banaya gaya hai:\n\n"
                + "• Internal Storage, SD Card aur USB/OTG support (Open File se switch karein)\n"
                + "• WhatsApp aur WhatsApp Business folder seedha main screen par\n"
                + "• Apps folder mein sirf aap ki user-installed apps aur unique downloaded APKs\n"
                + "• Live Search, Selection Mode, Share, Move, Copy, Rename (extension-safe), Create Folder\n"
                + "• Storage Info, Hidden Files On/Off, Favorites aur Recycle Bin (Restore support)\n"
                + "• Built-in Image Viewer aur ZIP / Unzip (Extract & Compress)\n"
                + "• Built-in Media Player: Previous, Rewind 10s, Play/Pause, Fast Forward 10s, Next, Repeat Mode, Voice Pitch, Voice Speed, Equalizer, Sleep Timer, Jump to Time aur A-B Repeat\n\n"
                + "Madad, mashwara, ya naye feature ki request ke liye neeche Join WhatsApp button par click karein.";

        TextView infoTv = new TextView(this);
        infoTv.setText(aboutText);
        infoTv.setContentDescription(aboutText);
        infoTv.setTextSize(15);
        infoTv.setTextColor(Color.parseColor("#212121"));
        infoTv.setLineSpacing(6f, 1.15f);
        infoTv.setPadding(0, 0, 0, 28);

        content.addView(headingTv);
        content.addView(infoTv);
        scrollView.addView(content);

        Button joinWaBtn = new Button(this);
        joinWaBtn.setText("Join WhatsApp");
        joinWaBtn.setContentDescription("Join WhatsApp");
        joinWaBtn.setTextSize(16);
        joinWaBtn.setTextColor(Color.WHITE);
        joinWaBtn.setBackgroundColor(Color.parseColor("#2E7D32"));
        joinWaBtn.setPadding(16, 18, 16, 18);
        joinWaBtn.setOnClickListener(v -> openWhatsAppSupportChat());

        Button backBtn = new Button(this);
        backBtn.setText("Back");
        backBtn.setContentDescription("Back");
        backBtn.setTextSize(16);
        backBtn.setTextColor(Color.WHITE);
        backBtn.setBackgroundColor(Color.parseColor("#0D47A1"));
        backBtn.setPadding(16, 18, 16, 18);
        backBtn.setOnClickListener(v -> aboutDlg.dismiss());

        LinearLayout.LayoutParams waLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        waLp.setMargins(0, 14, 0, 10);

        LinearLayout.LayoutParams bkLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);

        root.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(joinWaBtn, waLp);
        root.addView(backBtn, bkLp);

        aboutDlg.setContentView(root);
        aboutDlg.show();
    }

    private void openWhatsAppSupportChat() {
        String waNumber = "923260310276";
        Uri waUri = Uri.parse("https://api.whatsapp.com/send?phone=" + waNumber);
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, waUri);
            intent.setPackage("com.whatsapp");
            startActivity(intent);
            return;
        } catch (Exception ignored) {
        }
        try {
            Intent bizIntent = new Intent(Intent.ACTION_VIEW, waUri);
            bizIntent.setPackage("com.whatsapp.w4b");
            startActivity(bizIntent);
            return;
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + waNumber)));
        } catch (Exception e) {
            ErrorLogManager.logError(this, "openWhatsAppSupport", e);
            safeToast("WhatsApp open nahi ho saka");
        }
    }

    private void showStorageInfoDialog() {
        availableStorages = FileHelper.getAvailableStorages(this);
        String info = FeatureHelper.getStorageInfoText(availableStorages);
        new AlertDialog.Builder(this)
                .setTitle("Storage Info")
                .setMessage(info)
                .setPositiveButton("OK", null)
                .show();
    }

    private void showDetailsDialog(List<File> files) {
        String text;
        if (files.size() == 1) {
            text = FeatureHelper.getDetailsText(files.get(0));
        } else {
            long totalBytes = 0;
            for (File f : files) {
                if (f.isFile()) totalBytes += f.length();
            }
            text = "Selected Items: " + files.size() + "\nTotal file size: " + FeatureHelper.formatBytes(totalBytes);
        }
        new AlertDialog.Builder(this)
                .setTitle("Details")
                .setMessage(text)
                .setPositiveButton("OK", null)
                .show();
    }

    private void showZipClickDialog(final File zipFile) {
        String[] options = {"Extract ZIP", "Open With", "Details"};
        new AlertDialog.Builder(this)
                .setTitle(zipFile.getName())
                .setItems(options, (d, which) -> {
                    if (which == 0) performExtractZip(zipFile);
                    else if (which == 1) openExternalFile(zipFile);
                    else showDetailsDialog(Collections.singletonList(zipFile));
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void performExtractZip(final File zipFile) {
        safeToast("Extracting " + zipFile.getName() + "...");
        new Thread(() -> {
            try {
                File outDir = FeatureHelper.extractZipToFolder(zipFile);
                runOnUiThread(() -> {
                    selectionMode = false;
                    selectedMap.clear();
                    String msg = "Extracted to folder: " + outDir.getName();
                    safeToast(msg);
                    loadFolder(currentDir, getSearchText(), msg);
                });
            } catch (Exception e) {
                ErrorLogManager.logError(MainActivity.this, "extractZip", e);
                runOnUiThread(() -> safeToast("Extract failed: " + e.getMessage()));
            }
        }).start();
    }

    private void performCompressZip(final List<File> files) {
        safeToast("Creating ZIP...");
        final File destDir = new File(currentDir);
        new Thread(() -> {
            try {
                File outZip = FeatureHelper.compressToZip(files, destDir);
                runOnUiThread(() -> {
                    selectionMode = false;
                    selectedMap.clear();
                    String msg = "Created: " + outZip.getName();
                    safeToast(msg);
                    loadFolder(currentDir, getSearchText(), msg);
                });
            } catch (Exception e) {
                ErrorLogManager.logError(MainActivity.this, "compressZip", e);
                runOnUiThread(() -> safeToast("ZIP failed: " + e.getMessage()));
            }
        }).start();
    }

    private void showFavoritesDialog() {
        final List<FeatureHelper.FavoriteItem> favs = FeatureHelper.getFavorites(this);
        if (favs.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Favorites")
                    .setMessage("Abhi koi folder ya audio/video Favorites mein add nahi hai.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        String[] labels = new String[favs.size()];
        for (int i = 0; i < favs.size(); i++) {
            labels[i] = favs.get(i).label;
        }
        new AlertDialog.Builder(this)
                .setTitle("Favorites")
                .setItems(labels, (dlg, which) -> {
                    final FeatureHelper.FavoriteItem item = favs.get(which);
                    File target = new File(item.path);
                    if (!target.exists()) {
                        FeatureHelper.removeFavorite(this, item.path);
                        safeToast("File ab maujood nahi hai");
                        return;
                    }
                    String[] actions = item.isDir
                            ? new String[]{"Open", "Remove from Favorites"}
                            : new String[]{"Open / Play", "Remove from Favorites"};
                    new AlertDialog.Builder(this)
                            .setTitle(item.label)
                            .setItems(actions, (d2, w2) -> {
                                if (w2 == 0) {
                                    if (target.isDirectory()) {
                                        navStack.add(currentDir);
                                        navLastKeyStack.add(FileHelper.makeItemKey(target));
                                        inAppsFolder = false;
                                        selectionMode = false;
                                        selectedMap.clear();
                                        setSearchTextQuiet("");
                                        pendingSearchFocus = true;
                                        loadFolder(target.getAbsolutePath(), "", null);
                                    } else if (FileHelper.isMediaFile(target.getName())) {
                                        openPlayerDialog(target);
                                    } else if (FeatureHelper.isImageFile(target.getName())) {
                                        openImageViewerDialog(target);
                                    } else {
                                        openExternalFile(target);
                                    }
                                } else {
                                    FeatureHelper.removeFavorite(this, item.path);
                                    safeToast("Removed from Favorites");
                                }
                            })
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRecycleBinDialog() {
        final List<FeatureHelper.TrashItem> items = FeatureHelper.getTrashItems(this);
        if (items.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Recycle Bin")
                    .setMessage("Recycle Bin khali hai.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        String[] labels = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            FeatureHelper.TrashItem t = items.get(i);
            labels[i] = t.originalName + " (" + FeatureHelper.formatDate(t.deletedAt) + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle("Recycle Bin (" + items.size() + ")")
                .setItems(labels, (dlg, which) -> {
                    final FeatureHelper.TrashItem item = items.get(which);
                    String[] actions = {"Restore", "Delete Permanently"};
                    new AlertDialog.Builder(this)
                            .setTitle(item.originalName)
                            .setItems(actions, (d2, w2) -> {
                                if (w2 == 0) {
                                    if (FeatureHelper.restoreTrashItem(this, item)) {
                                        String msg = "Restored: " + item.originalName;
                                        safeToast(msg);
                                        loadFolder(currentDir, getSearchText(), msg);
                                    } else {
                                        safeToast("Restore nahi ho saka");
                                    }
                                } else {
                                    FeatureHelper.deleteTrashPermanently(this, item);
                                    safeToast("Deleted permanently");
                                }
                            })
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .setNeutralButton("Empty Bin", (d, w) -> {
                    int n = FeatureHelper.emptyTrash(this);
                    safeToast("Emptied " + n + " item(s)");
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void openImageViewerDialog(final File imageFile) {
        final Dialog imgDlg = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
        imgDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(Color.parseColor("#102027"));
        layout.setPadding(16, 24, 16, 24);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        Button backBtn = new Button(this);
        backBtn.setText("Back");
        backBtn.setContentDescription("Back");
        backBtn.setTextSize(15);
        backBtn.setTextColor(Color.WHITE);
        backBtn.setBackgroundColor(Color.parseColor("#C62828"));
        backBtn.setOnClickListener(v -> imgDlg.dismiss());

        Button detailsBtn = new Button(this);
        detailsBtn.setText("Details");
        detailsBtn.setContentDescription("Image Details");
        detailsBtn.setTextSize(14);
        detailsBtn.setTextColor(Color.WHITE);
        detailsBtn.setBackgroundColor(Color.parseColor("#1976D2"));
        detailsBtn.setOnClickListener(v -> showDetailsDialog(Collections.singletonList(imageFile)));

        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bLp.setMargins(0, 0, 8, 0);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(backBtn, bLp);
        topBar.addView(detailsBtn, dLp);

        TextView titleTv = new TextView(this);
        titleTv.setText(imageFile.getName());
        titleTv.setContentDescription(imageFile.getName());
        titleTv.setTextSize(16);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setPadding(4, 16, 4, 16);

        ImageView imageView = new ImageView(this);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        imageView.setContentDescription(imageFile.getName());

        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(imageFile.getAbsolutePath(), bounds);

            int sample = 1;
            int maxDim = 2048;
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp = BitmapFactory.decodeFile(imageFile.getAbsolutePath(), opts);
            if (bmp != null) {
                imageView.setImageBitmap(bmp);
            } else {
                safeToast("Picture load nahi ho saki");
            }
        } catch (OutOfMemoryError | Exception e) {
            ErrorLogManager.logError(this, "imageViewer", e);
            safeToast("Picture open karne mein masla aaya");
        }

        layout.addView(topBar);
        layout.addView(titleTv);
        layout.addView(imageView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        imgDlg.setContentView(layout);
        imgDlg.show();
    }

    private void confirmFormatStorage(final FileHelper.StorageItem storage) {
        if (storage == null || storage.path == null) return;
        final String formatTitle = FileHelper.getFormatStorageLabel(storage);
        final String message = "Warning: " + storage.label
                + " ki tamam files aur folders hamesha ke liye delete ho jayenge aur wapas nahi aa sakenge. Kya aap jari rakhna chahte hain?";

        new AlertDialog.Builder(this)
                .setTitle(formatTitle)
                .setMessage(message)
                .setPositiveButton("OK", (d, w) -> performFormatStorage(storage))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void performFormatStorage(final FileHelper.StorageItem storage) {
        final File rootDir = new File(FileHelper.normalizePath(storage.path));
        if (!rootDir.exists() || !rootDir.isDirectory()) {
            safeToast("Storage access nahi ho saka");
            return;
        }
        safeToast("Formatting " + storage.label + "...");
        new Thread(() -> {
            int deleted = 0;
            int skipped = 0;
            try {
                File[] children = rootDir.listFiles();
                if (children != null) {
                    for (File child : children) {
                        if (FileHelper.deleteRecursively(child)) {
                            deleted++;
                        } else {
                            skipped++;
                        }
                    }
                }
            } catch (Exception e) {
                ErrorLogManager.logError(MainActivity.this, "performFormatStorage", e);
                skipped++;
            }

            final int delCount = deleted;
            final int skipCount = skipped;
            runOnUiThread(() -> {
                selectionMode = false;
                selectedMap.clear();
                inAppsFolder = false;
                navStack.clear();
                navLastKeyStack.clear();
                setSearchTextQuiet("");
                String msg = storage.label + " formatted. Deleted: " + delCount
                        + (skipCount > 0 ? ", Protected/Skipped: " + skipCount : "");
                safeToast(msg);
                loadFolder(storage.path, "", msg);
            });
        }).start();
    }

    private void handleBackAction() {
        if (selectionMode || countSelected() > 0) {
            selectionMode = false;
            selectedMap.clear();
            refreshAdapter("Selection cleared");
            return;
        }
        if (inAppsFolder) {
            inAppsFolder = false;
            String prev = navStack.isEmpty() ? FileHelper.normalizePath(selectedStorage.path) : navStack.remove(navStack.size() - 1);
            pendingBackFocusKey = navLastKeyStack.isEmpty() ? "__VIRTUAL_APPS__" : navLastKeyStack.remove(navLastKeyStack.size() - 1);
            pendingSearchFocus = false;
            setSearchTextQuiet("");
            loadFolder(prev, "", null);
            return;
        }
        if (!navStack.isEmpty()) {
            String prev = navStack.remove(navStack.size() - 1);
            pendingBackFocusKey = navLastKeyStack.isEmpty() ? null : navLastKeyStack.remove(navLastKeyStack.size() - 1);
            pendingSearchFocus = false;
            setSearchTextQuiet("");
            loadFolder(prev, "", null);
            return;
        }
        stopPlayer(true);
        finish();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handleBackAction();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ==================== MEDIA PLAYER ====================

    private AudioAttributes buildSystemAudioAttributes() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
    }

    private void setPlayerVolume(float vol) {
        float v = Math.max(0.0f, Math.min(1.0f, vol));
        try {
            if (mediaPlayer != null) mediaPlayer.setVolume(v, v);
        } catch (Exception ignored) {
        }
    }

    private void requestAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (focusListener == null) {
                focusListener = focusChange -> {
                    if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK
                            || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        setPlayerVolume(0.12f);
                    } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                        setPlayerVolume(1.0f);
                    } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                        try {
                            if (mediaPlayer != null && mediaPlayer.isPlaying()) {
                                mediaPlayer.pause();
                            }
                        } catch (Exception ignored) {
                        }
                    }
                };
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioFocusRequest req = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(buildSystemAudioAttributes())
                        .setAcceptsDelayedFocusGain(true)
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(focusListener)
                        .build();
                if (audioFocusRequest != null) {
                    am.abandonAudioFocusRequest(audioFocusRequest);
                }
                audioFocusRequest = req;
                int res = am.requestAudioFocus(req);
                hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                        || res == AudioManager.AUDIOFOCUS_REQUEST_DELAYED);
            } else {
                if (!hasAudioFocus) {
                    am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
                    hasAudioFocus = true;
                }
            }
        } catch (Exception e) {
            ErrorLogManager.logError(this, "requestAudioFocus", e);
        }
    }

    private void releaseAudioFocus() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
                am.abandonAudioFocusRequest(audioFocusRequest);
                audioFocusRequest = null;
            } else if (focusListener != null && hasAudioFocus) {
                am.abandonAudioFocus(focusListener);
            }
        } catch (Exception ignored) {
        }
        hasAudioFocus = false;
    }

    private void applyEqualizer(int sessionId) {
        try {
            if (equalizerFx != null) {
                equalizerFx.release();
                equalizerFx = null;
            }
            if (bassBoostFx != null) {
                bassBoostFx.release();
                bassBoostFx = null;
            }
            if (localLoudnessFx != null) {
                localLoudnessFx.release();
                localLoudnessFx = null;
            }
            if (bassBoostFx != null) {
                bassBoostFx.release();
                bassBoostFx = null;
            }
            if (sessionId <= 0) return;
            Equalizer eq = new Equalizer(0, sessionId);
            eq.setEnabled(true);
            if (BassBoosterService.isEnabled(this)) {
                int level = BassBoosterService.getLevel(this);
                BassBoosterService.applyCleanContourToEqualizer(eq, level);
                try {
                    BassBoost bb = new BassBoost(0, sessionId);
                    if (bb.getStrengthSupported()) {
                        bb.setEnabled(level > 50);
                        short s = (short) (level <= 50 ? 0 : Math.min(1000, ((level - 50) * 1000) / 50));
                        bb.setStrength(s);
                    }
                    bassBoostFx = bb;
                } catch (Exception ignored) {
                }
                try {
                    if (localLoudnessFx != null) {
                        localLoudnessFx.release();
                        localLoudnessFx = null;
                    }
                    LoudnessEnhancer le = new LoudnessEnhancer(sessionId);
                    boolean useL = level > 50;
                    le.setEnabled(useL);
                    if (useL) {
                        le.setTargetGain(Math.min(1200, ((level - 50) * 1200) / 50));
                    } else {
                        le.setTargetGain(0);
                    }
                    localLoudnessFx = le;
                } catch (Exception ignored) {
                }
            } else {
                short bands = eq.getNumberOfBands();
                short[] range = eq.getBandLevelRange();
                short maxLevel = (range != null && range.length > 1) ? range[1] : 1000;
                short boost = (short) Math.max(0, Math.min(maxLevel, (int) ((eqValues[eqIndex] - 1.0f) * maxLevel)));
                for (short b = 0; b < bands; b++) {
                    eq.setBandLevel(b, boost);
                }
            }
            equalizerFx = eq;
        } catch (Exception e) {
            ErrorLogManager.logError(this, "applyEqualizer", e);
        }
    }

    private void applyPlaybackParams() {
        try {
            if (mediaPlayer == null) return;
            PlaybackParams params = mediaPlayer.getPlaybackParams();
            if (params == null) return;
            float pit = pitchValues[pitchIndex];
            params.setSpeed(speedValues[speedIndex]);
            params.setPitch(pit <= 0f ? 1.0f : pit);
            mediaPlayer.setPlaybackParams(params);
        } catch (Exception e) {
            ErrorLogManager.logError(this, "applyPlaybackParams", e);
        }
    }

    private void updatePlayerLabels() {
        try {
            if (mediaList.isEmpty() || mediaIndex < 0 || mediaIndex >= mediaList.size()) return;
            MediaItem item = mediaList.get(mediaIndex);
            if (titleTvRef != null) {
                titleTvRef.setText(item.name);
                titleTvRef.setContentDescription(item.name);
            }
            int pos = 0;
            int dur = 0;
            boolean playing = false;
            if (mediaPlayer != null) {
                pos = Math.max(0, mediaPlayer.getCurrentPosition());
                dur = Math.max(0, mediaPlayer.getDuration());
                playing = mediaPlayer.isPlaying();
            }
            int pct = dur > 0 ? Math.min(100, Math.max(0, (pos * 100) / dur)) : 0;
            String infoText = FileHelper.formatTime(pos) + " / " + FileHelper.formatTime(dur) + "  |  " + pct + "%";
            if (progressTvRef != null) {
                progressTvRef.setText(infoText);
                progressTvRef.setContentDescription(infoText);
            }
            if (playPauseBtnRef != null) {
                String lbl = playing ? "Pause" : "Play";
                playPauseBtnRef.setText(lbl);
                playPauseBtnRef.setContentDescription(lbl);
            }
            if (repeatBtnRef != null) {
                String rLbl = repeatEnabled ? "Repeat: On" : "Repeat: Off";
                repeatBtnRef.setText(rLbl);
                repeatBtnRef.setContentDescription(rLbl);
            }
        } catch (Exception ignored) {
        }
    }

    private void startProgressTimer() {
        if (playerTickRunnable != null) {
            playerHandler.removeCallbacks(playerTickRunnable);
        }
        playerTickRunnable = () -> {
            try {
                if (sleepEndElapsedMs > 0 && SystemClock.elapsedRealtime() >= sleepEndElapsedMs) {
                    cancelSleepTimer();
                    safeToast("Sleep Timer finished");
                    stopPlayer(true);
                    return;
                }
                if (abStartMs >= 0 && abEndMs > abStartMs && mediaPlayer != null && mediaPlayer.isPlaying()) {
                    if (mediaPlayer.getCurrentPosition() >= abEndMs) {
                        mediaPlayer.seekTo(abStartMs);
                    }
                }
            } catch (Exception ignored) {
            }
            updatePlayerLabels();
            if (playerDialog != null && playerDialog.isShowing()) {
                playerHandler.postDelayed(playerTickRunnable, 1000);
            }
        };
        playerHandler.postDelayed(playerTickRunnable, 500);
    }

    private void stopPlayer(boolean dismissDlg) {
        if (playerTickRunnable != null) {
            playerHandler.removeCallbacks(playerTickRunnable);
            playerTickRunnable = null;
        }
        releaseAudioFocus();
        try {
            if (equalizerFx != null) {
                equalizerFx.release();
                equalizerFx = null;
            }
        } catch (Exception ignored) {
        }
        try {
            if (mediaPlayer != null) {
                try { mediaPlayer.stop(); } catch (Exception ignored) {}
                try { mediaPlayer.reset(); } catch (Exception ignored) {}
                try { mediaPlayer.release(); } catch (Exception ignored) {}
                mediaPlayer = null;
            }
        } catch (Exception ignored) {
        }
        if (dismissDlg) {
            cancelSleepTimer();
            abStartMs = -1;
            abEndMs = -1;
        }
        if (dismissDlg && playerDialog != null) {
            try {
                playerDialog.dismiss();
            } catch (Exception ignored) {
            }
            playerDialog = null;
        }
        if (BassBoosterService.isEnabled(this)) {
            playerHandler.postDelayed(() -> {
                if (BassBoosterService.isEnabled(MainActivity.this)) {
                    BassBoosterService.applyLiveIfRunning(MainActivity.this, BassBoosterService.getLevel(MainActivity.this));
                }
            }, 180);
        }
    }

    private void onMediaEnded() {
        if (repeatEnabled) {
            playMediaAtIndex(mediaIndex);
        } else if (!mediaList.isEmpty()) {
            playMediaAtIndex((mediaIndex + 1) % mediaList.size());
        }
    }

    private void playMediaAtIndex(int idx) {
        if (mediaList.isEmpty()) return;
        if (idx < 0) idx = mediaList.size() - 1;
        else if (idx >= mediaList.size()) idx = 0;
        mediaIndex = idx;

        MediaItem item = mediaList.get(mediaIndex);
        stopPlayer(false);
        requestAudioFocus();
        try {
            MediaPlayer mp = new MediaPlayer();
            mp.setAudioAttributes(buildSystemAudioAttributes());
            mp.setDataSource(item.path);
            mp.setOnCompletionListener(m -> onMediaEnded());
            mp.prepare();
            mp.setVolume(1.0f, 1.0f);
            mp.start();
            mediaPlayer = mp;
            applyEqualizer(mp.getAudioSessionId());
            applyPlaybackParams();
        } catch (Exception e) {
            ErrorLogManager.logError(this, "playMediaAtIndex", e);
            safeToast("Playback error: " + e.getMessage());
        }
        updatePlayerLabels();
        startProgressTimer();
    }

    private void openPlayerDialog(File clickedFile) {
        mediaList.clear();
        int startIdx = 0;
        String clickedNorm = FileHelper.normalizePath(clickedFile.getAbsolutePath());

        for (FileEntry entry : currentEntries) {
            if (!entry.isDir && FileHelper.isMediaFile(entry.name)) {
                String p = FileHelper.normalizePath(entry.file.getAbsolutePath());
                mediaList.add(new MediaItem(entry.name, p));
                if (p.equals(clickedNorm)) {
                    startIdx = mediaList.size() - 1;
                }
            }
        }
        if (mediaList.isEmpty()) {
            mediaList.add(new MediaItem(clickedFile.getName(), clickedNorm));
        }

        stopPlayer(true);

        playerDialog = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
        playerDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 36, 24, 30);
        layout.setBackgroundColor(Color.parseColor("#102027"));

        TextView titleTv = new TextView(this);
        titleTv.setTextSize(19);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTvRef = titleTv;

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        statusLp.setMargins(0, 20, 0, 20);

        TextView progressTv = new TextView(this);
        progressTv.setTextSize(14);
        progressTv.setTextColor(Color.parseColor("#80DEEA"));
        progressTvRef = progressTv;

        Button repeatBtn = new Button(this);
        repeatBtn.setTextSize(13);
        repeatBtn.setTextColor(Color.WHITE);
        repeatBtn.setBackgroundColor(Color.parseColor("#37474F"));
        repeatBtnRef = repeatBtn;

        statusRow.addView(progressTv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        statusRow.addView(repeatBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout controlsRow = new LinearLayout(this);
        controlsRow.setOrientation(LinearLayout.HORIZONTAL);
        controlsRow.setGravity(Gravity.CENTER);

        Button prevBtn = makeCtrlBtn(controlsRow, "Prev", "#1976D2");
        prevBtn.setContentDescription("Previous");
        Button rewindBtn = makeCtrlBtn(controlsRow, "-10s", "#0277BD");
        rewindBtn.setContentDescription("Rewind 10 seconds");
        Button playPauseBtn = makeCtrlBtn(controlsRow, "Pause", "#00897B");
        Button forwardBtn = makeCtrlBtn(controlsRow, "+10s", "#0277BD");
        forwardBtn.setContentDescription("Fast forward 10 seconds");
        Button nextBtn = makeCtrlBtn(controlsRow, "Next", "#1976D2");
        Button playerMoreBtn = makeCtrlBtn(controlsRow, "More", "#455A64");
        playerMoreBtn.setContentDescription("More option");
        playPauseBtnRef = playPauseBtn;

        Button dlgBackBtn = new Button(this);
        dlgBackBtn.setText("Back");
        dlgBackBtn.setContentDescription("Back");
        dlgBackBtn.setTextSize(16);
        dlgBackBtn.setTextColor(Color.WHITE);
        dlgBackBtn.setBackgroundColor(Color.parseColor("#C62828"));
        LinearLayout.LayoutParams dlgBackLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlgBackLp.setMargins(0, 24, 0, 0);

        layout.addView(titleTv);
        layout.addView(statusRow, statusLp);
        layout.addView(controlsRow);
        layout.addView(dlgBackBtn, dlgBackLp);

        repeatBtn.setOnClickListener(v -> {
            repeatEnabled = !repeatEnabled;
            updatePlayerLabels();
            announce(repeatBtn, repeatEnabled ? "Repeat mode on" : "Repeat mode off");
        });
        prevBtn.setOnClickListener(v -> playMediaAtIndex(mediaIndex - 1));
        rewindBtn.setOnClickListener(v -> seekRelativeMs(-10_000));
        forwardBtn.setOnClickListener(v -> seekRelativeMs(10_000));
        playPauseBtn.setOnClickListener(v -> {
            try {
                if (mediaPlayer != null) {
                    if (mediaPlayer.isPlaying()) {
                        mediaPlayer.pause();
                    } else {
                        requestAudioFocus();
                        mediaPlayer.start();
                    }
                }
            } catch (Exception ignored) {
            }
            updatePlayerLabels();
        });
        nextBtn.setOnClickListener(v -> playMediaAtIndex(mediaIndex + 1));

        playerMoreBtn.setOnClickListener(v -> showPlayerMoreOptionsDialog());

        dlgBackBtn.setOnClickListener(v -> stopPlayer(true));
        playerDialog.setOnDismissListener(d -> {
            cancelSleepTimer();
            abStartMs = -1;
            abEndMs = -1;
            stopPlayer(false);
        });
        playerDialog.setContentView(layout);
        playerDialog.show();

        playMediaAtIndex(startIdx);
    }

    private void seekRelativeMs(int deltaMs) {
        try {
            if (mediaPlayer == null) return;
            int current = Math.max(0, mediaPlayer.getCurrentPosition());
            int dur = Math.max(0, mediaPlayer.getDuration());
            int target = current + deltaMs;
            if (target < 0) target = 0;
            if (dur > 0 && target > dur) target = dur;
            mediaPlayer.seekTo(target);
            updatePlayerLabels();
            // Silent seek: do not announce with screen reader
        } catch (Exception e) {
            ErrorLogManager.logError(this, "seekRelativeMs", e);
        }
    }

    private void showPlayerMoreOptionsDialog() {
        long remainingMs = sleepEndElapsedMs - SystemClock.elapsedRealtime();
        String sleepLabel = (sleepEndElapsedMs > 0 && remainingMs > 0)
                ? "Sleep Timer (" + Math.max(1, (remainingMs + 59999L) / 60000L) + "m left)"
                : "Sleep Timer";
        String abLabel = (abStartMs >= 0 && abEndMs > abStartMs)
                ? "A-B Repeat (Active)"
                : (abStartMs >= 0 ? "A-B Repeat (Set B)" : "A-B Repeat");

        String[] options = {
                "Settings",
                sleepLabel,
                "Jump to Time",
                abLabel,
                "Add to Favorites"
        };
        new AlertDialog.Builder(this)
                .setTitle("More option")
                .setItems(options, (dlg, which) -> {
                    if (which == 0) {
                        showPlayerSettingsDialog();
                    } else if (which == 1) {
                        showSleepTimerDialog();
                    } else if (which == 2) {
                        showJumpToTimeDialog();
                    } else if (which == 3) {
                        showAbRepeatDialog();
                    } else if (which == 4) {
                        if (!mediaList.isEmpty() && mediaIndex >= 0 && mediaIndex < mediaList.size()) {
                            File f = new File(mediaList.get(mediaIndex).path);
                            FeatureHelper.addFavorite(this, f);
                            safeToast("Added to Favorites: " + f.getName());
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void cancelSleepTimer() {
        if (sleepTimerRunnable != null) {
            playerHandler.removeCallbacks(sleepTimerRunnable);
            sleepTimerRunnable = null;
        }
        sleepEndElapsedMs = 0L;
    }

    private void showSleepTimerDialog() {
        final String[] labels = {"Off", "5 minutes", "10 minutes", "15 minutes", "30 minutes", "60 minutes"};
        final int[] mins = {0, 5, 10, 15, 30, 60};
        new AlertDialog.Builder(this)
                .setTitle("Sleep Timer")
                .setItems(labels, (d, which) -> {
                    cancelSleepTimer();
                    if (mins[which] == 0) {
                        safeToast("Sleep Timer Off");
                    } else {
                        long delayMs = mins[which] * 60_000L;
                        sleepEndElapsedMs = SystemClock.elapsedRealtime() + delayMs;
                        sleepTimerRunnable = () -> {
                            cancelSleepTimer();
                            safeToast("Sleep Timer finished");
                            stopPlayer(true);
                        };
                        playerHandler.postDelayed(sleepTimerRunnable, delayMs);
                        safeToast("Sleep Timer set: " + labels[which]);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showJumpToTimeDialog() {
        final EditText input = new EditText(this);
        input.setHint("e.g. 1:30 or 5 (minutes)");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Jump to Time")
                .setView(input)
                .setPositiveButton("Go", (d, w) -> {
                    if (mediaPlayer == null) return;
                    String raw = input.getText().toString().trim();
                    if (raw.isEmpty()) return;
                    try {
                        long targetMs;
                        if (raw.contains(":")) {
                            String[] parts = raw.split(":");
                            int m = Integer.parseInt(parts[0].trim());
                            int s = Integer.parseInt(parts[1].trim());
                            targetMs = (m * 60L + s) * 1000L;
                        } else {
                            double m = Double.parseDouble(raw);
                            targetMs = (long) (m * 60_000.0);
                        }
                        int dur = Math.max(0, mediaPlayer.getDuration());
                        int clamped = (int) Math.max(0, Math.min(dur, targetMs));
                        mediaPlayer.seekTo(clamped);
                        updatePlayerLabels();
                        safeToast("Jumped to " + FileHelper.formatTime(clamped));
                    } catch (Exception e) {
                        safeToast("Format use karein: 1:30 ya 5");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showAbRepeatDialog() {
        String[] options = {"Set A (Current Time)", "Set B (Current Time)", "Clear A-B Repeat"};
        new AlertDialog.Builder(this)
                .setTitle("A-B Repeat")
                .setItems(options, (d, which) -> {
                    if (mediaPlayer == null) return;
                    if (which == 0) {
                        abStartMs = Math.max(0, mediaPlayer.getCurrentPosition());
                        abEndMs = -1;
                        safeToast("Point A set: " + FileHelper.formatTime(abStartMs));
                    } else if (which == 1) {
                        int pos = Math.max(0, mediaPlayer.getCurrentPosition());
                        if (abStartMs < 0) abStartMs = 0;
                        if (pos <= abStartMs) {
                            safeToast("Point B, Point A ke baad hona chahiye");
                        } else {
                            abEndMs = pos;
                            safeToast("A-B Repeat On");
                        }
                    } else {
                        abStartMs = -1;
                        abEndMs = -1;
                        safeToast("A-B Repeat Cleared");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showPlayerSettingsDialog() {
        final Dialog settingsDlg = new Dialog(this, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
        settingsDlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(24, 36, 24, 30);
        layout.setBackgroundColor(Color.parseColor("#102027"));

        // 1. Back button at the top
        Button backBtn = new Button(this);
        backBtn.setText("Back");
        backBtn.setContentDescription("Back");
        backBtn.setTextSize(16);
        backBtn.setTextColor(Color.WHITE);
        backBtn.setBackgroundColor(Color.parseColor("#C62828"));
        backBtn.setPadding(16, 16, 16, 16);
        backBtn.setOnClickListener(v -> settingsDlg.dismiss());

        // 2. Settings heading below Back
        TextView headingTv = new TextView(this);
        headingTv.setText("Settings");
        headingTv.setContentDescription("Settings");
        headingTv.setTextSize(22);
        headingTv.setTextColor(Color.WHITE);
        headingTv.setTypeface(Typeface.DEFAULT_BOLD);
        headingTv.setPadding(4, 24, 4, 20);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            headingTv.setAccessibilityHeading(true);
        }

        // 3. Voice Pitch button (click to cycle, wraps to 0 (Normal))
        final Button voicePitchBtn = new Button(this);
        voicePitchBtn.setText("Voice Pitch: " + pitchLabels[pitchIndex]);
        voicePitchBtn.setContentDescription("Voice Pitch: " + pitchLabels[pitchIndex]);
        voicePitchBtn.setTextSize(16);
        voicePitchBtn.setTextColor(Color.WHITE);
        voicePitchBtn.setBackgroundColor(Color.parseColor("#1976D2"));
        voicePitchBtn.setPadding(16, 18, 16, 18);
        voicePitchBtn.setOnClickListener(v -> {
            pitchIndex = (pitchIndex + 1) % pitchValues.length;
            applyPlaybackParams();
            String txt = "Voice Pitch: " + pitchLabels[pitchIndex];
            voicePitchBtn.setText(txt);
            voicePitchBtn.setContentDescription(txt);
            announce(voicePitchBtn, txt);
        });

        // 4. Voice Speed button (click to cycle, wraps to 0 (Normal))
        final Button voiceSpeedBtn = new Button(this);
        voiceSpeedBtn.setText("Voice Speed: " + speedLabels[speedIndex]);
        voiceSpeedBtn.setContentDescription("Voice Speed: " + speedLabels[speedIndex]);
        voiceSpeedBtn.setTextSize(16);
        voiceSpeedBtn.setTextColor(Color.WHITE);
        voiceSpeedBtn.setBackgroundColor(Color.parseColor("#00897B"));
        voiceSpeedBtn.setPadding(16, 18, 16, 18);
        voiceSpeedBtn.setOnClickListener(v -> {
            speedIndex = (speedIndex + 1) % speedValues.length;
            applyPlaybackParams();
            String txt = "Voice Speed: " + speedLabels[speedIndex];
            voiceSpeedBtn.setText(txt);
            voiceSpeedBtn.setContentDescription(txt);
            announce(voiceSpeedBtn, txt);
        });

        // 5. Equalizer button (click to cycle, wraps to 0 (Normal))
        final Button eqSettingBtn = new Button(this);
        eqSettingBtn.setText("Equalizer: " + eqLabels[eqIndex]);
        eqSettingBtn.setContentDescription("Equalizer: " + eqLabels[eqIndex]);
        eqSettingBtn.setTextSize(16);
        eqSettingBtn.setTextColor(Color.WHITE);
        eqSettingBtn.setBackgroundColor(Color.parseColor("#455A64"));
        eqSettingBtn.setPadding(16, 18, 16, 18);
        eqSettingBtn.setOnClickListener(v -> {
            eqIndex = (eqIndex + 1) % eqValues.length;
            if (mediaPlayer != null) {
                applyEqualizer(mediaPlayer.getAudioSessionId());
            }
            String txt = "Equalizer: " + eqLabels[eqIndex];
            eqSettingBtn.setText(txt);
            eqSettingBtn.setContentDescription(txt);
            announce(eqSettingBtn, txt);
        });

        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btnLp.setMargins(0, 0, 0, 16);

        layout.addView(backBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        layout.addView(headingTv);
        layout.addView(voicePitchBtn, btnLp);
        layout.addView(voiceSpeedBtn, btnLp);
        layout.addView(eqSettingBtn, btnLp);

        settingsDlg.setContentView(layout);
        settingsDlg.show();
    }

    private Button makeCtrlBtn(LinearLayout parent, String label, String hexColor) {
        Button b = new Button(this);
        b.setText(label);
        b.setContentDescription(label);
        b.setTextSize(12);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(Color.parseColor(hexColor));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(4, 0, 4, 0);
        parent.addView(b, lp);
        return b;
    }

    @Override
    protected void onDestroy() {
        stopPlayer(true);
        super.onDestroy();
    }
}
