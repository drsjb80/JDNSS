package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.ToString;

import java.util.HexFormat;
import java.util.Locale;

/**
 * A delegation signer (RFC 4034 section 5): kept by a parent zone at the
 * name of a signed child zone, it holds a digest of one of the child's
 * DNSKEYs.  Signed by the parent, it lets a resolver go on trusting keys
 * from the parent down into the child: the "chain of trust".
 */
@ToString
@EqualsAndHashCode(callSuper = true)
final class DSRR extends BaseRR {
    @Getter
    private final int keyTag;
    @Getter
    private final int algorithm;
    @Getter
    private final int digestType;
    @Getter
    private final String digest;

    DSRR(final String name, final int ttl, final int keyTag, final int algorithm,
         final int digestType, final String digest) {
        super(name, RRCode.DS, ttl);
        this.keyTag = keyTag;
        this.algorithm = algorithm;
        this.digestType = digestType;
        // Kept in one case, so the same digest written either way is one record.
        this.digest = digest.toUpperCase(Locale.ROOT);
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
