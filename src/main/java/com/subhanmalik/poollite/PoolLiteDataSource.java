package com.subhanmalik.poollite;

import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;
import javax.sql.DataSource;

/**
 * A small, dependency-free JDBC connection pool.
 *
 * <p>What it does, in one paragraph: {@link #getConnection()} hands out a
 * {@link PooledConnection} whose {@code close()} returns it to the pool
 * instead of closing the socket. Idle connections are validated before reuse
 * (via {@code isValid} or a configured validation query), evicted when they
 * sit idle too long or outlive their max lifetime, and the pool keeps at
 * least {@code minIdle} warm. A daemon housekeeper thread does the eviction,
 * the top-up and the leak scan. Borrowers that wait longer than
 * {@code maxWaitMillis} get a {@link SQLException} instead of hanging.</p>
 *
 * <p>Two deliberate trade-offs, so nobody is surprised later:</p>
 * <ul>
 *   <li>Validation runs while the pool lock is held. That keeps the
 *       bookkeeping simple and correct; a slow {@code isValid} delays other
 *       borrowers by at most {@code validationTimeoutSeconds}.</li>
 *   <li>Physical connections are created outside the lock, but the pool
 *       reserves a slot first. A slow {@code DriverManager.getConnection}
 *       therefore never blocks other borrowers — it only consumes a slot.</li>
 * </ul>
 *
 * <p>Instances are {@link AutoCloseable}: closing the pool closes every idle
 * physical connection; borrowed ones are closed when (and if) they are
 * returned afterwards.</p>
 */
public final class PoolLiteDataSource implements DataSource, AutoCloseable {

    private final ConnectionFactory factory;
    private final PoolConfig config;
    private final LeakListener leakListener;

    private final ReentrantLock lock = new ReentrantLock();
    private final Condition notEmpty = lock.newCondition();
    private final Deque<PooledConnection> idle = new ArrayDeque<>();
    private final Map<PooledConnection, BorrowRecord> borrowed = new HashMap<>();

    private final AtomicLong connectionsCreated = new AtomicLong();
    private final AtomicLong borrowCount = new AtomicLong();
    private final AtomicLong returnCount = new AtomicLong();
    private final AtomicLong waitTimeouts = new AtomicLong();
    private final AtomicLong evicted = new AtomicLong();
    private final AtomicLong leakedDetected = new AtomicLong();
    private final AtomicLong waiting = new AtomicLong();

    private final Thread housekeeper;
    private volatile boolean closed;
    private int totalCount;
    private PrintWriter logWriter;

    private record BorrowRecord(long borrowedAtMillis) {
    }

    public PoolLiteDataSource(ConnectionFactory factory, PoolConfig config) {
        this(factory, config, (connection, heldMillis, stackTrace) -> {
        });
    }

    public PoolLiteDataSource(ConnectionFactory factory, PoolConfig config, LeakListener leakListener) {
        this.factory = Objects.requireNonNull(factory, "factory");
        this.config = Objects.requireNonNull(config, "config");
        this.leakListener = Objects.requireNonNull(leakListener, "leakListener");
        this.housekeeper = new Thread(this::housekeeperLoop, "poollite-housekeeper");
        this.housekeeper.setDaemon(true);
        this.housekeeper.start();
    }

    // -- borrowing --

    @Override
    public Connection getConnection() throws SQLException {
        if (closed) {
            throw new SQLException("Pool is closed");
        }
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.maxWaitMillis());
        boolean reservedSlot = false;
        PooledConnection pooled;
        lock.lock();
        try {
            while (true) {
                if (closed) {
                    throw new SQLException("Pool is closed");
                }
                pooled = takeValidIdleLocked();
                if (pooled != null) {
                    break;
                }
                if (totalCount < config.maxPoolSize()) {
                    totalCount++;
                    reservedSlot = true;
                    break;
                }
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0) {
                    waitTimeouts.incrementAndGet();
                    throw new SQLException("Timed out after " + config.maxWaitMillis()
                            + " ms waiting for a connection from the pool");
                }
                waiting.incrementAndGet();
                try {
                    notEmpty.await(remainingNanos, TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new SQLException("Interrupted while waiting for a connection", e);
                } finally {
                    waiting.decrementAndGet();
                }
            }
        } finally {
            lock.unlock();
        }

        if (reservedSlot) {
            try {
                Connection physical = factory.newConnection();
                pooled = new PooledConnection(this, physical);
                connectionsCreated.incrementAndGet();
            } catch (SQLException | RuntimeException e) {
                lock.lock();
                try {
                    totalCount--;
                    notEmpty.signalAll();
                } finally {
                    lock.unlock();
                }
                if (e instanceof SQLException sql) {
                    throw sql;
                }
                throw new SQLException("Failed to create a physical connection", e);
            }
        }

        lock.lock();
        try {
            pooled.markBorrowed();
            borrowed.put(pooled, new BorrowRecord(System.currentTimeMillis()));
            borrowCount.incrementAndGet();
            return pooled;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLFeatureNotSupportedException(
                "PoolLite is bound to a single credential set; use getConnection()");
    }

    /** Returns a connection to the pool, or destroys it if it is broken, expired, or the pool is closed. */
    void release(PooledConnection pooled) {
        lock.lock();
        try {
            borrowed.remove(pooled);
            returnCount.incrementAndGet();
            pooled.markReturned();
            if (closed) {
                destroyLocked(pooled);
                return;
            }
            boolean broken = isBroken(pooled);
            boolean expired = isLifetimeExpired(pooled, System.currentTimeMillis());
            if (broken || expired || idle.size() >= config.maxPoolSize()) {
                if (broken || expired) {
                    evicted.incrementAndGet();
                }
                destroyLocked(pooled);
            } else {
                idle.addLast(pooled);
                notEmpty.signal();
            }
        } finally {
            lock.unlock();
        }
    }

    // -- idle validation and eviction (called with the lock held) --

    /** Pops idle connections until one passes validation, destroying the rest. Returns null if none survive. */
    private PooledConnection takeValidIdleLocked() {
        while (!idle.isEmpty()) {
            PooledConnection pooled = idle.removeFirst();
            long now = System.currentTimeMillis();
            if (isLifetimeExpired(pooled, now)
                    || now - pooled.lastReturnedAtMillis() > config.idleTimeoutMillis()
                            && config.idleTimeoutMillis() > 0 && idle.size() >= config.minIdle()) {
                evicted.incrementAndGet();
                destroyLocked(pooled);
                continue;
            }
            if (!isAlive(pooled)) {
                evicted.incrementAndGet();
                destroyLocked(pooled);
                continue;
            }
            return pooled;
        }
        return null;
    }

    private boolean isAlive(PooledConnection pooled) {
        try {
            if (pooled.physical().isClosed()) {
                return false;
            }
            if (config.validationQuery() != null) {
                try (Statement stmt = pooled.physical().createStatement()) {
                    return stmt.execute(config.validationQuery());
                }
            }
            return pooled.physical().isValid(config.validationTimeoutSeconds());
        } catch (SQLException e) {
            return false;
        }
    }

    private boolean isBroken(PooledConnection pooled) {
        try {
            return pooled.physical().isClosed();
        } catch (SQLException e) {
            return true;
        }
    }

    private boolean isLifetimeExpired(PooledConnection pooled, long now) {
        return config.maxLifetimeMillis() > 0
                && now - pooled.createdAtMillis() > config.maxLifetimeMillis();
    }

    /** Closes the physical connection and frees its slot. Caller must hold the lock. */
    private void destroyLocked(PooledConnection pooled) {
        totalCount--;
        try {
            pooled.physical().close();
        } catch (SQLException ignored) {
            // Nothing useful to do: the connection is already unusable.
        }
        notEmpty.signal();
    }

    // -- housekeeper: eviction, min-idle top-up, leak scan --

    private void housekeeperLoop() {
        while (!closed) {
            try {
                Thread.sleep(config.housekeeperIntervalMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (closed) {
                return;
            }
            housekeepOnce();
        }
    }

    private void housekeepOnce() {
        int slotsToCreate = 0;
        java.util.List<LeakReport> leaks = new java.util.ArrayList<>();
        lock.lock();
        try {
            if (closed) {
                return;
            }
            long now = System.currentTimeMillis();
            Iterator<PooledConnection> it = idle.iterator();
            while (it.hasNext()) {
                PooledConnection pooled = it.next();
                boolean expired = isLifetimeExpired(pooled, now);
                boolean idleTooLong = config.idleTimeoutMillis() > 0
                        && now - pooled.lastReturnedAtMillis() > config.idleTimeoutMillis()
                        && idle.size() > config.minIdle();
                if (expired || idleTooLong) {
                    it.remove();
                    evicted.incrementAndGet();
                    destroyLocked(pooled);
                }
            }
            if (config.leakDetectionThresholdMillis() > 0) {
                for (Map.Entry<PooledConnection, BorrowRecord> entry : borrowed.entrySet()) {
                    PooledConnection pooled = entry.getKey();
                    long held = now - entry.getValue().borrowedAtMillis();
                    if (held > config.leakDetectionThresholdMillis() && !pooled.leakReported()) {
                        pooled.markLeakReported();
                        leakedDetected.incrementAndGet();
                        leaks.add(new LeakReport(pooled, held, pooled.borrowStackTrace()));
                    }
                }
            }
            int neededIdle = config.minIdle() - idle.size();
            int headroom = config.maxPoolSize() - totalCount;
            slotsToCreate = Math.max(0, Math.min(neededIdle, headroom));
            totalCount += slotsToCreate;
        } finally {
            lock.unlock();
        }
        for (LeakReport leak : leaks) {
            leakListener.onLeakDetected(leak.connection(), leak.heldMillis(), leak.stackTrace());
        }
        for (int i = 0; i < slotsToCreate; i++) {
            createIdleConnection();
        }
    }

    /** Creates one idle connection for the min-idle top-up; a failure just frees the slot again. */
    private void createIdleConnection() {
        PooledConnection pooled;
        try {
            pooled = new PooledConnection(this, factory.newConnection());
            connectionsCreated.incrementAndGet();
        } catch (SQLException | RuntimeException e) {
            lock.lock();
            try {
                totalCount--;
                notEmpty.signalAll();
            } finally {
                lock.unlock();
            }
            return;
        }
        lock.lock();
        try {
            if (closed) {
                destroyLocked(pooled);
            } else {
                idle.addLast(pooled);
                notEmpty.signal();
            }
        } finally {
            lock.unlock();
        }
    }

    private record LeakReport(PooledConnection connection, long heldMillis, StackTraceElement[] stackTrace) {
    }

    // -- lifecycle and stats --

    @Override
    public void close() {
        lock.lock();
        try {
            if (closed) {
                return;
            }
            closed = true;
            housekeeper.interrupt();
            for (PooledConnection pooled : idle) {
                destroyLocked(pooled);
            }
            idle.clear();
            notEmpty.signalAll();
        } finally {
            lock.unlock();
        }
    }

    public boolean isClosed() {
        return closed;
    }

    public PoolConfig config() {
        return config;
    }

    public PoolStats getStats() {
        lock.lock();
        try {
            return new PoolStats(
                    connectionsCreated.get(),
                    borrowCount.get(),
                    returnCount.get(),
                    waitTimeouts.get(),
                    evicted.get(),
                    leakedDetected.get(),
                    borrowed.size(),
                    idle.size(),
                    (int) waiting.get());
        } finally {
            lock.unlock();
        }
    }

    // -- DataSource boilerplate --

    @Override
    public PrintWriter getLogWriter() {
        return logWriter;
    }

    @Override
    public void setLogWriter(PrintWriter out) {
        this.logWriter = out;
    }

    @Override
    public void setLoginTimeout(int seconds) {
        // PoolLite maps the JDBC login timeout onto the borrow wait; the
        // config is immutable, so this is intentionally a no-op.
    }

    @Override
    public int getLoginTimeout() {
        return (int) TimeUnit.MILLISECONDS.toSeconds(config.maxWaitMillis());
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        throw new SQLFeatureNotSupportedException("PoolLite does not use java.util.logging");
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        throw new SQLException("PoolLiteDataSource is not a wrapper for " + iface.getName());
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) {
        return iface.isInstance(this);
    }
}
