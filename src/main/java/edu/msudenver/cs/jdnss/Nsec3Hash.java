package edu.msudenver.cs.jdnss;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * The hashed owner names of NSEC3 (RFC 5155 section 5).  NSEC lists a
 * zone's names in order, so anyone can walk the chain and read them all;
 * NSEC3 lists hashes of the names instead.  The hash is SHA-1 over the name,
 * in lower case as it goes on the wire, and the salt; then over that and the
 * salt again, once for each extra iteration.
 *
 * SHA-1 is the only hash algorithm NSEC3 has (number 1).  It isn't used
 * here for anything secret, only to scatter the names.
 */
final class Nsec3Hash {
    static final int SHA1 = 1;

    private Nsec3Hash() {
    }

    static byte[] hash(final String name, final byte[] salt, final int iterations) {
        final MessageDigest sha1 = sha1();
        byte[] digest = digest(sha1, canonicalWireName(name), salt);
        for (int i = 0; i < iterations; i++) {
            digest = digest(sha1, digest, salt);
        }
        return digest;
    }

    /** The hash as the first label of an NSEC3's owner name. */
    static String hashedLabel(final String name, final byte[] salt, final int iterations) {
        return Base32Hex.encode(hash(name, salt, iterations));
    }

    private static byte[] digest(final MessageDigest sha1, final byte[] data, final byte[] salt) {
        sha1.update(data);
        sha1.update(salt);
        return sha1.digest();
    }

    /** RFC 4034 section 6.2: the wire form, in lower case, without compression. */
    private static byte[] canonicalWireName(final String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".") && lower.length() > 1) {
            lower = lower.substring(0, lower.length() - 1);
        }
        return DnsNameCodec.convertString(lower);
    }

    // A security scanner may flag SHA-1 as weak; RFC 5155 allows no other.
    private static MessageDigest sha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            // Every Java platform must have SHA-1.
            throw new IllegalStateException(e);
        }
    }
}
