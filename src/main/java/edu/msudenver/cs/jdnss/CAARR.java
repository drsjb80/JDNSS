package edu.msudenver.cs.jdnss;

import lombok.EqualsAndHashCode;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

// Equal when their data is too, so a zone keeps every record of a set
// but never one twice (RFC 2181 section 5).
@EqualsAndHashCode(callSuper = true)
final class CAARR extends BaseRR {
    // RFC 8659 section 4.1.1.
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9]{1,15}");

    private final int flags;
    private final String tag;
    private final String value;

    CAARR(final String name, final int ttl, final int flags, final String tag,
            final String value) {
        super(name, RRCode.CAA, ttl);
        if (!TAG.matcher(tag).matches()) {
            throw new IllegalArgumentException("a CAA tag is 1 to 15 letters and digits: " + tag);
        }
        this.flags = flags;
        this.tag = tag;
        this.value = value;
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

    int getFlags() {
        return flags;
    }

    String getTag() {
        return tag;
    }

    String getValue() {
        return value;
    }
}
