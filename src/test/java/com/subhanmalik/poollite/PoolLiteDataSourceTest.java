package com.subhanmalik.poollite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.subhanmalik.poollite.FakeConnections.Fake;
import com.subhanmalik.poollite.FakeConnections.RecordingFactory;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class PoolLiteDataSourceTest {

    private static PoolConfig baseConfig() {
        return PoolConfig.builder()
                .maxPoolSize(3)
                .minIdle(0)
                .maxWaitMillis(2_000)
                .housekeeperIntervalMillis(50)
                .build();
    }

    private static PoolLiteDataSource pool(RecordingFactory factory, PoolConfig config) {
        return new PoolLiteDataSource(factory, config);
    }

    @Test
    void borrowReturnsWorkingConnection() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            try (Connection c = pool.getConnection()) {
                assertFalse(c.isClosed());
            }
            assertEquals(1, factory.created.size());
        }
    }

    @Test
    void returnedConnectionIsReused() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            Connection first;
            try (Connection c = pool.getConnection()) {
                first = ((PooledConnection) c).physical();
            }
            try (Connection c = pool.getConnection()) {
                assertSame(first, ((PooledConnection) c).physical(),
                        "the same physical connection should be handed out again");
            }
            assertEquals(1, factory.created.size());
        }
    }

    @Test
    void poolCapsAtMaxAndThirdBorrowTimesOut() throws SQLException {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(2).minIdle(0).maxWaitMillis(200).housekeeperIntervalMillis(50).build();
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, config)) {
            Connection a = pool.getConnection();
            Connection b = pool.getConnection();
            SQLException thrown = assertThrows(SQLException.class, pool::getConnection);
            assertTrue(thrown.getMessage().contains("Timed out"));
            assertEquals(1, pool.getStats().waitTimeouts());
            a.close();
            b.close();
        }
    }

    @Test
    void waiterGetsConnectionWhenOneIsReturned() throws Exception {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(1).minIdle(0).maxWaitMillis(5_000).housekeeperIntervalMillis(50).build();
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, config)) {
            Connection held = pool.getConnection();
            AtomicReference<Connection> received = new AtomicReference<>();
            CountDownLatch done = new CountDownLatch(1);
            new Thread(() -> {
                try {
                    received.set(pool.getConnection());
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                } finally {
                    done.countDown();
                }
            }).start();
            Thread.sleep(150);
            assertFalse(done.await(50, TimeUnit.MILLISECONDS), "waiter must block while pool is full");
            held.close();
            assertTrue(done.await(2, TimeUnit.SECONDS), "waiter must proceed once a connection is returned");
            assertEquals(held, received.get(), "the waiter should receive the returned connection");
            received.get().close();
        }
    }

    @Test
    void invalidIdleConnectionIsDiscarded() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            try (Connection c = pool.getConnection()) {
                factory.created.get(0).valid.set(false);
            }
            try (Connection c = pool.getConnection()) {
                assertEquals(2, factory.created.size(), "a dead connection must be replaced, not reused");
                assertFalse(c.isClosed());
            }
            assertEquals(1, factory.created.get(0).closeCount.get());
        }
    }

    @Test
    void physicallyClosedConnectionIsDestroyedOnReturn() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            PooledConnection pooled;
            try (Connection c = pool.getConnection()) {
                pooled = (PooledConnection) c;
                pooled.physical().close(); // simulate the database killing the socket
            }
            assertEquals(1, pool.getStats().evicted());
            try (Connection c = pool.getConnection()) {
                assertEquals(2, factory.created.size());
            }
        }
    }

    @Test
    void idleTimeoutEvictsIdleConnections() throws Exception {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(3).minIdle(0).maxWaitMillis(2_000)
                .idleTimeoutMillis(100).housekeeperIntervalMillis(50).build();
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, config)) {
            try (Connection c = pool.getConnection()) {
                // borrowed, then returned
            }
            assertTrue(waitFor(() -> pool.getStats().evicted() >= 1, 3_000),
                    "housekeeper should evict the idle connection, stats=" + pool.getStats());
            assertEquals(0, pool.getStats().idle());
            assertEquals(1, factory.created.get(0).closeCount.get());
        }
    }

    @Test
    void maxLifetimeExpiresConnections() throws SQLException {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(3).minIdle(0).maxWaitMillis(2_000)
                .maxLifetimeMillis(150).housekeeperIntervalMillis(50).build();
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, config)) {
            try (Connection c = pool.getConnection()) {
                // borrowed, then returned
            }
            Thread.sleep(300);
            try (Connection c = pool.getConnection()) {
                assertEquals(2, factory.created.size(),
                        "an over-lifetime connection must be replaced on next borrow");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    @Test
    void leakDetectionFiresOncePerBorrow() throws Exception {
        List<Long> leaks = new ArrayList<>();
        CountDownLatch fired = new CountDownLatch(1);
        LeakListener listener = (connection, heldMillis, stackTrace) -> {
            leaks.add(heldMillis);
            fired.countDown();
        };
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(3).minIdle(0).maxWaitMillis(2_000)
                .leakDetectionThresholdMillis(100).housekeeperIntervalMillis(50).build();
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = new PoolLiteDataSource(factory, config, listener)) {
            Connection leaked = pool.getConnection();
            assertTrue(fired.await(3, TimeUnit.SECONDS), "leak listener should fire while held");
            assertEquals(1, leaks.size());
            assertEquals(1, pool.getStats().leakedDetected());
            leaked.close();
        }
    }

    @Test
    void doubleCloseIsANoOp() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            Connection c = pool.getConnection();
            c.close();
            c.close();
            assertEquals(1, pool.getStats().returnCount());
            assertEquals(0, factory.created.get(0).closeCount.get(),
                    "returning to the pool must not close the physical connection");
            assertEquals(1, pool.getStats().idle(), "the connection stays pooled for reuse");
        }
        assertEquals(1, factory.created.get(0).closeCount.get(),
                "pool shutdown closes the pooled physical connection exactly once");
    }

    @Test
    void useAfterReturnThrows() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            Connection c = pool.getConnection();
            c.close();
            assertThrows(SQLException.class, c::createStatement);
            assertThrows(SQLException.class, () -> c.prepareStatement("SELECT 1"));
            assertTrue(c.isClosed());
        }
    }

    @Test
    void closePoolClosesIdleConnectionsAndRejectsNewBorrows() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        PoolLiteDataSource pool = pool(factory, baseConfig());
        try (Connection c = pool.getConnection()) {
            // borrowed, then returned
        }
        pool.close();
        assertTrue(pool.isClosed());
        assertEquals(1, factory.created.get(0).closeCount.get());
        assertThrows(SQLException.class, pool::getConnection);
    }

    @Test
    void factoryFailurePropagatesAndPoolRecovers() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        factory.failNext = true;
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            assertThrows(SQLException.class, pool::getConnection);
            try (Connection c = pool.getConnection()) {
                assertFalse(c.isClosed());
            }
            assertEquals(1, factory.created.size());
            assertEquals(1, pool.getStats().connectionsCreated());
        }
    }

    @Test
    void minIdleIsToppedUpByHousekeeper() throws Exception {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(5).minIdle(2).maxWaitMillis(2_000).housekeeperIntervalMillis(50).build();
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, config)) {
            assertTrue(waitFor(() -> pool.getStats().idle() == 2, 3_000),
                    "housekeeper should warm minIdle connections, stats=" + pool.getStats());
        }
    }

    @Test
    void validationQueryRunsBeforeReuse() throws SQLException {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(3).minIdle(0).maxWaitMillis(2_000)
                .validationQuery("SELECT 1").housekeeperIntervalMillis(50).build();
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, config)) {
            try (Connection c = pool.getConnection()) {
                // borrowed, then returned
            }
            Fake fake = factory.created.get(0);
            int before = fake.executeCount.get();
            try (Connection c = pool.getConnection()) {
                assertTrue(fake.executeCount.get() > before, "validation query must run on reuse");
            }
        }
    }

    @Test
    void getConnectionWithCredentialsIsUnsupported() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            assertThrows(SQLFeatureNotSupportedException.class,
                    () -> pool.getConnection("user", "password"));
        }
    }

    @Test
    void concurrentBorrowersNeverExceedMaxPoolSize() throws Exception {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(3).minIdle(0).maxWaitMillis(10_000).housekeeperIntervalMillis(50).build();
        AtomicInteger live = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        ConnectionFactory countingFactory = () -> {
            Fake fake = new Fake();
            live.incrementAndGet();
            peak.accumulateAndGet(live.get(), Math::max);
            return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                    PoolLiteDataSourceTest.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        if (method.getName().equals("close")) {
                            live.decrementAndGet();
                        }
                        return method.invoke(fake.connection, args);
                    });
        };
        try (PoolLiteDataSource pool = new PoolLiteDataSource(countingFactory, config)) {
            int threads = 12;
            int opsPerThread = 20;
            ExecutorService executor = Executors.newFixedThreadPool(threads);
            CountDownLatch done = new CountDownLatch(threads);
            for (int t = 0; t < threads; t++) {
                executor.submit(() -> {
                    try {
                        for (int i = 0; i < opsPerThread; i++) {
                            try (Connection c = pool.getConnection()) {
                                Thread.sleep(2);
                            }
                        }
                    } catch (SQLException | InterruptedException e) {
                        throw new RuntimeException(e);
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertTrue(done.await(30, TimeUnit.SECONDS));
            executor.shutdown();
            assertEquals(threads * opsPerThread, pool.getStats().borrowCount());
            assertEquals(threads * opsPerThread, pool.getStats().returnCount());
            assertTrue(peak.get() <= 3, "peak physical connections " + peak.get() + " exceeded maxPoolSize 3");
            assertEquals(0, pool.getStats().waitTimeouts());
        }
    }

    @Test
    void statsTrackBorrowsAndReturns() throws SQLException {
        RecordingFactory factory = new RecordingFactory();
        try (PoolLiteDataSource pool = pool(factory, baseConfig())) {
            Connection a = pool.getConnection();
            Connection b = pool.getConnection();
            a.close();
            PoolStats stats = pool.getStats();
            assertEquals(2, stats.borrowCount());
            assertEquals(1, stats.returnCount());
            assertEquals(1, stats.active());
            assertEquals(1, stats.idle());
            b.close();
        }
    }

    /** Polls a condition until true or the timeout elapses; sleeps 25 ms between checks. */
    private static boolean waitFor(java.util.function.BooleanSupplier condition, long timeoutMillis)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(25);
        }
        return condition.getAsBoolean();
    }
}
