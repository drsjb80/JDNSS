package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

/**
 * Reads domain names in DNS wire format (RFC 1035 section 3.1 and 4.1.4).
 *
 * Names are kept as uncompressed wire bytes (3www7example3com0) instead of
 * Strings, so labels that contain dots or non-ASCII bytes survive exactly.
 *
 * Everything here treats its input as hostile: every length is checked
 * against the buffer, and compression pointers can't loop.
 */
final class WireNames {
    private static final int MAX_NAME_LENGTH = 255;
    private static final int POINTER_MASK = 0xc0;

    private WireNames() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * The result of reading a name.
     *
     * @param wire the uncompressed name, ending with the zero-length root label
     * @param next the offset just past the name in the original message
     */
    record NameRead(byte[] wire, int next) {
        NameRead {
            wire = wire.clone();
        }

        @Override
        public byte[] wire() {
            return wire.clone();
        }
    }

    /**
     * Reads the (possibly compressed) name that starts at {@code start}.
     *
     * Loop safety: each compression pointer must jump to an offset lower
     * than anywhere this name has been read from so far.  Offsets therefore
     * strictly decrease at every jump, so reading always finishes.
     * Legitimate compressors only point at names written earlier, so this
     * rejects nothing real.
     */
    static NameRead readName(final byte[] message, final int start)
            throws MalformedMessageException {
        if (start < 0 || start >= message.length) {
            throw new MalformedMessageException("name starts outside the message");
        }

        ByteArrayOutputStream name = new ByteArrayOutputStream();
        int position = start;
        int lowestVisited = start;
        int next = -1; // where parsing resumes; fixed at the first pointer

        while (true) {
            if (position >= message.length) {
                throw new MalformedMessageException("name runs past the end of the message");
            }

            int length = message[position] & 0xff;

            if ((length & POINTER_MASK) == POINTER_MASK) {
                int target = readPointerTarget(message, position);
                if (target >= lowestVisited) {
                    throw new MalformedMessageException("compression pointer does not point backward");
                }
                if (next == -1) {
                    next = position + 2;
                }
                lowestVisited = target;
                position = target;
                continue;
            }

            if ((length & POINTER_MASK) != 0) {
                throw new MalformedMessageException("reserved label type");
            }

            if (position + 1 + length > message.length) {
                throw new MalformedMessageException("label runs past the end of the message");
            }

            name.write(message, position, 1 + length);
            if (name.size() > MAX_NAME_LENGTH) {
                throw new MalformedMessageException("name longer than 255 bytes");
            }

            position += 1 + length;

            if (length == 0) {
                if (next == -1) {
                    next = position;
                }
                return new NameRead(name.toByteArray(), next);
            }
        }
    }

    private static int readPointerTarget(final byte[] message, final int position)
            throws MalformedMessageException {
        if (position + 1 >= message.length) {
            throw new MalformedMessageException("truncated compression pointer");
        }
        return ((message[position] & 0x3f) << 8) | (message[position + 1] & 0xff);
    }

    /**
     * DNS names compare case-insensitively, but only for the ASCII letters
     * A-Z (RFC 4343).  Other bytes must match exactly.
     */
    static boolean equalsIgnoreCase(final byte[] left, final byte[] right) {
        if (left.length != right.length) {
            return false;
        }
        for (int i = 0; i < left.length; i++) {
            if (toLowerAscii(left[i]) != toLowerAscii(right[i])) {
                return false;
            }
        }
        return true;
    }

    /**
     * True if {@code name} is {@code zone} itself or a name inside it: is
     * www.example.com at or below example.com?  This is the "bailiwick"
     * test that decides which servers may speak for which names.
     *
     * Only whole labels count, so badexample.com is not below example.com.
     * Both arguments are uncompressed wire names, as DnsMessage produces.
     */
    static boolean isAtOrBelow(final byte[] name, final byte[] zone) {
        // Try each label boundary in the name: the suffix starting there is
        // a parent of the name (the last one tried is the root itself).
        int position = 0;
        while (position < name.length) {
            if (equalsIgnoreCase(Arrays.copyOfRange(name, position, name.length), zone)) {
                return true;
            }
            int length = name[position] & 0xff;
            if (length == 0) {
                return false;
            }
            position += 1 + length;
        }
        return false;
    }

    /** The number of labels, not counting the root: 2 for example.com. */
    static int labelCount(final byte[] name) {
        int count = 0;
        int position = 0;
        while (position < name.length && name[position] != 0) {
            count++;
            position += 1 + (name[position] & 0xff);
        }
        return count;
    }

    /**
     * The name with its first label removed: example.com for
     * www.example.com, and the root for com.  The root has no parent, so
     * for it the result is null.
     */
    static byte[] parentOf(final byte[] name) {
        if (name.length == 0 || name[0] == 0) {
            return null;
        }
        int firstLabelEnd = 1 + (name[0] & 0xff);
        return java.util.Arrays.copyOfRange(name, firstLabelEnd, name.length);
    }

    private static int toLowerAscii(final byte b) {
        int value = b & 0xff;
        if (value >= 'A' && value <= 'Z') {
            return value + ('a' - 'A');
        }
        return value;
    }

    /**
     * Presentation format for logging, e.g. "www.example.com".  Dots and
     * backslashes inside a label, and unprintable bytes, are escaped as in
     * RFC 1035 section 5.1 so a hostile name can't forge log lines.
     */
    static String toText(final byte[] wire) {
        StringBuilder text = new StringBuilder();
        int position = 0;

        while (position < wire.length) {
            int length = wire[position] & 0xff;
            if (length == 0) {
                break;
            }
            if (text.length() > 0) {
                text.append('.');
            }
            for (int i = position + 1; i <= position + length && i < wire.length; i++) {
                appendEscaped(text, wire[i] & 0xff);
            }
            position += 1 + length;
        }

        if (text.length() == 0) {
            return ".";
        }
        return text.toString();
    }

    private static void appendEscaped(final StringBuilder text, final int value) {
        if (value == '.' || value == '\\') {
            text.append('\\').append((char) value);
        } else if (value < 0x21 || value > 0x7e) {
            text.append(String.format("\\%03d", value));
        } else {
            text.append((char) value);
        }
    }
}
