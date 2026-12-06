package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Every record an mDNS responder answers with:
 * <ul>
 * <li>the host's addresses: an A record for each IPv4 address and an AAAA
 *     record for each IPv6 one, all for a name such as "jdnss.local";</li>
 * <li>and, if it advertises a service (RFC 6763), the records that let
 *     other machines find it:
 *     <pre>
 *     _http._tcp.local                 PTR  Lab Web._http._tcp.local
 *     Lab Web._http._tcp.local         SRV  0 0 8080 jdnss.local
 *     Lab Web._http._tcp.local         TXT  "path=/"
 *     _services._dns-sd._udp.local     PTR  _http._tcp.local
 *     </pre></li>
 * </ul>
 * Some records are ours alone ("unique": the addresses, SRV and TXT), so
 * we probe for their names and defend them.  The PTR records are
 * "shared": any number of hosts may offer an _http._tcp service.
 *
 * Immutable, so every thread can share one.
 */
final class MdnsRecords {
    // RFC 6762 section 10: records with a host name in them (as owner or
    // in the data) live 120 seconds; others 75 minutes.
    static final long HOST_TTL = 120;
    static final long OTHER_TTL = 75 * 60;

    private static final int TYPE_A = 1;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_AAAA = 28;
    private static final int TYPE_SRV = 33;
    private static final int TYPE_NSEC = 47;
    private static final int CLASS_IN = 1;
    /**
     * RFC 6762 section 10.2: in a reply, the top bit of the class says
     * "this record set is unique to me: throw away what you had for it".
     * Only unique records carry it.
     */
    private static final int CACHE_FLUSH = 0x8000;
    private static final int MAX_NAME_BYTES = 255;

    /**
     * Letters, digits and hyphens, 1 to 63 of them per label (RFC 1123
     * section 2.1), ending in ".local" (RFC 6762 section 3).  mDNS allows
     * more, such as UTF-8, but host names this plain work everywhere.
     */
    private static final Pattern HOST_NAME =
            Pattern.compile("([A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+local");

    private final byte[] hostName;
    private final List<DnsMessage.WireRecord> addresses;
    /** Null without a service. */
    private final byte[] instanceName;
    private final DnsMessage.WireRecord srv;
    private final DnsMessage.WireRecord txt;
    private final List<DnsMessage.WireRecord> unique;
    private final List<DnsMessage.WireRecord> shared;
    private final List<DnsMessage.WireRecord> all;

    private MdnsRecords(final byte[] hostName, final List<DnsMessage.WireRecord> addresses,
                        final DnssdService service) {
        this.hostName = hostName.clone();
        this.addresses = List.copyOf(addresses);

        List<DnsMessage.WireRecord> uniqueRecords = new ArrayList<>(addresses);
        List<DnsMessage.WireRecord> sharedRecords = new ArrayList<>();
        if (service == null) {
            instanceName = null;
            srv = null;
            txt = null;
        } else {
            List<String> typeLabels = new ArrayList<>(service.typeLabels());
            typeLabels.add("local");
            byte[] typeName = wireName(typeLabels);
            List<String> instanceLabels = new ArrayList<>();
            instanceLabels.add(service.instance());
            instanceLabels.addAll(typeLabels);
            instanceName = wireName(instanceLabels);

            srv = new DnsMessage.WireRecord(instanceName, TYPE_SRV, CLASS_IN | CACHE_FLUSH,
                    HOST_TTL, srvRdata(service.port(), hostName));
            txt = new DnsMessage.WireRecord(instanceName, TYPE_TXT, CLASS_IN | CACHE_FLUSH,
                    OTHER_TTL, service.textRdata());
            uniqueRecords.add(srv);
            uniqueRecords.add(txt);

            // RFC 6763 sections 4.1 and 9: browse pointers, shared with
            // every other host offering this type of service.
            sharedRecords.add(new DnsMessage.WireRecord(typeName, TYPE_PTR, CLASS_IN, OTHER_TTL,
                    instanceName));
            byte[] servicesName = wireName(List.of("_services", "_dns-sd", "_udp", "local"));
            sharedRecords.add(new DnsMessage.WireRecord(servicesName, TYPE_PTR, CLASS_IN,
                    OTHER_TTL, typeName));
        }
        this.unique = Collections.unmodifiableList(uniqueRecords);
        this.shared = Collections.unmodifiableList(sharedRecords);
        List<DnsMessage.WireRecord> everything = new ArrayList<>(uniqueRecords);
        everything.addAll(sharedRecords);
        this.all = Collections.unmodifiableList(everything);
    }

    /**
     * @param hostName  a name ending in ".local", such as "jdnss.local"
     * @param addresses the host's addresses; IPv4 ones become A records, IPv6 ones AAAA
     * @param service   a service to advertise, or null for none
     * @throws IllegalArgumentException if the host name isn't a plain .local name
     */
    static MdnsRecords forHost(final String hostName, final List<InetAddress> addresses,
                               final DnssdService service) {
        String lowered = hostName.toLowerCase(Locale.ROOT);
        if (!HOST_NAME.matcher(lowered).matches()) {
            throw new IllegalArgumentException("not a .local host name: " + hostName);
        }
        byte[] name = wireName(List.of(lowered.split("\\.")));

        List<DnsMessage.WireRecord> addressRecords = new ArrayList<>();
        for (InetAddress address : addresses) {
            int type = address instanceof Inet4Address ? TYPE_A : TYPE_AAAA;
            addressRecords.add(new DnsMessage.WireRecord(name, type, CLASS_IN | CACHE_FLUSH,
                    HOST_TTL, address.getAddress()));
        }
        return new MdnsRecords(name, addressRecords, service);
    }

    // ---- what there is ----

    /** The host name, lowercased, in wire format. */
    byte[] hostName() {
        return hostName.clone();
    }

    /** Every record: unique ones first, then shared ones. */
    List<DnsMessage.WireRecord> all() {
        return all;
    }

    /** The records only we may have: these are what we probe for and defend. */
    List<DnsMessage.WireRecord> unique() {
        return unique;
    }

    /** True for a record any number of hosts may have, such as a browse pointer. */
    boolean isShared(final DnsMessage.WireRecord record) {
        return shared.contains(record);
    }

    /** The host's A and AAAA records. */
    List<DnsMessage.WireRecord> addresses() {
        return addresses;
    }

    /** The service's SRV record, or null without a service. */
    DnsMessage.WireRecord srv() {
        return srv;
    }

    /** The service's TXT record, or null without a service. */
    DnsMessage.WireRecord txt() {
        return txt;
    }

    /** The names we own outright: the host's, and the service instance's if there is one. */
    List<byte[]> uniqueNames() {
        if (instanceName == null) {
            return List.of(hostName.clone());
        }
        return List.of(hostName.clone(), instanceName.clone());
    }

    /** True if name is the service instance's name. */
    boolean isInstanceName(final byte[] name) {
        return instanceName != null && WireNames.equalsIgnoreCase(name, instanceName);
    }

    /** True if there is at least one address record of this type. */
    boolean hasAddressType(final int type) {
        for (DnsMessage.WireRecord record : addresses) {
            if (record.type() == type) {
                return true;
            }
        }
        return false;
    }

    /** Our records with this owner name, in any case. */
    List<DnsMessage.WireRecord> named(final byte[] name) {
        List<DnsMessage.WireRecord> found = new ArrayList<>();
        for (DnsMessage.WireRecord record : all) {
            if (WireNames.equalsIgnoreCase(record.name(), name)) {
                found.add(record);
            }
        }
        return found;
    }

    /**
     * RFC 6762 section 6.1: an NSEC record saying which types one of our
     * unique names has, and so that it has no others.  mDNS borrows NSEC
     * from DNSSEC only for this; nothing is signed.  Built each time it is
     * asked for, so compare it with MdnsResponder.isSameRecord, not equals.
     *
     * @return null if name isn't one we own outright: we can't speak for
     *     a shared name, since another host may have the record
     */
    DnsMessage.WireRecord nsecFor(final byte[] name) {
        for (byte[] ours : uniqueNames()) {
            if (WireNames.equalsIgnoreCase(ours, name)) {
                return nsec(ours, named(ours));
            }
        }
        return null;
    }

    /**
     * Section 6.1's restricted form: the "next name" is the record's own
     * name, then one type bitmap (block 0, so types 1-255), with a bit set
     * for each type the name has.  The bit for NSEC itself stays clear:
     * that marks it as made up on the spot, not taken from a signed zone.
     */
    private static DnsMessage.WireRecord nsec(final byte[] name,
                                              final List<DnsMessage.WireRecord> records) {
        int highestType = 0;
        long ttl = OTHER_TTL;
        for (DnsMessage.WireRecord record : records) {
            highestType = Math.max(highestType, record.type());
            // The TTL the missing record would have had (section 6.1).
            ttl = Math.min(ttl, record.ttl());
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
        return new DnsMessage.WireRecord(name, TYPE_NSEC, CLASS_IN | CACHE_FLUSH, ttl, rdata);
    }

    // ---- building names and data ----

    /**
     * Labels in wire format, each as UTF-8 with its length in front.  A
     * label is kept whole even if it holds a dot, as an instance name may
     * ("v1.2"): RFC 6763 section 4.3.
     */
    static byte[] wireName(final List<String> labels) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String label : labels) {
            byte[] bytes = label.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < 1 || bytes.length > 63) {
                throw new IllegalArgumentException("a label must be 1 to 63 bytes: " + label);
            }
            out.write(bytes.length);
            out.writeBytes(bytes);
        }
        out.write(0);
        if (out.size() > MAX_NAME_BYTES) {
            throw new IllegalArgumentException("a name may be at most 255 bytes");
        }
        return out.toByteArray();
    }

    /** RFC 2782: priority, weight, port, target.  One SRV record: priority and weight 0. */
    private static byte[] srvRdata(final int port, final byte[] target) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DnsMessage.writeU16(out, 0);     // priority
        DnsMessage.writeU16(out, 0);     // weight
        DnsMessage.writeU16(out, port);
        out.writeBytes(target);
        return out.toByteArray();
    }
}
