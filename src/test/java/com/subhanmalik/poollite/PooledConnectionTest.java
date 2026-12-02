package com.subhanmalik.poollite;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.subhanmalik.poollite.FakeConnections.Fake;
import com.subhanmalik.poollite.FakeConnections.RecordingFactory;
import java.sql.Connection;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class PooledConnectionTest {

    private static PoolLiteDataSource pool(RecordingFactory factory) {
        return new PoolLiteDataSource(factory, PoolConfig.builder()
                .maxPoolSize(2).minIdle(0).housekeeperIntervalMillis(1_000).build());
    }

    @Test
    void delegatesCallsToPhysicalConnection() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory)) {
            try (Connection c = pool.getConnection()) {
                assertTrue(c.isValid(1));
                assertFalse(c.isClosed());
            }
        }
    }

    @Test
    void unwrapReachesPhysicalConnection() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory)) {
            try (Connection c = pool.getConnection()) {
                assertSame(factory.created.get(0).connection, c.unwrap(Connection.class));
                assertTrue(c.isWrapperFor(Connection.class));
                assertTrue(c.isWrapperFor(PooledConnection.class));
            }
        }
    }

    @Test
    void isClosedReflectsReturnAndPhysicalClose() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory)) {
            Connection c = pool.getConnection();
            assertFalse(c.isClosed());
            c.close();
            assertTrue(c.isClosed());
        }
    }

    @Test
    void closeAfterPoolShutdownDoesNotThrow() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        PoolLiteDataSource pool = pool(factory);
        Connection c = pool.getConnection();
        Fake fake = factory.created.get(0);
        pool.close();
        c.close(); // returning to a closed pool must destroy, not throw
        assertTrue(fake.closed.get());
    }
}
