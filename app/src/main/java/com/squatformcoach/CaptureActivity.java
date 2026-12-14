package com.squatformcoach;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutionException;

public final class CaptureActivity extends ComponentActivity {
    static final String EXTRA_RECORDING_PATH = "recordingPath";
    private static final long COUNTDOWN_MS = 5_000;
    private static final long MAX_DURATION_MS = 60_000;

    private PreviewView previewView;
    private TextView status;
    private Button recordButton;
    private CountDownTimer countdown;
    private VideoCapture<Recorder> capture;
    private Recording recording;
    private boolean finalizing;
    private boolean discardRecording;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_capture);
        View screen = findViewById(R.id.capture_screen);
        screen.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        previewView = findViewById(R.id.camera_preview);
        previewView.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        status = findViewById(R.id.capture_status);
        recordButton = findViewById(R.id.record_button);
        recordButton.setOnClickListener(view -> toggleRecording());
        findViewById(R.id.capture_back).setOnClickListener(view -> finish());

        var cameraPermission = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    if (granted) bindCamera();
                    else status.setText(R.string.camera_permission);
                });
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            bindCamera();
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA);
        }
    }

    private void bindCamera() {
        var providerFuture = ProcessCameraProvider.getInstance(this);
        providerFuture.addListener(() -> {
            if (isFinishing() || isDestroyed()) return;
            try {
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                VideoCapture<Recorder> videoCapture =
                        VideoCapture.withOutput(new Recorder.Builder().build());
                providerFuture.get().bindToLifecycle(
                        this, CameraSelector.DEFAULT_BACK_CAMERA, preview, videoCapture);
                capture = videoCapture;
                showReady(R.string.camera_ready);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                status.setText(R.string.camera_unavailable);
            } catch (ExecutionException | RuntimeException e) {
                status.setText(R.string.camera_unavailable);
            }
        }, ContextCompat.getMainExecutor(this));
    }

    private void toggleRecording() {
        if (recording != null) {
            stopRecording();
        } else if (countdown != null) {
            cancelCountdown();
        } else if (capture != null && !finalizing) {
            recordButton.setText(R.string.record_cancel_countdown);
            status.setText(getString(R.string.record_countdown, 5));
            countdown = new CountDownTimer(COUNTDOWN_MS, 1_000) {
                @Override
                public void onTick(long millisLeft) {
                    status.setText(getString(
                            R.string.record_countdown, (millisLeft + 999) / 1_000));
                }

                @Override
                public void onFinish() {
                    countdown = null;
                    startRecording();
                }
            }.start();
        }
    }

    private void startRecording() {
        recordButton.setEnabled(false);
        status.setText(R.string.record_starting);
        File output;
        try {
            output = File.createTempFile("squat-", ".mp4", getCacheDir());
        } catch (IOException e) {
            showReady(R.string.record_error);
            return;
        }
        try {
            capture.setTargetRotation(previewView.getDisplay().getRotation());
            FileOutputOptions options = new FileOutputOptions.Builder(output)
                    .setDurationLimitMillis(MAX_DURATION_MS).build();
            discardRecording = false;
            recording = capture.getOutput().prepareRecording(this, options)
                    .start(ContextCompat.getMainExecutor(this),
                            event -> handleRecordingEvent(event, output));
        } catch (RuntimeException e) {
            output.delete();
            showReady(R.string.record_error);
        }
    }

    private void handleRecordingEvent(VideoRecordEvent event, File output) {
        if (event instanceof VideoRecordEvent.Finalize result) {
            recording = null;
            finalizing = false;
            boolean usable = !result.hasError()
                    || result.getError() == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED;
            if (isFinishing() || isDestroyed() || discardRecording || !usable || output.length() == 0) {
                output.delete();
                if (!isFinishing() && !isDestroyed()) {
                    showReady(discardRecording ? R.string.camera_ready : R.string.record_error);
                }
                return;
            }
            setResult(RESULT_OK, new Intent().putExtra(EXTRA_RECORDING_PATH, output.getAbsolutePath()));
            finish();
        } else if (event instanceof VideoRecordEvent.Start && !finalizing && !isFinishing()) {
            status.setText(R.string.recording);
            recordButton.setText(R.string.record_stop);
            recordButton.setEnabled(true);
        }
    }

    private void stopRecording() {
        finalizing = true;
        recordButton.setEnabled(false);
        status.setText(R.string.record_saving);
        recording.stop();
    }

    private void cancelCountdown() {
        if (countdown != null) {
            countdown.cancel();
            countdown = null;
            showReady(R.string.camera_ready);
        }
    }

    private void showReady(int message) {
        status.setText(message);
        recordButton.setText(R.string.record_start);
        recordButton.setEnabled(true);
    }

    @Override
    protected void onStop() {
        cancelCountdown();
        if (recording != null) {
            discardRecording = true;
            if (!finalizing) stopRecording();
        }
        super.onStop();
    }
}
