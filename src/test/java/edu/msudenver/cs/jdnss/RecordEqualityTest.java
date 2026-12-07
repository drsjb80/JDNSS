package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;
import java.util.Set;

/**
 * When two records are the same record.  A zone keeps every record of a set
 * but never one twice (RFC 2181 section 5), so it relies on equals and
 * hashCode: two records are equal when their name, TTL, type and every
 * part of their data are.  Each test below changes one part at a time.
 */
public class RecordEqualityTest {
    private static final String NAME = "www.example.com";
    private static final String OTHER_NAME = "ftp.example.com";
    private static final int TTL = 3600;

    private static void assertSameRecord(final RR first, final RR second) {
        Assert.assertEquals(first, second);
        Assert.assertEquals(first.hashCode(), second.hashCode());
    }

    private static void assertDifferentRecords(final RR first, final RR second) {
        Assert.assertNotEquals(first, second);
    }

    @Test
    public void aRecords() {
        RR record = new ARR(NAME, TTL, "192.0.2.1");
        assertSameRecord(record, new ARR(NAME, TTL, "192.0.2.1"));
        assertDifferentRecords(record, new ARR(OTHER_NAME, TTL, "192.0.2.1"));
        assertDifferentRecords(record, new ARR(NAME, TTL + 1, "192.0.2.1"));
        assertDifferentRecords(record, new ARR(NAME, TTL, "192.0.2.2"));
    }

    @Test
    public void aaaaRecordsWrittenTwoWaysAreOne() {
        RR record = new AAAARR(NAME, TTL, "1080::8:800:200C:417A");
        assertSameRecord(record, new AAAARR(NAME, TTL, "1080:0:0:0:8:800:200c:417a"));
        assertDifferentRecords(record, new AAAARR(OTHER_NAME, TTL, "1080::8:800:200C:417A"));
        assertDifferentRecords(record, new AAAARR(NAME, TTL + 1, "1080::8:800:200C:417A"));
        assertDifferentRecords(record, new AAAARR(NAME, TTL, "1080::8:800:200C:417B"));
    }

    @Test
    public void nameRecords() {
        RR record = new NSRR(NAME, TTL, "ns1.example.com");
        assertSameRecord(record, new NSRR(NAME, TTL, "ns1.example.com"));
        assertDifferentRecords(record, new NSRR(OTHER_NAME, TTL, "ns1.example.com"));
        assertDifferentRecords(record, new NSRR(NAME, TTL + 1, "ns1.example.com"));
        assertDifferentRecords(record, new NSRR(NAME, TTL, "ns2.example.com"));

        assertSameRecord(new CNAMERR(NAME, TTL, "host.example.com"),
                new CNAMERR(NAME, TTL, "host.example.com"));
        assertDifferentRecords(new CNAMERR(NAME, TTL, "host.example.com"),
                new CNAMERR(NAME, TTL, "other.example.com"));
        assertSameRecord(new PTRRR(NAME, TTL, "host.example.com"),
                new PTRRR(NAME, TTL, "host.example.com"));
        assertDifferentRecords(new PTRRR(NAME, TTL, "host.example.com"),
                new PTRRR(NAME, TTL, "other.example.com"));
    }

    @Test
    public void recordsOfDifferentTypesWithTheSameDataDiffer() {
        assertDifferentRecords(new NSRR(NAME, TTL, "host.example.com"),
                new CNAMERR(NAME, TTL, "host.example.com"));
        assertDifferentRecords(new CNAMERR(NAME, TTL, "host.example.com"),
                new PTRRR(NAME, TTL, "host.example.com"));
    }

    @Test
    public void soaRecords() {
        RR record = soa(NAME, "ns1.example.com", "admin.example.com", 1, 2, 3, 4, 5, TTL);
        assertSameRecord(record, soa(NAME, "ns1.example.com", "admin.example.com", 1, 2, 3, 4, 5, TTL));
        assertDifferentRecords(record, soa(OTHER_NAME, "ns1.example.com", "admin.example.com", 1, 2, 3, 4, 5, TTL));
        assertDifferentRecords(record, soa(NAME, "ns2.example.com", "admin.example.com", 1, 2, 3, 4, 5, TTL));
        assertDifferentRecords(record, soa(NAME, "ns1.example.com", "root.example.com", 1, 2, 3, 4, 5, TTL));
        assertDifferentRecords(record, soa(NAME, "ns1.example.com", "admin.example.com", 9, 2, 3, 4, 5, TTL));
        assertDifferentRecords(record, soa(NAME, "ns1.example.com", "admin.example.com", 1, 9, 3, 4, 5, TTL));
        assertDifferentRecords(record, soa(NAME, "ns1.example.com", "admin.example.com", 1, 2, 9, 4, 5, TTL));
        assertDifferentRecords(record, soa(NAME, "ns1.example.com", "admin.example.com", 1, 2, 3, 9, 5, TTL));
        assertDifferentRecords(record, soa(NAME, "ns1.example.com", "admin.example.com", 1, 2, 3, 4, 9, TTL));
        assertDifferentRecords(record, soa(NAME, "ns1.example.com", "admin.example.com", 1, 2, 3, 4, 5, TTL + 1));
    }

    private static SOARR soa(final String name, final String server, final String contact,
                             final int serial, final int refresh, final int retry,
                             final int expire, final int minimum, final int ttl) {
        return new SOARR(name, server, contact, serial, refresh, retry, expire, minimum, ttl);
    }

    @Test
    public void mxRecords() {
        RR record = new MXRR(NAME, TTL, "mail.example.com", 10);
        assertSameRecord(record, new MXRR(NAME, TTL, "mail.example.com", 10));
        assertDifferentRecords(record, new MXRR(OTHER_NAME, TTL, "mail.example.com", 10));
        assertDifferentRecords(record, new MXRR(NAME, TTL + 1, "mail.example.com", 10));
        assertDifferentRecords(record, new MXRR(NAME, TTL, "mail2.example.com", 10));
        assertDifferentRecords(record, new MXRR(NAME, TTL, "mail.example.com", 20));
    }

    @Test
    public void srvRecords() {
        RR record = new SRVRR(NAME, TTL, 10, 20, 5060, "sip.example.com");
        assertSameRecord(record, new SRVRR(NAME, TTL, 10, 20, 5060, "sip.example.com"));
        assertDifferentRecords(record, new SRVRR(OTHER_NAME, TTL, 10, 20, 5060, "sip.example.com"));
        assertDifferentRecords(record, new SRVRR(NAME, TTL + 1, 10, 20, 5060, "sip.example.com"));
        assertDifferentRecords(record, new SRVRR(NAME, TTL, 11, 20, 5060, "sip.example.com"));
        assertDifferentRecords(record, new SRVRR(NAME, TTL, 10, 21, 5060, "sip.example.com"));
        assertDifferentRecords(record, new SRVRR(NAME, TTL, 10, 20, 5061, "sip.example.com"));
        assertDifferentRecords(record, new SRVRR(NAME, TTL, 10, 20, 5060, "sip2.example.com"));
    }

    @Test
    public void txtRecords() {
        RR record = new TXTRR(NAME, TTL, List.of("first", "second"));
        assertSameRecord(record, new TXTRR(NAME, TTL, List.of("first", "second")));
        assertDifferentRecords(record, new TXTRR(OTHER_NAME, TTL, List.of("first", "second")));
        assertDifferentRecords(record, new TXTRR(NAME, TTL + 1, List.of("first", "second")));
        assertDifferentRecords(record, new TXTRR(NAME, TTL, List.of("first", "third")));
        // The same text in different strings is a different record on the wire.
        assertDifferentRecords(record, new TXTRR(NAME, TTL, "firstsecond"));
    }

    @Test
    public void longTextIsTheSameRecordAsTheStringsItIsSplitInto() {
        String text = "x".repeat(300);
        assertSameRecord(new TXTRR(NAME, TTL, text),
                new TXTRR(NAME, TTL, List.of("x".repeat(255), "x".repeat(45))));
    }

    @Test
    public void hinfoRecords() {
        RR record = new HINFORR(NAME, TTL, "x86_64", "linux");
        assertSameRecord(record, new HINFORR(NAME, TTL, "x86_64", "linux"));
        assertDifferentRecords(record, new HINFORR(OTHER_NAME, TTL, "x86_64", "linux"));
        assertDifferentRecords(record, new HINFORR(NAME, TTL + 1, "x86_64", "linux"));
        assertDifferentRecords(record, new HINFORR(NAME, TTL, "arm64", "linux"));
        assertDifferentRecords(record, new HINFORR(NAME, TTL, "x86_64", "bsd"));
    }

    @Test
    public void caaRecords() {
        RR record = new CAARR(NAME, TTL, 0, "issue", "ca.example.net");
        assertSameRecord(record, new CAARR(NAME, TTL, 0, "issue", "ca.example.net"));
        assertDifferentRecords(record, new CAARR(OTHER_NAME, TTL, 0, "issue", "ca.example.net"));
        assertDifferentRecords(record, new CAARR(NAME, TTL + 1, 0, "issue", "ca.example.net"));
        assertDifferentRecords(record, new CAARR(NAME, TTL, 128, "issue", "ca.example.net"));
        assertDifferentRecords(record, new CAARR(NAME, TTL, 0, "issuewild", "ca.example.net"));
        assertDifferentRecords(record, new CAARR(NAME, TTL, 0, "issue", "other.example.net"));
    }

    @Test
    public void tlsaRecordsCompareTheirDataNotWhereItIsKept() {
        RR record = new TLSARR(NAME, TTL, 3, 1, 1, "abcdef0123");
        assertSameRecord(record, new TLSARR(NAME, TTL, 3, 1, 1, "abcdef0123"));
        // The same bytes written in upper case are the same record.
        assertSameRecord(record, new TLSARR(NAME, TTL, 3, 1, 1, "ABCDEF0123"));
        assertDifferentRecords(record, new TLSARR(OTHER_NAME, TTL, 3, 1, 1, "abcdef0123"));
        assertDifferentRecords(record, new TLSARR(NAME, TTL + 1, 3, 1, 1, "abcdef0123"));
        assertDifferentRecords(record, new TLSARR(NAME, TTL, 2, 1, 1, "abcdef0123"));
        assertDifferentRecords(record, new TLSARR(NAME, TTL, 3, 0, 1, "abcdef0123"));
        assertDifferentRecords(record, new TLSARR(NAME, TTL, 3, 1, 2, "abcdef0123"));
        assertDifferentRecords(record, new TLSARR(NAME, TTL, 3, 1, 1, "abcdef0124"));
    }

    @Test
    public void dnskeyRecords() {
        RR record = new DNSKEYRR(NAME, TTL, 257, 3, 13, "AwEAAQ==");
        assertSameRecord(record, new DNSKEYRR(NAME, TTL, 257, 3, 13, "AwEAAQ=="));
        assertDifferentRecords(record, new DNSKEYRR(OTHER_NAME, TTL, 257, 3, 13, "AwEAAQ=="));
        assertDifferentRecords(record, new DNSKEYRR(NAME, TTL + 1, 257, 3, 13, "AwEAAQ=="));
        assertDifferentRecords(record, new DNSKEYRR(NAME, TTL, 256, 3, 13, "AwEAAQ=="));
        assertDifferentRecords(record, new DNSKEYRR(NAME, TTL, 257, 4, 13, "AwEAAQ=="));
        assertDifferentRecords(record, new DNSKEYRR(NAME, TTL, 257, 3, 8, "AwEAAQ=="));
        assertDifferentRecords(record, new DNSKEYRR(NAME, TTL, 257, 3, 13, "AwEAAg=="));
    }

    @Test
    public void dsRecordsWrittenInEitherCaseAreOne() {
        RR record = new DSRR(NAME, TTL, 12345, 13, 2, "abcdef");
        assertSameRecord(record, new DSRR(NAME, TTL, 12345, 13, 2, "ABCDEF"));
        assertDifferentRecords(record, new DSRR(OTHER_NAME, TTL, 12345, 13, 2, "abcdef"));
        assertDifferentRecords(record, new DSRR(NAME, TTL + 1, 12345, 13, 2, "abcdef"));
        assertDifferentRecords(record, new DSRR(NAME, TTL, 12346, 13, 2, "abcdef"));
        assertDifferentRecords(record, new DSRR(NAME, TTL, 12345, 8, 2, "abcdef"));
        assertDifferentRecords(record, new DSRR(NAME, TTL, 12345, 13, 1, "abcdef"));
        assertDifferentRecords(record, new DSRR(NAME, TTL, 12345, 13, 2, "abcdee"));
    }

    @Test
    public void rrsigRecords() {
        RR record = rrsig(NAME, TTL, RRCode.A, 13, 3, 300, 2000, 1000, 12345, "example.com", "AAAA");
        assertSameRecord(record, rrsig(NAME, TTL, RRCode.A, 13, 3, 300, 2000, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(OTHER_NAME, TTL, RRCode.A, 13, 3, 300, 2000, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL + 1, RRCode.A, 13, 3, 300, 2000, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.AAAA, 13, 3, 300, 2000, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 8, 3, 300, 2000, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 13, 2, 300, 2000, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 13, 3, 301, 2000, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 13, 3, 300, 2001, 1000, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 13, 3, 300, 2000, 1001, 12345, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 13, 3, 300, 2000, 1000, 12346, "example.com", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 13, 3, 300, 2000, 1000, 12345, "example.org", "AAAA"));
        assertDifferentRecords(record, rrsig(NAME, TTL, RRCode.A, 13, 3, 300, 2000, 1000, 12345, "example.com", "AAAB"));
    }

    private static RRSIG rrsig(final String name, final int ttl, final RRCode covered,
                               final int algorithm, final int labels, final int originalTtl,
                               final int expiration, final int inception, final int keyTag,
                               final String signer, final String signature) {
        return new RRSIG(name, ttl, covered, algorithm, labels, originalTtl, expiration,
                inception, keyTag, signer, signature);
    }

    @Test
    public void nsecRecords() {
        RR record = new NSECRR(NAME, TTL, "z.example.com", Set.of(RRCode.A, RRCode.RRSIG));
        assertSameRecord(record, new NSECRR(NAME, TTL, "z.example.com", Set.of(RRCode.RRSIG, RRCode.A)));
        assertDifferentRecords(record, new NSECRR(OTHER_NAME, TTL, "z.example.com", Set.of(RRCode.A, RRCode.RRSIG)));
        assertDifferentRecords(record, new NSECRR(NAME, TTL + 1, "z.example.com", Set.of(RRCode.A, RRCode.RRSIG)));
        assertDifferentRecords(record, new NSECRR(NAME, TTL, "y.example.com", Set.of(RRCode.A, RRCode.RRSIG)));
        assertDifferentRecords(record, new NSECRR(NAME, TTL, "z.example.com", Set.of(RRCode.A)));
    }

    @Test
    public void nsec3Records() {
        RR record = nsec3(NAME, TTL, 1, 0, 10, "aabb", "0123456789ABCDEF", Set.of(RRCode.A));
        assertSameRecord(record, nsec3(NAME, TTL, 1, 0, 10, "aabb", "0123456789ABCDEF", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(OTHER_NAME, TTL, 1, 0, 10, "aabb", "0123456789ABCDEF", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(NAME, TTL + 1, 1, 0, 10, "aabb", "0123456789ABCDEF", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(NAME, TTL, 2, 0, 10, "aabb", "0123456789ABCDEF", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(NAME, TTL, 1, 1, 10, "aabb", "0123456789ABCDEF", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(NAME, TTL, 1, 0, 11, "aabb", "0123456789ABCDEF", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(NAME, TTL, 1, 0, 10, "aabc", "0123456789ABCDEF", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(NAME, TTL, 1, 0, 10, "aabb", "0123456789ABCDEG", Set.of(RRCode.A)));
        assertDifferentRecords(record, nsec3(NAME, TTL, 1, 0, 10, "aabb", "0123456789ABCDEF", Set.of(RRCode.MX)));
    }

    private static NSEC3RR nsec3(final String name, final int ttl, final int algorithm,
                                 final int flags, final int iterations, final String salt,
                                 final String next, final Set<RRCode> types) {
        return new NSEC3RR(name, ttl, algorithm, flags, iterations, salt, next, types);
    }

    @Test
    public void nsec3paramRecords() {
        RR record = new NSEC3PARAMRR(NAME, TTL, 1, 0, 10, "aabb");
        assertSameRecord(record, new NSEC3PARAMRR(NAME, TTL, 1, 0, 10, "aabb"));
        assertDifferentRecords(record, new NSEC3PARAMRR(OTHER_NAME, TTL, 1, 0, 10, "aabb"));
        assertDifferentRecords(record, new NSEC3PARAMRR(NAME, TTL + 1, 1, 0, 10, "aabb"));
        assertDifferentRecords(record, new NSEC3PARAMRR(NAME, TTL, 2, 0, 10, "aabb"));
        assertDifferentRecords(record, new NSEC3PARAMRR(NAME, TTL, 1, 1, 10, "aabb"));
        assertDifferentRecords(record, new NSEC3PARAMRR(NAME, TTL, 1, 0, 11, "aabb"));
        assertDifferentRecords(record, new NSEC3PARAMRR(NAME, TTL, 1, 0, 10, "aabc"));
    }
}
