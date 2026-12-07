package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A TXT record (RFC 1035 section 3.3.14): one or more strings of up to 255
 * bytes each, such as "v=spf1 mx -all".
 */
record TXTRR(String name, int ttl, List<String> strings) implements RR {
    /** Each string as it was written: TXT "first" "second". */
    TXTRR {
        final List<String> pieces = new ArrayList<>();
        for (String string : strings) {
            pieces.addAll(split(string));
        }
        strings = List.copyOf(pieces);
    }

    /** One piece of text, split into strings if it is longer than 255 bytes. */
    TXTRR(final String name, final int ttl, final String text) {
        this(name, ttl, List.of(text));
    }

    /**
     * The strings joined with nothing between them, which is how SPF
     * (RFC 7208 section 3.3) and DKIM read a record split into pieces.
     */
    String text() {
        return String.join("", strings);
    }

    @Override
    public RRCode type() {
        return RRCode.TXT;
    }

    @Override
    public byte[] getBytes() {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String string : strings) {
            out.writeBytes(Utils.toCS(string));
        }
        return out.toByteArray();
    }

    /**
     * Text longer than one string can hold, such as a DKIM key, split into
     * pieces of at most 255 bytes, never in the middle of a character.
     */
    private static List<String> split(final String text) {
        final List<String> pieces = new ArrayList<>();
        int start = 0;
        int bytes = 0;
        for (int at = 0; at < text.length(); at = text.offsetByCodePoints(at, 1)) {
            final int next = text.offsetByCodePoints(at, 1);
            final int size = text.substring(at, next).getBytes(StandardCharsets.UTF_8).length;
            if (bytes + size > Utils.MAX_CHARACTER_STRING) {
                pieces.add(text.substring(start, at));
                start = at;
                bytes = 0;
            }
            bytes += size;
        }
        pieces.add(text.substring(start));
        return pieces;
    }
}
