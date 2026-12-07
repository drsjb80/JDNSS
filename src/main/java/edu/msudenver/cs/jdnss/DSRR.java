package edu.msudenver.cs.jdnss;

import java.util.HexFormat;
import java.util.Locale;

/**
 * A delegation signer (RFC 4034 section 5): kept by a parent zone at the
 * name of a signed child zone, it holds a digest of one of the child's
 * DNSKEYs.  Signed by the parent, it lets a resolver go on trusting keys
 * from the parent down into the child: the "chain of trust".
 */
record DSRR(String name, int ttl, int keyTag, int algorithm, int digestType, String digest)
        implements RR {
    DSRR {
        // Kept in one case, so the same digest written either way is one record.
        digest = digest.toUpperCase(Locale.ROOT);
    }

    @Override
    public RRCode type() {
        return RRCode.DS;
    }

    /** Key tag (2 bytes), algorithm, digest type, then the digest. */
    @Override
    public byte[] getBytes() {
        byte[] a = Utils.getTwoBytes(keyTag, 2);
        a = Utils.combine(a, Utils.getByte(algorithm, 1));
        a = Utils.combine(a, Utils.getByte(digestType, 1));
        return Utils.combine(a, HexFormat.of().parseHex(digest));
    }
}
