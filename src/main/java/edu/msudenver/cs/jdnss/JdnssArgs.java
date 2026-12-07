package edu.msudenver.cs.jdnss;

enum JDNSSLogLevels {OFF, FATAL, ERROR, WARN, INFO, DEBUG, TRACE, ALL}

/**
 * Command line options for JDNSS, filled in by JCLO (each field is an
 * option: --threads=4).  JCLO adds one array element each time a flag is
 * repeated, so array defaults are null here and are applied by
 * ServerSettings instead.
 *
 * Only JCLO writes these fields; everything else reads the validated,
 * immutable ServerSettings made from them.
 */
class JdnssArgs {
    boolean once = false;
    int threads = 10;
    boolean version;
    boolean help;

    /** Where to listen, "UDP@0.0.0.0@53"; see ServerSettings for the default. */
    String[] IPaddresses;
    int backlog = 4;
    JDNSSLogLevels logLevel = JDNSSLogLevels.ERROR;

    /** A JDBC URL to read zones from as well as zone files; see ZoneDatabase. */
    String DBURL;
    String DBUser;
    String DBPass;

    String serverSecret;

    String keystoreFile;
    String keystorePassword;
    boolean debugSSL;

    /** The zone files to serve. */
    String additional[];

    boolean dnssecValidationEnabled = false;
    boolean dnssecRefuseUnsigned = false;
}
