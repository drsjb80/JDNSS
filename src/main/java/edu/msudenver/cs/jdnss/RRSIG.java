package edu.msudenver.cs.jdnss;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** A signature over the records of one name and type (RFC 4034 section 3). */
record RRSIG(String name, int ttl, RRCode typeCovered, int algorithm, int labels,
             int originalttl, int signatureExpiration, int signatureInception, int keyTag,
             String signersName, String signature) implements RR {
    @Override
    public RRCode type() {
        return RRCode.RRSIG;
    }

    @Override
    public byte[] getBytes() {
        byte[] a = new byte[0];
        a = Utils.combine(a, Utils.getTwoBytes(typeCovered.getCode(), 2));
        a = Utils.combine(a, Utils.getByte(algorithm, 1));
        a = Utils.combine(a, Utils.getByte(labels, 1));
        a = Utils.combine(a, Utils.getBytes(originalttl));
        // Each time is 4 bytes, seconds since 1970 (RFC 4034 section 3.1.5).
        a = Utils.combine(a, Utils.getBytes(signatureExpiration));
        a = Utils.combine(a, Utils.getBytes(signatureInception));
        a = Utils.combine(a, Utils.getTwoBytes(keyTag, 2));
        a = Utils.combine(a, DnsNameCodec.convertString(signersName));
        try {
            a = Utils.combine(a, Base64.getDecoder().decode(signature.getBytes(StandardCharsets.UTF_8)));
        } catch (IllegalArgumentException e) {
            throw new RuntimeException("Invalid Base64 encoding in RRSIG signature", e);
        }
        return a;
    }
}
