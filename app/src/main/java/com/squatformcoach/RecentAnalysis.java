package com.squatformcoach;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.AtomicFile;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import java.io.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

final class RecentAnalysis {
    private static final int VERSION = 1;
    private final File directory;
    private final File legacy;

    record Saved(Uri source, PoseVideoAnalyzer.Result result, Map<Long, byte[]> scenes) {}
    record Entry(File file, long savedAt, int detectedFrames) {}

    RecentAnalysis(Context context) {
        directory = new File(context.getFilesDir(), "analysis-library");
        legacy = new File(context.getFilesDir(), "recent-analysis.bin");
    }

    synchronized boolean exists() {
        File[] items = analysisFiles();
        return legacy.isFile() || (items != null && items.length > 0);
    }

    private File[] analysisFiles() {
        return directory.listFiles(item -> item.isFile() && item.getName().endsWith(".bin"));
    }

    synchronized java.util.List<Entry> entries() {
        var entries = new ArrayList<Entry>();
        File[] items = analysisFiles();
        if (items != null) {
            for (File item : items) addEntry(entries, item);
        }
        if (legacy.isFile()) addEntry(entries, legacy);
        entries.sort(java.util.Comparator.comparingLong(Entry::savedAt).reversed());
        return entries;
    }

    private void addEntry(ArrayList<Entry> entries, File item) {
        try (var input = new DataInputStream(new AtomicFile(item).openRead())) {
            if (input.readInt() != VERSION) return;
            input.readUTF(); // Source URI.
            input.readInt(); // Decoded frames.
            entries.add(new Entry(item, item.lastModified(), input.readInt()));
        } catch (IOException ignored) {
            // Other saved analyses are still available.
        }
    }

    synchronized void save(Uri source, PoseVideoAnalyzer.Result result, Map<Long, byte[]> scenes)
            throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Could not create analysis library");
        }
        var file = new AtomicFile(new File(directory, java.util.UUID.randomUUID() + ".bin"));
        FileOutputStream stream = file.startWrite();
        try {
            var out = new DataOutputStream(new BufferedOutputStream(stream));
            out.writeInt(VERSION);
            out.writeUTF(source.toString());
            out.writeInt(result.decodedCount());
            out.writeInt(result.detectedCount());
            out.writeLong(result.previewFrame().timeMs());
            out.writeInt(result.frames().size());
            for (var frame : result.frames()) {
                out.writeLong(frame.timeMs());
                out.writeInt(frame.width());
                out.writeInt(frame.height());
                out.writeInt(frame.landmarks().size());
                for (var point : frame.landmarks()) {
                    out.writeFloat(point.x());
                    out.writeFloat(point.y());
                    out.writeFloat(point.visibility().orElse(0f));
                }
            }
            writeBytes(out, jpeg(result.preview()));
            out.writeInt(scenes.size());
            for (var scene : scenes.entrySet()) {
                out.writeLong(scene.getKey());
                writeBytes(out, scene.getValue());
            }
            out.flush();
            file.finishWrite(stream);
        } catch (IOException | RuntimeException e) {
            file.failWrite(stream);
            throw e;
        }
    }

    synchronized Saved read(Entry entry) throws IOException {
        var file = new AtomicFile(entry.file());
        try (var in = new DataInputStream(new BufferedInputStream(file.openRead()))) {
            if (in.readInt() != VERSION) throw new IOException("Unsupported analysis version");
            Uri source = Uri.parse(in.readUTF());
            int decoded = in.readInt();
            int detected = in.readInt();
            long previewTime = in.readLong();
            int frameCount = checked(in.readInt(), 600);
            var frames = new ArrayList<PoseVideoAnalyzer.Frame>(frameCount);
            PoseVideoAnalyzer.Frame previewFrame = null;
            for (int i = 0; i < frameCount; i++) {
                long time = in.readLong();
                int width = in.readInt();
                int height = in.readInt();
                int count = checked(in.readInt(), 33);
                var points = new ArrayList<NormalizedLandmark>(count);
                for (int j = 0; j < count; j++) {
                    points.add(NormalizedLandmark.create(in.readFloat(), in.readFloat(), 0f,
                            Optional.of(in.readFloat()), Optional.empty()));
                }
                var frame = new PoseVideoAnalyzer.Frame(time, width, height, points);
                frames.add(frame);
                if (time == previewTime && count == 33) previewFrame = frame;
            }
            byte[] photo = readBytes(in);
            var options = new BitmapFactory.Options();
            options.inMutable = true;
            Bitmap preview = BitmapFactory.decodeByteArray(photo, 0, photo.length, options);
            if (previewFrame == null || preview == null) throw new IOException("Missing preview");
            var scenes = new HashMap<Long, byte[]>();
            int sceneCount = checked(in.readInt(), 600);
            for (int i = 0; i < sceneCount; i++) scenes.put(in.readLong(), readBytes(in));
            return new Saved(source, new PoseVideoAnalyzer.Result(frames, decoded, detected,
                    previewFrame, preview), scenes);
        }
    }

    static byte[] jpeg(Bitmap bitmap) throws IOException {
        var bytes = new ByteArrayOutputStream();
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 82, bytes)) throw new IOException("JPEG failed");
        return bytes.toByteArray();
    }

    private static void writeBytes(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static byte[] readBytes(DataInputStream in) throws IOException {
        byte[] bytes = new byte[checked(in.readInt(), 2_000_000)];
        in.readFully(bytes);
        return bytes;
    }

    private static int checked(int value, int max) throws IOException {
        if (value < 0 || value > max) throw new IOException("Invalid analysis data");
        return value;
    }
}
