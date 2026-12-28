package com.goodcontent.timedexpeditions.visualharness;

import java.util.function.IntConsumer;

/** Bounded per-tick work over immutable scene inputs. */
final class VisualSceneBudget {
    private final int total;
    private int next;
    VisualSceneBudget(int total) {
        if (total < 0) throw new IllegalArgumentException("Negative visual work size");
        this.total = total;
    }
    boolean advance(int limit, IntConsumer action) {
        if (limit <= 0) throw new IllegalArgumentException("Missing visual work budget");
        int end = next + Math.min(limit, total - next);
        while (next < end) action.accept(next++);
        return next == total;
    }
    static boolean fitsHeight(int floor, int clearedHeight, int minBuild, int maxBuildExclusive) {
        return (long) floor - 4 >= minBuild && (long) floor + Math.max(8, clearedHeight) < maxBuildExclusive;
    }
}
