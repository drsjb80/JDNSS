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

    private HostRecords(final byte[] name, final List<DnsMessage.WireRecord> records) {
        this.name = name.clone();
        this.records = Collections.unmodifiableList(records);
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
}
