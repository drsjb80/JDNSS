package edu.msudenver.cs.jdnss;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Records written the way dig writes them ("presentation format", RFC 1035
 * section 5.1), so a test can compare JDNSS's replies with dig output shown
 * in the documentation.  It knows the types the record pages show.
 */
final class DigFormat {
    private static final Map<Integer, String> TYPE_NAMES = Map.ofEntries(
            Map.entry(1, "A"), Map.entry(2, "NS"), Map.entry(5, "CNAME"), Map.entry(6, "SOA"),
            Map.entry(12, "PTR"), Map.entry(13, "HINFO"), Map.entry(15, "MX"),
            Map.entry(16, "TXT"), Map.entry(28, "AAAA"), Map.entry(33, "SRV"),
            Map.entry(52, "TLSA"), Map.entry(257, "CAA"), Map.entry(43, "DS"),
            Map.entry(46, "RRSIG"), Map.entry(47, "NSEC"), Map.entry(48, "DNSKEY"),
            Map.entry(50, "NSEC3"), Map.entry(51, "NSEC3PARAM"));
    private static final int IPV6_GROUPS = 8;

    /*
    dig breaks long base64 and hex data into pieces with spaces between, and
    versions break it in different places.  This is how many words come
    before that data, so the pieces can be joined before lines are compared.
    */
    private static final Map<String, Integer> WORDS_BEFORE_LONG_DATA = Map.of(
            "TLSA", 7,    // name TTL IN TLSA usage selector matching-type
            "DS", 7,      // name TTL IN DS key-tag algorithm digest-type
            "DNSKEY", 7,  // name TTL IN DNSKEY flags protocol algorithm
            "RRSIG", 12); // name TTL IN RRSIG type algorithm labels TTL expiration inception key-tag signer
    private static final DateTimeFormatter SIGNATURE_TIME =
            DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private DigFormat() {
    }

    static List<String> records(final List<DnsMessage.WireRecord> records) {
        List<String> lines = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            lines.add(record(record));
        }
        return lines;
    }

    /** One record: "www.example.com. 3600 IN A 192.0.2.1". */
    static String record(final DnsMessage.WireRecord record) {
        String type = TYPE_NAMES.get(record.type());
        if (null == type) {
            throw new IllegalArgumentException("DigFormat doesn't know type " + record.type());
        }
        return name(record.name()) + "\t" + record.ttl() + "\tIN\t" + type + "\t"
                + data(type, record.rdata());
    }

    private static String data(final String type, final byte[] rdata) {
        switch (type) {
            case "A":
                return ipv4(rdata);
            case "AAAA":
                return ipv6(rdata);
            case "NS": case "CNAME": case "PTR":
                return name(rdata);
            case "SOA":
                return soa(rdata);
            case "TXT": case "HINFO":
                return strings(rdata);
            case "CAA":
                // flags, the tag as a bare word, then the value in quotes
                return caa(rdata);
            case "TLSA":
                // usage, selector, matching type, then the data in hex
                return (rdata[0] & 0xff) + " " + (rdata[1] & 0xff) + " " + (rdata[2] & 0xff) + " "
                        + hex(rdata, 3);
            case "MX":
                // preference, then the mail server's name
                return u16(rdata, 0) + " " + nameAt(rdata, 2);
            case "SRV":
                // priority, weight, port, then the target's name
                return u16(rdata, 0) + " " + u16(rdata, 2) + " " + u16(rdata, 4) + " "
                        + nameAt(rdata, 6);
            case "DS":
                // key tag, algorithm, digest type, then the digest in hex
                return u16(rdata, 0) + " " + (rdata[2] & 0xff) + " " + (rdata[3] & 0xff) + " "
                        + hex(rdata, 4);
            case "DNSKEY":
                // flags, protocol, algorithm, then the public key in base64
                return u16(rdata, 0) + " " + (rdata[2] & 0xff) + " " + (rdata[3] & 0xff) + " "
                        + base64(rdata, 4);
            case "RRSIG":
                return rrsig(rdata);
            case "NSEC":
                return nsec(rdata);
            case "NSEC3":
                return nsec3(rdata);
            case "NSEC3PARAM":
                return nsec3Parameters(rdata);
            default:
                throw new IllegalArgumentException(type);
        }
    }

    private static final int TYPE_OPT = 41;
    private static final Map<Integer, String> RCODE_NAMES = Map.of(
            0, "NOERROR", 1, "FORMERR", 2, "SERVFAIL", 3, "NXDOMAIN", 4, "NOTIMP",
            5, "REFUSED", 16, "BADVERS");

    /**
     * The lines of dig's comments that say how the reply went: its status,
     * its flags and the number of records in each section, and, if it has
     * an OPT record, that record's EDNS version, flags and UDP size:
     *
     * <pre>
     * ;; -&gt;&gt;HEADER&lt;&lt;- opcode: QUERY, status: NOERROR, id: 4660
     * ;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 2
     * ; EDNS: version: 0, flags: do; udp: 1232
     * </pre>
     */
    static List<String> comments(final DnsMessage reply) {
        DnsMessage.WireRecord opt = null;
        for (DnsMessage.WireRecord record : reply.additionals()) {
            if (TYPE_OPT == record.type()) {
                opt = record;
            }
        }

        // An OPT record's TTL is the extended RCODE (the RCODE's upper 8
        // bits), the version, then the flags, of which DO is the top one
        // (RFC 6891 section 6.1.3).
        int rcode = reply.rcode();
        if (null != opt) {
            rcode |= (int) (opt.ttl() >>> 24) << 4;
        }

        List<String> lines = new ArrayList<>();
        lines.add(";; ->>HEADER<<- opcode: QUERY, status: "
                + RCODE_NAMES.getOrDefault(rcode, "RESERVED" + rcode) + ", id: " + reply.id());
        lines.add(";; flags:" + headerFlags(reply) + "; QUERY: " + reply.questions().size()
                + ", ANSWER: " + reply.answers().size() + ", AUTHORITY: "
                + reply.authorities().size() + ", ADDITIONAL: " + reply.additionals().size());
        if (null != opt) {
            boolean dnssecOk = 0 != (opt.ttl() & 0x8000);
            lines.add("; EDNS: version: " + ((opt.ttl() >>> 16) & 0xff) + ", flags:"
                    + (dnssecOk ? " do" : "") + "; udp: " + opt.rrclass());
        }
        return lines;
    }

    /** In dig's order, each with a space before it. */
    private static String headerFlags(final DnsMessage reply) {
        StringBuilder flags = new StringBuilder();
        if (reply.isResponse()) {
            flags.append(" qr");
        }
        if (reply.isAuthoritative()) {
            flags.append(" aa");
        }
        if (reply.isTruncated()) {
            flags.append(" tc");
        }
        if (reply.isRecursionDesired()) {
            flags.append(" rd");
        }
        if (reply.isRecursionAvailable()) {
            flags.append(" ra");
        }
        if (reply.isAuthenticatedData()) {
            flags.append(" ad");
        }
        if (reply.isCheckingDisabled()) {
            flags.append(" cd");
        }
        return flags.toString();
    }

    /** A name with its final dot, as dig shows it: "www.example.com.". */
    static String name(final byte[] wire) {
        String text = WireNames.toText(wire);
        return ".".equals(text) ? text : text + ".";
    }

    /**
     * Each length-prefixed string in quotes, as dig shows them: a quote or
     * backslash gets a backslash in front, and any byte that isn't
     * printable ASCII is written as a backslash and three decimal digits.
     */
    static String strings(final byte[] rdata) {
        StringBuilder text = new StringBuilder();
        int at = 0;
        while (at < rdata.length) {
            int length = rdata[at] & 0xff;
            if (text.length() > 0) {
                text.append(' ');
            }
            text.append('"');
            for (int i = at + 1; i <= at + length; i++) {
                int b = rdata[i] & 0xff;
                if ('"' == b || '\\' == b) {
                    text.append('\\').append((char) b);
                } else if (b < 0x20 || b > 0x7e) {
                    text.append(String.format("\\%03d", b));
                } else {
                    text.append((char) b);
                }
            }
            text.append('"');
            at += 1 + length;
        }
        return text.toString();
    }

    private static String caa(final byte[] rdata) {
        int tagLength = rdata[1] & 0xff;
        String tag = new String(rdata, 2, tagLength, java.nio.charset.StandardCharsets.US_ASCII);
        byte[] value = java.util.Arrays.copyOfRange(rdata, 2 + tagLength, rdata.length);
        // The value has no length byte of its own; quote it as one string.
        byte[] asString = new byte[value.length + 1];
        asString[0] = (byte) value.length;
        System.arraycopy(value, 0, asString, 1, value.length);
        return (rdata[0] & 0xff) + " " + tag + " " + strings(asString);
    }

    /**
     * The type covered, algorithm, labels, original TTL, expiration and
     * inception (as UTC times), key tag, signer, then the signature in
     * base64 (RFC 4034 section 3.2).
     */
    private static String rrsig(final byte[] rdata) {
        WireNames.NameRead signer = readName(rdata, 18);
        return typeName(u16(rdata, 0)) + " " + (rdata[2] & 0xff) + " " + (rdata[3] & 0xff) + " "
                + u32(rdata, 4) + " " + time(u32(rdata, 8)) + " " + time(u32(rdata, 12)) + " "
                + u16(rdata, 16) + " " + name(signer.wire()) + " " + base64(rdata, signer.next());
    }

    private static String time(final long secondsSince1970) {
        return SIGNATURE_TIME.format(Instant.ofEpochSecond(secondsSince1970));
    }

    /**
     * The next name, then the types in the bit maps (RFC 4034 section 4.1.2):
     * each window covers 256 types, and bit n of the window's map, counting
     * from the high bit of its first byte, is type window * 256 + n.
     */
    private static String nsec(final byte[] rdata) {
        WireNames.NameRead next = readName(rdata, 0);
        return name(next.wire()) + types(rdata, next.next());
    }

    private static String types(final byte[] rdata, final int from) {
        StringBuilder text = new StringBuilder();
        int at = from;
        while (at < rdata.length) {
            int window = rdata[at] & 0xff;
            int length = rdata[at + 1] & 0xff;
            for (int i = 0; i < length * 8; i++) {
                if (0 != (rdata[at + 2 + i / 8] & (0x80 >> (i % 8)))) {
                    text.append(' ').append(typeName(window * 256 + i));
                }
            }
            at += 2 + length;
        }
        return text.toString();
    }

    /**
     * Algorithm, flags, iterations and salt, as for NSEC3PARAM; then the next
     * hashed name in base32hex, and the types (RFC 5155 section 3.3).
     */
    private static String nsec3(final byte[] rdata) {
        int saltLength = rdata[4] & 0xff;
        int hashAt = 5 + saltLength;
        int hashLength = rdata[hashAt] & 0xff;
        byte[] hash = Arrays.copyOfRange(rdata, hashAt + 1, hashAt + 1 + hashLength);
        return nsec3Parameters(Arrays.copyOf(rdata, hashAt)) + " " + Base32Hex.encode(hash)
                + types(rdata, hashAt + 1 + hashLength);
    }

    /** Algorithm, flags, iterations, then the salt in hex, or "-" for none (section 4.3). */
    private static String nsec3Parameters(final byte[] rdata) {
        int saltLength = rdata[4] & 0xff;
        String salt = 0 == saltLength ? "-" : hex(Arrays.copyOfRange(rdata, 5, 5 + saltLength), 0);
        return (rdata[0] & 0xff) + " " + (rdata[1] & 0xff) + " " + u16(rdata, 2) + " " + salt;
    }

    /** A type's name, or "TYPE" and its number for one this doesn't know (RFC 3597). */
    private static String typeName(final int type) {
        return TYPE_NAMES.getOrDefault(type, "TYPE" + type);
    }

    private static String base64(final byte[] rdata, final int from) {
        return Base64.getEncoder().encodeToString(Arrays.copyOfRange(rdata, from, rdata.length));
    }

    private static long u32(final byte[] rdata, final int at) {
        return (long) u16(rdata, at) << 16 | u16(rdata, at + 2);
    }

    private static WireNames.NameRead readName(final byte[] rdata, final int at) {
        try {
            return WireNames.readName(rdata, at);
        } catch (MalformedMessageException e) {
            throw new IllegalArgumentException("no name at " + at, e);
        }
    }

    /**
     * A line's words, one space apart, with dig's pieces of long base64 or
     * hex data joined, so two lines that differ only in those can be compared.
     */
    static String words(final String line) {
        String[] parts = line.trim().split("\\s+");
        Integer before = parts.length > 3 ? WORDS_BEFORE_LONG_DATA.get(parts[3]) : null;
        if (null != before && parts.length > before + 1) {
            String data = String.join("", Arrays.copyOfRange(parts, before, parts.length));
            parts = Arrays.copyOf(parts, before + 1);
            parts[before] = data;
        }
        return String.join(" ", parts);
    }

    private static String hex(final byte[] rdata, final int from) {
        StringBuilder text = new StringBuilder();
        for (int i = from; i < rdata.length; i++) {
            text.append(String.format("%02X", rdata[i] & 0xff));
        }
        return text.toString();
    }

    private static int u16(final byte[] rdata, final int at) {
        return (rdata[at] & 0xff) << 8 | (rdata[at + 1] & 0xff);
    }

    private static String nameAt(final byte[] rdata, final int at) {
        try {
            return name(WireNames.readName(rdata, at).wire());
        } catch (MalformedMessageException e) {
            throw new IllegalArgumentException("no name at " + at, e);
        }
    }

    private static String ipv4(final byte[] rdata) {
        return (rdata[0] & 0xff) + "." + (rdata[1] & 0xff) + "." + (rdata[2] & 0xff) + "."
                + (rdata[3] & 0xff);
    }

    /**
     * RFC 5952's form, as dig prints it: lower case, no leading zeros, and
     * the longest run of two or more zero groups (the first, if two are as
     * long) written as "::".
     */
    static String ipv6(final byte[] rdata) {
        int[] groups = new int[IPV6_GROUPS];
        for (int i = 0; i < IPV6_GROUPS; i++) {
            groups[i] = (rdata[2 * i] & 0xff) << 8 | (rdata[2 * i + 1] & 0xff);
        }

        int bestStart = -1;
        int bestLength = 1;
        for (int start = 0; start < IPV6_GROUPS; start++) {
            int length = 0;
            while (start + length < IPV6_GROUPS && 0 == groups[start + length]) {
                length++;
            }
            if (length > bestLength) {
                bestStart = start;
                bestLength = length;
            }
        }

        StringBuilder text = new StringBuilder();
        for (int i = 0; i < IPV6_GROUPS; i++) {
            if (i == bestStart) {
                text.append("::");
                i += bestLength - 1;
                continue;
            }
            if (text.length() > 0 && ':' != text.charAt(text.length() - 1)) {
                text.append(':');
            }
            text.append(Integer.toHexString(groups[i]));
        }
        return text.toString();
    }

    private static String soa(final byte[] rdata) {
        try {
            WireNames.NameRead mname = WireNames.readName(rdata, 0);
            WireNames.NameRead rname = WireNames.readName(rdata, mname.next());
            StringBuilder text = new StringBuilder(name(mname.wire()) + " " + name(rname.wire()));
            for (int at = rname.next(); at < rname.next() + 20; at += 4) {
                long counter = (rdata[at] & 0xffL) << 24 | (rdata[at + 1] & 0xff) << 16
                        | (rdata[at + 2] & 0xff) << 8 | (rdata[at + 3] & 0xff);
                text.append(' ').append(counter);
            }
            return text.toString();
        } catch (MalformedMessageException e) {
            throw new IllegalArgumentException("not an SOA record", e);
        }
    }
}
