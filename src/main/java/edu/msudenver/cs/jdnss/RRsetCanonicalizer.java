package edu.msudenver.cs.jdnss;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The bytes an RRSIG's signature is over (RFC 4034 section 3.1.8.1): the
 * RRSIG's own fields up to the signature, then each record of the set as it
 * goes on the wire, in canonical form (section 6.2): the owner name in lower
 * case, the original TTL from the RRSIG, and no compression.  The records
 * are sorted by their data, and a record that appears twice is signed once
 * (section 6.3).
 */
final class RRsetCanonicalizer {
    private static final int CLASS_IN = 1;

    private RRsetCanonicalizer() {
    }

    static byte[] buildCanonicalForm(final RRSIG rrsig, final List<? extends RR> rrset) {
        final List<byte[]> sortedRdata = new ArrayList<>();
        for (final RR rr : rrset) {
            final byte[] rdata = rr.getBytes();
            if (sortedRdata.stream().noneMatch(seen -> 0 == compareRdata(seen, rdata))) {
                sortedRdata.add(rdata);
            }
        }
        sortedRdata.sort(RRsetCanonicalizer::compareRdata);

        byte[] result = buildRrsigSignedPortion(rrsig);
        for (final byte[] rdata : sortedRdata) {
            result = Utils.combine(result, canonicalRecord(rrsig, rdata));
        }
        return result;
    }

    /** Owner, type, class, original TTL, data length, data. */
    private static byte[] canonicalRecord(final RRSIG rrsig, final byte[] rdata) {
        byte[] record = canonicalName(rrsig.getName());
        record = Utils.combine(record, Utils.getTwoBytes(rrsig.getTypeCovered().getCode(), 2));
        record = Utils.combine(record, Utils.getTwoBytes(CLASS_IN, 2));
        record = Utils.combine(record, Utils.getBytes(rrsig.getOriginalttl()));
        record = Utils.combine(record, Utils.getTwoBytes(rdata.length, 2));
        return Utils.combine(record, rdata);
    }

    /** The RRSIG's fields before the signature; the times are 4 bytes each. */
    private static byte[] buildRrsigSignedPortion(final RRSIG rrsig) {
        byte[] result = Utils.getTwoBytes(rrsig.getTypeCovered().getCode(), 2);
        result = Utils.combine(result, Utils.getByte(rrsig.getAlgorithm(), 1));
        result = Utils.combine(result, Utils.getByte(rrsig.getLabels(), 1));
        result = Utils.combine(result, Utils.getBytes(rrsig.getOriginalttl()));
        result = Utils.combine(result, Utils.getBytes(rrsig.getSignatureExpiration()));
        result = Utils.combine(result, Utils.getBytes(rrsig.getSignatureInception()));
        result = Utils.combine(result, Utils.getTwoBytes(rrsig.getKeyTag(), 2));
        return Utils.combine(result, canonicalName(rrsig.getSignersName()));
    }

    private static byte[] canonicalName(final String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".") && lower.length() > 1) {
            lower = lower.substring(0, lower.length() - 1);
        }
        return DnsNameCodec.convertString(lower);
    }

    private static int compareRdata(final byte[] a, final byte[] b) {
        for (int i = 0; i < Math.min(a.length, b.length); ++i) {
            int cmp = (a[i] & 0xff) - (b[i] & 0xff);
            if (cmp != 0) {
                return cmp;
            }
        }
        return a.length - b.length;
    }
}
