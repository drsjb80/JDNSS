package edu.msudenver.cs.jdnss;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Records written the way dig writes them ("presentation format", RFC 1035
 * section 5.1), so a test can compare JDNSS's replies with dig output shown
 * in the documentation.  It knows the types the record pages show.
 */
final class DigFormat {
    private static final Map<Integer, String> TYPE_NAMES = Map.of(
            1, "A", 2, "NS", 5, "CNAME", 6, "SOA", 12, "PTR", 13, "HINFO", 15, "MX",
            16, "TXT", 28, "AAAA", 33, "SRV");
    private static final int IPV6_GROUPS = 8;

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
            case "MX":
                // preference, then the mail server's name
                return u16(rdata, 0) + " " + nameAt(rdata, 2);
            case "SRV":
                // priority, weight, port, then the target's name
                return u16(rdata, 0) + " " + u16(rdata, 2) + " " + u16(rdata, 4) + " "
                        + nameAt(rdata, 6);
            default:
                throw new IllegalArgumentException(type);
        }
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
