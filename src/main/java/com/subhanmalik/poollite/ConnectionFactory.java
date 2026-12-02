package com.subhanmalik.poollite;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Creates raw physical connections. This is the seam that lets the pool stay
 * independent of any particular driver: production code passes a
 * {@link DriverManagerConnectionFactory}, tests pass a fake.
 */
@FunctionalInterface
public interface ConnectionFactory {

    /**
     * Opens a brand-new physical connection. The pool takes ownership of the
     * returned connection and closes it when the connection is evicted or the
     * pool shuts down.
     */
    Connection newConnection() throws SQLException;
}
