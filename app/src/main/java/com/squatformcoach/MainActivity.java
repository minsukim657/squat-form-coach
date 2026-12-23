package com.squatformcoach;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends Activity {
    private static final int PICK_VIDEO = 1;
    private static final int RECORD_VIDEO = 2;
    private static final String VIDEO_URI = "videoUri";
    private static final String VIDEO_POSITION = "videoPosition";

    private VideoView video;
    private TextView error;
    private Uri selectedVideo;
    private View analyzeButton;
    private ImageView posePreview;
    private TextView analysisStatus;
    private LinearLayout repetitionResults;
    private TextView comparison;
    private Button saveResult;
    private AnalysisHistory history;
    private RecentAnalysis recentAnalysis;
    private Button recentButton;
    private java.util.Map<Long, PoseVideoAnalyzer.Frame> scenePoses = java.util.Collections.emptyMap();
    private java.util.Map<Long, byte[]> savedScenes = java.util.Collections.emptyMap();
    private final ExecutorService analysisExecutor = Executors.newSingleThreadExecutor();
    private Future<?> analysisJob;
    private int analysisGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        View screen = findViewById(R.id.screen);
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });

        video = findViewById(R.id.video);
        error = findViewById(R.id.error);
        analyzeButton = findViewById(R.id.analyze_video);
        posePreview = findViewById(R.id.pose_preview);
        analysisStatus = findViewById(R.id.analysis_status);
        repetitionResults = findViewById(R.id.repetition_results);
        comparison = findViewById(R.id.comparison);
        saveResult = findViewById(R.id.save_result);
        history = new AnalysisHistory(this);
        recentAnalysis = new RecentAnalysis(this);
        recentButton = findViewById(R.id.recent_analysis);
        recentButton.setVisibility(recentAnalysis.exists() ? View.VISIBLE : View.GONE);
        recentButton.setOnClickListener(view -> showAnalysisLibrary());
        showHistory();
        analyzeButton.setOnClickListener(view -> analyzeVideo());
        MediaController controls = new MediaController(this);
        controls.setAnchorView(video);
        video.setMediaController(controls);
        video.setOnErrorListener((player, what, extra) -> {
            resetAnalysis();
            selectedVideo = null;
            analyzeButton.setVisibility(View.GONE);
            video.setVisibility(View.GONE);
            showError(R.string.video_error);
            return true;
        });
        findViewById(R.id.pick_video).setOnClickListener(view -> pickVideo());
        findViewById(R.id.open_camera).setOnClickListener(view ->
                startActivityForResult(new Intent(this, CaptureActivity.class), RECORD_VIDEO));

        if (savedInstanceState != null) {
            String uri = savedInstanceState.getString(VIDEO_URI);
            if (uri != null) {
                showVideo(Uri.parse(uri), savedInstanceState.getInt(VIDEO_POSITION));
            }
        }
    }

    private void pickVideo() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("video/*");
        try {
            startActivityForResult(picker, PICK_VIDEO);
        } catch (ActivityNotFoundException e) {
            showError(R.string.picker_error);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_VIDEO && resultCode == RESULT_OK && data != null
                && data.getData() != null) {
            try {
                getContentResolver().takePersistableUriPermission(data.getData(),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {
                // Some providers only grant access for the active session.
            }
            showVideo(data.getData(), 0);
        }
        if (requestCode == RECORD_VIDEO && resultCode == RESULT_OK && data != null) {
            String path = data.getStringExtra(CaptureActivity.EXTRA_RECORDING_PATH);
            if (path != null) {
                showVideo(Uri.fromFile(new File(path)), 0);
            }
        }
    }

    private void showVideo(Uri uri, int positionMillis) {
        resetAnalysis();
        selectedVideo = uri;
        error.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);
        analyzeButton.setVisibility(View.VISIBLE);
        prepareVideo(uri, positionMillis);
        scrollTo(video);
    }

    private void scrollTo(View target) {
        android.widget.ScrollView screen = findViewById(R.id.screen);
        screen.post(() -> screen.smoothScrollTo(0, target.getTop()));
    }

    private void prepareVideo(Uri uri, int positionMillis) {
        video.setOnPreparedListener(player -> video.seekTo(Math.max(1, positionMillis)));
        video.setVideoURI(uri);
    }

    private void showAnalysisLibrary() {
        showAnalysisLibrary(R.string.recent_analysis, null, this::openRecentAnalysis);
    }

    private void showAnalysisLibrary(int title, Uri excludedSource,
            java.util.function.Consumer<RecentAnalysis.Entry> onSelected) {
        analysisExecutor.execute(() -> {
            var entries = new java.util.ArrayList<RecentAnalysis.Entry>();
            var thumbnails = new java.util.ArrayList<android.graphics.Bitmap>();
            var counts = new java.util.ArrayList<Integer>();
            for (var entry : recentAnalysis.entries()) {
                android.graphics.Bitmap thumbnail = null;
                int count = -1;
                try {
                    var saved = recentAnalysis.read(entry);
                    var preview = saved.result().preview();
                    if (excludedSource != null && excludedSource.equals(saved.source())) {
                        preview.recycle();
                        continue;
                    }
                    var reps = SquatRepetitions.find(saved.result().frames());
                    if (excludedSource != null && reps.isEmpty()) {
                        preview.recycle();
                        continue;
                    }
                    count = reps.size();
                    byte[] scene = reps.isEmpty() ? null : saved.scenes().get(reps.get(0).bottomMs());
                    var options = new android.graphics.BitmapFactory.Options();
                    options.inSampleSize = 4;
                    thumbnail = scene == null ? null
                            : android.graphics.BitmapFactory.decodeByteArray(scene, 0, scene.length, options);
                    if (thumbnail == null) {
                        thumbnail = android.graphics.Bitmap.createScaledBitmap(preview,
                                Math.max(1, preview.getWidth() / 4),
                                Math.max(1, preview.getHeight() / 4), true);
                    }
                    if (thumbnail != preview) preview.recycle();
                } catch (IOException | RuntimeException e) {
                    Log.w("SquatFormCoach", "Could not load analysis thumbnail", e);
                    if (excludedSource != null) continue;
                }
                entries.add(entry);
                thumbnails.add(thumbnail);
                counts.add(count);
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                if (entries.isEmpty()) {
                    new android.app.AlertDialog.Builder(this).setTitle(title)
                            .setMessage(excludedSource == null ? R.string.recent_error
                                    : R.string.reference_no_video)
                            .setPositiveButton(R.string.chat_close, null).show();
                    return;
                }
                var date = java.text.DateFormat.getDateTimeInstance(
                        java.text.DateFormat.MEDIUM, java.text.DateFormat.MEDIUM);
                var list = new android.widget.ListView(this);
                list.setDividerHeight(dp(1));
                list.setAdapter(new android.widget.BaseAdapter() {
                    @Override public int getCount() { return entries.size(); }
                    @Override public Object getItem(int position) { return entries.get(position); }
                    @Override public long getItemId(int position) { return position; }

                    @Override
                    public View getView(int i, View recycled, android.view.ViewGroup parent) {
                        var row = new LinearLayout(MainActivity.this);
                        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                        row.setPadding(dp(16), dp(8), dp(16), dp(8));
                        var image = new ImageView(MainActivity.this);
                        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
                        image.setBackground(panelBackground(getColor(R.color.coach_mint)));
                        image.setClipToOutline(true);
                        image.setImageBitmap(thumbnails.get(i));
                        row.addView(image, new LinearLayout.LayoutParams(dp(60), dp(72)));
                        var label = resultText();
                        label.setPadding(0, 0, 0, 0);
                        label.setTextSize(18);
                        label.setTypeface(null, android.graphics.Typeface.BOLD);
                        label.setText(counts.get(i) < 0 ? getString(R.string.recent_error)
                                : getString(R.string.library_entry, counts.get(i)));
                        var metadata = new LinearLayout(MainActivity.this);
                        metadata.setOrientation(LinearLayout.VERTICAL);
                        metadata.setPadding(dp(14), 0, 0, 0);
                        metadata.addView(label);
                        var timestamp = resultText();
                        timestamp.setTextSize(13);
                        timestamp.setTextColor(getColor(R.color.coach_muted));
                        timestamp.setText(date.format(new java.util.Date(entries.get(i).savedAt())));
                        metadata.addView(timestamp);
                        row.addView(metadata, new LinearLayout.LayoutParams(0, -2, 1));
                        return row;
                    }
                });
                var dialog = new android.app.AlertDialog.Builder(this).setTitle(title)
                        .setView(list)
                        .setNegativeButton(R.string.chat_close, null).show();
                list.setOnItemClickListener((parent, row, index, id) -> {
                    dialog.dismiss();
                    onSelected.accept(entries.get(index));
                });
            });
        });
    }

    private void chooseReferenceRep(RecentAnalysis.Entry entry, Uri currentSource,
            long currentBottom, int currentNumber) {
        int generation = analysisGeneration;
        analysisExecutor.execute(() -> {
            try {
                var saved = recentAnalysis.read(entry);
                saved.result().preview().recycle();
                var repetitions = SquatRepetitions.find(saved.result().frames());
                String date = java.text.DateFormat.getDateTimeInstance(
                        java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                        .format(new java.util.Date(entry.savedAt()));
                var labels = new String[repetitions.size()];
                for (int i = 0; i < labels.length; i++) {
                    labels[i] = getString(R.string.reference_pick_rep_label, i + 1,
                            repetitions.get(i).bottomMs() / 1000.0);
                }
                runOnUiThread(() -> {
                    if (generation != analysisGeneration || isDestroyed() || isFinishing()) return;
                    new android.app.AlertDialog.Builder(this)
                            .setTitle(getString(R.string.reference_pick_rep, date))
                            .setItems(labels, (dialog, picked) -> {
                                long bottom = repetitions.get(picked).bottomMs();
                                showEvidence(getString(R.string.reference_compare_title), new String[]{
                                        getString(R.string.reference_current_rep, currentNumber),
                                        getString(R.string.reference_saved_rep, date, picked + 1)
                                }, index -> {
                                    if (index == 0) return readEvidence(currentSource, currentBottom);
                                    var pose = saved.result().frames().stream()
                                            .filter(frame -> frame.timeMs() == bottom)
                                            .findFirst().orElse(null);
                                    return readEvidence(saved.source(), bottom,
                                            saved.scenes().get(bottom), pose);
                                });
                            }).setNegativeButton(R.string.chat_close, null).show();
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (generation == analysisGeneration && !isDestroyed()) showError(R.string.recent_error);
                });
            }
        });
    }

    private void openRecentAnalysis(RecentAnalysis.Entry entry) {
        resetAnalysis();
        video.stopPlayback();
        video.setVisibility(View.GONE);
        analyzeButton.setVisibility(View.GONE);
        error.setVisibility(View.GONE);
        int generation = analysisGeneration;
        analysisJob = analysisExecutor.submit(() -> {
            try {
                var saved = recentAnalysis.read(entry);
                runOnUiThread(() -> {
                    if (generation != analysisGeneration) return;
                    selectedVideo = saved.source();
                    savedScenes = saved.scenes();
                    analysisStatus.setVisibility(View.VISIBLE);
                    showPoseResult(saved.result(), saved.source());
                    scrollTo(analysisStatus);
                });
            } catch (IOException | RuntimeException e) {
                runOnUiThread(() -> {
                    if (generation == analysisGeneration) showError(R.string.recent_error);
                });
            }
        });
    }

    private void saveRecentAnalysis(Uri source, PoseVideoAnalyzer.Result result) {
        var repetitions = SquatRepetitions.find(result.frames());
        if (repetitions.isEmpty() || result.preview() == null) return;
        var scenes = new java.util.HashMap<Long, byte[]>();
        try {
            var times = new java.util.LinkedHashSet<Long>();
            for (var rep : repetitions) {
                times.add(rep.startMs());
                times.add(rep.bottomMs());
                var ascent = SquatMotion.ascent(result.frames(), rep);
                if (ascent != null) times.add(ascent.timeMs());
                var heel = SquatHeel.assess(result.frames(), rep);
                if (heel.evidenceMs() >= 0) times.add(heel.evidenceMs());
            }
            for (long time : times) {
                if (Thread.currentThread().isInterrupted()) return;
                try {
                    var frame = CoachChat.readFrame(this, source, time);
                    try {
                        scenes.put(time, RecentAnalysis.jpeg(frame));
                    } finally {
                        frame.recycle();
                    }
                } catch (IOException | RuntimeException e) {
                    Log.w("SquatFormCoach", "Could not cache bottom frame", e);
                }
            }
            if (Thread.currentThread().isInterrupted()) return;
            recentAnalysis.save(source, result, scenes);
            runOnUiThread(() -> {
                if (!isDestroyed()) recentButton.setVisibility(View.VISIBLE);
            });
        } catch (IOException | RuntimeException e) {
            Log.w("SquatFormCoach", "Could not store recent analysis", e);
        }
    }

    private void analyzeVideo() {
        if (selectedVideo == null) return;
        resetAnalysis();
        Uri source = selectedVideo;
        int generation = analysisGeneration;
        analyzeButton.setEnabled(false);
        int position = video.getCurrentPosition();
        video.stopPlayback();
        analysisStatus.setVisibility(View.VISIBLE);
        analysisStatus.setText(getString(R.string.pose_progress, 0));
        analysisJob = analysisExecutor.submit(() -> {
            try {
                var result = new PoseVideoAnalyzer().analyze(getApplicationContext(), source,
                        percent -> runOnUiThread(() -> {
                            if (generation == analysisGeneration) {
                                analysisStatus.setText(getString(R.string.pose_progress, percent));
                            }
                        }));
                saveRecentAnalysis(source, result);
                runOnUiThread(() -> {
                    if (generation == analysisGeneration) {
                        prepareVideo(source, position);
                        showPoseResult(result, source);
                        scrollTo(analysisStatus);
                    }
                });
            } catch (PoseVideoAnalyzer.VideoTooLongException e) {
                reportAnalysisError(generation, source, position, R.string.pose_too_long);
            } catch (java.util.concurrent.CancellationException ignored) {
                // Replacing the video or closing this screen cancels its analysis.
            } catch (IOException | RuntimeException | LinkageError e) {
                Log.w("SquatFormCoach", "Pose analysis failed", e);
                reportAnalysisError(generation, source, position, R.string.pose_error);
            }
        });
    }

    private void showPoseResult(PoseVideoAnalyzer.Result result, Uri source) {
        analyzeButton.setEnabled(true);
        if (result.decodedCount() == 0) {
            analysisStatus.setText(R.string.pose_decode_error);
            return;
        }
        if (result.preview() == null) {
            analysisStatus.setText(result.decodedCount() < result.frames().size()
                    ? R.string.pose_decode_error : R.string.pose_not_found);
            return;
        }

        var frame = result.previewFrame();
        var poses = new java.util.HashMap<Long, PoseVideoAnalyzer.Frame>();
        for (var sample : result.frames()) poses.put(sample.timeMs(), sample);
        scenePoses = poses;
        drawPose(result.preview(), frame);
        posePreview.setImageBitmap(result.preview());
        posePreview.setVisibility(View.VISIBLE);
        analysisStatus.setText(getString(R.string.pose_summary, result.detectedCount(),
                result.frames().size(), frame.timeMs() / 1000.0));
        if (result.decodedCount() < result.frames().size()) {
            analysisStatus.append("\n" + getString(R.string.pose_decode_partial));
        }
        var repetitions = SquatRepetitions.find(result.frames());
        analysisStatus.append("\n" + getString(R.string.repetition_count, repetitions.size()));
        Button summaryShortcut = findViewById(R.id.summary_shortcut);
        summaryShortcut.setVisibility(repetitions.isEmpty() ? View.GONE : View.VISIBLE);
        summaryShortcut.setOnClickListener(view -> scrollTo(findViewById(R.id.coaching)));
        if (repetitions.isEmpty()) analysisStatus.append("\n" + getString(R.string.repetition_none));
        int depthMet = 0;
        int depthScored = 0;
        int nearParallel = 0;
        double shallowest = Double.NEGATIVE_INFINITY;
        double deepest = Double.POSITIVE_INFINITY;
        int shallowestRep = 0;
        int deepestRep = 0;
        var motionSamples = new java.util.ArrayList<SquatMotion.Sample>();
        var depths = new java.util.ArrayList<SquatDepth.Result>();
        int depthTarget = 0;
        double highestAngle = Double.NEGATIVE_INFINITY;
        for (int index = 0; index < repetitions.size(); index++) {
            var rep = repetitions.get(index);
            var depth = SquatDepth.assess(result.frames(), rep);
            depths.add(depth);
            long previousEnd = index == 0 ? 0 : repetitions.get(index - 1).endMs();
            motionSamples.add(new SquatMotion.Sample(index + 1, depth.status(),
                    SquatMotion.descentSeconds(result.frames(), rep, previousEnd),
                    SquatMotion.ascent(result.frames(), rep)));
            if (depth.status() == SquatDepth.Status.HIGH && depth.angle() > highestAngle) {
                depthTarget = index + 1;
                highestAngle = depth.angle();
            }
        }
        double typicalDescent = motionSamples.isEmpty() ? 0 : SquatMotion.median(motionSamples.stream()
                .mapToDouble(SquatMotion.Sample::descent).sorted().toArray());
        var guidance = SquatMotion.guidance(motionSamples, typicalDescent, depthTarget);
        double lastDepth = Double.NaN;
        for (int index = 0; index < repetitions.size(); index++) {
            var repetition = repetitions.get(index);
            LinearLayout card = repetitionCard(index + 1);
            var depth = depths.get(index);
            var sample = motionSamples.get(index);
            if (index == repetitions.size() - 1 && depth.status() != SquatDepth.Status.UNSTABLE
                    && depth.status() != SquatDepth.Status.UNREADABLE) lastDepth = depth.angle();
            double descent = sample.descent();
            double tolerance = Math.max(SquatMotion.MIN_TEMPO_DIFFERENCE, typicalDescent * 0.25);
            int tempoTip = repetitions.size() < 3 ? R.string.motion_tempo_short_set
                    : descent < typicalDescent - tolerance ? R.string.motion_tempo_fast
                    : descent > typicalDescent + tolerance ? R.string.motion_tempo_slow
                    : R.string.motion_tempo_steady;
            var ascent = sample.ascent();
            addRepMetrics(card, depth.status(), tempoTip);
            String review = addRepetitionFeedback(card, depth.status(), tempoTip, ascent,
                    result.frames(), repetition, guidance != null && guidance.target().number() == index + 1
                            ? guidance : null);
            if (ascent != null && ascent.change() >= SquatMotion.LEAN_THRESHOLD) {
                addEvidenceButton(card, getString(R.string.motion_ascent_scene,
                        ascent.timeMs() / 1000.0), ascent.timeMs());
            }
            if (depth.status() == SquatDepth.Status.HIGH
                    || depth.status() == SquatDepth.Status.MEETS
                    || depth.status() == SquatDepth.Status.NEAR_PARALLEL) {
                if (depth.angle() > shallowest) {
                    shallowest = depth.angle();
                    shallowestRep = index + 1;
                }
                if (depth.angle() < deepest) {
                    deepest = depth.angle();
                    deepestRep = index + 1;
                }
            }
            if (depth.status() == SquatDepth.Status.MEETS) depthMet++;
            if (depth.status() == SquatDepth.Status.NEAR_PARALLEL) nearParallel++;
            if (depth.status() == SquatDepth.Status.MEETS
                    || depth.status() == SquatDepth.Status.HIGH) depthScored++;
            String measurement = Double.isFinite(depth.angle())
                    ? getString(R.string.depth_angle, depth.angle()) : getString(R.string.depth_reference);
            LinearLayout evidence = new LinearLayout(this);
            evidence.setOrientation(LinearLayout.VERTICAL);
            evidence.setVisibility(View.GONE);
            Button expand = resultButton(card, R.style.CoachSecondary);
            expand.setText(R.string.ui_evidence_open);
            expand.setOnClickListener(view -> {
                boolean open = evidence.getVisibility() != View.VISIBLE;
                evidence.setVisibility(open ? View.VISIBLE : View.GONE);
                expand.setText(open ? R.string.ui_evidence_close : R.string.ui_evidence_open);
            });
            card.addView(evidence);
            Button details = resultButton(evidence, R.style.CoachQuiet);
            details.setText(R.string.depth_details);
            details.setOnClickListener(view -> new android.app.AlertDialog.Builder(this)
                    .setTitle(R.string.depth_details).setMessage(measurement)
                    .setPositiveButton(R.string.chat_close, null).show());
            var heel = SquatHeel.assess(result.frames(), repetition);
            TextView heelFeedback = resultText();
            heelFeedback.setText(switch (heel.status()) {
                case REVIEW -> R.string.heel_review;
                case NO_SIGNAL -> R.string.heel_no_signal;
                case BOTTOM_NO_SIGNAL -> R.string.heel_bottom_no_signal;
                case LANDMARK_SHIFT -> R.string.heel_landmark_shift;
                case UNREADABLE -> R.string.heel_unreadable;
            });
            evidence.addView(heelFeedback);
            String chatContext = "반복: " + (index + 1)
                    + "\n깊이 판정: " + depth.status().name()
                    + "\n상승 초반 추가 숙임(도): "
                    + (ascent == null ? "측정 보류" : ascent.change())
                    + "\n뒤꿈치: " + heel.status().name() + " (좌표 신호, 접촉 판정 없음)"
                    + "\n" + review + "\n" + measurement + "\n" + heelFeedback.getText();
            Button comparePose = resultButton(evidence, R.style.CoachSecondary);
            comparePose.setText(R.string.heel_compare);
            int number = index + 1;
            long standingMs = repetition.startMs();
            comparePose.setOnClickListener(view -> {
                video.pause();
                showEvidence(source, getString(R.string.heel_compare),
                        new long[]{standingMs, repetition.bottomMs()},
                        new String[]{getString(R.string.heel_baseline, standingMs / 1000.0),
                                getString(R.string.repetition_bottom, number, repetition.bottomMs() / 1000.0)});
            });
            if (heel.status() == SquatHeel.Status.REVIEW && heel.evidenceMs() != repetition.bottomMs()) {
                addEvidenceButton(evidence, getString(R.string.heel_evidence, heel.evidenceMs() / 1000.0),
                        heel.evidenceMs());
            }
            int tempoObservation = R.string.chat_tempo_uncompared;
            if (tempoTip == R.string.motion_tempo_fast) tempoObservation = R.string.chat_tempo_faster;
            else if (tempoTip == R.string.motion_tempo_slow) tempoObservation = R.string.chat_tempo_slower;
            else if (tempoTip == R.string.motion_tempo_steady) tempoObservation = R.string.chat_tempo_similar;
            String tempoAnswer = getString(R.string.chat_tempo_answer,
                    getString(tempoObservation));
            addChatButton(card, source, repetition.bottomMs(), chatContext, tempoAnswer,
                    index + 1, review);
            var referenceButton = resultButton(card, R.style.CoachSecondary);
            referenceButton.setText(R.string.reference_other_video);
            int currentNumber = index + 1;
            referenceButton.setOnClickListener(view -> {
                video.pause();
                showAnalysisLibrary(R.string.reference_pick_video, source,
                        entry -> chooseReferenceRep(entry, source, repetition.bottomMs(), currentNumber));
            });
        }
        if (!repetitions.isEmpty()) {
            showCoaching(depthScored - depthMet, depthMet, nearParallel,
                    shallowest - deepest, shallowestRep, deepestRep, guidance,
                    source, repetitions);
            var descentStats = motionSamples.stream().mapToDouble(SquatMotion.Sample::descent)
                    .summaryStatistics();
            double tempoSpread = descentStats.getCount() >= 3
                    ? descentStats.getMax() - descentStats.getMin() : Double.NaN;
            double targetDescent = guidance != null && !guidance.lean()
                    && guidance.target().number() == repetitions.size()
                    ? guidance.reference().descent() : Double.NaN;
            var summary = new AnalysisHistory.Summary(source.toString(), repetitions.size(),
                    depthMet, depthScored, 0, 0, tempoSpread, lastDepth,
                    motionSamples.get(motionSamples.size() - 1).descent(), targetDescent,
                    repetitions.get(repetitions.size() - 1).bottomMs());
            var saved = history.read();
            var baseline = saved.latest();
            if (baseline != null && baseline.source().equals(summary.source())) {
                baseline = saved.previous();
            }
            showComparison(baseline, summary);
            saveResult.setVisibility(View.VISIBLE);
            saveResult.setOnClickListener(view -> {
                try {
                    history.save(summary, history.read());
                    showHistory();
                    saveResult.setVisibility(View.GONE);
                    saveResult.setOnClickListener(null);
                } catch (org.json.JSONException e) {
                    showError(R.string.history_save_error);
                }
            });
        }
    }

    private String addRepetitionFeedback(LinearLayout card, SquatDepth.Status depth,
            int tempoTip, SquatMotion.Ascent ascent, java.util.List<PoseVideoAnalyzer.Frame> frames,
            SquatRepetitions.Repetition repetition,
            SquatMotion.Guidance guidance) {
        boolean leans = ascent != null && ascent.change() >= SquatMotion.LEAN_THRESHOLD;
        var strengths = new java.util.ArrayList<String>();
        var limitations = new java.util.ArrayList<String>();
        var uncertainties = new java.util.ArrayList<String>();
        if (depth == SquatDepth.Status.MEETS || depth == SquatDepth.Status.NEAR_PARALLEL) {
            strengths.add(getString(depth == SquatDepth.Status.MEETS
                    ? R.string.rep_depth_met : R.string.rep_depth_near));
        } else if (depth == SquatDepth.Status.HIGH) {
            limitations.add(getString(R.string.rep_depth_high));
        } else {
            uncertainties.add(depth == SquatDepth.Status.UNSTABLE
                    ? getString(R.string.depth_near_boundary)
                    : measurementLimit(frames, repetition, false));
        }
        if (ascent == null) uncertainties.add(measurementLimit(frames, repetition, true));
        else if (leans) limitations.add(getString(R.string.rep_lean, ascent.change()));
        else strengths.add(getString(R.string.rep_ascent_steady));
        if (tempoTip == R.string.motion_tempo_steady) {
            strengths.add(getString(tempoTip));
        } else if (tempoTip == R.string.motion_tempo_short_set) {
            uncertainties.add(getString(tempoTip));
        } else {
            limitations.add(getString(tempoTip));
        }
        String good = strengths.isEmpty() ? getString(R.string.rep_no_strength) : String.join("\n", strengths);
        String concern = limitations.isEmpty() ? getString(R.string.rep_no_concern) : String.join("\n", limitations);
        String next;
        if (guidance != null) {
            var reference = guidance.reference();
            next = guidance.lean()
                    ? getString(R.string.coaching_change_lean, guidance.target().number(),
                            reference.number())
                    : getString(tempoTip == R.string.motion_tempo_steady
                            ? R.string.rep_reference_keep_tempo : R.string.rep_reference_depth,
                            reference.number());
        } else if (leans) next = getString(R.string.rep_try_lean);
        else if (depth == SquatDepth.Status.HIGH) next = getString(
                tempoTip == R.string.motion_tempo_steady
                        ? R.string.rep_depth_keep_tempo : R.string.rep_try_depth);
        else if (tempoTip == R.string.motion_tempo_fast || tempoTip == R.string.motion_tempo_slow) {
            next = getString(R.string.rep_try_tempo);
        } else if (ascent == null || depth == SquatDepth.Status.UNSTABLE
                || depth == SquatDepth.Status.UNREADABLE) next = getString(R.string.rep_try_review);
        else next = getString(R.string.rep_keep);
        addCoachingStep(card, R.string.rep_good, good);
        addCoachingStep(card, R.string.rep_concern, concern);
        addCoachingStep(card, R.string.rep_next, next);
        String uncertain = String.join("\n", uncertainties);
        if (!uncertain.isEmpty()) addCoachingStep(card, R.string.rep_measurement_limit, uncertain);
        String review = String.join("\n\n",
                getString(R.string.rep_good) + "\n" + good,
                getString(R.string.rep_concern) + "\n" + concern,
                getString(R.string.rep_next) + "\n" + next);
        int recheck = R.string.chat_recheck_keep;
        if (guidance != null) recheck = guidance.lean()
                ? R.string.coaching_recheck_lean : R.string.chat_recheck_depth;
        else if (leans) recheck = R.string.coaching_recheck_lean;
        else if (depth == SquatDepth.Status.HIGH) recheck = R.string.chat_recheck_depth;
        else if (tempoTip == R.string.motion_tempo_fast || tempoTip == R.string.motion_tempo_slow) {
            recheck = R.string.chat_recheck_tempo;
        } else if (depth == SquatDepth.Status.UNREADABLE || depth == SquatDepth.Status.UNSTABLE) {
            recheck = R.string.retake_depth;
        } else if (ascent == null) recheck = R.string.retake_ascent;
        String recheckText = getString(recheck);
        addCoachingStep(card, R.string.coaching_recheck_label, recheckText);
        review += "\n\n" + getString(R.string.coaching_recheck_label) + "\n" + recheckText;
        return uncertain.isEmpty() ? review
                : review + "\n\n" + getString(R.string.rep_measurement_limit) + "\n" + uncertain;
    }

    private String measurementLimit(java.util.List<PoseVideoAnalyzer.Frame> frames,
            SquatRepetitions.Repetition rep, boolean ascent) {
        int side = rep.side();
        int joint = (ascent ? 11 : 25) + side;
        int hip = 23 + side;
        boolean hipUnclear = false;
        boolean jointUnclear = false;
        for (var frame : frames) {
            long offset = frame.timeMs() - rep.bottomMs();
            if (offset < -100) continue;
            if (offset > (ascent ? 600 : 100) || frame.timeMs() >= rep.endMs()) break;
            var points = frame.landmarks();
            if (points.size() <= Math.max(hip, joint)) continue;
            hipUnclear |= !SquatDepth.visible(points.get(hip));
            jointUnclear |= !SquatDepth.visible(points.get(joint));
        }
        if (!hipUnclear && !jointUnclear) {
            return getString(ascent ? R.string.motion_ascent_unreadable : R.string.rep_depth_unclear);
        }
        String joints = hipUnclear ? getString(R.string.joint_hip) : "";
        if (jointUnclear) {
            String other = getString(ascent ? R.string.joint_shoulder : R.string.joint_knee);
            joints = hipUnclear ? getString(R.string.joint_pair, joints, other) : other;
        }
        return getString(ascent ? R.string.ascent_joint_unclear : R.string.depth_joint_unclear, joints);
    }

    private void showCoaching(int shallow, int meets, int nearParallel,
            double depthSpread, int shallowestRep, int deepestRep,
            SquatMotion.Guidance guidance,
            Uri source, java.util.List<SquatRepetitions.Repetition> repetitions) {
        LinearLayout coaching = findViewById(R.id.coaching);
        TextView title = resultText();
        title.setText(R.string.session_review);
        title.setTextSize(20);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        coaching.addView(title);
        TextView observation = resultText();
        TextView next = resultText();
        if (guidance != null) {
            var target = guidance.target();
            var reference = guidance.reference();
            addCoachingStep(coaching, R.string.coaching_keep_label,
                    getString(R.string.coaching_keep_example, reference.number()));
            addCoachingStep(coaching, R.string.coaching_change_label,
                    guidance.lean()
                            ? getString(R.string.coaching_change_lean, target.number(), reference.number())
                            : getString(R.string.coaching_change_depth, target.number(), reference.number()));
            boolean targetsLast = target.number() == repetitions.size();
            addCoachingStep(coaching, R.string.coaching_recheck_label,
                    getString(guidance.lean() ? R.string.coaching_recheck_lean
                            : targetsLast ? R.string.coaching_recheck_last : R.string.coaching_recheck_depth));
            var referenceRep = repetitions.get(reference.number() - 1);
            var targetRep = repetitions.get(target.number() - 1);
            long referenceTime = guidance.lean() ? reference.ascent().timeMs() : referenceRep.bottomMs();
            long targetTime = guidance.lean() ? target.ascent().timeMs() : targetRep.bottomMs();
            String label = getString(R.string.coaching_compare_reps, reference.number(), target.number());
            Button compare = resultButton(coaching, R.style.CoachSecondary);
            compare.setText(label);
            compare.setOnClickListener(view -> {
                video.pause();
                showEvidence(source, label, new long[]{referenceTime, targetTime}, new String[]{
                        getString(R.string.coaching_reference_scene, reference.number(), referenceTime / 1000.0),
                        getString(R.string.coaching_target_scene, target.number(), targetTime / 1000.0)});
            });
            coaching.setVisibility(View.VISIBLE);
            return;
        } else if (shallow > 0) {
            observation.setText(getString(R.string.coaching_shallow_rep, shallow, shallowestRep));
            next.setText(R.string.coaching_try_depth);
        } else if (depthSpread >= 5) {
            observation.setText(getString(R.string.coaching_depth_spread,
                    shallowestRep, deepestRep, depthSpread));
            next.setText(getString(R.string.coaching_match_depth, deepestRep));
        } else if (nearParallel > 0) {
            observation.setText(getString(R.string.coaching_near, nearParallel));
            next.setText(R.string.coaching_try_consistency);
        } else if (meets > 0) {
            observation.setText(getString(R.string.coaching_met, meets));
            next.setText(R.string.coaching_try_consistency);
        } else {
            observation.setText(R.string.coaching_unclear);
            next.setText(R.string.coaching_try_steady);
        }
        coaching.addView(observation);
        coaching.addView(next);
        coaching.setVisibility(View.VISIBLE);
    }

    private void addCoachingStep(LinearLayout card, int heading, String description) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(dp(12), dp(4), dp(12), dp(8));
        boolean positive = heading == R.string.rep_good || heading == R.string.coaching_keep_label;
        boolean concern = heading == R.string.rep_concern;
        section.setBackground(panelBackground(getColor(positive ? R.color.coach_mint
                : concern ? R.color.coach_caution_surface : R.color.coach_background)));
        var params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        card.addView(section, params);
        TextView label = resultText();
        label.setText(heading);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        label.setTextSize(13);
        label.setTextColor(getColor(concern ? R.color.coach_caution_ink : R.color.coach_green));
        section.addView(label);
        TextView detail = resultText();
        detail.setText(description);
        section.addView(detail);
    }

    private android.graphics.drawable.GradientDrawable panelBackground(int color) {
        var background = new android.graphics.drawable.GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(14));
        return background;
    }

    private void addRepMetrics(LinearLayout card, SquatDepth.Status depth, int tempoTip) {
        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        int depthLabel = switch (depth) {
            case MEETS -> R.string.ui_depth_met;
            case NEAR_PARALLEL -> R.string.ui_depth_near;
            case HIGH -> R.string.ui_depth_high;
            case UNSTABLE, UNREADABLE -> R.string.ui_depth_unknown;
        };
        addMetric(row, R.string.ui_depth, getString(depthLabel), 0);
        int tempoLabel = R.string.ui_tempo_unknown;
        if (tempoTip == R.string.motion_tempo_fast) tempoLabel = R.string.ui_tempo_fast;
        else if (tempoTip == R.string.motion_tempo_slow) tempoLabel = R.string.ui_tempo_slow;
        else if (tempoTip == R.string.motion_tempo_steady) tempoLabel = R.string.ui_tempo_steady;
        addMetric(row, R.string.ui_descent, getString(tempoLabel), dp(8));
        card.addView(row);
    }

    private void addMetric(LinearLayout row, int heading, String value, int margin) {
        var tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(12), dp(8), dp(12), dp(8));
        tile.setBackground(panelBackground(getColor(R.color.coach_background)));
        var params = new LinearLayout.LayoutParams(0, -1, 1);
        params.setMarginStart(margin);
        row.addView(tile, params);
        var label = resultText();
        label.setText(heading);
        label.setTextSize(12);
        label.setTextColor(getColor(R.color.coach_muted));
        label.setPadding(0, 0, 0, 0);
        tile.addView(label);
        var metric = resultText();
        metric.setText(value);
        metric.setTextSize(18);
        metric.setTypeface(null, android.graphics.Typeface.BOLD);
        tile.addView(metric);
    }

    private void showHistory() {
        var saved = history.read();
        if (saved.latest() == null) {
            comparison.setVisibility(View.GONE);
            findViewById(R.id.comparison_videos).setVisibility(View.GONE);
            findViewById(R.id.compare_last_bottoms).setVisibility(View.GONE);
            return;
        }
        showComparison(saved.previous(), saved.latest());
        comparison.setText(getString(R.string.history_saved) + "\n" + comparison.getText());
    }

    private void showComparison(AnalysisHistory.Summary previous, AnalysisHistory.Summary current) {
        comparison.setVisibility(View.VISIBLE);
        LinearLayout videos = findViewById(R.id.comparison_videos);
        videos.removeAllViews();
        videos.setVisibility(View.GONE);
        Button scenes = findViewById(R.id.compare_last_bottoms);
        scenes.setVisibility(View.GONE);
        if (previous == null) {
            comparison.setText(getString(R.string.history_first, current.total()));
            return;
        }
        videos.setVisibility(View.VISIBLE);
        addComparisonVideo(videos, R.string.history_previous_video, previous, 0);
        addComparisonVideo(videos, R.string.history_current_video, current, dp(8));
        comparison.setText(getString(R.string.history_title, previous.total(), current.total()));
        appendComparison(R.string.history_depth, previous.depthMet(), previous.depthScored(),
                current.depthMet(), current.depthScored());
        comparison.append("\n" + getString(R.string.history_depth_coverage,
                previous.total(), previous.depthScored(), current.total(), current.depthScored()));
        appendMotionComparison(previous, current);
        if (previous.total() != current.total()) {
            comparison.append("\n" + getString(R.string.history_different_counts));
        }
        comparison.append("\n" + getString(R.string.history_conditions));
        if (previous.total() > 0 && current.total() > 0) {
            scenes.setVisibility(View.VISIBLE);
            scenes.setOnClickListener(view -> {
                video.pause();
                showEvidence(getString(R.string.history_compare_last_bottoms), new String[]{
                        getString(R.string.history_previous_bottom, previous.total()),
                        getString(R.string.history_current_bottom, current.total())
                }, index -> readComparisonFrame(index == 0 ? previous : current));
            });
        }
    }

    private void addComparisonVideo(LinearLayout row, int title, AnalysisHistory.Summary summary,
            int margin) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(8), dp(8), dp(8), dp(8));
        card.setBackground(panelBackground(getColor(R.color.coach_background)));
        var layout = new LinearLayout.LayoutParams(0, -2, 1);
        layout.setMarginStart(margin);
        row.addView(card, layout);
        TextView heading = resultText();
        heading.setText(title);
        card.addView(heading);
        ImageView thumbnail = new ImageView(this);
        thumbnail.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumbnail.setContentDescription(getString(title));
        card.addView(thumbnail, new LinearLayout.LayoutParams(-1, dp(104)));
        TextView date = resultText();
        date.setText(R.string.evidence_loading);
        card.addView(date);
        TextView count = resultText();
        count.setText(getString(R.string.history_video_repetitions, summary.total()));
        card.addView(count);
        analysisExecutor.execute(() -> {
            Uri source = Uri.parse(summary.source());
            for (var entry : recentAnalysis.entries()) {
                try {
                    var saved = recentAnalysis.read(entry);
                    var preview = saved.result().preview();
                    if (!source.equals(saved.source())) {
                        preview.recycle();
                        continue;
                    }
                    runOnUiThread(() -> {
                        if (card.getParent() != row || isDestroyed()) {
                            preview.recycle();
                            return;
                        }
                        thumbnail.setImageBitmap(preview);
                        date.setText(java.text.DateFormat.getDateTimeInstance(
                                java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                                .format(new java.util.Date(entry.savedAt())));
                    });
                    return;
                } catch (IOException | RuntimeException e) {
                    Log.w("SquatFormCoach", "Could not load comparison thumbnail", e);
                }
            }
            runOnUiThread(() -> date.setText(R.string.history_video_preview_missing));
        });
    }

    private void appendMotionComparison(AnalysisHistory.Summary previous, AnalysisHistory.Summary current) {
        double beforeTempo = previous.tempoSpread();
        double afterTempo = current.tempoSpread();
        int tempoComparison;
        if (previous.total() != current.total()) {
            tempoComparison = R.string.history_tempo_different_counts;
        } else if (!Double.isFinite(beforeTempo) || !Double.isFinite(afterTempo)) {
            tempoComparison = R.string.history_tempo_missing;
        } else {
            tempoComparison = comparisonDirection(beforeTempo - afterTempo, 0.2,
                    R.string.history_tempo_better, R.string.history_tempo_worse);
        }
        comparison.append("\n" + getString(R.string.history_tempo_change, getString(tempoComparison)));
        double beforeDepth = previous.lastDepth();
        double afterDepth = current.lastDepth();
        comparison.append("\n" + getString(R.string.history_last_rounds, previous.total(), current.total()));
        comparison.append("\n" + (Double.isFinite(beforeDepth) && Double.isFinite(afterDepth)
                ? getString(R.string.history_last_depth_change, beforeDepth, afterDepth,
                        getString(comparisonDirection(beforeDepth - afterDepth, 5,
                                R.string.history_last_deeper, R.string.history_last_shallower)))
                : getString(R.string.history_last_depth_missing)));
    }

    private int comparisonDirection(double improvement, double threshold, int better, int worse) {
        if (improvement >= threshold) return better;
        if (improvement <= -threshold) return worse;
        return R.string.history_small_change;
    }

    private void appendComparison(int label, int before, int beforeTotal, int after, int afterTotal) {
        String previous = beforeTotal == 0 ? getString(R.string.history_unscored)
                : getString(R.string.history_fraction, before, beforeTotal);
        String current = afterTotal == 0 ? getString(R.string.history_unscored)
                : getString(R.string.history_fraction, after, afterTotal);
        int direction = Integer.compare(after * beforeTotal, before * afterTotal);
        int change = R.string.history_equal;
        if (beforeTotal == 0 || afterTotal == 0) change = R.string.history_unavailable;
        else if (direction > 0) change = R.string.history_up;
        else if (direction < 0) change = R.string.history_down;
        comparison.append("\n" + getString(R.string.history_line, getString(label), previous,
                current, getString(change)));
    }

    private LinearLayout repetitionCard(int number) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.coach_card);
        card.setPadding(dp(18), dp(16), dp(18), dp(18));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(16);
        repetitionResults.addView(card, layout);
        TextView title = resultText();
        title.setText(getString(R.string.repetition_heading, number));
        title.setTextSize(20);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        card.addView(title);
        return card;
    }

    private TextView resultText() {
        TextView text = new TextView(this);
        text.setTextColor(getColor(R.color.coach_ink));
        text.setTextSize(15);
        text.setLineSpacing(dp(3), 1);
        text.setPadding(0, dp(6), 0, dp(6));
        return text;
    }

    private Button resultButton(LinearLayout card, int style) {
        Button button = new Button(new android.view.ContextThemeWrapper(this, style));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(8);
        card.addView(button, layout);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void drawPose(android.graphics.Bitmap bitmap, PoseVideoAnalyzer.Frame frame) {
        if (frame == null || frame.landmarks().size() < 33) return;
        var points = frame.landmarks();
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xFF84F8BA);
        paint.setStrokeWidth(3f);
        int[][] connections = {{11, 12}, {11, 23}, {12, 24}, {23, 24}, {23, 25},
                {24, 26}, {25, 27}, {26, 28}, {27, 29}, {28, 30}, {29, 31}, {30, 32}};
        for (int[] connection : connections) {
            var start = points.get(connection[0]);
            var end = points.get(connection[1]);
            if (start.visibility().orElse(0f) >= 0.5f && end.visibility().orElse(0f) >= 0.5f) {
                canvas.drawLine(start.x() * bitmap.getWidth(), start.y() * bitmap.getHeight(),
                        end.x() * bitmap.getWidth(), end.y() * bitmap.getHeight(), paint);
            }
        }
        for (var point : points) {
            if (point.visibility().orElse(0f) >= 0.5f) {
                canvas.drawCircle(point.x() * bitmap.getWidth(), point.y() * bitmap.getHeight(), 3.5f, paint);
            }
        }
    }

    private void addEvidenceButton(LinearLayout card, String label, long timeMs) {
        Button button = resultButton(card, R.style.CoachSecondary);
        button.setText(label);
        button.setOnClickListener(view -> {
            Uri source = selectedVideo;
            if (source == null) return;
            video.pause();
            showEvidence(source, label, new long[]{timeMs}, new String[]{label});
        });
    }

    private void showEvidence(Uri source, String title, long[] times, String[] labels) {
        showEvidence(title, labels, index -> readEvidence(source, times[index]));
    }

    @FunctionalInterface
    private interface EvidenceReader {
        android.graphics.Bitmap read(int index) throws IOException;
    }

    private void showEvidence(String title, String[] labels, EvidenceReader reader) {
        boolean compare = labels.length == 2;
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(compare ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(4), dp(16), dp(8));
        content.setBaselineAligned(false);
        var dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(title).setView(content).setPositiveButton(R.string.chat_close, null).show();
        int imageHeight = Math.min(dp(360), getResources().getDisplayMetrics().heightPixels / 2);
        for (int index = 0; index < labels.length; index++) {
            int frameIndex = index;
            String label = labels[index];
            LinearLayout column = content;
            if (compare) {
                column = new LinearLayout(this);
                column.setOrientation(LinearLayout.VERTICAL);
                var params = new LinearLayout.LayoutParams(0, -2, 1);
                if (index > 0) params.setMarginStart(dp(8));
                content.addView(column, params);
                TextView caption = resultText();
                caption.setText(label);
                caption.setGravity(android.view.Gravity.CENTER);
                caption.setMinLines(2);
                column.addView(caption, new LinearLayout.LayoutParams(-1, -2));
            }
            ImageView still = new ImageView(this);
            still.setAdjustViewBounds(!compare);
            still.setScaleType(ImageView.ScaleType.FIT_CENTER);
            still.setMaxHeight(imageHeight);
            still.setContentDescription(label);
            TextView status = resultText();
            status.setText(R.string.evidence_loading);
            column.addView(status);
            column.addView(still, new LinearLayout.LayoutParams(-1, compare ? imageHeight : -2));
            analysisExecutor.execute(() -> {
                try {
                    var frame = reader.read(frameIndex);
                    runOnUiThread(() -> {
                        if (!dialog.isShowing() || isDestroyed()) {
                            frame.recycle();
                            return;
                        }
                        still.setImageBitmap(frame);
                        status.setVisibility(View.GONE);
                    });
                } catch (IOException | RuntimeException e) {
                    runOnUiThread(() -> {
                        status.setText(R.string.chat_frame_error);
                        still.setVisibility(View.GONE);
                    });
                }
            });
        }
    }

    private void addChatButton(LinearLayout card, Uri source, long timeMs, String context,
            String tempoAnswer, int repetitionNumber, String review) {
        Button button = resultButton(card, R.style.CoachAction);
        button.setText(R.string.chat_open);
        button.setOnClickListener(view -> {
            video.pause();
            CoachChat.show(this, analysisExecutor, source, timeMs, savedScenes.get(timeMs),
                    getString(R.string.chat_frame_context, timeMs / 1000.0) + "\n" + context,
                    tempoAnswer, repetitionNumber, review);
        });
    }

    private android.graphics.Bitmap readEvidence(Uri source, long timeMs) throws IOException {
        return readEvidence(source, timeMs, savedScenes.get(timeMs), scenePoses.get(timeMs));
    }

    private android.graphics.Bitmap readComparisonFrame(AnalysisHistory.Summary summary)
            throws IOException {
        Uri source = Uri.parse(summary.source());
        for (var entry : recentAnalysis.entries()) {
            var saved = recentAnalysis.read(entry);
            if (!source.equals(saved.source())) continue;
            long bottom = summary.lastBottomMs();
            if (bottom < 0) {
                var repetitions = SquatRepetitions.find(saved.result().frames());
                if (repetitions.size() != summary.total()) continue;
                var last = repetitions.get(repetitions.size() - 1);
                double depth = SquatDepth.assess(saved.result().frames(), last).angle();
                if (Double.isFinite(summary.lastDepth())
                        && Math.abs(depth - summary.lastDepth()) > 0.01) continue;
                bottom = last.bottomMs();
            }
            for (var frame : saved.result().frames()) {
                if (frame.timeMs() == bottom) {
                    return readEvidence(source, bottom, saved.scenes().get(bottom), frame);
                }
            }
        }
        if (summary.lastBottomMs() >= 0) {
            return CoachChat.readFrame(this, source, summary.lastBottomMs());
        }
        throw new IOException("Saved comparison frame unavailable");
    }

    private android.graphics.Bitmap readEvidence(Uri source, long timeMs, byte[] jpeg,
            PoseVideoAnalyzer.Frame pose) throws IOException {
        var options = new android.graphics.BitmapFactory.Options();
        options.inMutable = true;
        var bitmap = jpeg == null ? null
                : android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        if (bitmap == null) bitmap = CoachChat.readFrame(this, source, timeMs);
        if (!bitmap.isMutable()) {
            var decoded = bitmap;
            bitmap = decoded.copy(android.graphics.Bitmap.Config.ARGB_8888, true);
            decoded.recycle();
            if (bitmap == null) throw new IOException("Could not prepare evidence image");
        }
        if (pose != null) drawPose(bitmap, pose);
        return bitmap;
    }

    private void reportAnalysisError(int generation, Uri source, int position, int message) {
        runOnUiThread(() -> {
            if (generation == analysisGeneration) {
                prepareVideo(source, position);
                analysisStatus.setText(message);
                analyzeButton.setEnabled(true);
            }
        });
    }

    private void resetAnalysis() {
        analysisGeneration++;
        findViewById(R.id.summary_shortcut).setVisibility(View.GONE);
        savedScenes = java.util.Collections.emptyMap();
        scenePoses = java.util.Collections.emptyMap();
        LinearLayout coaching = findViewById(R.id.coaching);
        coaching.removeAllViews();
        coaching.setVisibility(View.GONE);
        saveResult.setVisibility(View.GONE);
        saveResult.setOnClickListener(null);
        showHistory();
        repetitionResults.removeAllViews();
        if (analysisJob != null) analysisJob.cancel(true);
        analyzeButton.setEnabled(true);
        posePreview.setImageDrawable(null);
        posePreview.setVisibility(View.GONE);
        analysisStatus.setVisibility(View.GONE);
    }

    private void showError(int message) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
    }

    @Override
    protected void onPause() {
        video.pause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        analysisGeneration++;
        analysisExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (selectedVideo != null) {
            outState.putString(VIDEO_URI, selectedVideo.toString());
            outState.putInt(VIDEO_POSITION, video.getCurrentPosition());
        }
    }
}
