package com.squatformcoach;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class AnalysisHistory {
    // Change when the depth or heel criteria change.
    private static final int CRITERIA_VERSION = 5;
    private static final int TEMPO_VERSION = 2;
    private final SharedPreferences preferences;

    record Summary(String source, int total, int depthMet, int depthScored,
                   int heelReview, int heelScored, double tempoSpread, double lastDepth,
                   double lastDescent, double targetDescent, long lastBottomMs) {
        JSONObject encode() throws JSONException {
            JSONObject entry = new JSONObject().put("source", source).put("total", total)
                    .put("depthMet", depthMet).put("depthScored", depthScored)
                    .put("heelReview", heelReview).put("heelScored", heelScored)
                    .put("tempoVersion", TEMPO_VERSION);
            if (Double.isFinite(tempoSpread)) entry.put("tempoSpread", tempoSpread);
            if (Double.isFinite(lastDepth)) entry.put("lastDepth", lastDepth);
            if (Double.isFinite(lastDescent)) entry.put("lastDescent", lastDescent);
            if (Double.isFinite(targetDescent)) entry.put("targetDescent", targetDescent);
            if (lastBottomMs >= 0) entry.put("lastBottomMs", lastBottomMs);
            return entry;
        }

        static Summary decode(JSONObject object) throws JSONException {
            boolean matchingTempo = object.optInt("tempoVersion") == TEMPO_VERSION;
            return new Summary(object.getString("source"), object.getInt("total"),
                    object.getInt("depthMet"), object.getInt("depthScored"),
                    object.getInt("heelReview"), object.getInt("heelScored"),
                    matchingTempo ? object.optDouble("tempoSpread") : Double.NaN,
                    object.optDouble("lastDepth"),
                    matchingTempo ? object.optDouble("lastDescent") : Double.NaN,
                    matchingTempo ? object.optDouble("targetDescent") : Double.NaN,
                    object.optLong("lastBottomMs", -1));
        }
    }

    record Saved(Summary previous, Summary latest) {}

    AnalysisHistory(Context context) {
        preferences = context.getSharedPreferences(
                String.format(Locale.ROOT, "analysis_history_v%d", CRITERIA_VERSION),
                Context.MODE_PRIVATE);
    }

    Saved read() {
        try {
            JSONArray entries = new JSONArray(preferences.getString("entries", "[]"));
            Summary latest = entries.length() == 0 ? null : Summary.decode(entries.getJSONObject(0));
            Summary previous = entries.length() < 2 ? null : Summary.decode(entries.getJSONObject(1));
            return new Saved(previous, latest);
        } catch (JSONException ignored) {
            return new Saved(null, null);
        }
    }

    void save(Summary current, Saved entries) throws JSONException {
        Summary latest = entries.latest();
        Summary previous = latest;
        if (latest != null && latest.source().equals(current.source())) previous = entries.previous();
        JSONArray updated = new JSONArray().put(current.encode());
        if (previous != null && !previous.source().equals(current.source())) updated.put(previous.encode());
        preferences.edit().putString("entries", updated.toString()).apply();
    }
}
