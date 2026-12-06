package edu.msudenver.cs.jdnss;

import edu.msudenver.cs.jclo.JCLO;
import org.apache.logging.log4j.Logger;

import java.io.UncheckedIOException;
import java.util.concurrent.Executors;

/**
 * A recursive resolver, run separately from the authoritative JDNSS server
 * (in the style of NSD/Unbound and the PowerDNS Authoritative Server and
 * Recursor).  It never reads zone files, and the authoritative server never
 * resolves, so neither can be used to attack the other.
 *
 * With --forwarders it passes questions to those upstream resolvers;
 * without, it finds answers itself, starting at the root servers:
 *
 *   java -cp jdnss.jar edu.msudenver.cs.jdnss.JDNSSResolver \
 *       --IPaddresses=UDP@127.0.0.1@5300
 *   java -cp jdnss.jar edu.msudenver.cs.jdnss.JDNSSResolver \
 *       --forwarders=9.9.9.9,149.112.112.112 --IPaddresses=UDP@127.0.0.1@5300
 *
 * Each query runs on its own virtual thread.  Virtual threads are cheap, so
 * the concurrency limit lives in RecursiveQueryHandler (a Semaphore)
 * instead of in a fixed-size pool.
 */
final class JDNSSResolver {
    private static final Logger logger = JDNSS.logger;

    private JDNSSResolver() {
        throw new UnsupportedOperationException("Run main()");
    }

    public static void main(final String[] args) {
        ResolverArgs resolverArgs = new ResolverArgs();
        JCLO jclo = new JCLO(resolverArgs);
        jclo.parse(args);

        if (resolverArgs.help) {
            System.out.println(jclo.usage());
            return;
        }
        if (resolverArgs.version) {
            System.out.println(new Version().getVersion());
            return;
        }

        JDNSS.applyLogLevel(resolverArgs.logLevel);

        ResolverSettings settings;
        try {
            settings = ResolverSettings.from(resolverArgs);
        } catch (IllegalArgumentException e) {
            System.err.println("JDNSSResolver: " + e.getMessage());
            System.exit(1);
            return;
        }

        // ServerCookie reads the cookie secret from JDNSS's own arguments.
        JDNSS.jargs.serverSecret = JDNSS.resolveServerSecret(resolverArgs.serverSecret);

        start(settings);
    }

    static RecursiveQueryHandler buildHandler(final ResolverSettings settings) {
        if (settings.allowList().allowsEveryone()) {
            logger.warn("--allow includes every address: this is an open resolver and can be "
                    + "abused for DDoS amplification");
        }

        return new RecursiveQueryHandler(settings.allowList(), buildResolver(settings),
                settings.maxConcurrent());
    }

    /**
     * Forward if forwarders were given; otherwise resolve from the root
     * servers.  Either way, answers are cached unless the cache size is 0.
     */
    static Resolver buildResolver(final ResolverSettings settings) {
        UpstreamTransport transport = new NetworkUpstreamTransport(settings.upstreamTimeoutMillis());
        Resolver resolver;
        if (settings.forwarders().isEmpty()) {
            logger.info("No forwarders given: resolving iteratively from the root servers");
            resolver = new IterativeResolver(transport);
        } else {
            resolver = new Forwarder(settings.forwarders(), transport);
        }

        if (0 == settings.cacheSize()) {
            return resolver;
        }
        return new CachingResolver(resolver, settings.cacheSize());
    }

    private static void start(final ResolverSettings settings) {
        RecursiveQueryHandler handler = buildHandler(settings);

        for (String listener : settings.listeners()) {
            String[] parts = listener.split("@");
            try {
                startListener(parts, handler);
                logger.info("Resolver listening on {}", listener);
            } catch (UncheckedIOException e) {
                // Exit rather than run without a listener we were asked
                // for: listeners already started would otherwise keep the
                // JVM alive and hide the problem.
                logger.fatal(e.getMessage(), e.getCause());
                System.exit(1);
            }
        }
    }

    private static void startListener(final String[] parts, final QueryHandler handler) {
        if ("UDP".equals(parts[0])) {
            new UDP(parts, handler, Executors::newVirtualThreadPerTaskExecutor).start();
        } else {
            TCP.listen(parts, handler, Executors::newVirtualThreadPerTaskExecutor).start();
        }
    }
}
