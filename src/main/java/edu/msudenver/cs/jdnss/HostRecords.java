package edu.msudenver.cs.jdnss;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The records an mDNS responder answers with: an A record for each of the
 * host's IPv4 addresses and an AAAA record for each IPv6 one, all for a
 * name such as "jdnss.local".
 *
 * Immutable, so every thread can share one.
 */
final class HostRecords {
    /** RFC 6762 section 10: records with a host name in them live 120 seconds. */
    static final long HOST_TTL = 120;

    private static final int TYPE_A = 1;
    private static final int TYPE_AAAA = 28;
    private static final int TYPE_NSEC = 47;
    private static final int CLASS_IN = 1;
    /**
     * RFC 6762 section 10.2: in a reply, the top bit of the class says
     * "this record set is unique to me: throw away what you had for it".
     * Our host name is ours alone, so all our records carry it.
     */
    private static final int CACHE_FLUSH = 0x8000;

    /**
     * Letters, digits and hyphens, 1 to 63 of them per label (RFC 1123
     * section 2.1), ending in ".local" (RFC 6762 section 3).  mDNS allows
     * more, such as UTF-8, but host names this plain work everywhere.
     */
    private static final Pattern HOST_NAME =
            Pattern.compile("([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+local");

    private final byte[] name;
    private final List<DnsMessage.WireRecord> records;
    private final DnsMessage.WireRecord nsec;

    private HostRecords(final byte[] name, final List<DnsMessage.WireRecord> records) {
        this.name = name.clone();
        this.records = Collections.unmodifiableList(records);
        this.nsec = nsecFor(name, records);
    }

    /**
     * @param hostName  a name ending in ".local", such as "jdnss.local"
     * @param addresses the host's addresses; IPv4 ones become A records, IPv6 ones AAAA
     * @throws IllegalArgumentException if the name isn't a plain .local host name
     */
    static HostRecords forHost(final String hostName, final List<InetAddress> addresses) {
        String lowered = hostName.toLowerCase(Locale.ROOT);
        if (!HOST_NAME.matcher(lowered).matches()) {
            throw new IllegalArgumentException("not a .local host name: " + hostName);
        }
        byte[] name = DnsNameCodec.convertString(lowered);

        List<DnsMessage.WireRecord> records = new ArrayList<>();
        for (InetAddress address : addresses) {
            int type = address instanceof Inet4Address ? TYPE_A : TYPE_AAAA;
            records.add(new DnsMessage.WireRecord(name, type, CLASS_IN | CACHE_FLUSH, HOST_TTL,
                    address.getAddress()));
        }
        return new HostRecords(name, records);
    }

    /** The host name, lowercased, in wire format. */
    byte[] name() {
        return name.clone();
    }

    /** Every record, in the order the addresses were given. */
    List<DnsMessage.WireRecord> all() {
        return records;
    }

    /**
     * RFC 6762 section 6.1: an NSEC record that says which types our name
     * has, and so that it has no others.  mDNS borrows NSEC from DNSSEC
     * only for this; nothing is signed.
     */
    DnsMessage.WireRecord nsec() {
        return nsec;
    }

    /** True if we have at least one record of this type. */
    boolean hasType(final int type) {
        for (DnsMessage.WireRecord record : records) {
            if (record.type() == type) {
                return true;
            }
        }
        return false;
    }

    /**
     * Section 6.1's restricted form: the "next name" is our own name, then
     * one type bitmap (block 0, so types 1-255), with a bit set for each
     * type we have.  The bit for NSEC itself stays clear: that marks it as
     * made up on the spot, not taken from a signed zone.
     */
    private static DnsMessage.WireRecord nsecFor(final byte[] name,
                                                 final List<DnsMessage.WireRecord> records) {
        int highestType = 0;
        for (DnsMessage.WireRecord record : records) {
            highestType = Math.max(highestType, record.type());
        }
        // The bitmap is as many bytes as it takes to reach the highest type.
        byte[] bitmap = new byte[highestType / 8 + 1];
        for (DnsMessage.WireRecord record : records) {
            int type = record.type();
            bitmap[type / 8] |= (byte) (0x80 >>> (type % 8));
        }

        byte[] rdata = new byte[name.length + 2 + bitmap.length];
        System.arraycopy(name, 0, rdata, 0, name.length);
        rdata[name.length] = 0;                           // block number
        rdata[name.length + 1] = (byte) bitmap.length;    // block length
        System.arraycopy(bitmap, 0, rdata, name.length + 2, bitmap.length);
        return new DnsMessage.WireRecord(name, TYPE_NSEC, CLASS_IN | CACHE_FLUSH, HOST_TTL, rdata);
    }
}
