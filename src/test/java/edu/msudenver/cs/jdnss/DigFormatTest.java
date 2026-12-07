package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

/** The helpers RecordExamplesTest uses to write replies the way dig does. */
public class DigFormatTest {
    @Test
    public void ipv6IsWrittenTheWayRfc5952Says() {
        Assert.assertEquals("2001:db8::1", DigFormat.ipv6(Utils.IPV6("2001:0db8:0:0:0:0:0:1")));
        Assert.assertEquals("2001:db8:0:1::5", DigFormat.ipv6(Utils.IPV6("2001:db8:0:1:0:0:0:5")));
        Assert.assertEquals("::", DigFormat.ipv6(Utils.IPV6("::")));
        Assert.assertEquals("::1", DigFormat.ipv6(Utils.IPV6("::1")));
        Assert.assertEquals("fe80::", DigFormat.ipv6(Utils.IPV6("fe80::")));
        Assert.assertEquals("a single zero group isn't shortened",
                "2001:db8:0:1:1:1:1:1", DigFormat.ipv6(Utils.IPV6("2001:db8:0:1:1:1:1:1")));
        Assert.assertEquals("the first of two equal runs",
                "2001::1:0:0:1:1", DigFormat.ipv6(Utils.IPV6("2001:0:0:1:0:0:1:1")));
        Assert.assertEquals("the longer of two runs",
                "2001:0:1::1", DigFormat.ipv6(Utils.IPV6("2001:0:1:0:0:0:0:1")));
    }

    @Test
    public void mxAndSrvShowTheirNumbersThenTheirName() {
        DnsMessage.WireRecord mx = new DnsMessage.WireRecord(
                DnsNameCodec.convertString("example.com"), 15, 1, 3600,
                new MXRR("example.com", 3600, "mail1.example.com", 10).getBytes());
        DnsMessage.WireRecord srv = new DnsMessage.WireRecord(
                DnsNameCodec.convertString("_sip._udp.example.com"), 33, 1, 3600,
                new SRVRR("_sip._udp.example.com", 3600, 10, 75, 5060, "sip1.example.com")
                        .getBytes());

        Assert.assertEquals("example.com.\t3600\tIN\tMX\t10 mail1.example.com.",
                DigFormat.record(mx));
        Assert.assertEquals("_sip._udp.example.com.\t3600\tIN\tSRV\t10 75 5060 sip1.example.com.",
                DigFormat.record(srv));
    }

    @Test
    public void stringsAreQuotedAndEscapedTheWayDigDoesIt() {
        Assert.assertEquals("\"a b\" \"\"", DigFormat.strings(Utils.combine(Utils.toCS("a b"),
                Utils.toCS(""))));
        Assert.assertEquals("\"say \\\"hi\\\" \\\\ \\195\\169\"",
                DigFormat.strings(Utils.toCS("say \"hi\" \\ \u00e9")));
    }

    @Test
    public void caaAndTlsaLookAsDigShowsThem() {
        DnsMessage.WireRecord caa = new DnsMessage.WireRecord(
                DnsNameCodec.convertString("example.com"), 257, 1, 3600,
                new CAARR("example.com", 3600, 0, "issue", "letsencrypt.org").getBytes());
        DnsMessage.WireRecord tlsa = new DnsMessage.WireRecord(
                DnsNameCodec.convertString("_443._tcp.example.com"), 52, 1, 3600,
                new TLSARR("_443._tcp.example.com", 3600, 3, 1, 1, "0c72ac70").getBytes());

        Assert.assertEquals("example.com.\t3600\tIN\tCAA\t0 issue \"letsencrypt.org\"",
                DigFormat.record(caa));
        Assert.assertEquals("_443._tcp.example.com.\t3600\tIN\tTLSA\t3 1 1 0C72AC70",
                DigFormat.record(tlsa));
    }

    @Test
    public void theRootIsADot() {
        Assert.assertEquals(".", DigFormat.name(new byte[] {0}));
    }

    @Test
    public void namesEndInADot() {
        Assert.assertEquals("www.example.com.",
                DigFormat.name(DnsNameCodec.convertString("www.example.com")));
    }

    @Test
    public void reverseNamesAreTheAddressBackwards() {
        Assert.assertEquals("1.2.0.192.in-addr.arpa", ReverseNames.of("192.0.2.1"));
        Assert.assertEquals("1.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.8.b.d.0.1.0.0.2.ip6.arpa",
                ReverseNames.of("2001:db8::1"));
    }
}
