package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

/**
 * Records that differ only in their data are different records, so a zone
 * keeps them all.  Two equal records are the same record, and kept once
 * (RFC 2181 section 5).
 */
public class RecordSetTest {
    @Test
    public void srvRecordsWithDifferentDataAreDifferent() {
        Assert.assertNotEquals(new SRVRR("_sip._udp.example.com", 3600, 10, 75, 5060, "sip1.example.com"),
                new SRVRR("_sip._udp.example.com", 3600, 10, 25, 5060, "sip2.example.com"));
        Assert.assertEquals(new SRVRR("_sip._udp.example.com", 3600, 10, 75, 5060, "sip1.example.com"),
                new SRVRR("_sip._udp.example.com", 3600, 10, 75, 5060, "sip1.example.com"));
    }

    @Test
    public void caaRecordsWithDifferentDataAreDifferent() {
        Assert.assertNotEquals(new CAARR("example.com", 3600, 0, "issue", "ca1.example.net"),
                new CAARR("example.com", 3600, 0, "issue", "ca2.example.net"));
    }

    @Test
    public void tlsaRecordsWithDifferentDataAreDifferent() {
        Assert.assertNotEquals(new TLSARR("_443._tcp.example.com", 3600, 3, 1, 1, "aa"),
                new TLSARR("_443._tcp.example.com", 3600, 3, 1, 1, "bb"));
    }

    @Test
    public void aZoneKeepsEverySrvRecordAtAName() {
        BindZone zone = new BindZone("example.com");
        zone.add("_sip._udp.example.com", new SRVRR("_sip._udp.example.com", 3600, 10, 75, 5060, "sip1.example.com"));
        zone.add("_sip._udp.example.com", new SRVRR("_sip._udp.example.com", 3600, 10, 25, 5060, "sip2.example.com"));
        zone.add("_sip._udp.example.com", new SRVRR("_sip._udp.example.com", 3600, 20, 0, 5060, "sip3.example.com"));

        Assert.assertEquals(3, zone.get(RRCode.SRV, "_sip._udp.example.com").size());
    }
}
