package com.squatformcoach;

import java.util.ArrayList;
import java.util.List;

final class SquatRepetitions {
    // Motion segmentation thresholds, independent of the depth feedback criterion.
    private static final double STANDING_ANGLE = 155;
    private static final double BENT_ANGLE = 125;
    private static final float MIN_VISIBILITY = 0.5f;

    record Repetition(long startMs, long bottomMs, long endMs, int side) {}

    static List<Repetition> find(List<PoseVideoAnalyzer.Frame> frames) {
        List<Repetition> repetitions = new ArrayList<>();
        long standingMs = -1;
        long bottomMs = -1;
        double minimumAngle = 180;
        int side = -1;
        for (var frame : frames) {
            double left = angle(frame, 0);
            double right = angle(frame, 1);
            if (side < 0) side = Double.isFinite(left) ? 0 : 1;
            double angle = side == 0 ? left : right;
            if (!Double.isFinite(angle)) {
                standingMs = -1;
                bottomMs = -1;
                minimumAngle = 180;
                side = -1;
                continue;
            }
            if (angle >= STANDING_ANGLE) {
                if (bottomMs >= 0) {
                    repetitions.add(new Repetition(standingMs, bottomMs, frame.timeMs(), side));
                }
                standingMs = frame.timeMs();
                bottomMs = -1;
                minimumAngle = 180;
                side = -1;
            } else if (standingMs >= 0 && angle <= BENT_ANGLE && angle < minimumAngle) {
                minimumAngle = angle;
                bottomMs = frame.timeMs();
            }
        }
        return repetitions;
    }

    static boolean isStanding(PoseVideoAnalyzer.Frame frame, int side) {
        return angle(frame, side) >= STANDING_ANGLE;
    }

    private static double angle(PoseVideoAnalyzer.Frame frame, int side) {
        var points = frame.landmarks();
        if (points.size() < 29) return Double.NaN;
        var hip = points.get(23 + side);
        var knee = points.get(25 + side);
        var ankle = points.get(27 + side);
        for (var point : new com.google.mediapipe.tasks.components.containers.NormalizedLandmark[]{
                hip, knee, ankle}) {
            if (point.visibility().orElse(0f) < MIN_VISIBILITY
                    || point.x() < 0 || point.x() > 1 || point.y() < 0 || point.y() > 1) {
                return Double.NaN;
            }
        }
        double ax = (hip.x() - knee.x()) * frame.width();
        double ay = (hip.y() - knee.y()) * frame.height();
        double bx = (ankle.x() - knee.x()) * frame.width();
        double by = (ankle.y() - knee.y()) * frame.height();
        double lengths = Math.hypot(ax, ay) * Math.hypot(bx, by);
        if (lengths <= 0) return Double.NaN;
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, (ax * bx + ay * by) / lengths))));
    }
}
