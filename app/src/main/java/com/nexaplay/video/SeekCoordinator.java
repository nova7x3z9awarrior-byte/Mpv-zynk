package com.nexaplay.video;

/**
 * Coordinates interactive seek requests, suppresses redundant SeekBar release seeks,
 * throttles & coalesces rapid consecutive seeks, and filters stale libmpv time-pos ticks.
 */
final class SeekCoordinator {
    static final long SEEK_COOLDOWN_MS = 85L;
    static final long STALE_GUARD_MS = 220L;
    static final long CONVERGENCE_TOLERANCE_MS = 1500L;

    static final class SeekAction {
        final boolean dispatchNow;
        final long targetMs;
        final long scheduleFlushDelayMs;

        SeekAction(boolean dispatchNow, long targetMs, long scheduleFlushDelayMs) {
            this.dispatchNow = dispatchNow;
            this.targetMs = targetMs;
            this.scheduleFlushDelayMs = scheduleFlushDelayMs;
        }
    }

    private long lastDispatchedAtMs = -10_000L;
    private long lastDispatchedTargetMs = -1L;
    private long pendingTargetMs = -1L;
    private long expectedTargetMs = -1L;
    private long ignoreStaleUntilMs = 0L;
    private boolean hasScheduledFlush = false;

    synchronized void reset() {
        lastDispatchedAtMs = -10_000L;
        lastDispatchedTargetMs = -1L;
        pendingTargetMs = -1L;
        expectedTargetMs = -1L;
        ignoreStaleUntilMs = 0L;
        hasScheduledFlush = false;
    }

    static long clampTarget(long rawTargetMs, long totalLengthMs) {
        long t = Math.max(0L, rawTargetMs);
        return totalLengthMs > 0L ? Math.min(totalLengthMs, t) : t;
    }

    synchronized SeekAction requestSeek(long rawTargetMs, long totalLengthMs, long nowMs, boolean fromRelease) {
        long target = clampTarget(rawTargetMs, totalLengthMs);
        expectedTargetMs = target;
        ignoreStaleUntilMs = nowMs + STALE_GUARD_MS;

        // Avoid firing a duplicate seek when SeekBar tap triggers onProgressChanged and
        // immediately triggers onStopTrackingTouch with the same position.
        if (fromRelease
                && pendingTargetMs < 0L
                && lastDispatchedTargetMs >= 0L
                && Math.abs(target - lastDispatchedTargetMs) <= 250L
                && (nowMs - lastDispatchedAtMs) < SEEK_COOLDOWN_MS) {
            return new SeekAction(false, target, 0L);
        }

        long elapsed = nowMs - lastDispatchedAtMs;
        if (elapsed >= SEEK_COOLDOWN_MS) {
            lastDispatchedAtMs = nowMs;
            lastDispatchedTargetMs = target;
            pendingTargetMs = -1L;
            hasScheduledFlush = false;
            return new SeekAction(true, target, 0L);
        }

        pendingTargetMs = target;
        if (!hasScheduledFlush) {
            hasScheduledFlush = true;
            long delay = Math.max(16L, SEEK_COOLDOWN_MS - elapsed);
            return new SeekAction(false, target, delay);
        }
        return new SeekAction(false, target, 0L);
    }

    synchronized SeekAction popPendingFlush(long nowMs) {
        hasScheduledFlush = false;
        if (pendingTargetMs < 0L) {
            return new SeekAction(false, -1L, 0L);
        }
        long target = pendingTargetMs;
        pendingTargetMs = -1L;
        if (lastDispatchedTargetMs >= 0L
                && Math.abs(target - lastDispatchedTargetMs) <= 150L
                && (nowMs - lastDispatchedAtMs) < SEEK_COOLDOWN_MS) {
            return new SeekAction(false, target, 0L);
        }
        lastDispatchedAtMs = nowMs;
        lastDispatchedTargetMs = target;
        expectedTargetMs = target;
        ignoreStaleUntilMs = nowMs + STALE_GUARD_MS;
        return new SeekAction(true, target, 0L);
    }

    synchronized boolean shouldIgnoreTimeChanged(long reportedMs, long nowMs) {
        if (pendingTargetMs >= 0L) {
            return true;
        }
        if (nowMs < ignoreStaleUntilMs && expectedTargetMs >= 0L) {
            if (Math.abs(reportedMs - expectedTargetMs) <= CONVERGENCE_TOLERANCE_MS) {
                ignoreStaleUntilMs = 0L;
                expectedTargetMs = -1L;
                return false;
            }
            return true;
        }
        if (nowMs >= ignoreStaleUntilMs) {
            expectedTargetMs = -1L;
        }
        return false;
    }

    synchronized long getAnchorTime(long playerCurrentTimeMs, long nowMs) {
        if (pendingTargetMs >= 0L) return pendingTargetMs;
        if (expectedTargetMs >= 0L && nowMs < ignoreStaleUntilMs) return expectedTargetMs;
        return Math.max(0L, playerCurrentTimeMs);
    }
}
