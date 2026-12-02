package com.subhanmalik.poollite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class PoolConfigTest {

    @Test
    void defaultsAreSane() {
        PoolConfig config = PoolConfig.builder().build();
        assertEquals(10, config.maxPoolSize());
        assertEquals(2, config.minIdle());
        assertEquals(30_000, config.maxWaitMillis());
        assertEquals(5, config.validationTimeoutSeconds());
        assertEquals(30 * 60 * 1000, config.maxLifetimeMillis());
        assertEquals(10 * 60 * 1000, config.idleTimeoutMillis());
        assertEquals(0, config.leakDetectionThresholdMillis());
    }

    @Test
    void rejectsMaxPoolSizeBelowOne() {
        assertThrows(IllegalArgumentException.class,
                () -> PoolConfig.builder().maxPoolSize(0).build());
    }

    @Test
    void rejectsMinIdleAboveMaxPoolSize() {
        assertThrows(IllegalArgumentException.class,
                () -> PoolConfig.builder().maxPoolSize(2).minIdle(3).build());
    }

    @Test
    void rejectsNegativeMaxWait() {
        assertThrows(IllegalArgumentException.class,
                () -> PoolConfig.builder().maxWaitMillis(-1).build());
    }

    @Test
    void rejectsBlankValidationQuery() {
        assertThrows(IllegalArgumentException.class,
                () -> PoolConfig.builder().validationQuery("   ").build());
    }

    @Test
    void rejectsNonPositiveHousekeeperInterval() {
        assertThrows(IllegalArgumentException.class,
                () -> PoolConfig.builder().housekeeperIntervalMillis(0).build());
    }
}
