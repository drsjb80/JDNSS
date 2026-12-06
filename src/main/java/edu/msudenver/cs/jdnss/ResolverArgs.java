package edu.msudenver.cs.jdnss;

/**
 * Command line options for JDNSSResolver, filled in by JCLO (each field is
 * an option: --forwarders=9.9.9.9).  JCLO adds one array element each time
 * a flag is repeated, so array defaults are null here and are applied by
 * ResolverSettings instead.
 *
 * Only JCLO writes these fields; everything else reads the validated,
 * immutable ResolverSettings.
 */
class ResolverArgs {
    /** Where to listen, "UDP@127.0.0.1@53"; UDP and TCP only. */
    String[] IPaddresses;
    /** Upstream resolvers as IP literals, "9.9.9.9" or "2620:fe::fe@53"; none means resolve from the root. */
    String[] forwarders;
    /** Clients allowed to use the resolver, as CIDR prefixes. */
    String[] allow;
    /** The most lookups in flight at once; more get SERVFAIL. */
    int maxConcurrent = 100;
    /** How long to wait for one upstream server, in milliseconds. */
    int upstreamTimeout = 2000;
    /** The most answers kept in the cache; 0 turns the cache off. */
    int cacheSize = 10_000;
    JDNSSLogLevels logLevel = JDNSSLogLevels.ERROR;
    String serverSecret;
    boolean help;
    boolean version;
}
