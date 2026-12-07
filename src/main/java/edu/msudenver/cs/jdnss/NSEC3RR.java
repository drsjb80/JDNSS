package edu.msudenver.cs.jdnss;

import java.util.HexFormat;
import java.util.Set;

/**
 * One link in a zone's chain of hashed names (RFC 5155 section 3).  Its
 * owner is the hash of a name in the zone, as a label in front of the zone's
 * own name; it names the next hash in order, and lists the types the
 * original name has.  A name whose hash falls between the two isn't there.
 *
 * @param salt in hex; empty for none
 * @param nextHashedOwnerName in base32hex
 */
record NSEC3RR(String name, int ttl, int hashAlgorithm, int flags, int iterations,
               String salt, String nextHashedOwnerName, Set<RRCode> types) implements RR {
    // Section 3.1.2.1: names between this hash and the next may be unsigned
    // delegations, which have no NSEC3 of their own.
    private static final int OPT_OUT = 0x01;

    @Override
    public RRCode type() {
        return RRCode.NSEC3;
    }

    boolean isOptOut() {
        return (flags & OPT_OUT) != 0;
    }

    /** The hash this record is for: the first label of its owner name. */
    String getHashedOwnerName() {
        return name.substring(0, name.indexOf('.'));
    }

    @Override
    public byte[] getBytes() {
        final byte[] saltBytes = HexFormat.of().parseHex(salt);
        final byte[] next = Base32Hex.decode(nextHashedOwnerName);

        byte[] a = {(byte) hashAlgorithm, (byte) flags,
                Utils.getByte(iterations, 2), Utils.getByte(iterations, 1),
                (byte) saltBytes.length};
        a = Utils.combine(a, saltBytes);
        a = Utils.combine(a, (byte) next.length);
        a = Utils.combine(a, next);
        return Utils.combine(a, TypeBitMaps.encode(types));
    }
}
