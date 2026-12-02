package com.subhanmalik.poollite;

import java.sql.Array;
import java.sql.Blob;
import java.sql.CallableStatement;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.NClob;
import java.sql.PreparedStatement;
import java.sql.SQLClientInfoException;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.sql.SQLXML;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Struct;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executor;

/**
 * A {@link Connection} handed out by the pool. Calling {@link #close()} does
 * <em>not</em> close the physical connection — it returns it to the pool.
 * After that, every method except {@link #close()} and {@link #isClosed()}
 * throws, so a caller holding a stale handle fails loudly instead of quietly
 * writing on a connection another thread now owns.
 *
 * <p>Instances are created only by {@link PoolLiteDataSource}; the pool tracks
 * borrow time and the borrow stack trace for leak detection.</p>
 */
public final class PooledConnection implements Connection {

    private final PoolLiteDataSource pool;
    private final Connection physical;
    private final long createdAtMillis;

    private volatile boolean returned;
    private volatile long lastBorrowedAtMillis;
    private volatile long lastReturnedAtMillis;
    private volatile StackTraceElement[] borrowStackTrace;
    private volatile boolean leakReported;

    PooledConnection(PoolLiteDataSource pool, Connection physical) {
        this.pool = pool;
        this.physical = physical;
        this.createdAtMillis = System.currentTimeMillis();
        this.lastReturnedAtMillis = createdAtMillis;
    }

    Connection physical() {
        return physical;
    }

    long createdAtMillis() {
        return createdAtMillis;
    }

    long lastBorrowedAtMillis() {
        return lastBorrowedAtMillis;
    }

    long lastReturnedAtMillis() {
        return lastReturnedAtMillis;
    }

    StackTraceElement[] borrowStackTrace() {
        return borrowStackTrace;
    }

    boolean leakReported() {
        return leakReported;
    }

    void markLeakReported() {
        leakReported = true;
    }

    void markBorrowed() {
        returned = false;
        leakReported = false;
        lastBorrowedAtMillis = System.currentTimeMillis();
        borrowStackTrace = Thread.currentThread().getStackTrace();
    }

    void markReturned() {
        lastReturnedAtMillis = System.currentTimeMillis();
    }

    private void checkOpen() throws SQLException {
        if (returned) {
            throw new SQLException("Connection has been returned to the pool");
        }
    }

    /**
     * Returns this connection to the pool. Idempotent: a second call is a
     * no-op, which makes it safe inside try-with-resources even if user code
     * also closes explicitly.
     */
    @Override
    public void close() throws SQLException {
        if (returned) {
            return;
        }
        returned = true;
        pool.release(this);
    }

    @Override
    public boolean isClosed() throws SQLException {
        return returned || physical.isClosed();
    }

    // -- Delegating methods: every one fails fast once returned. --

    @Override
    public Statement createStatement() throws SQLException {
        checkOpen();
        return physical.createStatement();
    }

    @Override
    public PreparedStatement prepareStatement(String sql) throws SQLException {
        checkOpen();
        return physical.prepareStatement(sql);
    }

    @Override
    public CallableStatement prepareCall(String sql) throws SQLException {
        checkOpen();
        return physical.prepareCall(sql);
    }

    @Override
    public String nativeSQL(String sql) throws SQLException {
        checkOpen();
        return physical.nativeSQL(sql);
    }

    @Override
    public void setAutoCommit(boolean autoCommit) throws SQLException {
        checkOpen();
        physical.setAutoCommit(autoCommit);
    }

    @Override
    public boolean getAutoCommit() throws SQLException {
        checkOpen();
        return physical.getAutoCommit();
    }

    @Override
    public void commit() throws SQLException {
        checkOpen();
        physical.commit();
    }

    @Override
    public void rollback() throws SQLException {
        checkOpen();
        physical.rollback();
    }

    @Override
    public DatabaseMetaData getMetaData() throws SQLException {
        checkOpen();
        return physical.getMetaData();
    }

    @Override
    public void setReadOnly(boolean readOnly) throws SQLException {
        checkOpen();
        physical.setReadOnly(readOnly);
    }

    @Override
    public boolean isReadOnly() throws SQLException {
        checkOpen();
        return physical.isReadOnly();
    }

    @Override
    public void setCatalog(String catalog) throws SQLException {
        checkOpen();
        physical.setCatalog(catalog);
    }

    @Override
    public String getCatalog() throws SQLException {
        checkOpen();
        return physical.getCatalog();
    }

    @Override
    public void setTransactionIsolation(int level) throws SQLException {
        checkOpen();
        physical.setTransactionIsolation(level);
    }

    @Override
    public int getTransactionIsolation() throws SQLException {
        checkOpen();
        return physical.getTransactionIsolation();
    }

    @Override
    public SQLWarning getWarnings() throws SQLException {
        checkOpen();
        return physical.getWarnings();
    }

    @Override
    public void clearWarnings() throws SQLException {
        checkOpen();
        physical.clearWarnings();
    }

    @Override
    public Statement createStatement(int resultSetType, int resultSetConcurrency) throws SQLException {
        checkOpen();
        return physical.createStatement(resultSetType, resultSetConcurrency);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency)
            throws SQLException {
        checkOpen();
        return physical.prepareStatement(sql, resultSetType, resultSetConcurrency);
    }

    @Override
    public CallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency)
            throws SQLException {
        checkOpen();
        return physical.prepareCall(sql, resultSetType, resultSetConcurrency);
    }

    @Override
    public Map<String, Class<?>> getTypeMap() throws SQLException {
        checkOpen();
        return physical.getTypeMap();
    }

    @Override
    public void setTypeMap(Map<String, Class<?>> map) throws SQLException {
        checkOpen();
        physical.setTypeMap(map);
    }

    @Override
    public void setHoldability(int holdability) throws SQLException {
        checkOpen();
        physical.setHoldability(holdability);
    }

    @Override
    public int getHoldability() throws SQLException {
        checkOpen();
        return physical.getHoldability();
    }

    @Override
    public Savepoint setSavepoint() throws SQLException {
        checkOpen();
        return physical.setSavepoint();
    }

    @Override
    public Savepoint setSavepoint(String name) throws SQLException {
        checkOpen();
        return physical.setSavepoint(name);
    }

    @Override
    public void rollback(Savepoint savepoint) throws SQLException {
        checkOpen();
        physical.rollback(savepoint);
    }

    @Override
    public void releaseSavepoint(Savepoint savepoint) throws SQLException {
        checkOpen();
        physical.releaseSavepoint(savepoint);
    }

    @Override
    public Statement createStatement(int resultSetType, int resultSetConcurrency, int resultSetHoldability)
            throws SQLException {
        checkOpen();
        return physical.createStatement(resultSetType, resultSetConcurrency, resultSetHoldability);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int resultSetType, int resultSetConcurrency,
            int resultSetHoldability) throws SQLException {
        checkOpen();
        return physical.prepareStatement(sql, resultSetType, resultSetConcurrency, resultSetHoldability);
    }

    @Override
    public CallableStatement prepareCall(String sql, int resultSetType, int resultSetConcurrency,
            int resultSetHoldability) throws SQLException {
        checkOpen();
        return physical.prepareCall(sql, resultSetType, resultSetConcurrency, resultSetHoldability);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int autoGeneratedKeys) throws SQLException {
        checkOpen();
        return physical.prepareStatement(sql, autoGeneratedKeys);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, int[] columnIndexes) throws SQLException {
        checkOpen();
        return physical.prepareStatement(sql, columnIndexes);
    }

    @Override
    public PreparedStatement prepareStatement(String sql, String[] columnNames) throws SQLException {
        checkOpen();
        return physical.prepareStatement(sql, columnNames);
    }

    @Override
    public Clob createClob() throws SQLException {
        checkOpen();
        return physical.createClob();
    }

    @Override
    public Blob createBlob() throws SQLException {
        checkOpen();
        return physical.createBlob();
    }

    @Override
    public NClob createNClob() throws SQLException {
        checkOpen();
        return physical.createNClob();
    }

    @Override
    public SQLXML createSQLXML() throws SQLException {
        checkOpen();
        return physical.createSQLXML();
    }

    @Override
    public boolean isValid(int timeout) throws SQLException {
        checkOpen();
        return physical.isValid(timeout);
    }

    @Override
    public void setClientInfo(String name, String value) throws SQLClientInfoException {
        if (returned) {
            throw new SQLClientInfoException("Connection has been returned to the pool", null);
        }
        physical.setClientInfo(name, value);
    }

    @Override
    public void setClientInfo(Properties properties) throws SQLClientInfoException {
        if (returned) {
            throw new SQLClientInfoException("Connection has been returned to the pool", null);
        }
        physical.setClientInfo(properties);
    }

    @Override
    public String getClientInfo(String name) throws SQLException {
        checkOpen();
        return physical.getClientInfo(name);
    }

    @Override
    public Properties getClientInfo() throws SQLException {
        checkOpen();
        return physical.getClientInfo();
    }

    @Override
    public Array createArrayOf(String typeName, Object[] elements) throws SQLException {
        checkOpen();
        return physical.createArrayOf(typeName, elements);
    }

    @Override
    public Struct createStruct(String typeName, Object[] attributes) throws SQLException {
        checkOpen();
        return physical.createStruct(typeName, attributes);
    }

    @Override
    public void setSchema(String schema) throws SQLException {
        checkOpen();
        physical.setSchema(schema);
    }

    @Override
    public String getSchema() throws SQLException {
        checkOpen();
        return physical.getSchema();
    }

    @Override
    public void abort(Executor executor) throws SQLException {
        checkOpen();
        physical.abort(executor);
    }

    @Override
    public void setNetworkTimeout(Executor executor, int milliseconds) throws SQLException {
        checkOpen();
        physical.setNetworkTimeout(executor, milliseconds);
    }

    @Override
    public int getNetworkTimeout() throws SQLException {
        checkOpen();
        return physical.getNetworkTimeout();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(physical)) {
            return iface.cast(physical);
        }
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        return physical.unwrap(iface);
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) throws SQLException {
        return iface.isInstance(physical) || iface.isInstance(this) || physical.isWrapperFor(iface);
    }
}
