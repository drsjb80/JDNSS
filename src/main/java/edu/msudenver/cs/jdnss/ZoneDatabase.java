package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.UnsupportedEncodingException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Zones kept in a database reached over JDBC, in two tables shaped like
 * PowerDNS's: domains (id, name) and records (domain_id, name, type,
 * content, ttl, prio).  Names are stored in lower case with no trailing
 * dot.  Content is the record's data as a zone file writes it
 * ("10 mail.example.com", "\"v=spf1 -all\""), and is read by the zone
 * file parser; an MX or SRV priority may be in prio instead.  Any
 * database with a JDBC driver on the classpath will do; drivers register
 * themselves, so only the URL is needed.
 *
 * Each worker thread keeps its own connection, since a JDBC connection
 * isn't safe to share between threads; the workers are fixed pools, so
 * there are only ever as many connections as threads.
 */
final class ZoneDatabase {
    private static final Logger logger = JDNSS.logger;

    // Every type a zone file can hold, bar DNSSEC's own: zones in a
    // database aren't signed.  A question about any other type gets no
    // records without a query.
    private static final Set<RRCode> READABLE_TYPES = EnumSet.of(
            RRCode.SOA, RRCode.NS, RRCode.A, RRCode.AAAA, RRCode.MX, RRCode.CNAME, RRCode.PTR,
            RRCode.TXT, RRCode.HINFO, RRCode.SRV, RRCode.CAA, RRCode.TLSA, RRCode.DS);

    // The types whose priority PowerDNS keeps in the prio column.
    private static final Set<RRCode> PRIORITY_TYPES = EnumSet.of(RRCode.MX, RRCode.SRV);

    // A name exists if it, or a name below it, has any record (RFC 4592
    // section 2.2.2), counting the rows of type NULL that PowerDNS keeps
    // for names with only names below them.  RRSIG and NSEC3 rows don't
    // count, as in BindZone: NSEC3's owners are hashes, not real names.
    // "!" escapes LIKE's wildcards in the name; it isn't special in any
    // database's string literals, unlike a backslash.
    private static final String NAME_EXISTS = "SELECT name FROM records"
            + " WHERE domain_id = ? AND (name = ? OR name LIKE ? ESCAPE '!')"
            + " AND (type IS NULL OR type NOT IN ('RRSIG', 'NSEC3'))";

    private final String url;
    private final String user;
    private final Secret password;
    private final ThreadLocal<Connection> connections = new ThreadLocal<>();

    /**
     * @param url      the JDBC URL, such as jdbc:postgresql://localhost/dns
     * @param user     who to connect as; null if the URL says, or none is needed
     * @param password that user's password
     */
    ZoneDatabase(final String url, final String user, final Secret password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    /** One query, given a connection; SQLException is left to withConnection. */
    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    /** Connects once, so a wrong URL or password stops the server at startup. */
    void checkConnection() {
        try (Connection ignored = DriverManager.getConnection(url, user, password.value())) {
            logger.info("Reading zones from {}", url);
        } catch (SQLException e) {
            throw new ZoneDatabaseException("can't connect to the zone database " + url, e);
        }
    }

    /**
     * The zone nearest to a name: the one named by the most of its
     * labels, so host.lab.example.com is in lab.example.com if both that
     * and example.com are served.  One query asks for them all.
     */
    Optional<DBZone> findZone(final String name) {
        // www.lab.example.com, lab.example.com, example.com, com.
        final List<String> candidates = new ArrayList<>();
        String candidate = normalize(name);
        while (!candidate.isEmpty()) {
            candidates.add(candidate);
            final int dot = candidate.indexOf('.');
            candidate = dot < 0 ? "" : candidate.substring(dot + 1);
        }
        if (candidates.isEmpty()) {
            return Optional.empty();
        }

        final String sql = "SELECT id, name FROM domains WHERE name IN ("
                + String.join(", ", Collections.nCopies(candidates.size(), "?")) + ")";
        return withConnection("can't look up the zone for " + name, connection -> {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                for (int i = 0; i < candidates.size(); i++) {
                    statement.setString(i + 1, candidates.get(i));
                }
                return nearest(statement);
            }
        });
    }

    // Of the zones found, the one with the longest name is nearest.
    private Optional<DBZone> nearest(final PreparedStatement statement) throws SQLException {
        DBZone nearest = null;
        try (ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                final String zoneName = rows.getString("name");
                if (nearest == null || zoneName.length() > nearest.getName().length()) {
                    nearest = new DBZone(zoneName, rows.getInt("id"), this);
                }
            }
        }
        return Optional.ofNullable(nearest);
    }

    /** The records of one type at one name in a zone. */
    List<RR> records(final int domainId, final RRCode type, final String name) {
        if (!READABLE_TYPES.contains(type)) {
            return List.of();
        }

        return withConnection("can't read " + type + " records for " + name, connection -> {
            final List<RR> records = new ArrayList<>();
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT name, content, ttl, prio FROM records"
                            + " WHERE domain_id = ? AND name = ? AND type = ?")) {
                statement.setInt(1, domainId);
                statement.setString(2, normalize(name));
                statement.setString(3, type.name());

                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        records.addAll(recordsFrom(type, rows));
                    }
                }
            }
            return records;
        });
    }

    /** Whether a name is in a zone: it, or a name below it, has a record. */
    boolean nameExists(final int domainId, final String name) {
        final String normalized = normalize(name);
        return withConnection("can't tell whether " + name + " exists", connection -> {
            try (PreparedStatement statement = connection.prepareStatement(NAME_EXISTS)) {
                statement.setMaxRows(1); // one row answers the question
                statement.setInt(1, domainId);
                statement.setString(2, normalized);
                statement.setString(3, "%." + escapeLike(normalized));
                try (ResultSet rows = statement.executeQuery()) {
                    return rows.next();
                }
            }
        });
    }

    /**
     * Runs a query on this thread's connection.  If it fails, the
     * connection may have gone stale (the database restarted, or closed it
     * for being idle), so it is thrown away and the query tried once more
     * on a new one.  A second failure is a ZoneDatabaseException, which
     * the worker threads turn into SERVFAIL.
     */
    private <T> T withConnection(final String failure, final SqlWork<T> query) {
        try {
            return query.run(connection());
        } catch (SQLException first) {
            discardConnection();
            try {
                return query.run(connection());
            } catch (SQLException second) {
                discardConnection();
                second.addSuppressed(first);
                throw new ZoneDatabaseException(failure, second);
            }
        }
    }

    private Connection connection() throws SQLException {
        Connection connection = connections.get();
        if (connection == null) {
            connection = DriverManager.getConnection(url, user, password.value());
            connections.set(connection);
        }
        return connection;
    }

    private void discardConnection() {
        final Connection connection = connections.get();
        connections.remove();
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException e) {
                logger.debug("Closing a failed connection: {}", e.getMessage());
            }
        }
    }

    // Names are stored as PowerDNS stores them: lower case (names match in
    // any case, RFC 4343) and without the trailing dot.
    private static String normalize(final String name) {
        final String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
    }

    // LIKE's wildcards, and "!" itself, matched as themselves.
    private static String escapeLike(final String name) {
        return name.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    /**
     * The record a row holds, read by the zone file parser from the line
     * a zone file would have: "www.example.com. 3600 IN A 192.0.2.1".  A
     * row that can't be read whole is logged and skipped, so the rest of
     * the name's records are still served.
     */
    private static List<RR> recordsFrom(final RRCode type, final ResultSet row)
            throws SQLException {
        final String name = row.getString("name");
        final String content = row.getString("content");
        final int ttl = row.getInt("ttl");
        final boolean noTtl = row.wasNull();
        final int priority = row.getInt("prio");
        final boolean noPriority = row.wasNull();

        // A row is one record: a line break would start another.
        if (content == null || content.contains("\n") || content.contains("\r")) {
            logger.warn("Skipping the {} record for {}: its content isn't one line", type, name);
            return List.of();
        }

        final StringBuilder line = new StringBuilder(name).append(". ");
        // With no TTL the parser marks the record so the SOA's minimum is sent.
        if (!noTtl) {
            line.append(ttl).append(' ');
        }
        line.append("IN ").append(type.name()).append(' ');
        if (PRIORITY_TYPES.contains(type) && !noPriority) {
            line.append(priority).append(' ');
        }
        line.append(content);

        // The root as origin, so names in the content need no trailing dot.
        final BindZone parsed = new BindZone("");
        try {
            final Parser parser = Parser.forOneRecord(line.toString(), parsed);
            parser.RRs();
            final List<RR> records = parsed.get(type, name);
            if (parser.failed() || records.isEmpty()) {
                logger.warn("Skipping the {} record for {} that couldn't be read: {}", type, name, content);
                return List.of();
            }
            return records;
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException("UTF-8 is always supported", e);
        }
    }
}
