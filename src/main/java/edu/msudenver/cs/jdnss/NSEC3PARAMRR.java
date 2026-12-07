package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.HexFormat;

/**
 * At a zone's own name, how its NSEC3 hashes were made (RFC 5155 section
 * 4): the algorithm, the extra iterations and the salt.  A server needs
 * them to hash a name it is asked about and find the NSEC3 records that
 * prove it isn't there.
 */
@Getter
@ToString
@EqualsAndHashCode(callSuper = true)
class NSEC3PARAMRR extends BaseRR {
    private final int hashAlgorithm;
    private final int flags;
    private final int iterations;
    private final String salt;  // in hex; empty for none

    NSEC3PARAMRR(final String domain, final int ttl, final int hashAlgorithm,
                 final int flags, final int iterations, final String salt) {
        super(domain, RRCode.NSEC3PARAM, ttl);
        this.hashAlgorithm = hashAlgorithm;
        this.flags = flags;
        this.iterations = iterations;
        this.salt = salt;
    }

    byte[] getSaltBytes() {
        return HexFormat.of().parseHex(salt);
    }

    /** Algorithm, flags, iterations (2 bytes), then the salt's length and the salt. */
    @Override
    public byte[] getBytes() {
        final byte[] saltBytes = getSaltBytes();
        final byte[] a = {(byte) hashAlgorithm, (byte) flags,
                Utils.getByte(iterations, 2), Utils.getByte(iterations, 1),
                (byte) saltBytes.length};
        return Utils.combine(a, saltBytes);
    }
}
