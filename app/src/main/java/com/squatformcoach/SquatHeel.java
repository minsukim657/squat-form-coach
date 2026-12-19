package com.squatformcoach;

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import java.util.List;

final class SquatHeel {
    private static final double MIN_VISIBILITY = 0.7;
    private static final double MAX_TOE_DRIFT = 0.15;
    private static final double MIN_HEEL_RISE = 0.20;
    private static final int REQUIRED_SAMPLES = 3;

    enum Status { REVIEW, NO_SIGNAL, BOTTOM_NO_SIGNAL, LANDMARK_SHIFT, UNREADABLE }

    record Result(Status status, long evidenceMs, long baselineMs) {}
    private record Foot(double heelY, double toeX, double toeY, double length) {}

    static Result assess(List<PoseVideoAnalyzer.Frame> frames, SquatRepetitions.Repetition rep) {
        Result primary = assessSide(frames, rep, rep.side());
        if (primary.status() != Status.UNREADABLE) return primary;
        Result alternate = assessSide(frames, rep, 1 - rep.side());
        if (alternate.status() != Status.UNREADABLE) return alternate;
        Result local = assessBottom(frames, rep, rep.side());
        if (local.status() != Status.UNREADABLE) return local;
        return assessBottom(frames, rep, 1 - rep.side());
    }

    private static Result assessBottom(List<PoseVideoAnalyzer.Frame> frames,
            SquatRepetitions.Repetition rep, int side) {
        var standing = new java.util.ArrayList<Double>();
        var bottom = new java.util.ArrayList<Double>();
        long baselineMs = -1;
        long evidenceMs = -1;
        for (var frame : frames) {
            long time = frame.timeMs();
            if (time < rep.startMs() - 400) continue;
            if (time > rep.bottomMs() + 200) break;
            Foot foot = foot(frame, side, 0.5);
            if (foot == null) continue;
            // The relative height cancels vertical movement shared by both landmarks.
            double relativeHeight = (foot.heelY - foot.toeY) / foot.length;
            if (time <= rep.startMs() && SquatRepetitions.isStanding(frame, side)) {
                standing.add(relativeHeight);
                baselineMs = time;
            } else if (Math.abs(time - rep.bottomMs()) <= 200) {
                bottom.add(relativeHeight);
                if (evidenceMs < 0 || Math.abs(time - rep.bottomMs())
                        < Math.abs(evidenceMs - rep.bottomMs())) evidenceMs = time;
            }
        }
        if (standing.size() < 3 || bottom.size() < 3) {
            return new Result(Status.UNREADABLE, -1, baselineMs);
        }
        standing.sort(Double::compare);
        bottom.sort(Double::compare);
        double rise = standing.get(standing.size() / 2) - bottom.get(bottom.size() / 2);
        // Relative foot tilt alone can change while the heel remains on the floor.
        if (rise >= 0.25) return new Result(Status.LANDMARK_SHIFT, evidenceMs, baselineMs);
        if (Math.abs(rise) <= 0.10) {
            return new Result(Status.BOTTOM_NO_SIGNAL, evidenceMs, baselineMs);
        }
        return new Result(Status.UNREADABLE, -1, baselineMs);
    }

    private static Result assessSide(List<PoseVideoAnalyzer.Frame> frames,
            SquatRepetitions.Repetition rep, int side) {
        Foot baseline = null;
        long baselineMs = -1;
        int consecutive = 0;
        int usable = 0;
        int total = 0;
        boolean bottomReadable = false;
        long candidateMs = -1;
        for (var frame : frames) {
            long time = frame.timeMs();
            if (time < rep.startMs() - 200) continue;
            if (time > rep.endMs()) break;
            Foot foot = foot(frame, side, MIN_VISIBILITY);
            if (time <= rep.startMs() && foot != null
                    && SquatRepetitions.isStanding(frame, side)) {
                baseline = foot;
                baselineMs = time;
            }
            if (time <= rep.startMs()) continue;
            total++;
            if (baseline == null) break;
            if (foot == null || Math.hypot(foot.toeX - baseline.toeX,
                    foot.toeY - baseline.toeY) > baseline.length * MAX_TOE_DRIFT) {
                consecutive = 0;
                continue;
            }
            usable++;
            if (Math.abs(time - rep.bottomMs()) <= 100) bottomReadable = true;
            double rise = (baseline.heelY - baseline.toeY) - (foot.heelY - foot.toeY);
            double heelRise = baseline.heelY - foot.heelY;
            if (rise < baseline.length * MIN_HEEL_RISE
                    || heelRise < baseline.length * MIN_HEEL_RISE) {
                consecutive = 0;
                continue;
            }
            if (consecutive == 0) candidateMs = time;
            if (++consecutive == REQUIRED_SAMPLES) return new Result(Status.REVIEW, candidateMs, baselineMs);
        }
        boolean enough = usable >= REQUIRED_SAMPLES && usable * 4 >= total * 3 && bottomReadable;
        return new Result(enough ? Status.NO_SIGNAL : Status.UNREADABLE, -1, baselineMs);
    }

    private static Foot foot(PoseVideoAnalyzer.Frame frame, int side, double minVisibility) {
        var points = frame.landmarks();
        if (points.size() <= 31 + side) return null;
        var heel = points.get(29 + side);
        var toe = points.get(31 + side);
        if (!visible(heel, minVisibility) || !visible(toe, minVisibility)) return null;
        double toeX = toe.x() * frame.width();
        double toeY = toe.y() * frame.height();
        double heelY = heel.y() * frame.height();
        double length = Math.hypot(heel.x() * frame.width() - toeX, heelY - toeY);
        if (length < 0.025 * frame.height()) return null;
        return new Foot(heelY, toeX, toeY, length);
    }

    private static boolean visible(NormalizedLandmark point, double minVisibility) {
        return point.visibility().orElse(0f) >= minVisibility
                && point.x() > 0 && point.x() < 1 && point.y() > 0 && point.y() < 1;
    }
}
