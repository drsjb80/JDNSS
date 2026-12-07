package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.HexFormat;
import java.util.Set;

/**
 * One link in a zone's chain of hashed names (RFC 5155 section 3).  Its
 * owner is the hash of a name in the zone, as a label in front of the zone's
 * own name; it names the next hash in order, and lists the types the
 * original name has.  A name whose hash falls between the two isn't there.
 */
@Getter
@ToString
@EqualsAndHashCode(callSuper = true)
class NSEC3RR extends RR {
    // Section 3.1.2.1: names between this hash and the next may be unsigned
    // delegations, which have no NSEC3 of their own.
    private static final int OPT_OUT = 0x01;

    private final int hashAlgorithm;
    private final int flags;
    private final int iterations;
    private final String salt;              // in hex; empty for none
    private final String nextHashedOwnerName;  // in base32hex
    private final Set<RRCode> types;

    NSEC3RR(final String domain, final int ttl, final int hashAlgorithm,
            final int flags, final int iterations, final String salt,
            final String nextHashedOwnerName, final Set<RRCode> types) {
        super(domain, RRCode.NSEC3, ttl);
        this.hashAlgorithm = hashAlgorithm;
        this.flags = flags;
        this.iterations = iterations;
        this.salt = salt;
        this.nextHashedOwnerName = nextHashedOwnerName;
        this.types = types;
    }

    boolean isOptOut() {
        return (flags & OPT_OUT) != 0;
    }

    /** The hash this record is for: the first label of its owner name. */
    String getHashedOwnerName() {
        return getName().substring(0, getName().indexOf('.'));
    }

    @Override
    protected byte[] getBytes() {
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
