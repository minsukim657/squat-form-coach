package com.squatformcoach;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.IntConsumer;

final class PoseVideoAnalyzer {
    static final int MAX_DURATION_MS = 60_000;
    private static final int SAMPLE_INTERVAL_MS = 100;
    private static final int MAX_IMAGE_EDGE = 640;

    record Frame(long timeMs, int width, int height, List<NormalizedLandmark> landmarks) {}
    record Result(List<Frame> frames, int decodedCount, int detectedCount,
                  Frame previewFrame, Bitmap preview) {}

    static final class VideoTooLongException extends IOException {}

    Result analyze(Context context, Uri uri, IntConsumer progress) throws IOException {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            long durationMs = metadata(retriever, MediaMetadataRetriever.METADATA_KEY_DURATION);
            // Allow a small muxing overhead for videos recorded at the 60-second camera limit.
            if (durationMs > MAX_DURATION_MS + 500) throw new VideoTooLongException();
            long endMs = Math.min(durationMs, MAX_DURATION_MS);
            var options = PoseLandmarker.PoseLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder()
                            .setModelAssetPath("pose_landmarker_lite.task").build())
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumPoses(1)
                    .build();
            try (PoseLandmarker landmarker = PoseLandmarker.createFromOptions(context, options)) {
                return sampleVideo(retriever, landmarker, endMs, progress);
            }
        } finally {
            retriever.release();
        }
    }

    private Result sampleVideo(MediaMetadataRetriever retriever, PoseLandmarker landmarker,
            long endMs, IntConsumer progress) throws IOException {
        int width = metadata(retriever, MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
        int height = metadata(retriever, MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
        String rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
        if ("90".equals(rotation) || "270".equals(rotation)) {
            int originalWidth = width;
            width = height;
            height = originalWidth;
        }
        float scale = Math.min(1f, (float) MAX_IMAGE_EDGE / Math.max(width, height));
        int scaledWidth = Math.max(1, Math.round(width * scale));
        int scaledHeight = Math.max(1, Math.round(height * scale));
        List<Frame> frames = new ArrayList<>();
        Frame previewFrame = null;
        Bitmap preview = null;
        int detectedCount = 0;
        int decodedCount = 0;
        int consecutiveDecodeFailures = 0;
        for (long timeMs = 0; timeMs < endMs; timeMs += SAMPLE_INTERVAL_MS) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            Bitmap bitmap = readFrame(retriever, timeMs, scaledWidth, scaledHeight);
            if (bitmap != null && bitmap.getConfig() != Bitmap.Config.ARGB_8888) {
                // Some device decoders return a pixel format that MediaPipe cannot ingest.
                Bitmap decoded = bitmap;
                try {
                    bitmap = decoded.copy(Bitmap.Config.ARGB_8888, false);
                } finally {
                    decoded.recycle();
                }
            }
            if (bitmap == null) {
                consecutiveDecodeFailures++;
                frames.add(new Frame(timeMs, scaledWidth, scaledHeight, Collections.emptyList()));
                if (consecutiveDecodeFailures >= 3) break;
            } else {
                decodedCount++;
                consecutiveDecodeFailures = 0;
                try (MPImage image = new BitmapImageBuilder(bitmap).build()) {
                    var poses = landmarker.detectForVideo(image, timeMs).landmarks();
                    List<NormalizedLandmark> points = poses.isEmpty()
                            ? Collections.emptyList()
                            : Collections.unmodifiableList(new ArrayList<>(poses.get(0)));
                    Frame frame = new Frame(timeMs, bitmap.getWidth(), bitmap.getHeight(), points);
                    frames.add(frame);
                    if (!points.isEmpty()) {
                        detectedCount++;
                        if (preview == null) {
                            preview = bitmap.copy(Bitmap.Config.ARGB_8888, true);
                            previewFrame = frame;
                        }
                    }
                } finally {
                    bitmap.recycle();
                }
            }
            if (frames.size() % 10 == 0) {
                progress.accept((int) Math.min(99, (timeMs + SAMPLE_INTERVAL_MS) * 100 / endMs));
            }
        }
        return new Result(Collections.unmodifiableList(frames), decodedCount, detectedCount,
                previewFrame, preview);
    }

    private Bitmap readFrame(MediaMetadataRetriever retriever, long timeMs,
            int width, int height) {
        if (Build.VERSION.SDK_INT >= 27) {
            return retriever.getScaledFrameAtTime(timeMs * 1_000,
                    MediaMetadataRetriever.OPTION_CLOSEST, width, height);
        }
        Bitmap fullSize = retriever.getFrameAtTime(timeMs * 1_000,
                MediaMetadataRetriever.OPTION_CLOSEST);
        if (fullSize == null) return null;
        Bitmap scaled = Bitmap.createScaledBitmap(fullSize, width, height, true);
        if (scaled != fullSize) fullSize.recycle();
        return scaled;
    }

    private int metadata(MediaMetadataRetriever retriever, int key) throws IOException {
        String value = retriever.extractMetadata(key);
        try {
            if (value != null && Integer.parseInt(value) > 0) return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            throw new IOException("Invalid video metadata", e);
        }
        throw new IOException("Missing video metadata");
    }
}
