package edu.msudenver.cs.jdnss;

import java.util.HexFormat;

/**
 * Which certificate a TLS service at name should present (RFC 6698).
 * Equal when their data is too, so a zone keeps every record of a set but
 * never one twice (RFC 2181 section 5).
 */
record TLSARR(String name, int ttl, int usage, int selector, int matchingType,
              String associationData) implements RR {
    TLSARR {
        // Kept as hex in lower case, so the same bytes written in either
        // case are one record.  Parsing it here also refuses data that
        // isn't hex when the zone is loaded.
        associationData = HexFormat.of().formatHex(HexFormat.of().parseHex(associationData));
    }

    @Override
    public RRCode type() {
        return RRCode.TLSA;
    }

    @Override
    public byte[] getBytes() {
        final byte[] data = HexFormat.of().parseHex(associationData);
        final byte[] bytes = new byte[3 + data.length];

        int where = 0;
        bytes[where++] = (byte) usage;
        bytes[where++] = (byte) selector;
        bytes[where++] = (byte) matchingType;

        System.arraycopy(data, 0, bytes, where, data.length);
        return bytes;
    }
}
