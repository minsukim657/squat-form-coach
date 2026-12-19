package com.squatformcoach;

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import java.util.List;

final class SquatDepth {
    private static final double MARGIN_DEGREES = 5;
    private static final int NEIGHBORHOOD_MS = 100;

    enum Status { MEETS, HIGH, NEAR_PARALLEL, UNSTABLE, UNREADABLE }

    record Result(Status status, double angle) {}

    static Result assess(List<PoseVideoAnalyzer.Frame> frames, SquatRepetitions.Repetition rep) {
        double center = Double.NaN;
        double lowest = Double.POSITIVE_INFINITY;
        double highest = Double.NEGATIVE_INFINITY;
        int count = 0;
        for (var frame : frames) {
            long offset = frame.timeMs() - rep.bottomMs();
            if (Math.abs(offset) > NEIGHBORHOOD_MS) continue;
            double angle = thighAngle(frame, rep.side());
            if (!Double.isFinite(angle)) return new Result(Status.UNREADABLE, Double.NaN);
            if (offset == 0) center = angle;
            lowest = Math.min(lowest, angle);
            highest = Math.max(highest, angle);
            count++;
        }
        if (count < 3 || !Double.isFinite(center)) return new Result(Status.UNREADABLE, Double.NaN);
        if (lowest > MARGIN_DEGREES) return new Result(Status.HIGH, center);
        if (highest < -MARGIN_DEGREES) return new Result(Status.MEETS, center);
        if (lowest >= -MARGIN_DEGREES && highest <= MARGIN_DEGREES) {
            return new Result(Status.NEAR_PARALLEL, center);
        }
        return new Result(Status.UNSTABLE, center);
    }

    private static double thighAngle(PoseVideoAnalyzer.Frame frame, int side) {
        var points = frame.landmarks();
        if (points.size() <= 25 + side) return Double.NaN;
        var hip = points.get(23 + side);
        var knee = points.get(25 + side);
        if (!visible(hip) || !visible(knee)) return Double.NaN;
        double horizontal = Math.abs(knee.x() - hip.x()) * frame.width();
        double vertical = (knee.y() - hip.y()) * frame.height();
        if (Math.hypot(horizontal, vertical) < 0.05 * frame.height()) return Double.NaN;
        return Math.toDegrees(Math.atan2(vertical, horizontal));
    }

    private static boolean visible(NormalizedLandmark point) {
        return point.visibility().orElse(0f) >= 0.7f
                && point.x() > 0 && point.x() < 1 && point.y() > 0 && point.y() < 1;
    }
}
