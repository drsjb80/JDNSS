package edu.msudenver.cs.jdnss;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The order DNSSEC puts names in (RFC 4034 section 6.1).  The NSEC records
 * of a zone form a chain in this order, each naming the next, so a name that
 * falls between two neighbours in the chain can be shown not to exist.
 *
 * Names are compared label by label from the right, as in a phone book
 * sorted by surname: example.com, then a.example.com, then
 * b.a.example.com, then z.example.com.  Labels are compared as lower case
 * bytes, and a name sorts before the names below it.
 */
final class CanonicalOrder {
    private CanonicalOrder() {
    }

    /** Negative, zero or positive, as first is before, the same as, or after second. */
    static int compare(final String first, final String second) {
        final String[] firstLabels = labels(first);
        final String[] secondLabels = labels(second);

        int i = firstLabels.length - 1;
        int j = secondLabels.length - 1;
        while (i >= 0 && j >= 0) {
            final int byLabel = compareLabels(firstLabels[i], secondLabels[j]);
            if (byLabel != 0) {
                return byLabel;
            }
            i--;
            j--;
        }
        // One name ends the other: the shorter, the parent, comes first.
        return Integer.compare(firstLabels.length, secondLabels.length);
    }

    /**
     * Whether the NSEC record at owner, naming next, shows that name doesn't
     * exist: that is, name falls strictly between them.  The last NSEC in a
     * zone names the zone itself as next, so it covers every name after it.
     */
    static boolean covers(final String owner, final String next, final String name,
                          final String zoneName) {
        final boolean afterOwner = compare(owner, name) < 0;
        final boolean isLast = compare(next, zoneName) == 0;
        return afterOwner && (isLast || compare(name, next) < 0);
    }

    private static String[] labels(final String name) {
        String trimmed = name;
        if (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        if (trimmed.isEmpty()) {
            return new String[0]; // the root
        }
        return trimmed.split("\\.");
    }

    /** Byte by byte, unsigned, in lower case; a label sorts before longer ones it starts. */
    private static int compareLabels(final String first, final String second) {
        final byte[] a = first.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        final byte[] b = second.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        final int shorter = Math.min(a.length, b.length);
        for (int k = 0; k < shorter; k++) {
            final int byByte = Integer.compare(a[k] & 0xff, b[k] & 0xff);
            if (byByte != 0) {
                return byByte;
            }
        }
        return Integer.compare(a.length, b.length);
    }
}
