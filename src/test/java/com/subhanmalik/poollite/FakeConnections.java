package com.subhanmalik.poollite;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Test helpers: fake physical connections built on {@link Proxy}, plus factories that hand them out. */
final class FakeConnections {

    private FakeConnections() {
    }

    /** One fake physical connection, with observable state. */
    static final class Fake {
        final Connection connection;
        final AtomicBoolean valid = new AtomicBoolean(true);
        final AtomicBoolean closed = new AtomicBoolean(false);
        final AtomicInteger closeCount = new AtomicInteger();
        final AtomicInteger executeCount = new AtomicInteger();

        Fake() {
            this.connection = (Connection) Proxy.newProxyInstance(
                    FakeConnections.class.getClassLoader(),
                    new Class<?>[]{Connection.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "isValid" -> valid.get();
                        case "isClosed" -> closed.get();
                        case "close" -> {
                            if (!closed.getAndSet(true)) {
                                closeCount.incrementAndGet();
                            }
                            yield null;
                        }
                        case "createStatement" -> fakeStatement(this);
                        case "toString" -> "FakeConnection";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new SQLFeatureNotSupportedException(method.getName());
                    });
        }

        private static Statement fakeStatement(Fake fake) {
            return (Statement) Proxy.newProxyInstance(
                    FakeConnections.class.getClassLoader(),
                    new Class<?>[]{Statement.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "execute" -> {
                            fake.executeCount.incrementAndGet();
                            yield true;
                        }
                        case "executeQuery" -> fakeResultSet();
                        case "close" -> null;
                        case "toString" -> "FakeStatement";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new SQLFeatureNotSupportedException(method.getName());
                    });
        }

        private static ResultSet fakeResultSet() {
            return (ResultSet) Proxy.newProxyInstance(
                    FakeConnections.class.getClassLoader(),
                    new Class<?>[]{ResultSet.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "next" -> false;
                        case "close" -> null;
                        case "toString" -> "FakeResultSet";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> throw new SQLFeatureNotSupportedException(method.getName());
                    });
        }
    }

    /** A factory that records every connection it creates; each one starts valid and open. */
    static final class RecordingFactory implements ConnectionFactory {
        final List<Fake> created = new ArrayList<>();
        volatile boolean failNext;

        @Override
        public synchronized Connection newConnection() throws SQLException {
            if (failNext) {
                failNext = false;
                throw new SQLException("simulated connection failure");
            }
            Fake fake = new Fake();
            created.add(fake);
            return fake.connection;
        }
    }
}
