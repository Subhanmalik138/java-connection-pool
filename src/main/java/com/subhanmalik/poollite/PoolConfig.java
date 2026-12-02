package com.subhanmalik.poollite;

import java.util.Objects;

/**
 * Immutable configuration for {@link PoolLiteDataSource}.
 *
 * <p>Use {@link #builder()} and keep the defaults unless a workload says
 * otherwise: a pool of 10 with a 30-second wait and 30-minute lifetimes is a
 * sane starting point for most small services.</p>
 */
public final class PoolConfig {

    private final int maxPoolSize;
    private final int minIdle;
    private final long maxWaitMillis;
    private final int validationTimeoutSeconds;
    private final String validationQuery;
    private final long maxLifetimeMillis;
    private final long idleTimeoutMillis;
    private final long leakDetectionThresholdMillis;
    private final long housekeeperIntervalMillis;

    private PoolConfig(Builder b) {
        this.maxPoolSize = b.maxPoolSize;
        this.minIdle = b.minIdle;
        this.maxWaitMillis = b.maxWaitMillis;
        this.validationTimeoutSeconds = b.validationTimeoutSeconds;
        this.validationQuery = b.validationQuery;
        this.maxLifetimeMillis = b.maxLifetimeMillis;
        this.idleTimeoutMillis = b.idleTimeoutMillis;
        this.leakDetectionThresholdMillis = b.leakDetectionThresholdMillis;
        this.housekeeperIntervalMillis = b.housekeeperIntervalMillis;
    }

    public static Builder builder() {
        return new Builder();
    }

    public int maxPoolSize() {
        return maxPoolSize;
    }

    public int minIdle() {
        return minIdle;
    }

    public long maxWaitMillis() {
        return maxWaitMillis;
    }

    public int validationTimeoutSeconds() {
        return validationTimeoutSeconds;
    }

    /** Optional SQL run to prove a connection is alive, e.g. {@code SELECT 1}. Null means use {@code Connection.isValid}. */
    public String validationQuery() {
        return validationQuery;
    }

    public long maxLifetimeMillis() {
        return maxLifetimeMillis;
    }

    public long idleTimeoutMillis() {
        return idleTimeoutMillis;
    }

    /** 0 disables leak detection; otherwise connections held longer than this are reported. */
    public long leakDetectionThresholdMillis() {
        return leakDetectionThresholdMillis;
    }

    public long housekeeperIntervalMillis() {
        return housekeeperIntervalMillis;
    }

    public static final class Builder {
        private int maxPoolSize = 10;
        private int minIdle = 2;
        private long maxWaitMillis = 30_000;
        private int validationTimeoutSeconds = 5;
        private String validationQuery;
        private long maxLifetimeMillis = 30 * 60 * 1000;
        private long idleTimeoutMillis = 10 * 60 * 1000;
        private long leakDetectionThresholdMillis;
        private long housekeeperIntervalMillis = 30_000;

        public Builder maxPoolSize(int maxPoolSize) {
            this.maxPoolSize = maxPoolSize;
            return this;
        }

        public Builder minIdle(int minIdle) {
            this.minIdle = minIdle;
            return this;
        }

        public Builder maxWaitMillis(long maxWaitMillis) {
            this.maxWaitMillis = maxWaitMillis;
            return this;
        }

        public Builder validationTimeoutSeconds(int validationTimeoutSeconds) {
            this.validationTimeoutSeconds = validationTimeoutSeconds;
            return this;
        }

        public Builder validationQuery(String validationQuery) {
            this.validationQuery = validationQuery;
            return this;
        }

        public Builder maxLifetimeMillis(long maxLifetimeMillis) {
            this.maxLifetimeMillis = maxLifetimeMillis;
            return this;
        }

        public Builder idleTimeoutMillis(long idleTimeoutMillis) {
            this.idleTimeoutMillis = idleTimeoutMillis;
            return this;
        }

        public Builder leakDetectionThresholdMillis(long leakDetectionThresholdMillis) {
            this.leakDetectionThresholdMillis = leakDetectionThresholdMillis;
            return this;
        }

        public Builder housekeeperIntervalMillis(long housekeeperIntervalMillis) {
            this.housekeeperIntervalMillis = housekeeperIntervalMillis;
            return this;
        }

        public PoolConfig build() {
            if (maxPoolSize < 1) {
                throw new IllegalArgumentException("maxPoolSize must be >= 1, was " + maxPoolSize);
            }
            if (minIdle < 0 || minIdle > maxPoolSize) {
                throw new IllegalArgumentException(
                        "minIdle must be between 0 and maxPoolSize, was " + minIdle);
            }
            if (maxWaitMillis < 0) {
                throw new IllegalArgumentException("maxWaitMillis must be >= 0, was " + maxWaitMillis);
            }
            if (validationTimeoutSeconds < 0) {
                throw new IllegalArgumentException(
                        "validationTimeoutSeconds must be >= 0, was " + validationTimeoutSeconds);
            }
            if (maxLifetimeMillis < 0) {
                throw new IllegalArgumentException("maxLifetimeMillis must be >= 0, was " + maxLifetimeMillis);
            }
            if (idleTimeoutMillis < 0) {
                throw new IllegalArgumentException("idleTimeoutMillis must be >= 0, was " + idleTimeoutMillis);
            }
            if (leakDetectionThresholdMillis < 0) {
                throw new IllegalArgumentException(
                        "leakDetectionThresholdMillis must be >= 0, was " + leakDetectionThresholdMillis);
            }
            if (housekeeperIntervalMillis <= 0) {
                throw new IllegalArgumentException(
                        "housekeeperIntervalMillis must be > 0, was " + housekeeperIntervalMillis);
            }
            if (validationQuery != null && validationQuery.isBlank()) {
                throw new IllegalArgumentException("validationQuery must not be blank");
            }
            return new PoolConfig(this);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PoolConfig other)) {
            return false;
        }
        return maxPoolSize == other.maxPoolSize
                && minIdle == other.minIdle
                && maxWaitMillis == other.maxWaitMillis
                && validationTimeoutSeconds == other.validationTimeoutSeconds
                && Objects.equals(validationQuery, other.validationQuery)
                && maxLifetimeMillis == other.maxLifetimeMillis
                && idleTimeoutMillis == other.idleTimeoutMillis
                && leakDetectionThresholdMillis == other.leakDetectionThresholdMillis
                && housekeeperIntervalMillis == other.housekeeperIntervalMillis;
    }

    @Override
    public int hashCode() {
        return Objects.hash(maxPoolSize, minIdle, maxWaitMillis, validationTimeoutSeconds,
                validationQuery, maxLifetimeMillis, idleTimeoutMillis,
                leakDetectionThresholdMillis, housekeeperIntervalMillis);
    }

    @Override
    public String toString() {
        return "PoolConfig{maxPoolSize=" + maxPoolSize
                + ", minIdle=" + minIdle
                + ", maxWaitMillis=" + maxWaitMillis
                + ", validationTimeoutSeconds=" + validationTimeoutSeconds
                + ", validationQuery=" + validationQuery
                + ", maxLifetimeMillis=" + maxLifetimeMillis
                + ", idleTimeoutMillis=" + idleTimeoutMillis
                + ", leakDetectionThresholdMillis=" + leakDetectionThresholdMillis
                + ", housekeeperIntervalMillis=" + housekeeperIntervalMillis + '}';
    }
}
