package com.squatformcoach;

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import java.util.List;

final class SquatHeel {
    private static final double MIN_VISIBILITY = 0.7;
    private static final double MAX_TOE_DRIFT = 0.15;
    private static final double MIN_HEEL_RISE = 0.20;
    private static final int REQUIRED_SAMPLES = 3;

    enum Status { REVIEW, NO_SIGNAL, UNREADABLE }

    record Result(Status status, long evidenceMs) {}
    private record Foot(double heelY, double toeX, double toeY, double length) {}

    static Result assess(List<PoseVideoAnalyzer.Frame> frames, SquatRepetitions.Repetition rep) {
        Foot baseline = null;
        int consecutive = 0;
        long candidateMs = -1;
        boolean unreadable = false;
        for (var frame : frames) {
            long time = frame.timeMs();
            if (time < rep.startMs()) continue;
            if (time > rep.endMs()) break;
            Foot foot = foot(frame, rep.side());
            if (time == rep.startMs()) baseline = foot;
            if (baseline == null) return new Result(Status.UNREADABLE, -1);
            if (foot == null || Math.hypot(foot.toeX - baseline.toeX,
                    foot.toeY - baseline.toeY) > baseline.length * MAX_TOE_DRIFT) {
                unreadable = true;
                consecutive = 0;
                continue;
            }
            double rise = (baseline.heelY - baseline.toeY) - (foot.heelY - foot.toeY);
            if (rise < baseline.length * MIN_HEEL_RISE) {
                consecutive = 0;
                continue;
            }
            if (consecutive == 0) candidateMs = time;
            if (++consecutive == REQUIRED_SAMPLES) return new Result(Status.REVIEW, candidateMs);
        }
        return new Result(unreadable ? Status.UNREADABLE : Status.NO_SIGNAL, -1);
    }

    private static Foot foot(PoseVideoAnalyzer.Frame frame, int side) {
        var points = frame.landmarks();
        if (points.size() <= 31 + side) return null;
        var heel = points.get(29 + side);
        var toe = points.get(31 + side);
        if (!visible(heel) || !visible(toe)) return null;
        double toeX = toe.x() * frame.width();
        double toeY = toe.y() * frame.height();
        double heelY = heel.y() * frame.height();
        double length = Math.hypot(heel.x() * frame.width() - toeX, heelY - toeY);
        if (length < 0.025 * frame.height()) return null;
        return new Foot(heelY, toeX, toeY, length);
    }

    private static boolean visible(NormalizedLandmark point) {
        return point.visibility().orElse(0f) >= MIN_VISIBILITY
                && point.x() > 0 && point.x() < 1 && point.y() > 0 && point.y() < 1;
    }
}
