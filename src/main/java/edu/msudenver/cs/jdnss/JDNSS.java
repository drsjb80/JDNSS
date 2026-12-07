package edu.msudenver.cs.jdnss;

import edu.msudenver.cs.jclo.JCLO;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.message.ObjectMessage;

import java.io.*;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

class JDNSS {
    static final Logger logger = LogManager.getLogger("JDNSS");
    // Set by loadZones before the listeners start; null when zones come
    // only from files.  Volatile so every worker thread sees it.
    private static volatile ZoneDatabase zoneDatabase;

    static {
        ClassLoader.getSystemClassLoader().setDefaultAssertionStatus(true);
	}

    private static final Map<String, Zone> bindZones = new HashMap<>();
    // Never changed, only replaced whole by useSettings(): each reader
    // sees one complete configuration.  The defaults until then.
    private static volatile ServerSettings settings = ServerSettings.fromMutable(new JdnssArgs());

    static ServerSettings settings() {
        return settings;
    }

    /** At startup, or in a test: the configuration every part of the server reads. */
    static void useSettings(final ServerSettings newSettings) {
        settings = newSettings;
        ServerCookie.useSecret(newSettings.serverSecret());
    }

    static Thread.UncaughtExceptionHandler createUncaughtExceptionHandler() {
        return new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                System.err.print("Exception in thread \"" + t.getName());
                System.err.println(e.getLocalizedMessage());
                System.err.println(e.fillInStackTrace().toString());
            }
        };
    }

    static boolean hasConfiguredZoneSource() {
        return bindZones.size() != 0 || zoneDatabase != null;
    }

    /** The command line as JCLO reads it; ServerSettings.fromMutable checks and finishes it. */
    static JdnssArgs parseCommandLineArgs(final String[] args) {
        final JdnssArgs parsed = new JdnssArgs();
        new JCLO(parsed).parse(args);
        return parsed;
    }

    /**
     * Finds the Zone associated with the domain name passed in
     *
     * @param name the name of the domain to find
     * @return the associated Zone
     * @see Zone
     */
    static Zone getZone(String name) {
        logger.traceEntry(new ObjectMessage(name));

        // With zones only in the database there are no zone files to search.
        final String longest = bindZones.isEmpty()
                ? null : Utils.findLongest(bindZones.keySet(), name);

        if (longest == null) {
            return zoneFromDatabase(name);
        }

        Zone z = bindZones.getOrDefault(longest, null);
        if (z == null) {
            return new BindZone();
        }

        return z;
    }

    /** A zone file's zone wins; the database is asked only about other names. */
    private static Zone zoneFromDatabase(final String name) {
        final ZoneDatabase database = zoneDatabase;
        if (database == null) {
            return new BindZone();
        }
        final Optional<DBZone> zone = database.findZone(name);
        if (zone.isPresent()) {
            return zone.get();
        }
        return new BindZone();
    }

    /** The database the settings name, checked by connecting once; null for none. */
    private static ZoneDatabase databaseFrom(final ServerSettings settings) {
        if (settings.dbUrl() == null) {
            return null;
        }
        final ZoneDatabase database =
                new ZoneDatabase(settings.dbUrl(), settings.dbUser(), settings.dbPass());
        database.checkConnection();
        return database;
    }

    private static void start() {
        for (String IPAddress : settings.listeners()) {
            try {
                startListener(IPAddress.split("@"));
            } catch (UncheckedIOException e) {
                // Exit rather than run without a listener we were asked
                // for.  Listeners already started would otherwise keep the
                // JVM alive and hide the problem.
                logger.fatal(e.getMessage(), e.getCause());
                System.exit(1);
            }
        }
    }

    private static void startListener(final String[] parts) {
        switch(parts[0]) {
            case "TCP": case "TLS": TCP.listen(parts).start(); break;
            case "UDP": UDP.listen(parts).start(); break;
            case "HTTPS": new HTTPS(parts); break;
            default:
                logger.error("Invalid IP address specification");
                System.exit(-1);
                break;
        }
    }

    /** Shared with JDNSSResolver, which has its own arguments. */
    static void applyLogLevel(final JDNSSLogLevels logLevel) {
        Level level = Level.OFF;

        switch (logLevel) {
            case FATAL: level = Level.FATAL; break;
            case ERROR: level = Level.ERROR; break;
            case WARN: level = Level.WARN; break;
            case INFO: level = Level.INFO; break;
            case DEBUG: level = Level.DEBUG; break;
            case TRACE: level = Level.TRACE; break;
            case ALL: level = Level.ALL; break;
            default:
                logger.warn("Invalid log level");
                break;
        }

        Configurator.setLevel("JDNSS", level);
    }

    static String deriveZoneNameForAdditionalFile(final String additionalPath) {
        String name = new File(additionalPath).getName();

        if (name.endsWith(".db")) {
            name = name.replaceFirst("\\.db$", "");
            if (Character.isDigit(name.charAt(0))) {
                name = Utils.reverseIP(name);
                name = name + ".in-addr.arpa";
            }
        }

        return name;
    }

    static void loadAdditionalZones(final List<String> zoneFiles,
                                    final boolean dnssecValidationEnabled)
            throws UnsupportedEncodingException {
        for (String anAdditional: zoneFiles) {
            try {
                final File additionalFile = new File(anAdditional);
                String name = deriveZoneNameForAdditionalFile(anAdditional);

                logger.info("Parsing: " + anAdditional);

                BindZone zone = new BindZone(name);
                new Parser(new FileInputStream(additionalFile), zone,
                        additionalFile.getAbsoluteFile().getParentFile()).RRs();
                logger.trace(zone);

                if (dnssecValidationEnabled) {
                    logger.info("DNSSEC validation enabled for zone: " + zone.getName());
                }

                // the name of the zone can change while parsing, so use
                // the name from the zone
                bindZones.put(zone.getName(), zone);
            } catch (FileNotFoundException e) {
                logger.warn("Couldn't open file " + anAdditional + '\n' + e);
            }
        }
    }

    /** Connects to the zone database, if there is one, and reads the zone files. */
    static void loadZones(final ServerSettings settings)
            throws UnsupportedEncodingException {
        logger.traceEntry();
        logger.info("Starting JDNSS version " + new Version().getVersion());

        zoneDatabase = databaseFrom(settings);
        loadAdditionalZones(settings.zoneFiles(), settings.dnssecValidationEnabled());
    }

    /**
     * The main driver for the server; creates threads for TCP and UDP.
     */
    public static void main(String[] args) throws UnsupportedEncodingException {
        final JdnssArgs parsed = parseCommandLineArgs(args);

        if (parsed.help) {
            System.out.println(new JCLO(new JdnssArgs()).usage());
            System.exit(0);
        }
        if (parsed.version) {
            System.out.println(new Version().getVersion());
            System.exit(0);
        }

        useSettings(ServerSettings.fromMutable(parsed));
        Thread.setDefaultUncaughtExceptionHandler(createUncaughtExceptionHandler());
        applyLogLevel(settings.logLevel());
        loadZones(settings);

        if (!hasConfiguredZoneSource()) {
            logger.fatal("No zone files, traceExit.");
            System.exit(1);
        }

        start();
    }
}
