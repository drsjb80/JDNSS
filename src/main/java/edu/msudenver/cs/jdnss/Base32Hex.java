package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * "Base 32 with extended hex alphabet" (RFC 4648 section 7), as NSEC3 writes
 * its hashed names (RFC 5155 section 1.3): five bits to a character, from
 * 0-9 then A-V.  Unlike base64 it keeps the order of what it encodes, so
 * hashed names sort as the hashes do, and it fits in a DNS label, where case
 * doesn't count.  NSEC3 leaves off the "=" padding.
 */
final class Base32Hex {
    private static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUV";
    private static final Pattern BASE32HEX = Pattern.compile("[0-9A-Va-v]+");
    private static final int BITS_PER_CHARACTER = 5;
    private static final int BITS_PER_BYTE = 8;
    private static final int FIVE_BITS = 0x1f;
    private static final int EIGHT_BITS = 0xff;

    private Base32Hex() {
    }

    static boolean isBase32Hex(final String text) {
        return BASE32HEX.matcher(text).matches();
    }

    /** In upper case, as dnssec-signzone writes it. */
    static String encode(final byte[] data) {
        final StringBuilder text = new StringBuilder();
        int buffer = 0;      // bits read but not yet written
        int bitsInBuffer = 0;
        for (byte b : data) {
            buffer = buffer << BITS_PER_BYTE | (b & EIGHT_BITS);
            bitsInBuffer += BITS_PER_BYTE;
            while (bitsInBuffer >= BITS_PER_CHARACTER) {
                bitsInBuffer -= BITS_PER_CHARACTER;
                text.append(ALPHABET.charAt(buffer >> bitsInBuffer & FIVE_BITS));
            }
        }
        // The last few bits, padded with zeros on the right.
        if (bitsInBuffer > 0) {
            text.append(ALPHABET.charAt(buffer << (BITS_PER_CHARACTER - bitsInBuffer) & FIVE_BITS));
        }
        return text.toString();
    }

    static byte[] decode(final String text) {
        if (!text.isEmpty() && !isBase32Hex(text)) {
            throw new IllegalArgumentException("Not base32hex: " + text);
        }
        final String upper = text.toUpperCase(Locale.ROOT);
        final ByteArrayOutputStream data = new ByteArrayOutputStream();
        int buffer = 0;
        int bitsInBuffer = 0;
        for (int i = 0; i < upper.length(); i++) {
            buffer = buffer << BITS_PER_CHARACTER | ALPHABET.indexOf(upper.charAt(i));
            bitsInBuffer += BITS_PER_CHARACTER;
            if (bitsInBuffer >= BITS_PER_BYTE) {
                bitsInBuffer -= BITS_PER_BYTE;
                data.write(buffer >> bitsInBuffer & EIGHT_BITS);
            }
        }
        // Any bits left over are the encoder's padding.
        return data.toByteArray();
    }
}
