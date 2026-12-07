package edu.msudenver.cs.jdnss;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Which certificate authorities may issue certificates for name (RFC 8659).
 * Equal when their data is too, so a zone keeps every record of a set but
 * never one twice (RFC 2181 section 5).
 */
record CAARR(String name, int ttl, int flags, String tag, String value) implements RR {
    // RFC 8659 section 4.1.1.
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9]{1,15}");

    CAARR {
        if (!TAG.matcher(tag).matches()) {
            throw new IllegalArgumentException("a CAA tag is 1 to 15 letters and digits: " + tag);
        }
    }

    @Override
    public RRCode type() {
        return RRCode.CAA;
    }

    @Override
    public byte[] getBytes() {
        final byte[] tagBytes = Utils.toCS(tag);
        final byte[] valueBytes = value.getBytes(StandardCharsets.UTF_8);
        final byte[] bytes = new byte[1 + tagBytes.length + valueBytes.length];

        int where = 0;
        bytes[where++] = (byte) flags;

        System.arraycopy(tagBytes, 0, bytes, where, tagBytes.length);
        where += tagBytes.length;

        System.arraycopy(valueBytes, 0, bytes, where, valueBytes.length);
        return bytes;
    }
}
