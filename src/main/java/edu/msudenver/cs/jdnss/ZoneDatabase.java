package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Logger;

import java.io.UnsupportedEncodingException;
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
 * dot.  Content is the record's data as a zone file writes it
 * ("10 mail.example.com", "\"v=spf1 -all\""), and is read by the zone
 * file parser; an MX or SRV priority may be in prio instead.  Any database with a JDBC driver on the classpath will do; drivers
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

    // Every type a zone file can hold, bar DNSSEC's own: zones in a
    // database aren't signed.  A question about any other type gets no
    // records without a query.
    private static final Set<RRCode> READABLE_TYPES = EnumSet.of(
            RRCode.SOA, RRCode.NS, RRCode.A, RRCode.AAAA, RRCode.MX, RRCode.CNAME, RRCode.PTR,
            RRCode.TXT, RRCode.HINFO, RRCode.SRV, RRCode.CAA, RRCode.TLSA, RRCode.DS);

    // The types whose priority PowerDNS keeps in the prio column.
    private static final Set<RRCode> PRIORITY_TYPES = EnumSet.of(RRCode.MX, RRCode.SRV);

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
                    records.addAll(recordsFrom(type, rows));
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
