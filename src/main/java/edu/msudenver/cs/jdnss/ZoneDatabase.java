package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Zones kept in a database reached over JDBC, in two tables shaped like
 * PowerDNS's: domains (id, name) and records (domain_id, name, type,
 * content, ttl, prio).  Names are stored in lower case with no trailing
 * dot.  Any database with a JDBC driver on the classpath will do; drivers
 * register themselves, so only the URL is needed.
 *
 * Each lookup opens its own connection, so one ZoneDatabase is safe to
 * share between the worker threads.
 *
 * @param url      the JDBC URL, such as jdbc:postgresql://localhost/dns
 * @param user     who to connect as; null if the URL says, or none is needed
 * @param password that user's password
 */
record ZoneDatabase(String url, String user, Secret password) {
    private static final Logger logger = JDNSS.logger;

    // The types whose content this class can turn into records; a
    // question about any other type gets no records without a query.
    private static final Set<RRCode> READABLE_TYPES = EnumSet.of(
            RRCode.SOA, RRCode.NS, RRCode.A, RRCode.AAAA, RRCode.MX, RRCode.CNAME, RRCode.PTR);

    /** Connects once, so a wrong URL or password stops the server at startup. */
    void checkConnection() {
        try (Connection ignored = connect()) {
            logger.info("Reading zones from {}", url);
        } catch (SQLException e) {
            throw new ZoneDatabaseException("can't connect to the zone database " + url, e);
        }
    }

    /**
     * The zone nearest to a name: the one named by the most of its
     * labels, so host.lab.example.com is in lab.example.com if both that
     * and example.com are served.
     */
    Optional<DBZone> findZone(final String name) {
        String candidate = normalize(name);

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT id FROM domains WHERE name = ?")) {
            // Try the whole name, then drop one label at a time.
            while (!candidate.isEmpty()) {
                statement.setString(1, candidate);
                try (ResultSet rows = statement.executeQuery()) {
                    if (rows.next()) {
                        return Optional.of(new DBZone(candidate, rows.getInt("id"), this));
                    }
                }
                final int dot = candidate.indexOf('.');
                candidate = dot < 0 ? "" : candidate.substring(dot + 1);
            }
            return Optional.empty();
        } catch (SQLException e) {
            throw new ZoneDatabaseException("can't look up the zone for " + name, e);
        }
    }

    /** The records of one type at one name in a zone. */
    List<RR> records(final int domainId, final RRCode type, final String name) {
        if (!READABLE_TYPES.contains(type)) {
            return List.of();
        }

        final List<RR> records = new ArrayList<>();
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT name, content, ttl, prio FROM records"
                             + " WHERE domain_id = ? AND name = ? AND type = ?")) {
            statement.setInt(1, domainId);
            statement.setString(2, normalize(name));
            statement.setString(3, type.name());

            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    records.add(recordFrom(type, rows));
                }
            }
            return records;
        } catch (SQLException e) {
            throw new ZoneDatabaseException("can't read " + type + " records for " + name, e);
        }
    }

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, user, password.value());
    }

    // Names are stored as PowerDNS stores them: lower case (names match in
    // any case, RFC 4343) and without the trailing dot.
    private static String normalize(final String name) {
        final String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
    }

    private static RR recordFrom(final RRCode type, final ResultSet row) throws SQLException {
        final String name = row.getString("name");
        final String content = row.getString("content");
        // A NULL TTL reads as 0, which is a real TTL; mark it as missing,
        // so the SOA's minimum is sent instead.
        final int ttlColumn = row.getInt("ttl");
        final int ttl = row.wasNull() ? RR.NO_TTL : ttlColumn;

        return switch (type) {
            case SOA -> soaFrom(name, content, ttl);
            case NS -> new NSRR(name, ttl, content);
            case A -> new ARR(name, ttl, content);
            case AAAA -> new AAAARR(name, ttl, content);
            case MX -> new MXRR(name, ttl, content, row.getInt("prio"));
            case CNAME -> new CNAMERR(name, ttl, content);
            case PTR -> new PTRRR(name, ttl, content);
            default -> throw new IllegalArgumentException("can't read " + type + " records");
        };
    }

    // An SOA's content: primary server, contact, serial, refresh, retry,
    // expire and minimum, separated by spaces.
    private static SOARR soaFrom(final String name, final String content, final int ttl) {
        final String[] fields = content.trim().split("\\s+");
        return new SOARR(name, fields[0], fields[1],
                Integer.parseInt(fields[2]), Integer.parseInt(fields[3]),
                Integer.parseInt(fields[4]), Integer.parseInt(fields[5]),
                Integer.parseInt(fields[6]), ttl);
    }
}
