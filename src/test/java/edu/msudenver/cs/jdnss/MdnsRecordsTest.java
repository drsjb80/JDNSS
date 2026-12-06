package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;

public class MdnsRecordsTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_PTR = 12;
    private static final int TYPE_TXT = 16;
    private static final int TYPE_AAAA = 28;
    private static final int TYPE_SRV = 33;
    private static final int CLASS_IN = 1;
    private static final int CACHE_FLUSH = 0x8000;

    private static final DnssdService WEB =
            new DnssdService("Lab Web", "_http._tcp", 8080, List.of("path=/"));

    private static MdnsRecords withService() {
        return MdnsRecords.forHost("jdnss.local", List.of(IpLiteral.parse("192.168.1.50")), WEB);
    }

    private static DnsMessage.WireRecord ofType(final List<DnsMessage.WireRecord> records,
                                                final int type) {
        for (DnsMessage.WireRecord record : records) {
            if (record.type() == type) {
                return record;
            }
        }
        throw new AssertionError("no record of type " + type);
    }

    // ---- the host ----

    @Test
    public void eachAddressBecomesARecordOfItsFamily() {
        List<DnsMessage.WireRecord> records = MdnsRecords.forHost("jdnss.local",
                List.of(IpLiteral.parse("192.168.1.50"), IpLiteral.parse("fe80::50")), null)
                .all();

        Assert.assertEquals(2, records.size());
        Assert.assertEquals(TYPE_A, records.get(0).type());
        Assert.assertEquals(TYPE_AAAA, records.get(1).type());
        Assert.assertEquals("jdnss.local", WireNames.toText(records.get(0).name()));
    }

    @Test
    public void theHostNameIsStoredInLowerCase() {
        MdnsRecords records = MdnsRecords.forHost("JDNSS.Local",
                List.of(IpLiteral.parse("192.168.1.50")), null);

        Assert.assertEquals("jdnss.local", WireNames.toText(records.hostName()));
    }

    @Test
    public void theHostNameMustBeAPlainLocalHostName() {
        for (String bad : new String[] {"jdnss", "jdnss.com", ".local", "-x.local", "x-.local",
            "a..local", "a b.local", "a".repeat(64) + ".local", "local"}) {
            Assert.assertThrows(bad, IllegalArgumentException.class,
                    () -> MdnsRecords.forHost(bad, List.of(), null));
        }
    }

    @Test
    public void longestLabelAndSubdomainsAreAllowed() {
        MdnsRecords.forHost("a".repeat(63) + ".local", List.of(), null);
        MdnsRecords.forHost("lab-3.cs.local", List.of(), null);
    }

    // ---- a service (RFC 6763) ----

    @Test
    public void aServiceHasAPointerFromItsTypeToItsInstance() {
        // Section 4.1: browsing for _http._tcp lists its instances.
        DnsMessage.WireRecord ptr = ofType(withService().all(), TYPE_PTR);

        Assert.assertEquals("_http._tcp.local", WireNames.toText(ptr.name()));
        Assert.assertArrayEquals(new WireBytes().u8(7).bytes("Lab Web".getBytes())
                .name("_http._tcp.local").toByteArray(), ptr.rdata());
    }

    @Test
    public void theInstanceNameIsOneLabelEvenWithDotsInIt() {
        // Section 4.3: dots in an instance name are just characters.
        MdnsRecords records = MdnsRecords.forHost("jdnss.local", List.of(),
                new DnssdService("v1.2", "_http._tcp", 80, List.of()));

        byte[] name = ofType(records.all(), TYPE_SRV).name();
        Assert.assertEquals(4, name[0]);
        Assert.assertEquals(4, WireNames.labelCount(name));
    }

    @Test
    public void theSrvRecordGivesThePortAndOurHostName() {
        // Section 5: priority and weight 0, then the port and target.
        DnsMessage.WireRecord srv = ofType(withService().all(), TYPE_SRV);

        Assert.assertArrayEquals(new WireBytes().u16(0).u16(0).u16(8080).name("jdnss.local")
                .toByteArray(), srv.rdata());
        // DNS text format writes a space inside a label as \032.
        Assert.assertEquals("Lab\\032Web._http._tcp.local", WireNames.toText(srv.name()));
    }

    @Test
    public void srvAndTxtAreOursAloneButPointersAreShared() {
        // RFC 6762 section 10.2: only unique records carry the cache-flush
        // bit; many hosts may have a pointer from the same service type.
        MdnsRecords records = withService();

        Assert.assertEquals(CLASS_IN | CACHE_FLUSH, ofType(records.all(), TYPE_SRV).rrclass());
        Assert.assertEquals(CLASS_IN | CACHE_FLUSH, ofType(records.all(), TYPE_TXT).rrclass());
        for (DnsMessage.WireRecord record : records.all()) {
            if (TYPE_PTR == record.type()) {
                Assert.assertEquals(CLASS_IN, record.rrclass());
                Assert.assertTrue(records.isShared(record));
            }
        }
        Assert.assertFalse(records.isShared(ofType(records.all(), TYPE_SRV)));
    }

    @Test
    public void ttlsAre120SecondsWithAHostNameAnd75MinutesWithout() {
        // RFC 6762 section 10.
        MdnsRecords records = withService();

        Assert.assertEquals(120, ofType(records.all(), TYPE_A).ttl());
        Assert.assertEquals(120, ofType(records.all(), TYPE_SRV).ttl());
        Assert.assertEquals(4500, ofType(records.all(), TYPE_TXT).ttl());
        Assert.assertEquals(4500, ofType(records.all(), TYPE_PTR).ttl());
    }

    @Test
    public void serviceTypesAreListedForBrowsers() {
        // RFC 6763 section 9: _services._dns-sd._udp points at each type.
        boolean found = false;
        for (DnsMessage.WireRecord record : withService().all()) {
            if ("_services._dns-sd._udp.local".equals(WireNames.toText(record.name()))) {
                Assert.assertArrayEquals(new WireBytes().name("_http._tcp.local").toByteArray(),
                        record.rdata());
                found = true;
            }
        }
        Assert.assertTrue(found);
    }

    @Test
    public void theUniqueNamesAreTheHostAndTheInstance() {
        // These are the names we probe for and defend.
        List<byte[]> names = withService().uniqueNames();

        Assert.assertEquals(2, names.size());
        Assert.assertEquals("jdnss.local", WireNames.toText(names.get(0)));
        Assert.assertEquals("Lab\\032Web._http._tcp.local", WireNames.toText(names.get(1)));
    }

    @Test
    public void eachUniqueNameHasItsOwnNsecRecord() {
        MdnsRecords records = withService();
        byte[] instance = records.uniqueNames().get(1);

        DnsMessage.WireRecord nsec = records.nsecFor(instance);

        // TXT is 16 and SRV 33: bits in bytes 2 and 4 of block 0.
        byte[] bitmap = new WireBytes().u8(0).u8(5).bytes(new byte[] {0, 0, (byte) 0x80, 0, 0x40})
                .toByteArray();
        byte[] rdata = nsec.rdata();
        byte[] tail = java.util.Arrays.copyOfRange(rdata, rdata.length - bitmap.length,
                rdata.length);
        Assert.assertArrayEquals(bitmap, tail);
        Assert.assertNull("shared names have none", records.nsecFor(
                new WireBytes().name("_http._tcp.local").toByteArray()));
    }
}
