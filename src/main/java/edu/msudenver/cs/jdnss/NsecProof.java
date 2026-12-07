package edu.msudenver.cs.jdnss;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Which NSEC records prove a "no" (RFC 4035 section 3.1.3).  A signed zone
 * has one NSEC at each name, naming the next name in canonical order and
 * listing the types its own name has, so together they form a signed chain
 * through every name in the zone.
 *
 * "No data": the name's own NSEC, whose list of types doesn't have the one
 * asked for.  A name with no records but names below it (an "empty
 * non-terminal", such as _tcp.example.com) has no NSEC of its own, so the one
 * that covers it shows it has no types at all.
 *
 * "No such name": the NSEC that covers the name, showing nothing is there,
 * and the one that covers the wildcard at its closest encloser, showing no
 * wildcard could have answered instead.  Often one NSEC does both.
 */
final class NsecProof {
    private NsecProof() {
    }

    static List<NSECRR> forNoData(final Zone zone, final String name) {
        final List<RR> own = zone.get(RRCode.NSEC, name);
        if (!own.isEmpty()) {
            return List.of((NSECRR) own.get(0));
        }
        return covering(zone, name);
    }

    static List<NSECRR> forNoSuchName(final Zone zone, final String name) {
        final List<NSECRR> proof = new ArrayList<>(covering(zone, name));
        final String wildcard = "*." + closestEncloser(zone, name);
        for (NSECRR nsec : covering(zone, wildcard)) {
            if (!proof.contains(nsec)) {
                proof.add(nsec);
            }
        }
        return proof;
    }

    /** The NSEC whose owner and next name the name falls between, if there is one. */
    private static List<NSECRR> covering(final Zone zone, final String name) {
        for (RR rr : zone.getAll(RRCode.NSEC)) {
            final NSECRR nsec = (NSECRR) rr;
            if (CanonicalOrder.covers(nsec.getName(), nsec.getNextDomainName(), name,
                    zone.getName())) {
                return List.of(nsec);
            }
        }
        return Collections.emptyList();
    }

    /**
     * The nearest name above this one that exists (RFC 4592 section 3.3.1):
     * for nothere.example.com, example.com; for a.b.www.example.com,
     * www.example.com.  A wildcard there could have matched the name.
     */
    private static String closestEncloser(final Zone zone, final String name) {
        String candidate = parent(name);
        while (!candidate.equalsIgnoreCase(zone.getName()) && candidate.contains(".")
                && !zone.exists(candidate)) {
            candidate = parent(candidate);
        }
        return candidate;
    }

    private static String parent(final String name) {
        return name.substring(name.indexOf('.') + 1);
    }
}
