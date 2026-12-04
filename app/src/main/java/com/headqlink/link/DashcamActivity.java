package com.headqlink.link;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.andrerinas.openheadunit.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Visor offline das 4 câmaras (mosaico 2x2 H.264/MP4) da pen USB do Leapmotor C10.
 * Adaptado de LeapCamC10 v0.4.0 (MIT, walas630) para a Qonecta+.
 */
public final class DashcamActivity extends Activity {
    private static final int OPEN_CLIP = 110;
    private static final int OPEN_FOLDER = 111;
    private static final int SAVE_MOVIE = 112;
    private static final String PREFS = "hql_dashcam_settings";
    private static final String PREF_FOLDER_URI = "last_folder_uri";

    private final ExecutorService jobs = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Clip> clips = new ArrayList<>();
    private Uri selectedFolder;
    private int selectedClipIndex = -1;
    private Button previousClip, nextClip, refreshFolder;
    private MediaPlayer player;
    private DashcamVideoView video;
    private FrameLayout videoPanel;
    private ScrollView rootScroll;
    private LinearLayout contentLayout;
    private View fullToolbar, fullBottom;
    private Button fullScreenButton, fullExit, fullFlat, fullFit, fullPlay, fullSpeed;
    private TextView fullTitle, fullClock, zoomValue;
    private SeekBar zoomStrength, fullSeek;
    private boolean fullScreen = false;
    private boolean fillFrame = false;
    private final Map<View, Integer> savedVisibility = new HashMap<>();
    private LinearLayout.LayoutParams savedPanelParams;
    private int[] savedPadding = new int[4];
    private final Runnable hideFullHud = () -> setFullscreenHud(false);
    private TextView status, clock, viewLabel, videoHint;
    private ProgressBar loading;
    private SeekBar seek;
    private Spinner fpsSpinner;
    private Button fileButton, folderButton, playPause, speedButton, screenshotButton, exportButton, planarButton;
    private SeekBar planarStrength;
    private TextView planarValue;
    private boolean planarEnabled = false;
    private int correctionPercent = 65;
    private int zoomPercent = 120;
    private ListView fileList;
    private ArrayAdapter<String> fileAdapter;
    private File playableFile;
    private String displayName = "recording";
    private int quadrant = -1;
    private int currentFps = 25;
    private float currentSpeed = 1f;
    private boolean seeking = false;
    private boolean working = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (player != null) {
                try {
                    int duration = player.getDuration();
                    int position = player.getCurrentPosition();
                    if (!seeking && duration > 0) {
                        int progress = (int) (1000L * position / duration);
                        seek.setProgress(progress);
                        fullSeek.setProgress(progress);
                    }
                    String time = formatTime(position) + " / " + formatTime(duration);
                    clock.setText(time);
                    fullClock.setText(time);
                    String label = getString(player.isPlaying() ? R.string.hql_dashcam_pause : R.string.hql_dashcam_play);
                    playPause.setText(label);
                    fullPlay.setText(label);
                } catch (IllegalStateException ignored) {
                }
            }
            main.postDelayed(this, 400);
        }
    };

    private static final class Clip {
        final Uri uri;
        final String name;
        final long modified;

        Clip(Uri uri, String name, long modified) {
            this.uri = uri;
            this.name = name;
            this.modified = modified;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.hql_activity_dashcam);
        videoPanel = findViewById(R.id.hql_dashcam_video_panel);
        rootScroll = findViewById(R.id.hql_dashcam_root_scroll);
        contentLayout = findViewById(R.id.hql_dashcam_content);
        fullToolbar = findViewById(R.id.hql_dashcam_full_toolbar);
        fullBottom = findViewById(R.id.hql_dashcam_full_bottom);
        fullScreenButton = findViewById(R.id.hql_dashcam_fullscreen_btn);
        fullExit = findViewById(R.id.hql_dashcam_full_exit);
        fullFlat = findViewById(R.id.hql_dashcam_full_flat);
        fullFit = findViewById(R.id.hql_dashcam_full_fit);
        fullPlay = findViewById(R.id.hql_dashcam_full_play);
        fullSpeed = findViewById(R.id.hql_dashcam_full_speed);
        fullTitle = findViewById(R.id.hql_dashcam_full_title);
        fullClock = findViewById(R.id.hql_dashcam_full_clock);
        fullSeek = findViewById(R.id.hql_dashcam_full_seek);
        zoomValue = findViewById(R.id.hql_dashcam_zoom_value);
        zoomStrength = findViewById(R.id.hql_dashcam_zoom_strength);
        video = findViewById(R.id.hql_dashcam_video);
        status = findViewById(R.id.hql_dashcam_status);
        clock = findViewById(R.id.hql_dashcam_clock);
        viewLabel = findViewById(R.id.hql_dashcam_view_label);
        videoHint = findViewById(R.id.hql_dashcam_video_hint);
        loading = findViewById(R.id.hql_dashcam_loading);
        seek = findViewById(R.id.hql_dashcam_seek);
        fpsSpinner = findViewById(R.id.hql_dashcam_fps_spinner);
        fileButton = findViewById(R.id.hql_dashcam_open_file);
        folderButton = findViewById(R.id.hql_dashcam_open_folder);
        previousClip = findViewById(R.id.hql_dashcam_prev_clip);
        nextClip = findViewById(R.id.hql_dashcam_next_clip);
        refreshFolder = findViewById(R.id.hql_dashcam_refresh);
        playPause = findViewById(R.id.hql_dashcam_play_pause);
        speedButton = findViewById(R.id.hql_dashcam_speed);
        screenshotButton = findViewById(R.id.hql_dashcam_screenshot);
        exportButton = findViewById(R.id.hql_dashcam_export);
        fileList = findViewById(R.id.hql_dashcam_file_list);
        planarButton = findViewById(R.id.hql_dashcam_planar_btn);
        planarStrength = findViewById(R.id.hql_dashcam_planar_strength);
        planarValue = findViewById(R.id.hql_dashcam_planar_value);
        setBusy(false);

        ArrayAdapter<String> fpsAdapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_dropdown_item,
                new String[] {"25 FPS", "20 FPS", "30 FPS", "15 FPS"});
        fpsSpinner.setAdapter(fpsAdapter);
        fpsSpinner.setSelection(0);
        fileAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        fileList.setAdapter(fileAdapter);
        fileList.setOnItemClickListener((parent, view, index, id) -> {
            if (!working && index < clips.size()) openClipAt(index);
        });
        previousClip.setOnClickListener(v -> moveClip(-1));
        nextClip.setOnClickListener(v -> moveClip(1));
        refreshFolder.setOnClickListener(v -> {
            if (selectedFolder == null) toast(getString(R.string.hql_dashcam_select_folder_first));
            else if (!working) listFolder(selectedFolder);
        });

        fileButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, OPEN_CLIP);
        });
        folderButton.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, OPEN_FOLDER);
        });
        findViewById(R.id.hql_dashcam_all).setOnClickListener(v -> selectView(-1));
        findViewById(R.id.hql_dashcam_front).setOnClickListener(v -> selectView(0));
        findViewById(R.id.hql_dashcam_right).setOnClickListener(v -> selectView(2));
        findViewById(R.id.hql_dashcam_back).setOnClickListener(v -> selectView(1));
        findViewById(R.id.hql_dashcam_left).setOnClickListener(v -> selectView(3));
        playPause.setOnClickListener(v -> togglePlayback());
        speedButton.setOnClickListener(v -> cycleSpeed());
        planarButton.setOnClickListener(v -> {
            if (quadrant < 0) {
                toast(getString(R.string.hql_dashcam_select_cam_first));
                return;
            }
            planarEnabled = !planarEnabled;
            updateCameraPresentation();
        });
        planarStrength.setMax(100);
        planarStrength.setProgress(correctionPercent);
        zoomStrength.setMax(80);
        zoomStrength.setProgress(zoomPercent - 100);
        zoomStrength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                zoomPercent = 100 + value;
                updateCameraPresentation();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        planarStrength.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                correctionPercent = value;
                updateCameraPresentation();
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });
        screenshotButton.setOnClickListener(v -> saveScreenshot());
        exportButton.setOnClickListener(v -> requestExport());
        seek.setOnSeekBarChangeListener(createSeekListener());
        fullSeek.setOnSeekBarChangeListener(createSeekListener());

        fullScreenButton.setOnClickListener(v -> enterFullScreen());
        fullExit.setOnClickListener(v -> exitFullScreen());
        fullFlat.setOnClickListener(v -> {
            if (quadrant < 0) {
                toast(getString(R.string.hql_dashcam_select_cam_first));
                return;
            }
            planarEnabled = !planarEnabled;
            updateCameraPresentation();
            showFullscreenHud();
        });
        fullFit.setOnClickListener(v -> {
            fillFrame = !fillFrame;
            fullFit.setText(getString(fillFrame ? R.string.hql_dashcam_fill : R.string.hql_dashcam_fit));
            video.setFillFrame(fullScreen && fillFrame);
            showFullscreenHud();
        });
        fullPlay.setOnClickListener(v -> {
            togglePlayback();
            showFullscreenHud();
        });
        fullSpeed.setOnClickListener(v -> {
            cycleSpeed();
            showFullscreenHud();
        });
        findViewById(R.id.hql_dashcam_full_all).setOnClickListener(v -> {
            selectView(-1);
            showFullscreenHud();
        });
        findViewById(R.id.hql_dashcam_full_front).setOnClickListener(v -> {
            selectView(0);
            showFullscreenHud();
        });
        findViewById(R.id.hql_dashcam_full_back).setOnClickListener(v -> {
            selectView(1);
            showFullscreenHud();
        });
        findViewById(R.id.hql_dashcam_full_right).setOnClickListener(v -> {
            selectView(2);
            showFullscreenHud();
        });
        findViewById(R.id.hql_dashcam_full_left).setOnClickListener(v -> {
            selectView(3);
            showFullscreenHud();
        });
        video.setOnClickListener(v -> {
            if (fullScreen) {
                if (fullToolbar.getVisibility() == View.VISIBLE) setFullscreenHud(false);
                else showFullscreenHud();
            }
        });
        video.setSurfaceCallback(newSurface -> {
            if (player != null) {
                try {
                    player.setSurface(newSurface);
                } catch (IllegalStateException ignored) {
                }
            }
        });
        updateCameraPresentation();
        videoPanel.post(() -> {
            ViewGroup.LayoutParams lp = videoPanel.getLayoutParams();
            int height = Math.round(videoPanel.getWidth() * 0.75f);
            if (height > 0 && lp.height != height) {
                lp.height = height;
                videoPanel.setLayoutParams(lp);
            }
        });
        main.post(tick);
        restoreLastFolder();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == OPEN_CLIP) {
            persistRead(uri, data);
            selectedClipIndex = -1;
            importClip(uri, nameOf(uri));
        } else if (requestCode == OPEN_FOLDER) {
            persistRead(uri, data);
            selectedFolder = uri;
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(PREF_FOLDER_URI, uri.toString()).apply();
            listFolder(uri);
        } else if (requestCode == SAVE_MOVIE) {
            saveMovie(uri);
        }
    }

    private void persistRead(Uri uri, Intent data) {
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
    }

    private String nameOf(Uri uri) {
        String name = "recording.h264";
        try (Cursor cursor = getContentResolver().query(uri,
                new String[] {DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (Exception ignored) {
        }
        return name == null ? "recording.h264" : name;
    }

    private void restoreLastFolder() {
        String saved = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(PREF_FOLDER_URI, null);
        if (saved == null) return;
        try {
            Uri uri = Uri.parse(saved);
            boolean allowed = false;
            for (UriPermission permission : getContentResolver().getPersistedUriPermissions()) {
                if (permission.isReadPermission() && uri.equals(permission.getUri())) {
                    allowed = true;
                    break;
                }
            }
            if (allowed) {
                selectedFolder = uri;
                listFolder(uri);
            } else {
                forgetFolder();
                setStatus(getString(R.string.hql_dashcam_folder_expired));
            }
        } catch (Exception e) {
            forgetFolder();
        }
    }

    private void forgetFolder() {
        selectedFolder = null;
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(PREF_FOLDER_URI).apply();
    }

    private void openClipAt(int index) {
        if (working || index < 0 || index >= clips.size()) return;
        selectedClipIndex = index;
        Clip clip = clips.get(index);
        importClip(clip.uri, clip.name);
    }

    private void moveClip(int direction) {
        if (working || clips.isEmpty()) return;
        if (selectedClipIndex < 0) {
            openClipAt(direction > 0 ? 0 : clips.size() - 1);
            return;
        }
        int target = selectedClipIndex + direction;
        if (target >= 0 && target < clips.size()) openClipAt(target);
        else toast(getString(R.string.hql_dashcam_no_more_clips));
    }

    private void listFolder(Uri tree) {
        setBusy(true);
        setStatus(getString(R.string.hql_dashcam_scanning));
        jobs.submit(() -> {
            List<Clip> found = new ArrayList<>();
            try {
                String id = DocumentsContract.getTreeDocumentId(tree);
                scanTree(tree, id, 0, found);
                found.sort((a, b) -> {
                    int cmp = Long.compare(b.modified, a.modified);
                    return cmp != 0 ? cmp : b.name.compareToIgnoreCase(a.name);
                });
                runOnUiThread(() -> {
                    clips.clear();
                    clips.addAll(found);
                    fileAdapter.clear();
                    selectedClipIndex = -1;
                    for (Clip clip : found) fileAdapter.add(clip.name);
                    fileAdapter.notifyDataSetChanged();
                    setStatus(found.isEmpty() ? getString(R.string.hql_dashcam_none_found)
                            : getString(R.string.hql_dashcam_found_count, found.size()));
                    setBusy(false);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    forgetFolder();
                    clips.clear();
                    fileAdapter.clear();
                    setBusy(false);
                    setStatus(getString(R.string.hql_dashcam_folder_error));
                });
            }
        });
    }

    private void scanTree(Uri tree, String parentId, int depth, List<Clip> found) {
        if (depth > 4 || found.size() >= 500) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId);
        String[] columns = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
        try (Cursor cursor = getContentResolver().query(children, columns, null, null, null)) {
            if (cursor == null) return;
            while (cursor.moveToNext() && found.size() < 500) {
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    scanTree(tree, id, depth + 1, found);
                } else if (isSupported(name)) {
                    Uri item = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    long modified = cursor.isNull(3) ? 0L : cursor.getLong(3);
                    found.add(new Clip(item, name, modified));
                }
            }
        }
    }

    private boolean isSupported(String name) {
        if (name == null) return false;
        String s = name.toLowerCase(Locale.ROOT);
        return s.endsWith(".h264") || s.endsWith(".264") || s.endsWith(".avc") ||
                s.endsWith(".mp4") || s.endsWith(".m4v");
    }

    private void importClip(Uri uri, String name) {
        if (!isSupported(name)) {
            toast(getString(R.string.hql_dashcam_unsupported));
            return;
        }
        final int fps = new int[] {25, 20, 30, 15}[fpsSpinner.getSelectedItemPosition()];
        currentFps = fps;
        displayName = name;
        releasePlayer();
        playableFile = null;
        setBusy(true);
        setStatus(getString(R.string.hql_dashcam_reading, name));
        jobs.submit(() -> {
            File folder = new File(getCacheDir(), "leapcam-work");
            if (!folder.exists() && !folder.mkdirs()) {
                fail("Cannot create temp folder");
                return;
            }
            File raw = new File(folder, "original-video.bin");
            File mp4 = new File(folder, "video-reproducible.mp4");
            try {
                raw.delete();
                mp4.delete();
                try (InputStream input = getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(raw)) {
                    if (input == null) throw new Exception("No access to USB file");
                    byte[] buffer = new byte[128 * 1024];
                    int read;
                    while ((read = input.read(buffer)) != -1) out.write(buffer, 0, read);
                }
                boolean isRaw = name.toLowerCase(Locale.ROOT).matches(".*\\.(h264|264|avc)$");
                if (isRaw) {
                    runOnUiThread(() -> setStatus(getString(R.string.hql_dashcam_converting, fps)));
                    DashcamH264ToMp4.convert(raw, mp4, fps, percent -> {
                        if (percent % 10 == 0) {
                            runOnUiThread(() -> setStatus(getString(R.string.hql_dashcam_preparing, percent)));
                        }
                    });
                    raw.delete();
                } else {
                    if (!raw.renameTo(mp4)) {
                        copyFile(raw, mp4);
                        raw.delete();
                    }
                }
                runOnUiThread(() -> {
                    playableFile = mp4;
                    setBusy(false);
                    setStatus(getString(R.string.hql_dashcam_ready, name, fps));
                    playFile(mp4);
                });
            } catch (Exception e) {
                mp4.delete();
                raw.delete();
                fail(getString(R.string.hql_dashcam_prepare_err, String.valueOf(e.getMessage())));
            }
        });
    }

    private static void copyFile(File source, File dest) throws Exception {
        try (InputStream in = new FileInputStream(source); OutputStream out = new FileOutputStream(dest)) {
            byte[] buffer = new byte[131072];
            int n;
            while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
        }
    }

    private void playFile(File file) {
        releasePlayer();
        videoHint.setVisibility(View.GONE);
        try {
            player = new MediaPlayer();
            player.setDataSource(file.getAbsolutePath());
            Surface ready = video.getPlaybackSurface();
            if (ready != null) player.setSurface(ready);
            player.setOnPreparedListener(p -> {
                p.start();
                currentSpeed = 1f;
                speedButton.setText("1×");
                fullSpeed.setText("1×");
                setStatus(getString(R.string.hql_dashcam_playing, displayName));
                updateCameraPresentation();
            });
            player.setOnCompletionListener(p -> playPause.setText(getString(R.string.hql_dashcam_play)));
            player.setOnErrorListener((p, what, extra) -> {
                setStatus(getString(R.string.hql_dashcam_decode_err, what, extra));
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            fail(getString(R.string.hql_dashcam_open_err, String.valueOf(e.getMessage())));
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try {
                player.reset();
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        seek.setProgress(0);
        clock.setText("00:00 / 00:00");
        String playLabel = getString(R.string.hql_dashcam_play);
        playPause.setText(playLabel);
        fullPlay.setText(playLabel);
    }

    private void togglePlayback() {
        if (player == null) return;
        try {
            if (player.isPlaying()) player.pause();
            else player.start();
        } catch (IllegalStateException ignored) {
        }
    }

    private void cycleSpeed() {
        if (player == null) return;
        currentSpeed = (currentSpeed == 1f) ? 1.5f : (currentSpeed == 1.5f) ? 2f :
                (currentSpeed == 2f) ? 0.5f : 1f;
        try {
            boolean wasPlaying = player.isPlaying();
            PlaybackParams params = player.getPlaybackParams();
            params.setSpeed(currentSpeed);
            player.setPlaybackParams(params);
            if (!wasPlaying) player.pause();
            speedButton.setText(currentSpeed + "×");
            fullSpeed.setText(currentSpeed + "×");
        } catch (Exception e) {
            toast(getString(R.string.hql_dashcam_speed_err));
        }
    }

    private void selectView(int n) {
        quadrant = n;
        updateCameraPresentation();
    }

    private void updateCameraPresentation() {
        String[] names = {
                getString(R.string.hql_dashcam_cam_front),
                getString(R.string.hql_dashcam_cam_back),
                getString(R.string.hql_dashcam_cam_right),
                getString(R.string.hql_dashcam_cam_left)
        };
        boolean single = quadrant >= 0;
        planarButton.setEnabled(single);
        planarStrength.setEnabled(single && planarEnabled);
        zoomStrength.setEnabled(single && planarEnabled);
        planarButton.setText(getString(planarEnabled && single ? R.string.hql_dashcam_planar_yes : R.string.hql_dashcam_planar_no));
        planarValue.setText(correctionPercent + "%");
        zoomValue.setText(zoomPercent + "%");
        fullFlat.setEnabled(single);
        fullFlat.setText(getString(planarEnabled && single ? R.string.hql_dashcam_flat_yes : R.string.hql_dashcam_flat_no));
        fullTitle.setText(single ? names[quadrant].split(" · ")[0] : getString(R.string.hql_dashcam_4cams));
        viewLabel.setText(single
                ? names[quadrant] + getString(planarEnabled ? R.string.hql_dashcam_tag_flat : R.string.hql_dashcam_tag_fisheye)
                : getString(R.string.hql_dashcam_4cams));
        video.setPresentation(quadrant, single && planarEnabled,
                correctionPercent / 100f, zoomPercent / 100f);
    }

    private void saveScreenshot() {
        if (player == null) {
            toast(getString(R.string.hql_dashcam_play_first));
            return;
        }
        video.requestScreenshot(this::storeScreenshot);
    }

    private void storeScreenshot(Bitmap bmp) {
        if (bmp == null) {
            toast(getString(R.string.hql_dashcam_capture_err));
            return;
        }
        String filename = "LeapCam_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT)
                .format(new Date()) + ".jpg";
        Uri result = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/LeapCamC10");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
            result = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (result == null) throw new Exception("MediaStore insert failed");
            try (OutputStream out = getContentResolver().openOutputStream(result)) {
                if (out == null || !bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                    throw new Exception("JPEG write failed");
                }
            }
            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(result, values, null, null);
            toast(getString(R.string.hql_dashcam_capture_saved));
        } catch (Exception e) {
            if (result != null) getContentResolver().delete(result, null, null);
            toast(getString(R.string.hql_dashcam_capture_save_err, String.valueOf(e.getMessage())));
        } finally {
            bmp.recycle();
        }
    }

    private void requestExport() {
        if (playableFile == null || !playableFile.exists()) {
            toast(getString(R.string.hql_dashcam_select_first));
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.setType("video/mp4");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        String base = displayName.replaceFirst("(?i)\\.(h264|264|avc|mp4|m4v)$", "");
        intent.putExtra(Intent.EXTRA_TITLE, base + ".mp4");
        startActivityForResult(intent, SAVE_MOVIE);
    }

    private void saveMovie(Uri target) {
        if (playableFile == null || !playableFile.exists()) return;
        File source = playableFile;
        setBusy(true);
        setStatus(getString(R.string.hql_dashcam_saving_mp4));
        jobs.submit(() -> {
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = getContentResolver().openOutputStream(target, "w")) {
                if (out == null) throw new Exception("Cannot open destination");
                byte[] buffer = new byte[131072];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
                runOnUiThread(() -> {
                    setBusy(false);
                    setStatus(getString(R.string.hql_dashcam_saved_mp4));
                    toast(getString(R.string.hql_dashcam_saved_mp4_toast));
                });
            } catch (Exception e) {
                fail(getString(R.string.hql_dashcam_save_mp4_err, String.valueOf(e.getMessage())));
            }
        });
    }

    private void setBusy(boolean yes) {
        working = yes;
        if (loading != null) loading.setVisibility(yes ? View.VISIBLE : View.GONE);
        if (fileButton != null) fileButton.setEnabled(!yes);
        if (folderButton != null) folderButton.setEnabled(!yes);
        if (fileList != null) fileList.setEnabled(!yes);
        if (exportButton != null) exportButton.setEnabled(!yes);
        if (previousClip != null) previousClip.setEnabled(!yes);
        if (nextClip != null) nextClip.setEnabled(!yes);
        if (refreshFolder != null) refreshFolder.setEnabled(!yes);
    }

    private void setStatus(String message) {
        status.setText(message);
    }

    private void fail(String message) {
        runOnUiThread(() -> {
            setBusy(false);
            setStatus(message);
            toast(message);
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private String formatTime(int milli) {
        int sec = Math.max(0, milli / 1000);
        return String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60);
    }

    private SeekBar.OnSeekBarChangeListener createSeekListener() {
        return new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int value, boolean byUser) {
                if (byUser && player != null) {
                    try {
                        String time = formatTime(player.getDuration() * value / 1000)
                                + " / " + formatTime(player.getDuration());
                        clock.setText(time);
                        fullClock.setText(time);
                    } catch (IllegalStateException ignored) {
                    }
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
                main.removeCallbacks(hideFullHud);
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                if (player != null) {
                    try {
                        player.seekTo((int) (player.getDuration() * bar.getProgress() / 1000L));
                    } catch (IllegalStateException ignored) {
                    }
                }
                seeking = false;
                if (fullScreen) showFullscreenHud();
            }
        };
    }

    private void enterFullScreen() {
        if (fullScreen) return;
        if (player == null) {
            toast(getString(R.string.hql_dashcam_play_first));
            return;
        }
        fullScreen = true;
        savedPanelParams = new LinearLayout.LayoutParams(
                (LinearLayout.LayoutParams) videoPanel.getLayoutParams());
        savedPadding = new int[] {
                contentLayout.getPaddingLeft(), contentLayout.getPaddingTop(),
                contentLayout.getPaddingRight(), contentLayout.getPaddingBottom()
        };
        savedVisibility.clear();
        for (int i = 0; i < contentLayout.getChildCount(); i++) {
            View child = contentLayout.getChildAt(i);
            savedVisibility.put(child, child.getVisibility());
            if (child != videoPanel) child.setVisibility(View.GONE);
        }
        contentLayout.setPadding(0, 0, 0, 0);
        videoPanel.setPadding(0, 0, 0, 0);
        viewLabel.setVisibility(View.GONE);
        fullScreenButton.setVisibility(View.GONE);
        rootScroll.setVerticalScrollBarEnabled(false);
        video.setFillFrame(fillFrame);
        showFullscreenHud();
        setFullscreenUi(true);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        videoPanel.post(this::resizeFullScreenPanel);
    }

    private void resizeFullScreenPanel() {
        if (!fullScreen) return;
        DisplayMetrics metrics = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) videoPanel.getLayoutParams();
        params.setMargins(0, 0, 0, 0);
        params.height = Math.max(1, metrics.heightPixels);
        videoPanel.setLayoutParams(params);
        video.requestLayout();
    }

    private void exitFullScreen() {
        if (!fullScreen) return;
        fullScreen = false;
        main.removeCallbacks(hideFullHud);
        setFullscreenHud(false);
        video.setFillFrame(false);
        contentLayout.setPadding(savedPadding[0], savedPadding[1], savedPadding[2], savedPadding[3]);
        for (Map.Entry<View, Integer> entry : savedVisibility.entrySet()) {
            entry.getKey().setVisibility(entry.getValue());
        }
        if (savedPanelParams != null) {
            videoPanel.setLayoutParams(new LinearLayout.LayoutParams(savedPanelParams));
        }
        viewLabel.setVisibility(View.VISIBLE);
        fullScreenButton.setVisibility(View.VISIBLE);
        rootScroll.setVerticalScrollBarEnabled(true);
        setFullscreenUi(false);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        videoPanel.post(this::resizePortraitPanel);
    }

    private void resizePortraitPanel() {
        if (fullScreen || videoPanel.getWidth() <= 0) return;
        ViewGroup.LayoutParams lp = videoPanel.getLayoutParams();
        int height = Math.round(videoPanel.getWidth() * .75f);
        if (lp.height != height) {
            lp.height = height;
            videoPanel.setLayoutParams(lp);
        }
    }

    private void setFullscreenUi(boolean enabled) {
        getWindow().getDecorView().setSystemUiVisibility(enabled
                ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                : View.SYSTEM_UI_FLAG_VISIBLE);
    }

    private void setFullscreenHud(boolean show) {
        fullToolbar.setVisibility(show && fullScreen ? View.VISIBLE : View.GONE);
        fullBottom.setVisibility(show && fullScreen ? View.VISIBLE : View.GONE);
    }

    private void showFullscreenHud() {
        if (!fullScreen) return;
        setFullscreenHud(true);
        main.removeCallbacks(hideFullHud);
        main.postDelayed(hideFullHud, 5000L);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (fullScreen) videoPanel.post(this::resizeFullScreenPanel);
        else videoPanel.post(this::resizePortraitPanel);
    }

    @Override
    public void onBackPressed() {
        if (fullScreen) exitFullScreen();
        else super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (video != null) video.onResume();
    }

    @Override
    protected void onPause() {
        if (player != null) {
            try {
                if (player.isPlaying()) player.pause();
            } catch (IllegalStateException ignored) {
            }
        }
        if (video != null) video.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(tick);
        main.removeCallbacks(hideFullHud);
        jobs.shutdownNow();
        releasePlayer();
        video.dispose();
        super.onDestroy();
    }
}
