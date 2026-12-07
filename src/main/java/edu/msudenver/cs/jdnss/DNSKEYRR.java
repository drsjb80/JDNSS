package edu.msudenver.cs.jdnss;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** A zone's public key, which its signatures are checked with (RFC 4034 section 2). */
record DNSKEYRR(String name, int ttl, int flags, int protocol, int algorithm, String publicKey)
        implements RR {
    DNSKEYRR {
        // These are unsigned on the wire.
        if (flags < 0 || protocol < 0 || algorithm < 0) {
            throw new NumberFormatException("a DNSKEY's flags, protocol and algorithm can't be negative");
        }
    }

    @Override
    public RRCode type() {
        return RRCode.DNSKEY;
    }

    @Override
    public byte[] getBytes() {
        byte[] a = new byte[0];
        a = Utils.combine(a, Utils.getTwoBytes(flags, 2));
        a = Utils.combine(a, Utils.getByte(protocol, 1));
        a = Utils.combine(a, Utils.getByte(algorithm, 1));
        try {
            a = Utils.combine(a, Base64.getDecoder().decode(publicKey.getBytes(StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            throw new RuntimeException("Invalid Base64 encoding in DNSKEY public key", e);
        }
        return a;
    }

    /** The key tag that signatures made with this key name (RFC 4034 appendix B). */
    int calculateKeyTag() {
        if (algorithm == 1) {
            // RFC 2537: RSAMD5 uses special calculation (not implemented, deprecated)
            throw new RuntimeException("RSAMD5 (algorithm 1) key tag calculation not supported");
        }

        // RFC 4034: Sum every second octet, weighted if odd length
        final byte[] rdata = getBytes();
        int keyTag = 0;
        for (int i = 0; i < rdata.length; ++i) {
            keyTag += (i & 1) == 0 ? (rdata[i] & 0xff) << 8 : (rdata[i] & 0xff);
        }
        keyTag += (keyTag >> 16) & 0xffff;
        return keyTag & 0xffff;
    }
}
