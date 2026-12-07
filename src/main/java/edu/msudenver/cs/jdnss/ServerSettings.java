package edu.msudenver.cs.jdnss;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;

/**
 * The server's validated, immutable configuration, made once from the
 * command line by fromMutable().
 *
 * @param listeners               "UDP@0.0.0.0@53" style bindings
 * @param threads                 the size of each listener's thread pool
 * @param once                    answer one query, then exit (for tests)
 * @param backlog                 how many TCP connections may wait
 * @param logLevel                how much to log
 * @param dbClass                 the JDBC driver for zones in a database; null for none
 * @param dbUrl                   where that database is
 * @param dbUser                  who to connect as
 * @param dbPass                  that user's password
 * @param serverSecret            what DNS cookies are made with (RFC 7873)
 * @param keystoreFile            the TLS key and certificate, for TLS and HTTPS
 * @param keystorePassword        its password
 * @param debugSSL                log every TLS exchange
 * @param zoneFiles               the zone files to serve
 * @param dnssecValidationEnabled check the signatures in served zones
 * @param dnssecRefuseUnsigned    answer SERVFAIL rather than send unsigned records
 */
record ServerSettings(List<String> listeners, int threads, boolean once, int backlog,
                      JDNSSLogLevels logLevel, String dbClass, String dbUrl, String dbUser,
                      Secret dbPass, Secret serverSecret, String keystoreFile,
                      Secret keystorePassword, boolean debugSSL, List<String> zoneFiles,
                      boolean dnssecValidationEnabled, boolean dnssecRefuseUnsigned) {

    private static final List<String> DEFAULT_LISTENERS =
            List.of("TLS@0.0.0.0@853", "TCP@0.0.0.0@53", "UDP@0.0.0.0@53");
    // Shorter than this is too easy to guess, so a random one is used.
    private static final int MINIMUM_SECRET_LENGTH = 16;
    private static final int RANDOM_SECRET_BYTES = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    ServerSettings {
        listeners = List.copyOf(listeners);
        zoneFiles = List.copyOf(zoneFiles);
    }

    static ServerSettings fromMutable(final JdnssArgs args) {
        final List<String> listeners = null == args.IPaddresses
                ? DEFAULT_LISTENERS : List.of(args.IPaddresses);
        final List<String> zoneFiles = null == args.additional
                ? List.of() : List.of(args.additional);

        return new ServerSettings(listeners, args.threads, args.once, args.backlog,
                args.logLevel, args.DBClass, args.DBURL, args.DBUser, new Secret(args.DBPass),
                new Secret(resolveServerSecret(args.serverSecret)), args.keystoreFile,
                new Secret(args.keystorePassword), args.debugSSL, zoneFiles,
                args.dnssecValidationEnabled, args.dnssecRefuseUnsigned);
    }

    /** The secret given, or a random one if none was given or it is too short. */
    static String resolveServerSecret(final String configuredSecret) {
        if (configuredSecret == null) {
            return randomSecret();
        }

        if (configuredSecret.length() < MINIMUM_SECRET_LENGTH) {
            JDNSS.logger.warn("Secret too short, generating random secret instead.");
            return randomSecret();
        }

        return configuredSecret;
    }

    // From SecureRandom, not an ordinary random number generator, whose
    // output can be predicted from what it gave before.
    private static String randomSecret() {
        final byte[] bytes = new byte[RANDOM_SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
