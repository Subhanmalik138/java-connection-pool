package com.subhanmalik.poollite;

/**
 * An immutable snapshot of pool counters at one moment in time.
 * Counters are lifetime totals; {@code active}, {@code idle} and
 * {@code waiting} are point-in-time gauges.
 */
public record PoolStats(
        long connectionsCreated,
        long borrowCount,
        long returnCount,
        long waitTimeouts,
        long evicted,
        long leakedDetected,
        int active,
        int idle,
        int waiting) {

    @Override
    public String toString() {
        return "PoolStats{created=" + connectionsCreated
                + ", borrowed=" + borrowCount
                + ", returned=" + returnCount
                + ", waitTimeouts=" + waitTimeouts
                + ", evicted=" + evicted
                + ", leaks=" + leakedDetected
                + ", active=" + active
                + ", idle=" + idle
                + ", waiting=" + waiting + '}';
    }
}
