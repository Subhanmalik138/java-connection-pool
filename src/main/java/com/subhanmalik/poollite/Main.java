package com.subhanmalik.poollite;

import java.lang.reflect.Proxy;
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
import java.util.concurrent.atomic.AtomicLong;

/**
 * Command-line entry point.
 *
 * <ul>
 *   <li>{@code bench} — exercises the pool against an in-process fake
 *       connection factory (each "query" just sleeps), so the pool's
 *       behaviour and stats can be seen without any database.</li>
 *   <li>{@code demo --url &lt;jdbc-url&gt; [--user U] [--password P] [--size N]
 *       [--query SQL] [--threads T]} — borrows connections from a real
 *       database through {@link DriverManagerConnectionFactory} and runs the
 *       query concurrently. The JDBC driver jar must be on the classpath.</li>
 * </ul>
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("--help") || args[0].equals("-h")) {
            printHelp();
            return;
        }
        switch (args[0]) {
            case "bench" -> runBench(parseBenchArgs(args));
            case "demo" -> runDemo(parseDemoArgs(args));
            default -> throw new IllegalArgumentException("Unknown command: " + args[0]);
        }
    }

    private static void printHelp() {
        System.out.println("""
                PoolLite — a small JDBC connection pool.

                Usage:
                  java -jar pool-lite.jar bench [--size N] [--threads T] [--ops N] [--latency-ms M]
                  java -jar pool-lite.jar demo --url <jdbc-url> [--user U] [--password P]
                                               [--size N] [--query SQL] [--threads T]

                bench runs a concurrent workload against a fake in-process factory
                (no database needed) and prints pool statistics.
                demo runs the query against a real database; the JDBC driver jar
                must be on the classpath.
                """);
    }

    // -- bench --

    private record BenchArgs(int size, int threads, int ops, long latencyMillis) {
    }

    private static BenchArgs parseBenchArgs(String[] args) {
        int size = 5;
        int threads = 10;
        int ops = 200;
        long latency = 5;
        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--size" -> size = Integer.parseInt(args[++i]);
                case "--threads" -> threads = Integer.parseInt(args[++i]);
                case "--ops" -> ops = Integer.parseInt(args[++i]);
                case "--latency-ms" -> latency = Long.parseLong(args[++i]);
                default -> throw new IllegalArgumentException("Unknown bench option: " + args[i]);
            }
        }
        return new BenchArgs(size, threads, ops, latency);
    }

    private static void runBench(BenchArgs bench) throws Exception {
        AtomicInteger live = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        ConnectionFactory fakeFactory = () -> fakeConnection(live, peak);
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(bench.size())
                .minIdle(1)
                .maxWaitMillis(10_000)
                .build();
        AtomicLong totalWaitNanos = new AtomicLong();
        try (PoolLiteDataSource pool = new PoolLiteDataSource(fakeFactory, config)) {
            ExecutorService executor = Executors.newFixedThreadPool(bench.threads());
            CountDownLatch done = new CountDownLatch(bench.ops());
            for (int i = 0; i < bench.ops(); i++) {
                executor.submit(() -> {
                    long start = System.nanoTime();
                    try (Connection c = pool.getConnection()) {
                        totalWaitNanos.addAndGet(System.nanoTime() - start);
                        Thread.sleep(bench.latencyMillis());
                    } catch (SQLException | InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new RuntimeException(e);
                    } finally {
                        done.countDown();
                    }
                });
            }
            done.await(60, TimeUnit.SECONDS);
            executor.shutdown();
            executor.awaitTermination(10, TimeUnit.SECONDS);
            PoolStats stats = pool.getStats();
            System.out.println("bench: size=" + bench.size()
                    + " threads=" + bench.threads()
                    + " ops=" + bench.ops()
                    + " latency=" + bench.latencyMillis() + "ms");
            System.out.println("physical connections created: " + stats.connectionsCreated());
            System.out.println("peak concurrent physical connections: " + peak.get());
            System.out.println("avg wait for a connection: "
                    + TimeUnit.NANOSECONDS.toMicros(totalWaitNanos.get() / bench.ops()) + " µs");
            System.out.println("pool stats: " + stats);
            if (peak.get() > bench.size()) {
                throw new IllegalStateException("pool handed out more connections than maxPoolSize");
            }
        }
    }

    /** A proxy Connection that only tracks open/close and answers isValid/isClosed. */
    private static Connection fakeConnection(AtomicInteger live, AtomicInteger peak) {
        live.incrementAndGet();
        peak.accumulateAndGet(live.get(), Math::max);
        return (Connection) Proxy.newProxyInstance(Main.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "isValid" -> true;
                    case "isClosed" -> false;
                    case "close" -> {
                        live.decrementAndGet();
                        yield null;
                    }
                    case "toString" -> "FakeConnection";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> throw new SQLFeatureNotSupportedException(method.getName());
                });
    }

    // -- demo --

    private record DemoArgs(String url, String user, String password, int size, String query, int threads) {
    }

    private static DemoArgs parseDemoArgs(String[] args) {
        String url = null;
        String user = null;
        String password = null;
        int size = 5;
        String query = "SELECT 1";
        int threads = 5;
        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--url" -> url = args[++i];
                case "--user" -> user = args[++i];
                case "--password" -> password = args[++i];
                case "--size" -> size = Integer.parseInt(args[++i]);
                case "--query" -> query = args[++i];
                case "--threads" -> threads = Integer.parseInt(args[++i]);
                default -> throw new IllegalArgumentException("Unknown demo option: " + args[i]);
            }
        }
        if (url == null) {
            throw new IllegalArgumentException("demo requires --url <jdbc-url>");
        }
        return new DemoArgs(url, user, password, size, query, threads);
    }

    private static void runDemo(DemoArgs demo) throws Exception {
        PoolConfig config = PoolConfig.builder()
                .maxPoolSize(demo.size())
                .minIdle(1)
                .validationQuery(demo.query())
                .build();
        List<String> failures = new ArrayList<>();
        try (PoolLiteDataSource pool = new PoolLiteDataSource(
                new DriverManagerConnectionFactory(demo.url(), demo.user(), demo.password()), config,
                LeakListener.logging())) {
            ExecutorService executor = Executors.newFixedThreadPool(demo.threads());
            CountDownLatch done = new CountDownLatch(demo.threads());
            for (int t = 0; t < demo.threads(); t++) {
                executor.submit(() -> {
                    try (Connection c = pool.getConnection();
                         var stmt = c.createStatement();
                         var rs = stmt.executeQuery(demo.query())) {
                        while (rs.next()) {
                            // Drain the result set; the point is the round trip.
                        }
                    } catch (SQLException e) {
                        synchronized (failures) {
                            failures.add(e.getMessage());
                        }
                    } finally {
                        done.countDown();
                    }
                });
            }
            done.await(60, TimeUnit.SECONDS);
            executor.shutdown();
            executor.awaitTermination(10, TimeUnit.SECONDS);
            System.out.println("demo: url=" + demo.url() + " threads=" + demo.threads());
            System.out.println("pool stats: " + pool.getStats());
            if (!failures.isEmpty()) {
                System.out.println("failures: " + failures.size());
                failures.stream().distinct().limit(5).forEach(f -> System.out.println("  - " + f));
                System.exit(1);
            }
            System.out.println("all queries succeeded");
        }
    }
}
