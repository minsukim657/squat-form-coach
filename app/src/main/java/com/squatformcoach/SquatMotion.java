package com.squatformcoach;

import java.util.ArrayList;
import java.util.List;

final class SquatMotion {
    static final double LEAN_THRESHOLD = 8;
    static final double MIN_TEMPO_DIFFERENCE = 0.3;

    record Ascent(double change, long timeMs) {}
    record Sample(int number, SquatDepth.Status depth, double descent, Ascent ascent) {}
    record Guidance(Sample target, Sample reference, boolean lean) {}

    static Guidance guidance(List<Sample> samples, double typical, int shallowestRep) {
        Sample target = null;
        for (Sample sample : samples) {
            if (sample.number() == shallowestRep && sample.depth() == SquatDepth.Status.HIGH) {
                target = sample;
                break;
            }
        }
        boolean lean = target == null;
        if (lean) {
            for (Sample sample : samples) {
                if (sample.ascent() != null && sample.ascent().change() >= LEAN_THRESHOLD
                        && (target == null || sample.ascent().change() > target.ascent().change())) {
                    target = sample;
                }
            }
        }
        if (target == null) return null;
        Sample reference = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (Sample sample : samples) {
            if (sample.number() == target.number() || sample.ascent() == null
                    || sample.ascent().change() >= LEAN_THRESHOLD
                    || (sample.depth() != SquatDepth.Status.MEETS
                    && sample.depth() != SquatDepth.Status.NEAR_PARALLEL)) continue;
            double distance = Math.abs(sample.descent() - typical);
            if (distance <= bestDistance) {
                reference = sample;
                bestDistance = distance;
            }
        }
        return reference == null ? null : new Guidance(target, reference, lean);
    }
    private record Pose(long timeMs, double lean, double hipY, double torsoLength) {}

    static double descentSeconds(List<PoseVideoAnalyzer.Frame> frames,
            SquatRepetitions.Repetition repetition, long previousEndMs) {
        long start = repetition.startMs();
        long earliest = Math.max(previousEndMs, start - 800);
        PoseVideoAnalyzer.Frame previous = null;
        long onset = start;
        int consecutive = 0;
        // Walk backward from the standing threshold through the contiguous descent.
        for (int i = frames.size() - 1; i >= 0; i--) {
            var frame = frames.get(i);
            if (frame.timeMs() > start) continue;
            if (frame.timeMs() < earliest) break;
            if (previous != null) {
                double bend = SquatRepetitions.angle(frame, repetition.side())
                        - SquatRepetitions.angle(previous, repetition.side());
                if (previous.timeMs() - frame.timeMs() != 100 || !(bend >= 2)) break;
                consecutive++;
                onset = frame.timeMs();
            }
            previous = frame;
        }
        return (repetition.bottomMs() - (consecutive >= 2 ? onset : start)) / 1000.0;
    }

    static Ascent ascent(List<PoseVideoAnalyzer.Frame> frames, SquatRepetitions.Repetition rep) {
        List<Pose> bottom = new ArrayList<>();
        List<Pose> early = new ArrayList<>();
        for (var frame : frames) {
            long offset = frame.timeMs() - rep.bottomMs();
            if (offset < -100) continue;
            if (offset > 600 || frame.timeMs() >= rep.endMs()) break;
            Pose pose = pose(frame, rep.side());
            if (pose == null) continue;
            if (Math.abs(offset) <= 100) bottom.add(pose);
            else early.add(pose);
        }
        if (bottom.size() < 2) return null;
        double baselineLean = median(bottom.stream().mapToDouble(Pose::lean).sorted().toArray());
        double baselineHip = median(bottom.stream().mapToDouble(Pose::hipY).sorted().toArray());
        double torso = median(bottom.stream().mapToDouble(Pose::torsoLength).sorted().toArray());
        Ascent strongest = null;
        for (int i = 1; i < early.size(); i++) {
            Pose first = early.get(i - 1);
            Pose second = early.get(i);
            if (second.timeMs() - first.timeMs() != 100
                    || baselineHip - first.hipY() < torso * 0.05
                    || baselineHip - second.hipY() < torso * 0.05) continue;
            double change = Math.min(first.lean(), second.lean()) - baselineLean;
            if (strongest == null || change > strongest.change()) {
                strongest = new Ascent(change, second.timeMs());
            }
        }
        return strongest;
    }

    static double median(double[] sorted) {
        int center = sorted.length / 2;
        return sorted.length % 2 == 0 ? (sorted[center - 1] + sorted[center]) / 2 : sorted[center];
    }

    private static Pose pose(PoseVideoAnalyzer.Frame frame, int side) {
        var points = frame.landmarks();
        if (points.size() <= 23 + side) return null;
        var shoulder = points.get(11 + side);
        var hip = points.get(23 + side);
        for (var point : List.of(shoulder, hip)) {
            if (!(point.visibility().orElse(0f) >= 0.7f
                    && point.x() > 0 && point.x() < 1 && point.y() > 0 && point.y() < 1)) return null;
        }
        double horizontal = Math.abs(shoulder.x() - hip.x()) * frame.width();
        double vertical = (hip.y() - shoulder.y()) * frame.height();
        double length = Math.hypot(horizontal, vertical);
        if (vertical <= 0 || length < frame.height() * 0.05) return null;
        return new Pose(frame.timeMs(), Math.toDegrees(Math.atan2(horizontal, vertical)),
                hip.y() * frame.height(), length);
    }
}
