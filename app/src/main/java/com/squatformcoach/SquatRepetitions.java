package com.squatformcoach;

import java.util.ArrayList;
import java.util.List;

final class SquatRepetitions {
    // Motion segmentation thresholds, independent of the depth feedback criterion.
    private static final double STANDING_ANGLE = 155;
    private static final double BENT_ANGLE = 125;
    private static final double MIN_BEND_FROM_STANDING = 12;
    private static final double STANDING_RETURN_MARGIN = 5;
    private static final double MIN_HIP_TRAVEL_PER_LEG_LENGTH = 0.03;
    private static final double MIN_HIP_RISE_PER_LEG_LENGTH = 0.07;
    private static final float MIN_VISIBILITY = 0.5f;
    private static final long MAX_TRACKING_GAP_MS = 300;

    record Repetition(long startMs, long bottomMs, long endMs, int side) {}

    static List<Repetition> find(List<PoseVideoAnalyzer.Frame> frames) {
        List<Repetition> repetitions = findCandidates(frames, false);
        for (Repetition shallow : findCandidates(frames, true)) {
            boolean overlaps = repetitions.stream().anyMatch(rep ->
                    shallow.bottomMs() >= rep.startMs() && shallow.bottomMs() <= rep.endMs()
                    || rep.bottomMs() >= shallow.startMs() && rep.bottomMs() <= shallow.endMs());
            if (!overlaps) repetitions.add(shallow);
        }
        repetitions.sort(java.util.Comparator.comparingLong(Repetition::bottomMs));
        return repetitions;
    }

    private static List<Repetition> findCandidates(List<PoseVideoAnalyzer.Frame> frames,
            boolean includeShallow) {
        List<Repetition> candidates = new ArrayList<>();
        collect(frames, 0, candidates, includeShallow);
        collect(frames, 1, candidates, includeShallow);
        candidates.sort(java.util.Comparator.comparingLong(Repetition::bottomMs));
        List<Repetition> repetitions = new ArrayList<>();
        for (Repetition candidate : candidates) {
            if (repetitions.isEmpty()) {
                repetitions.add(candidate);
                continue;
            }
            Repetition previous = repetitions.get(repetitions.size() - 1);
            if (candidate.bottomMs() > previous.endMs()
                    && previous.bottomMs() < candidate.startMs()) {
                repetitions.add(candidate);
            }
        }
        return repetitions;
    }

    private static void collect(List<PoseVideoAnalyzer.Frame> frames, int side,
            List<Repetition> repetitions, boolean includeShallow) {
        long standingMs = -1;
        long bottomMs = -1;
        long lastVisibleMs = -1;
        double standingAngle = Double.NaN;
        double minimumAngle = 180;
        double standingHipY = Double.NaN;
        double bottomHipY = Double.NaN;
        double standingLegLength = Double.NaN;
        for (var frame : frames) {
            double angle = angle(frame, side);
            if (!Double.isFinite(angle)) continue;
            if (lastVisibleMs >= 0 && frame.timeMs() - lastVisibleMs > MAX_TRACKING_GAP_MS) {
                standingMs = -1;
                standingAngle = Double.NaN;
                bottomMs = -1;
                minimumAngle = 180;
            }
            lastVisibleMs = frame.timeMs();
            double returnAngle = includeShallow && standingMs >= 0
                    ? Math.max(STANDING_ANGLE, standingAngle - STANDING_RETURN_MARGIN) : STANDING_ANGLE;
            if (angle >= returnAngle) {
                double hipY = hipY(frame, side);
                if (bottomMs >= 0) {
                    double minimumTravel = standingLegLength * MIN_HIP_TRAVEL_PER_LEG_LENGTH;
                    if (!includeShallow || (bottomHipY - standingHipY >= minimumTravel
                            && bottomHipY - hipY >= standingLegLength * MIN_HIP_RISE_PER_LEG_LENGTH)) {
                        repetitions.add(new Repetition(standingMs, bottomMs, frame.timeMs(), side));
                    }
                    standingAngle = angle;
                } else {
                    standingAngle = standingMs < 0 ? angle : Math.max(standingAngle, angle);
                }
                standingMs = frame.timeMs();
                if (includeShallow) {
                    standingHipY = hipY;
                    standingLegLength = legLength(frame, side);
                }
                bottomMs = -1;
                minimumAngle = 180;
            } else if (standingMs >= 0 && angle <= (includeShallow
                    ? standingAngle - MIN_BEND_FROM_STANDING : BENT_ANGLE) && angle < minimumAngle) {
                minimumAngle = angle;
                bottomMs = frame.timeMs();
                bottomHipY = hipY(frame, side);
            }
        }
    }

    private static double hipY(PoseVideoAnalyzer.Frame frame, int side) {
        return (double) frame.landmarks().get(23 + side).y() * frame.height();
    }

    private static double legLength(PoseVideoAnalyzer.Frame frame, int side) {
        var hip = frame.landmarks().get(23 + side);
        var knee = frame.landmarks().get(25 + side);
        var ankle = frame.landmarks().get(27 + side);
        return Math.hypot((hip.x() - knee.x()) * frame.width(),
                (hip.y() - knee.y()) * frame.height())
                + Math.hypot((knee.x() - ankle.x()) * frame.width(),
                        (knee.y() - ankle.y()) * frame.height());
    }

    static boolean isStanding(PoseVideoAnalyzer.Frame frame, int side) {
        return angle(frame, side) >= STANDING_ANGLE;
    }

    static double angle(PoseVideoAnalyzer.Frame frame, int side) {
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
