package edu.msudenver.cs.jdnss;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * A JDBC driver for tests that hands out SQLite connections and counts
 * them: "jdbc:counting:/path" opens "jdbc:sqlite:/path".  It counts the
 * connections opened and the queries run, and can break every connection
 * it gave out, as a database restart would.
 */
final class CountingDriver implements Driver {
    static final String PREFIX = "jdbc:counting:";

    private static final AtomicInteger CONNECTIONS = new AtomicInteger();
    private static final AtomicInteger QUERIES = new AtomicInteger();
    private static final List<Connection> OPENED = new CopyOnWriteArrayList<>();

    static {
        try {
            DriverManager.registerDriver(new CountingDriver());
        } catch (SQLException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** A counting URL for a SQLite URL from TestDatabase; counts start at zero. */
    static String countingUrl(final String sqliteUrl) {
        CONNECTIONS.set(0);
        QUERIES.set(0);
        OPENED.clear();
        return PREFIX + sqliteUrl.substring("jdbc:sqlite:".length());
    }

    static int connectionsOpened() {
        return CONNECTIONS.get();
    }

    static int queriesRun() {
        return QUERIES.get();
    }

    /** Close every connection handed out, so the next use of one fails. */
    static void breakConnections() throws SQLException {
        for (Connection connection : OPENED) {
            connection.close();
        }
    }

    @Override
    public Connection connect(final String url, final Properties info) throws SQLException {
        if (!acceptsURL(url)) {
            return null;
        }
        final Connection real = DriverManager.getConnection(
                "jdbc:sqlite:" + url.substring(PREFIX.length()));
        CONNECTIONS.incrementAndGet();
        OPENED.add(real);

        // Pass every call through; statements are wrapped too, to count
        // each query run.
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> {
                    final Object result = invoke(method, real, args);
                    if (result instanceof PreparedStatement statement) {
                        return countingQueries(statement);
                    }
                    return result;
                });
    }

    private static PreparedStatement countingQueries(final PreparedStatement real) {
        return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class}, (proxy, method, args) -> {
                    if ("executeQuery".equals(method.getName())) {
                        QUERIES.incrementAndGet();
                    }
                    return invoke(method, real, args);
                });
    }

    private static Object invoke(final Method method, final Object target, final Object[] args)
            throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Override
    public boolean acceptsURL(final String url) {
        return url != null && url.startsWith(PREFIX);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(final String url, final Properties info) {
        return new DriverPropertyInfo[0];
    }

    @Override
    public int getMajorVersion() {
        return 1;
    }

    @Override
    public int getMinorVersion() {
        return 0;
    }

    @Override
    public boolean jdbcCompliant() {
        return false;
    }

    @Override
    public Logger getParentLogger() {
        return Logger.getLogger("CountingDriver");
    }
}
