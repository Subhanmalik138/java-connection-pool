package com.subhanmalik.poollite;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Properties;

/**
 * A {@link ConnectionFactory} backed by {@link DriverManager}. The driver is
 * resolved the usual JDBC 4 way — whatever driver jar is on the classpath
 * registers itself — so no driver class name is needed here.
 */
public final class DriverManagerConnectionFactory implements ConnectionFactory {

    private final String url;
    private final Properties properties;

    public DriverManagerConnectionFactory(String url, String user, String password) {
        this.url = Objects.requireNonNull(url, "url");
        this.properties = new Properties();
        if (user != null) {
            properties.setProperty("user", user);
        }
        if (password != null) {
            properties.setProperty("password", password);
        }
    }

    public DriverManagerConnectionFactory(String url, Properties properties) {
        this.url = Objects.requireNonNull(url, "url");
        this.properties = new Properties();
        if (properties != null) {
            this.properties.putAll(properties);
        }
    }

    @Override
    public Connection newConnection() throws SQLException {
        return DriverManager.getConnection(url, properties);
    }

    public String url() {
        return url;
    }
}
