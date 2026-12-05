package edu.msudenver.cs.jdnss;

import java.net.InetSocketAddress;
import java.util.List;

/**
 * Where iterative resolution starts: the IPv4 addresses of the thirteen
 * root name servers, a.root-servers.net through m.root-servers.net.
 *
 * Source: https://www.internic.net/domain/named.root (IANA).  These change
 * very rarely (b.root-servers.net moved to 170.247.170.2 in November 2023);
 * if one goes stale, the others still work, since any one root server
 * can answer.  A resolver could also refresh this list at startup ("root
 * priming", RFC 8109), which this one does not do yet.
 *
 * IPv4 only for now, so the resolver needs IPv4 connectivity.
 */
final class RootHints {
    static final List<InetSocketAddress> SERVERS = List.of(
            root("198.41.0.4"),       // a.root-servers.net, Verisign
            root("170.247.170.2"),    // b, USC-ISI
            root("192.33.4.12"),      // c, Cogent
            root("199.7.91.13"),      // d, University of Maryland
            root("192.203.230.10"),   // e, NASA Ames
            root("192.5.5.241"),      // f, ISC
            root("192.112.36.4"),     // g, US DoD
            root("198.97.190.53"),    // h, US Army Research Lab
            root("192.36.148.17"),    // i, Netnod
            root("192.58.128.30"),    // j, Verisign
            root("193.0.14.129"),     // k, RIPE NCC
            root("199.7.83.42"),      // l, ICANN
            root("202.12.27.33"));    // m, WIDE Project

    private RootHints() {
        throw new UnsupportedOperationException("Constants only");
    }

    private static InetSocketAddress root(final String ip) {
        return new InetSocketAddress(IpLiteral.parse(ip), 53);
    }
}
