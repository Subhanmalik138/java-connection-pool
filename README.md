# PoolLite — a small JDBC connection pool

Opening a fresh database connection per query is slow: TCP, TLS, auth, session
setup — often tens of milliseconds before a single row is read. PoolLite keeps
a bounded set of connections warm and hands them out, so a request borrows an
already-open connection and returns it when done. Zero dependencies, plain
JDK 17, and small enough to read end to end in one sitting.

## Features

- **Bounded pool** — `maxPoolSize` caps physical connections; borrowers wait up
  to `maxWaitMillis`, then fail with a clear `SQLException` instead of hanging.
- **Validation on reuse** — idle connections are checked with `isValid()` (or a
  configured validation query like `SELECT 1`) before being handed out, so a
  connection the database killed overnight is discarded, not served.
- **Idle + lifetime eviction** — connections sitting idle past `idleTimeout`
  (keeping `minIdle` warm) or older than `maxLifetime` are closed by a daemon
  housekeeper thread.
- **Leak detection** — with `leakDetectionThresholdMillis` set, a connection
  held too long fires a `LeakListener` with the borrow stack trace, so a
  missing `try-with-resources` shows up in logs instead of silently draining
  the pool.
- **Safe handles** — `close()` on a borrowed connection returns it to the pool;
  using it afterwards throws, so a stale handle can never write on a
  connection another thread now owns. Double-close is a no-op.
- **Metrics** — `getStats()` reports created/borrowed/returned counts,
  wait timeouts, evictions, leaks, and live active/idle/waiting gauges.

## Quick start

```java
PoolConfig config = PoolConfig.builder()
        .maxPoolSize(10)
        .minIdle(2)
        .maxWaitMillis(30_000)
        .leakDetectionThresholdMillis(60_000)
        .build();

try (PoolLiteDataSource pool = new PoolLiteDataSource(
        new DriverManagerConnectionFactory("jdbc:postgresql://localhost:5432/app", "app", "secret"),
        config,
        LeakListener.logging())) {

    try (Connection c = pool.getConnection();
         var stmt = c.prepareStatement("SELECT name FROM users WHERE id = ?")) {
        stmt.setLong(1, 42);
        try (var rs = stmt.executeQuery()) {
            while (rs.next()) {
                System.out.println(rs.getString(1));
            }
        }
    }

    System.out.println(pool.getStats());
}
```

The pool is a `javax.sql.DataSource`, so it drops into any code that takes one.
`getConnection(user, password)` is deliberately unsupported — a pool is bound
to one credential set; build a second pool for a second user.

## Design decisions

1. **A `ConnectionFactory` seam instead of hard-coding `DriverManager`.**
   Production passes `DriverManagerConnectionFactory`; tests pass a fake that
   returns proxy connections. The pool never knows or cares which driver is
   behind it, and every behaviour (validation, eviction, leaks) is testable
   without a database.
2. **Reserve-then-create.** A borrower reserves a pool slot under the lock,
   then opens the physical connection outside it. A slow
   `DriverManager.getConnection` therefore never blocks other borrowers — it
   only consumes a slot. The one exception is validation, which runs under
   the lock to keep the idle bookkeeping simple; it is bounded by
   `validationTimeoutSeconds`.
3. **Borrowed connections are never reclaimed.** Only the borrower can know
   when its transaction is done, so leak detection reports but never force-
   closes. Reclaiming would risk rolling back another thread's live work.
4. **Fail fast, fail loud.** Stale handles throw, timed-out waits throw, and
   pool shutdown rejects new borrows. Silent wrong behaviour is worse than an
   exception at every one of these points.

## CLI

```bash
./build.sh            # compile + build out/pool-lite.jar
./build.sh test       # compile + run the JUnit suite

# Concurrent workload against a fake in-process factory (no database needed):
java -jar out/pool-lite.jar bench --size 5 --threads 10 --ops 200 --latency-ms 5

# Same workload against a real database (driver jar must be on the classpath):
java -jar out/pool-lite.jar demo --url jdbc:postgresql://localhost:5432/app \
    --user app --password secret --query "SELECT 1"
```

## Configuration

| Option | Default | Meaning |
| --- | --- | --- |
| `maxPoolSize` | 10 | Hard cap on physical connections |
| `minIdle` | 2 | Idle connections the housekeeper keeps warm |
| `maxWaitMillis` | 30 000 | How long a borrower waits for a free connection |
| `validationTimeoutSeconds` | 5 | Timeout for `isValid()` checks |
| `validationQuery` | — | SQL run instead of `isValid()`, e.g. `SELECT 1` |
| `maxLifetimeMillis` | 30 min | Max age of a connection, even if busy |
| `idleTimeoutMillis` | 10 min | Idle time before eviction (never below `minIdle`) |
| `leakDetectionThresholdMillis` | 0 (off) | Held-time that fires the leak listener |
| `housekeeperIntervalMillis` | 30 s | How often eviction / top-up / leak scan run |

## Tests

32 JUnit 5 tests, all against proxy-based fake connections — no database
required. They cover reuse, the max-size cap and wait timeout, waiter
wake-up on return, discarding invalid/broken connections, idle and lifetime
eviction, one-shot leak reporting, double-close, use-after-return, factory
failure and recovery, `minIdle` top-up, validation-query execution, and a
12-thread race proving the pool never exceeds `maxPoolSize`.

```bash
./build.sh test
```

## Requirements

- JDK 17+
- No runtime dependencies. JUnit 5 (console-standalone) is fetched from Maven
  Central only when running `./build.sh test`, and only if
  `~/.jars/junit-standalone.jar` is not already present.

## License

MIT — see [LICENSE](LICENSE).
