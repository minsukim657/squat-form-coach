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
    private static final String LOCAL_URL = "http://127.0.0.1:8765";

    private static void settings(Activity activity, android.content.SharedPreferences preferences) {
        var fields = new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        var address = new EditText(activity);
        address.setHint(R.string.chat_server_address);
        address.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        address.setText(preferences.getString("url", ""));
        fields.addView(address);
        var code = new EditText(activity);
        code.setHint(R.string.chat_access_code);
        code.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code.setText(preferences.getString("code", ""));
        fields.addView(code);
        var dialog = new AlertDialog.Builder(activity).setTitle(R.string.chat_server_settings)
                .setView(fields).setNegativeButton(R.string.chat_close, null)
                .setPositiveButton(android.R.string.ok, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String value = address.getText().toString().trim();
            if (!value.isEmpty() && !value.matches("https://[a-zA-Z0-9-]+\\.onrender\\.com/?")) {
                address.setError(activity.getString(R.string.chat_server_address));
                return;
            }
            preferences.edit().putString("url", value.replaceFirst("/$", ""))
                    .putString("code", code.getText().toString().trim()).apply();
            dialog.dismiss();
        });
    }

    static void show(Activity activity, Executor executor, Uri source, long timeMs,
            byte[] savedImage, String context, String tempoAnswer, int repetitionNumber,
            String review) {
        LinearLayout content = new LinearLayout(activity);
        var preferences = activity.getSharedPreferences("chat_server", Activity.MODE_PRIVATE);
        content.setOrientation(LinearLayout.VERTICAL);
        float density = activity.getResources().getDisplayMetrics().density;
        int spacing = Math.round(16 * density);
        content.setPadding(spacing, spacing / 2, spacing, spacing / 2);
        TextView analysis = addMessage(activity, content,
                activity.getString(R.string.chat_app_review, repetitionNumber, review), false, spacing);
        var analysisLayout = (LinearLayout.LayoutParams) analysis.getLayoutParams();
        analysisLayout.width = LinearLayout.LayoutParams.MATCH_PARENT;
        analysisLayout.setMarginEnd(0);
        analysis.setLayoutParams(analysisLayout);
        TextView notice = new TextView(activity);
        notice.setText(activity.getString(R.string.chat_notice, timeMs / 1000.0));
        notice.setTextColor(activity.getColor(R.color.coach_muted));
        content.addView(notice);
        ImageView preview = new ImageView(activity);
        preview.setContentDescription(activity.getString(R.string.chat_image));
        preview.setAdjustViewBounds(true);
        preview.setMaxHeight((int) (180 * activity.getResources().getDisplayMetrics().density));
        content.addView(preview);
        LinearLayout dialogContent = new LinearLayout(activity);
        dialogContent.setOrientation(LinearLayout.VERTICAL);
        dialogContent.setBackgroundColor(activity.getColor(R.color.coach_background));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);
        dialogContent.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout composer = new LinearLayout(activity);
        composer.setGravity(android.view.Gravity.BOTTOM);
        composer.setPadding(spacing, spacing / 2, spacing, spacing);
        composer.setBackgroundColor(android.graphics.Color.WHITE);
        EditText input = new EditText(activity);
        input.setHint(R.string.chat_hint);
        input.setTextSize(15);
        input.setMaxLines(3);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = new Button(new android.view.ContextThemeWrapper(activity, R.style.CoachAction));
        send.setText(R.string.chat_send);
        var sendLayout = new LinearLayout.LayoutParams(-2, -2);
        sendLayout.setMarginStart(spacing / 2);
        composer.addView(send, sendLayout);
        dialogContent.addView(composer);

        var dialog = new android.app.Dialog(activity, android.R.style.Theme_Material_Light_NoActionBar);
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.setPadding(spacing, spacing / 2, spacing, spacing / 2);
        TextView title = new TextView(activity);
        title.setText(R.string.chat_title);
        title.setTextSize(19);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button configure = new Button(activity);
        configure.setText(R.string.chat_server_settings);
        configure.setOnClickListener(view -> settings(activity, preferences));
        header.addView(configure);
        Button close = new Button(activity);
        close.setText(R.string.chat_close);
        close.setOnClickListener(view -> dialog.dismiss());
        header.addView(close);
        dialogContent.addView(header, 0);
        dialog.setContentView(dialogContent);
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(-1, -1);
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        StringBuilder history = new StringBuilder();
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
                        if (isTempoCheck(question) || isTempoAndHeelCheck(question)) {
                            String measuredAnswer = isTempoCheck(question) ? tempoAnswer
                                    : tempoAnswer + "\n\n" + activity.getString(R.string.chat_heel_limit);
                            input.setText("");
                            addMessage(activity, content, question, true, spacing);
                            addMessage(activity, content, measuredAnswer, false, spacing);
                            String recent = history.substring(Math.max(0, history.length() - 1400));
                            history.setLength(0);
                            history.append(activity.getString(R.string.chat_turn, recent, question, measuredAnswer));
                            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                            return;
                        }
                        send.setEnabled(false);
                        String previous = history.toString();
                        String recent = previous.substring(Math.max(0, previous.length() - 1400));
                        String configured = preferences.getString("url", "");
                        String url = configured.isEmpty() ? LOCAL_URL : configured;
                        String code = configured.isEmpty() ? "" : preferences.getString("code", "");
                        input.setText("");
                        input.setEnabled(false);
                        TextView outgoing = addMessage(activity, content, question, true, spacing);
                        TextView incoming = addMessage(activity, content,
                                activity.getString(R.string.chat_thinking), false, spacing);
                        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                        executor.execute(() -> {
                            String answer = null;
                            try {
                                answer = request(url, code, question, context + "\n" + recent, image);
                            } catch (IOException | org.json.JSONException ignored) {
                                // Leave the question in the field so it can be retried.
                            }
                            String reply = answer;
                            activity.runOnUiThread(() -> {
                                if (!dialog.isShowing() || activity.isDestroyed()) return;
                                send.setEnabled(true);
                                input.setEnabled(true);
                                if (reply == null) {
                                    content.removeView(outgoing);
                                    content.removeView(incoming);
                                    input.setText(question);
                                    input.setError(activity.getString(configured.isEmpty()
                                            ? R.string.chat_error : R.string.chat_remote_error));
                                    return;
                                }
                                input.setText("");
                                incoming.setText(reply);
                                history.setLength(0);
                                history.append(activity.getString(R.string.chat_turn, recent, question, reply));
                                scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                            });
                        });
                    });
                });
            } catch (IOException | RuntimeException e) {
                activity.runOnUiThread(() -> {
                    if (dialog.isShowing()) addMessage(activity, content,
                            activity.getString(R.string.chat_frame_error), false, spacing);
                });
            }
        });
    }

    static boolean isTempoCheck(String question) {
        String normalized = question.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[?!.,]", "").trim();
        return normalized.matches("(is|was) (my |the )?descent (tempo|speed) (correct|okay|ok|appropriate)")
                || normalized.replaceAll("\\s+", "").matches(
                        "(내)?(하강|내려가는)(박자|속도|템포)(가|는)?(맞아(요)?|맞았나요|맞나요|괜찮아(요)?|괜찮(았)?나요|적절한가요|어땠어(요)?|어때(요)?)");
    }

    private static boolean isTempoAndHeelCheck(String question) {
        return question.replaceAll("[\\s?!.,]", "").matches(
                "(하강|내려가는)(박자|속도|템포)(랑|와|과)뒤꿈치(는|가)?(어때요?|어땠어요?|괜찮나요)");
    }

    private static TextView addMessage(Activity activity, LinearLayout thread, String message,
            boolean outgoing, int spacing) {
        TextView bubble = new TextView(activity);
        bubble.setText(message);
        bubble.setTextSize(16);
        bubble.setTextColor(activity.getColor(outgoing ? android.R.color.white : R.color.coach_ink));
        bubble.setLineSpacing(spacing / 4f, 1);
        bubble.setPadding(spacing, spacing * 3 / 4, spacing, spacing * 3 / 4);
        var background = new android.graphics.drawable.GradientDrawable();
        background.setColor(activity.getColor(outgoing ? R.color.coach_green : android.R.color.white));
        background.setCornerRadius(spacing);
        bubble.setBackground(background);
        var layout = new LinearLayout.LayoutParams(-2, -2);
        layout.gravity = outgoing ? android.view.Gravity.END : android.view.Gravity.START;
        layout.topMargin = spacing / 2;
        if (outgoing) layout.setMarginStart(spacing * 2);
        else layout.setMarginEnd(spacing / 2);
        thread.addView(bubble, layout);
        return bubble;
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

    private static String request(String url, String code, String question, String context, String image)
            throws IOException, org.json.JSONException {
        byte[] payload = new JSONObject().put("question", question).put("context", context)
                .put("image", image).toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = (HttpURLConnection) new URL(url + "/chat").openConnection();
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(105000);
            connection.setInstanceFollowRedirects(false);
            if (!code.isEmpty()) connection.setRequestProperty("Authorization", "Bearer " + code);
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
