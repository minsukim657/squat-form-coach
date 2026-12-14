package com.squatformcoach;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;
import java.io.File;

public final class MainActivity extends Activity {
    private static final int PICK_VIDEO = 1;
    private static final int RECORD_VIDEO = 2;
    private static final String VIDEO_URI = "videoUri";
    private static final String VIDEO_POSITION = "videoPosition";

    private VideoView video;
    private TextView error;
    private Uri selectedVideo;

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
        MediaController controls = new MediaController(this);
        controls.setAnchorView(video);
        video.setMediaController(controls);
        video.setOnErrorListener((player, what, extra) -> {
            selectedVideo = null;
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
        selectedVideo = uri;
        error.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);
        video.setOnPreparedListener(player -> video.seekTo(Math.max(1, positionMillis)));
        video.setVideoURI(uri);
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
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (selectedVideo != null) {
            outState.putString(VIDEO_URI, selectedVideo.toString());
            outState.putInt(VIDEO_POSITION, video.getCurrentPosition());
        }
    }
}
