package edu.msudenver.cs.jdnss;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Which NSEC3 records prove a "no" (RFC 5155 section 7.2).  A zone signed
 * with NSEC3 has one at the hash of each name, empty non-terminals
 * included, naming the next hash in order and listing the name's types.  To
 * find them, a name is hashed as the zone's NSEC3PARAM says.  An NSEC3
 * "matches" a name if it is at the name's hash, and "covers" it if the hash
 * falls between its own and the next.
 *
 * "No data" (section 7.2.3): the NSEC3 matching the name.
 *
 * "No such name" (section 7.2.2): the closest encloser proof, which is the
 * NSEC3 matching the nearest name above that exists, and the NSEC3 covering
 * the "next closer" name, one label longer, to show the trail stops there.
 * Then the NSEC3 covering the wildcard at the closest encloser, showing no
 * wildcard could have answered instead.
 *
 * With opt-out (section 6), an unsigned delegation needn't have an NSEC3, so
 * "no DS" there, or a referral to it, gets the closest encloser proof
 * instead of a match (sections 7.2.4 and 7.2.7), and the NSEC3 covering it
 * has the opt-out flag.
 */
final class Nsec3Proof {
    private Nsec3Proof() {
    }

    /** Whether the zone is signed with NSEC3 that this server can hash. */
    static boolean isUsedBy(final Zone zone) {
        return null != parameters(zone);
    }

    static List<NSEC3RR> forNoData(final Zone zone, final String name) {
        final NSEC3RR match = matching(zone, name);
        if (null != match) {
            return List.of(match);
        }
        return closestEncloserProof(zone, closestProvableEncloser(zone, name));
    }

    static List<NSEC3RR> forNoSuchName(final Zone zone, final String name) {
        final Encloser encloser = closestProvableEncloser(zone, name);
        final List<NSEC3RR> proof = new ArrayList<>(closestEncloserProof(zone, encloser));
        for (NSEC3RR nsec3 : covering(zone, "*." + encloser.closest())) {
            if (!proof.contains(nsec3)) {
                proof.add(nsec3);
            }
        }
        return proof;
    }

    /**
     * The nearest name above this one that has an NSEC3, and the name one
     * label below it on the way down to this one, the "next closer" name
     * (section 7.2.1): for a.b.www.example.com, www.example.com and
     * b.www.example.com.
     */
    private record Encloser(String closest, String nextCloser) {
    }

    private static Encloser closestProvableEncloser(final Zone zone, final String name) {
        String nextCloser = name;
        String candidate = parent(name);
        while (null == matching(zone, candidate) && isBelowTheZonesName(zone, candidate)) {
            nextCloser = candidate;
            candidate = parent(candidate);
        }
        return new Encloser(candidate, nextCloser);
    }

    private static List<NSEC3RR> closestEncloserProof(final Zone zone, final Encloser encloser) {
        final List<NSEC3RR> proof = new ArrayList<>();
        final NSEC3RR match = matching(zone, encloser.closest());
        if (null != match) {
            proof.add(match);
        }
        for (NSEC3RR nsec3 : covering(zone, encloser.nextCloser())) {
            if (!proof.contains(nsec3)) {
                proof.add(nsec3);
            }
        }
        return proof;
    }

    /** The NSEC3 at the name's hash, or null if there isn't one. */
    private static NSEC3RR matching(final Zone zone, final String name) {
        final String owner = hashOf(zone, name) + "." + zone.getName();
        final List<RR> records = zone.get(RRCode.NSEC3, owner);
        return records.isEmpty() ? null : (NSEC3RR) records.get(0);
    }

    /**
     * The NSEC3 whose hash and next hash fall either side of the name's.
     * Base32hex keeps the order of what it encodes, so the hashes can be
     * compared as text.  The last NSEC3 names the first as next, so it covers
     * every hash after its own, and every hash before the first.
     */
    private static List<NSEC3RR> covering(final Zone zone, final String name) {
        final NSEC3PARAMRR parameters = parameters(zone);
        final String hash = hashOf(zone, name);
        for (RR rr : zone.getAll(RRCode.NSEC3)) {
            final NSEC3RR nsec3 = (NSEC3RR) rr;
            if (!isInChain(nsec3, parameters)) {
                continue;
            }
            final String owner = nsec3.getHashedOwnerName().toUpperCase(Locale.ROOT);
            final String next = nsec3.getNextHashedOwnerName().toUpperCase(Locale.ROOT);
            final boolean isLast = next.compareTo(owner) <= 0;
            final boolean afterOwner = hash.compareTo(owner) > 0;
            final boolean beforeNext = hash.compareTo(next) < 0;
            if (isLast ? afterOwner || beforeNext : afterOwner && beforeNext) {
                return List.of(nsec3);
            }
        }
        return Collections.emptyList();
    }

    /** While a zone changes its salt, it may have NSEC3 records of two chains. */
    private static boolean isInChain(final NSEC3RR nsec3, final NSEC3PARAMRR parameters) {
        return nsec3.getHashAlgorithm() == parameters.getHashAlgorithm()
                && nsec3.getIterations() == parameters.getIterations()
                && nsec3.getSalt().equalsIgnoreCase(parameters.getSalt());
    }

    private static String hashOf(final Zone zone, final String name) {
        final NSEC3PARAMRR parameters = parameters(zone);
        return Nsec3Hash.hashedLabel(name, parameters.getSaltBytes(), parameters.getIterations());
    }

    /** The zone's NSEC3PARAM, if it has one with a hash this server knows. */
    private static NSEC3PARAMRR parameters(final Zone zone) {
        for (RR rr : zone.get(RRCode.NSEC3PARAM, zone.getName())) {
            final NSEC3PARAMRR parameters = (NSEC3PARAMRR) rr;
            if (Nsec3Hash.SHA1 == parameters.getHashAlgorithm()) {
                return parameters;
            }
        }
        return null;
    }

    private static boolean isBelowTheZonesName(final Zone zone, final String name) {
        return name.toLowerCase(Locale.ROOT).endsWith("." + zone.getName().toLowerCase(Locale.ROOT));
    }

    private static String parent(final String name) {
        return name.substring(name.indexOf('.') + 1);
    }
}
