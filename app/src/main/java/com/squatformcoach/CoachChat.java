package com.squatformcoach;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.text.InputFilter;
import android.util.Base64;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;
import org.json.JSONObject;

final class CoachChat {
    static void show(Activity activity, Executor executor, Uri source, long timeMs,
            byte[] savedImage, String context) {
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        float density = activity.getResources().getDisplayMetrics().density;
        int spacing = Math.round(16 * density);
        content.setPadding(spacing, spacing / 2, spacing, spacing / 2);
        TextView notice = new TextView(activity);
        notice.setText(activity.getString(R.string.chat_notice, timeMs / 1000.0));
        notice.setTextColor(activity.getColor(R.color.coach_muted));
        content.addView(notice);
        ImageView preview = new ImageView(activity);
        preview.setContentDescription(activity.getString(R.string.chat_image));
        preview.setAdjustViewBounds(true);
        preview.setMaxHeight((int) (180 * activity.getResources().getDisplayMetrics().density));
        content.addView(preview);
        TextView transcript = new TextView(activity);
        transcript.setTextSize(15);
        transcript.setTextColor(activity.getColor(R.color.coach_ink));
        transcript.setLineSpacing(spacing / 4f, 1);
        content.addView(transcript);
        EditText input = new EditText(activity);
        input.setHint(R.string.chat_hint);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        content.addView(input);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.chat_title)
                .setView(scroll).setNegativeButton(R.string.chat_close, null)
                .setPositiveButton(R.string.chat_send, null).show();
        Button send = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        send.setEnabled(false);
        executor.execute(() -> {
            try {
                Bitmap frame = savedImage == null ? readFrame(activity, source, timeMs)
                        : android.graphics.BitmapFactory.decodeByteArray(savedImage, 0, savedImage.length);
                if (frame == null) throw new IOException("Missing image");
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                if (!frame.compress(Bitmap.CompressFormat.JPEG, 75, bytes)) throw new IOException();
                String image = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
                activity.runOnUiThread(() -> {
                    if (!dialog.isShowing() || activity.isDestroyed()) return;
                    preview.setImageBitmap(frame);
                    send.setEnabled(true);
                    send.setOnClickListener(view -> {
                        String question = input.getText().toString().trim();
                        if (question.isEmpty()) return;
                        send.setEnabled(false);
                        String previous = transcript.getText().toString();
                        String recent = previous.substring(Math.max(0, previous.length() - 1400));
                        executor.execute(() -> {
                            String answer = null;
                            try {
                                answer = request(question, context + "\n" + recent, image);
                            } catch (IOException | org.json.JSONException ignored) {
                                // Leave the question in the field so it can be retried.
                            }
                            String reply = answer;
                            activity.runOnUiThread(() -> {
                                if (!dialog.isShowing() || activity.isDestroyed()) return;
                                send.setEnabled(true);
                                if (reply == null) {
                                    input.setError(activity.getString(R.string.chat_error));
                                    return;
                                }
                                input.setText("");
                                transcript.setText(activity.getString(R.string.chat_turn, recent, question, reply));
                                scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                            });
                        });
                    });
                });
            } catch (IOException | RuntimeException e) {
                activity.runOnUiThread(() -> {
                    if (dialog.isShowing()) transcript.setText(R.string.chat_frame_error);
                });
            }
        });
    }

    static Bitmap readFrame(Activity activity, Uri source, long timeMs) throws IOException {
        try (MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
            retriever.setDataSource(activity, source);
            Bitmap frame = retriever.getFrameAtTime(timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
            if (frame == null) throw new IOException();
            int longest = Math.max(frame.getWidth(), frame.getHeight());
            if (longest <= 640) return frame;
            Bitmap scaled = Bitmap.createScaledBitmap(frame, Math.max(1, 640 * frame.getWidth() / longest),
                    Math.max(1, 640 * frame.getHeight() / longest), true);
            frame.recycle();
            return scaled;
        }
    }

    private static String request(String question, String context, String image)
            throws IOException, org.json.JSONException {
        byte[] payload = new JSONObject().put("question", question).put("context", context)
                .put("image", image).toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:8765/chat").openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(45000);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(payload.length);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (var output = connection.getOutputStream()) {
                output.write(payload);
            }
            if (connection.getResponseCode() != 200) throw new IOException();
            try (var input = connection.getInputStream(); var bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
                return new JSONObject(bytes.toString("UTF-8")).getString("answer");
            }
        } finally {
            connection.disconnect();
        }
    }
}
