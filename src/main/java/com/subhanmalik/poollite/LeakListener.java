package com.subhanmalik.poollite;

/**
 * Callback fired when a borrowed connection is held longer than
 * {@link PoolConfig#leakDetectionThresholdMillis()}. A leak usually means a
 * caller forgot {@code try (Connection c = pool.getConnection()) { ... }}.
 * The pool does not reclaim the connection — only the borrower can safely
 * finish with it — it just reports, once per borrow.
 */
@FunctionalInterface
public interface LeakListener {

    void onLeakDetected(PooledConnection connection, long heldMillis, StackTraceElement[] borrowStackTrace);

    /** A listener that writes leaks to stderr; handy while debugging. */
    static LeakListener logging() {
        return (connection, heldMillis, stackTrace) -> {
            System.err.println("[PoolLite] LEAK? connection held for " + heldMillis
                    + " ms (threshold exceeded). Borrowed at:");
            for (StackTraceElement frame : stackTrace) {
                System.err.println("\tat " + frame);
            }
        };
    }
}
