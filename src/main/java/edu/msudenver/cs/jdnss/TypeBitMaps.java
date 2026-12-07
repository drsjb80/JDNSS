package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.util.Set;
import java.util.TreeSet;

/**
 * The list of types in an NSEC or NSEC3 record (RFC 4034 section 4.1.2,
 * RFC 5155 section 3.2.1), which says what a name has, so a resolver can be
 * shown that it has no records of some other type.
 *
 * The 65536 types are split into 256 windows of 256 types each.  Only
 * windows with at least one type are written, in order, each as:
 *
 *   window number (1 byte), length of its map (1 byte), the map
 *
 * In a window's map, type (window * 256 + n) is bit n, counting from the
 * high bit of the first byte.  The map stops at the last byte with a bit set.
 */
final class TypeBitMaps {
    private static final int TYPES_PER_WINDOW = 256;
    private static final int BITS_PER_BYTE = 8;

    private TypeBitMaps() {
    }

    static byte[] encode(final Set<RRCode> types) {
        // Sorting the type numbers puts each window's types together, in order.
        final TreeSet<Integer> codes = new TreeSet<>();
        for (RRCode type : types) {
            codes.add(type.getCode());
        }

        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (!codes.isEmpty()) {
            final int window = codes.first() / TYPES_PER_WINDOW;
            final int highestInWindow = codes.floor(window * TYPES_PER_WINDOW + TYPES_PER_WINDOW - 1);

            final byte[] map = new byte[highestInWindow % TYPES_PER_WINDOW / BITS_PER_BYTE + 1];
            while (!codes.isEmpty() && codes.first() / TYPES_PER_WINDOW == window) {
                final int bit = codes.pollFirst() % TYPES_PER_WINDOW;
                map[bit / BITS_PER_BYTE] |= (byte) (0x80 >> (bit % BITS_PER_BYTE));
            }

            out.write(window);
            out.write(map.length);
            out.write(map, 0, map.length);
        }
        return out.toByteArray();
    }
}
