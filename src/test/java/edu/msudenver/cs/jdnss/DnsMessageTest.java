package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

public class DnsMessageTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_NS = 2;
    private static final int TYPE_CNAME = 5;
    private static final int TYPE_SOA = 6;
    private static final int TYPE_MX = 15;
    private static final int TYPE_TXT = 16;
    private static final int CLASS_IN = 1;

    // QR=1, RD=1, RA=1, rcode NXDOMAIN(3)
    private static final int RESPONSE_FLAGS = 0x8183;

    @Test
    public void parsesHeaderFields() throws Exception {
        byte[] bytes = new WireBytes().header(0xbeef, 0x8000 | 0x0400 | 0x0200 | 0x0100 | 0x0080
                | 0x0020 | 0x0010 | 3, 0, 0, 0, 0).toByteArray();

        DnsMessage message = DnsMessage.parse(bytes);

        Assert.assertEquals(0xbeef, message.id());
        Assert.assertTrue(message.isResponse());
        Assert.assertEquals(0, message.opcode());
        Assert.assertTrue(message.isAuthoritative());
        Assert.assertTrue(message.isTruncated());
        Assert.assertTrue(message.isRecursionDesired());
        Assert.assertTrue(message.isRecursionAvailable());
        Assert.assertTrue(message.isAuthenticatedData());
        Assert.assertTrue(message.isCheckingDisabled());
        Assert.assertEquals(3, message.rcode());
    }

    @Test
    public void parsesQueryFlagsAsUnset() throws Exception {
        DnsMessage message = DnsMessage.parse(new WireBytes().header(1, 0, 0, 0, 0, 0).toByteArray());

        Assert.assertFalse(message.isResponse());
        Assert.assertFalse(message.isTruncated());
        Assert.assertFalse(message.isRecursionDesired());
    }

    @Test
    public void parsesQuestion() throws Exception {
        byte[] bytes = new WireBytes().header(1, 0x0100, 1, 0, 0, 0)
                .name("www.example.com").u16(TYPE_A).u16(CLASS_IN).toByteArray();

        DnsMessage message = DnsMessage.parse(bytes);

        Assert.assertEquals(1, message.questions().size());
        DnsMessage.Question q = message.questions().get(0);
        Assert.assertEquals("www.example.com", WireNames.toText(q.name()));
        Assert.assertEquals(TYPE_A, q.type());
        Assert.assertEquals(CLASS_IN, q.qclass());
    }

    @Test
    public void parsesAnswerWithCompressedOwnerName() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 1, 1, 0, 0);
        int questionName = w.size();
        w.name("www.example.com").u16(TYPE_A).u16(CLASS_IN)
                .pointer(questionName).u16(TYPE_A).u16(CLASS_IN).u32(300)
                .u16(4).u8(192).u8(0).u8(2).u8(1);

        DnsMessage message = DnsMessage.parse(w.toByteArray());

        DnsMessage.WireRecord rr = message.answers().get(0);
        Assert.assertEquals("www.example.com", WireNames.toText(rr.name()));
        Assert.assertEquals(TYPE_A, rr.type());
        Assert.assertEquals(CLASS_IN, rr.rrclass());
        Assert.assertEquals(300, rr.ttl());
        Assert.assertArrayEquals(new byte[] {(byte) 192, 0, 2, 1}, rr.rdata());
    }

    @Test
    public void sortsRecordsIntoTheirSections() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 2, 1);
        for (int i = 0; i < 4; i++) {
            w.name("example.com").u16(TYPE_TXT).u16(CLASS_IN).u32(60).u16(2).u8(1).u8('a' + i);
        }

        DnsMessage message = DnsMessage.parse(w.toByteArray());

        Assert.assertEquals(1, message.answers().size());
        Assert.assertEquals(2, message.authorities().size());
        Assert.assertEquals(1, message.additionals().size());
        Assert.assertEquals('d', message.additionals().get(0).rdata()[1]);
    }

    @Test
    public void decompressesNameInsideCnameRdata() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 1, 1, 0, 0);
        int questionName = w.size();
        w.name("www.example.com").u16(TYPE_A).u16(CLASS_IN);
        byte[] rdata = new WireBytes().labels("web").pointer(questionName + 4).toByteArray();
        w.pointer(questionName).u16(TYPE_CNAME).u16(CLASS_IN).u32(60).u16(rdata.length).bytes(rdata);

        DnsMessage.WireRecord rr = DnsMessage.parse(w.toByteArray()).answers().get(0);

        Assert.assertArrayEquals(WireBytes.name("web.example.com", true), rr.rdata());
    }

    @Test
    public void decompressesNameInsideMxRdataAndKeepsPreference() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 1, 1, 0, 0);
        int questionName = w.size();
        w.name("example.com").u16(TYPE_MX).u16(CLASS_IN);
        byte[] rdata = new WireBytes().u16(10).labels("mail").pointer(questionName).toByteArray();
        w.pointer(questionName).u16(TYPE_MX).u16(CLASS_IN).u32(60).u16(rdata.length).bytes(rdata);

        DnsMessage.WireRecord rr = DnsMessage.parse(w.toByteArray()).answers().get(0);

        byte[] expected = new WireBytes().u16(10).name("mail.example.com").toByteArray();
        Assert.assertArrayEquals(expected, rr.rdata());
    }

    @Test
    public void decompressesBothNamesInsideSoaRdataAndKeepsCounters() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 1, 0, 1, 0);
        int questionName = w.size();
        w.name("example.com").u16(TYPE_A).u16(CLASS_IN);
        byte[] rdata = new WireBytes().labels("ns1").pointer(questionName)
                .labels("hostmaster").pointer(questionName)
                .u32(2026120501).u32(7200).u32(3600).u32(1209600).u32(300).toByteArray();
        w.pointer(questionName).u16(TYPE_SOA).u16(CLASS_IN).u32(60).u16(rdata.length).bytes(rdata);

        DnsMessage.WireRecord rr = DnsMessage.parse(w.toByteArray()).authorities().get(0);

        byte[] expected = new WireBytes().name("ns1.example.com").name("hostmaster.example.com")
                .u32(2026120501).u32(7200).u32(3600).u32(1209600).u32(300).toByteArray();
        Assert.assertArrayEquals(expected, rr.rdata());
    }

    @Test
    public void decompressesNameInsideSrvRdataAndKeepsPriorityWeightPort() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 1, 1, 0, 0);
        int questionName = w.size();
        w.name("_sip._tcp.example.com").u16(33).u16(CLASS_IN);
        byte[] rdata = new WireBytes().u16(10).u16(60).u16(5060)
                .labels("sip").pointer(questionName + 10).toByteArray();
        w.pointer(questionName).u16(33).u16(CLASS_IN).u32(60).u16(rdata.length).bytes(rdata);

        DnsMessage.WireRecord rr = DnsMessage.parse(w.toByteArray()).answers().get(0);

        byte[] expected = new WireBytes().u16(10).u16(60).u16(5060)
                .name("sip.example.com").toByteArray();
        Assert.assertArrayEquals(expected, rr.rdata());
    }

    @Test
    public void decompressesBothNamesInsideMinfoRdata() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 1, 1, 0, 0);
        int questionName = w.size();
        w.name("example.com").u16(14).u16(CLASS_IN);
        byte[] rdata = new WireBytes().labels("admin").pointer(questionName)
                .labels("errors").pointer(questionName).toByteArray();
        w.pointer(questionName).u16(14).u16(CLASS_IN).u32(60).u16(rdata.length).bytes(rdata);

        DnsMessage.WireRecord rr = DnsMessage.parse(w.toByteArray()).answers().get(0);

        byte[] expected = new WireBytes().name("admin.example.com").name("errors.example.com")
                .toByteArray();
        Assert.assertArrayEquals(expected, rr.rdata());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsEmptyRdataWhereANameIsRequired() throws Exception {
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_CNAME).u16(CLASS_IN).u32(60).u16(0)
                .toByteArray());
    }

    @Test
    public void leavesUnknownTypeRdataUntouched() throws Exception {
        // A pointer-looking byte pair inside TXT must not be treated as compression.
        byte[] rdata = {2, (byte) 0xc0, 0x0c};
        byte[] bytes = new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_TXT).u16(CLASS_IN).u32(60)
                .u16(rdata.length).bytes(rdata).toByteArray();

        Assert.assertArrayEquals(rdata, DnsMessage.parse(bytes).answers().get(0).rdata());
    }

    @Test
    public void treatsTtlWithHighBitSetAsZero() throws Exception {
        // RFC 2181 section 8
        byte[] bytes = new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_A).u16(CLASS_IN).u32(0x80000000L)
                .u16(4).u32(0).toByteArray();

        Assert.assertEquals(0, DnsMessage.parse(bytes).answers().get(0).ttl());
    }

    @Test
    public void reEncodesRecordWithoutCompression() throws Exception {
        WireBytes w = new WireBytes().header(1, RESPONSE_FLAGS, 1, 1, 0, 0);
        int questionName = w.size();
        w.name("example.com").u16(TYPE_NS).u16(CLASS_IN);
        byte[] rdata = new WireBytes().labels("ns1").pointer(questionName).toByteArray();
        w.pointer(questionName).u16(TYPE_NS).u16(CLASS_IN).u32(86400).u16(rdata.length).bytes(rdata);

        byte[] encoded = DnsMessage.parse(w.toByteArray()).answers().get(0).toBytes();

        byte[] target = WireBytes.name("ns1.example.com", true);
        byte[] expected = new WireBytes().name("example.com").u16(TYPE_NS).u16(CLASS_IN)
                .u32(86400).u16(target.length).bytes(target).toByteArray();
        Assert.assertArrayEquals(expected, encoded);
    }

    @Test
    public void questionEncodesToWireFormat() throws Exception {
        byte[] bytes = new WireBytes().header(1, 0, 1, 0, 0, 0)
                .name("example.com").u16(TYPE_A).u16(CLASS_IN).toByteArray();

        byte[] encoded = DnsMessage.parse(bytes).questions().get(0).toBytes();

        Assert.assertArrayEquals(new WireBytes().name("example.com").u16(TYPE_A).u16(CLASS_IN)
                .toByteArray(), encoded);
    }

    @Test
    public void returnedArraysAreDefensiveCopies() throws Exception {
        byte[] bytes = new WireBytes().header(1, RESPONSE_FLAGS, 1, 1, 0, 0)
                .name("example.com").u16(TYPE_A).u16(CLASS_IN)
                .name("example.com").u16(TYPE_A).u16(CLASS_IN).u32(60).u16(4).u32(0x01020304L)
                .toByteArray();
        DnsMessage message = DnsMessage.parse(bytes);

        message.answers().get(0).rdata()[0] = 99;
        message.answers().get(0).name()[1] = 'X';
        message.questions().get(0).name()[1] = 'X';

        Assert.assertEquals(1, message.answers().get(0).rdata()[0]);
        Assert.assertEquals('e', message.answers().get(0).name()[1]);
        Assert.assertEquals('e', message.questions().get(0).name()[1]);
    }

    @Test(expected = UnsupportedOperationException.class)
    public void sectionListsAreUnmodifiable() throws Exception {
        DnsMessage message = DnsMessage.parse(new WireBytes().header(1, 0, 0, 0, 0, 0).toByteArray());
        message.answers().clear();
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsMessageShorterThanHeader() throws Exception {
        DnsMessage.parse(new byte[11]);
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsCountsLargerThanContent() throws Exception {
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0).toByteArray());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsQuestionMissingTypeAndClass() throws Exception {
        DnsMessage.parse(new WireBytes().header(1, 0, 1, 0, 0, 0).name("example.com").u8(0)
                .toByteArray());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsRecordMissingFixedFields() throws Exception {
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_A).u16(CLASS_IN).toByteArray());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsRdataLengthPastEnd() throws Exception {
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_A).u16(CLASS_IN).u32(60).u16(4).u8(1)
                .toByteArray());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsNameInRdataThatOverrunsRdataLength() throws Exception {
        // rdlength says 2, but the CNAME target inside is longer
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_CNAME).u16(CLASS_IN).u32(60).u16(2)
                .name("www.example.com").toByteArray());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsRdataWithBytesAfterTheName() throws Exception {
        byte[] rdata = new WireBytes().name("ns1.example.com").u8(0xff).toByteArray();
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_NS).u16(CLASS_IN).u32(60).u16(rdata.length)
                .bytes(rdata).toByteArray());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsSoaWithShortCounterBlock() throws Exception {
        byte[] rdata = new WireBytes().name("ns1.example.com").name("hostmaster.example.com")
                .u32(1).u32(2).toByteArray();
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_SOA).u16(CLASS_IN).u32(60).u16(rdata.length)
                .bytes(rdata).toByteArray());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsMxWithNoRoomForPreference() throws Exception {
        DnsMessage.parse(new WireBytes().header(1, RESPONSE_FLAGS, 0, 1, 0, 0)
                .name("example.com").u16(TYPE_MX).u16(CLASS_IN).u32(60).u16(1).u8(0)
                .toByteArray());
    }

    @Test
    public void optRecordTtlFieldIsKeptWhole() throws Exception {
        // In an OPT record the "TTL" holds the extended RCODE, version and
        // flags, so the RFC 2181 rule for real TTLs (top bit set means 0)
        // must not touch it.
        byte[] message = new WireBytes().header(1, 0, 0, 0, 0, 1)
                .u8(0).u16(41).u16(1232).u32(0x80000000L).u16(0).toByteArray();

        Assert.assertEquals(0x80000000L, DnsMessage.parse(message).additionals().get(0).ttl());
    }

    @Test
    public void ttlsCountDownInEverySectionButNeverBelowZero() throws Exception {
        // A cached answer is served with each TTL reduced by its age in the
        // cache (RFC 1035 section 3.2.1).  The OPT record's "TTL" holds
        // EDNS flags, not a time, so it is left alone.
        byte[] message = new WireBytes().header(7, 0x8180, 1, 1, 1, 2)
                .name("a.test").u16(1).u16(1)
                .name("a.test").u16(1).u16(1).u32(300).u16(4).u32(0x01020304)
                .name("test").u16(2).u16(1).u32(50).u16(2).u16(0xc000 | 12)
                .name("ns.test").u16(1).u16(1).u32(30).u16(4).u32(0x05060708)
                .u8(0).u16(41).u16(1232).u32(0x8000).u16(0).toByteArray();
        DnsMessage original = DnsMessage.parse(message);

        DnsMessage aged = original.withTtlsReducedBy(40);

        Assert.assertEquals(260, aged.answers().get(0).ttl());
        Assert.assertEquals(10, aged.authorities().get(0).ttl());
        Assert.assertEquals("not below zero", 0, aged.additionals().get(0).ttl());
        Assert.assertEquals("OPT untouched", 0x8000, aged.additionals().get(1).ttl());
        Assert.assertEquals(original.rcode(), aged.rcode());
        Assert.assertEquals(original.flags(), aged.flags());
        Assert.assertEquals(1, aged.questions().size());
        Assert.assertEquals("the original is unchanged", 300, original.answers().get(0).ttl());
    }
}
