package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;

public class HostRecordsTest {
    @Test
    public void eachAddressBecomesARecordOfItsFamily() {
        List<DnsMessage.WireRecord> records = HostRecords.forHost("jdnss.local",
                List.of(IpLiteral.parse("192.168.1.50"), IpLiteral.parse("fe80::50"))).all();

        Assert.assertEquals(2, records.size());
        Assert.assertEquals(1, records.get(0).type());
        Assert.assertEquals(28, records.get(1).type());
        Assert.assertEquals("jdnss.local", WireNames.toText(records.get(0).name()));
    }

    @Test
    public void theNameIsStoredInLowerCase() {
        DnsMessage.WireRecord record = HostRecords.forHost("JDNSS.Local",
                List.of(IpLiteral.parse("192.168.1.50"))).all().get(0);

        Assert.assertEquals("jdnss.local", WireNames.toText(record.name()));
    }

    @Test
    public void theNameMustBeAPlainLocalHostName() {
        for (String bad : new String[] {"jdnss", "jdnss.com", ".local", "-x.local", "x-.local",
            "a..local", "a b.local", "a".repeat(64) + ".local", "local"}) {
            Assert.assertThrows(bad, IllegalArgumentException.class,
                    () -> HostRecords.forHost(bad, List.of()));
        }
    }

    @Test
    public void longestLabelAndSubdomainsAreAllowed() {
        HostRecords.forHost("a".repeat(63) + ".local", List.of());
        HostRecords.forHost("lab-3.cs.local", List.of());
    }
}
