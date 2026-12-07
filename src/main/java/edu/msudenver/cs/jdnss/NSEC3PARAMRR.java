package edu.msudenver.cs.jdnss;

import java.util.HexFormat;

/**
 * At a zone's own name, how its NSEC3 hashes were made (RFC 5155 section
 * 4): the algorithm, the extra iterations and the salt.  A server needs
 * them to hash a name it is asked about and find the NSEC3 records that
 * prove it isn't there.
 *
 * @param salt in hex; empty for none
 */
record NSEC3PARAMRR(String name, int ttl, int hashAlgorithm, int flags, int iterations,
                    String salt) implements RR {
    @Override
    public RRCode type() {
        return RRCode.NSEC3PARAM;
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
