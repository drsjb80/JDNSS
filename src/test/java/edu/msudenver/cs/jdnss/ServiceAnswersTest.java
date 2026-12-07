package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Answers about services: SRV records, and the names they live under. */
public class ServiceAnswersTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_SRV = 33;

    private ServedZones served;

    @Before
    public void setUp() throws Exception {
        served = new ServedZones();
        served.add("example.com", String.join("\n",
                "$ORIGIN example.com.",
                "$TTL 3600",
                "@    IN SOA ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 300 )",
                "@    IN NS  ns1.example.com.",
                "ns1  IN A   192.0.2.53",
                "_sip._udp IN SRV 10 75 5060 sip1.example.com.",
                "_sip._udp IN SRV 10 25 5060 sip2.example.com.",
                "sip1 IN A   192.0.2.61",
                "sip2 IN A   192.0.2.62"));
    }

    @After
    public void tearDown() throws Exception {
        served.restore();
    }

    private static List<String> owners(final List<DnsMessage.WireRecord> records) {
        List<String> owners = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            owners.add(WireNames.toText(record.name()) + " " + record.type());
        }
        return owners;
    }

    @Test
    public void anyGetsTheHinfoRecordRfc8482Describes() throws Exception {
        // ANY questions are mostly used to make large replies for attacks,
        // so instead of every record there is one small, made-up HINFO.
        DnsMessage reply = ServedZones.ask("example.com", 255);

        Assert.assertEquals(0, reply.rcode());
        Assert.assertEquals(1, reply.answers().size());
        Assert.assertEquals(13, reply.answers().get(0).type());
        Assert.assertArrayEquals(new byte[] {7, 'R', 'F', 'C', '8', '4', '8', '2', 0},
                reply.answers().get(0).rdata());
    }

    @Test
    public void anyForANameThatDoesNotExistIsNoSuchName() throws Exception {
        Assert.assertEquals(ErrorCodes.NAMEERROR.getCode(),
                ServedZones.ask("nothere.example.com", 255).rcode());
    }

    @Test
    public void everySrvRecordIsInTheAnswer() throws Exception {
        Assert.assertEquals(2, ServedZones.ask("_sip._udp.example.com", TYPE_SRV).answers().size());
    }

    @Test
    public void theTargetsAddressesAreAdded() throws Exception {
        // RFC 2782: the targets' addresses go in the additional section,
        // to save a question for each.
        List<String> additionals = owners(ServedZones.ask("_sip._udp.example.com", TYPE_SRV)
                .additionals());

        Assert.assertTrue(additionals.toString(), additionals.contains("sip1.example.com 1"));
        Assert.assertTrue(additionals.toString(), additionals.contains("sip2.example.com 1"));
    }

    @Test
    public void aNameWithOnlySrvRecordsExists() throws Exception {
        // So a question for another type is "no data", not "no such name".
        DnsMessage reply = ServedZones.ask("_sip._udp.example.com", TYPE_A);

        Assert.assertEquals(0, reply.rcode());
        Assert.assertTrue(reply.answers().isEmpty());
    }

    @Test
    public void aNameWithNamesBelowItExists() throws Exception {
        // RFC 8020: _udp.example.com has no records of its own, but
        // _sip._udp.example.com is below it, so it exists.
        DnsMessage reply = ServedZones.ask("_udp.example.com", TYPE_SRV);

        Assert.assertEquals(0, reply.rcode());
        Assert.assertEquals(1, reply.authorities().size());
    }

    @Test
    public void aNameWithNothingBelowItStillDoesNotExist() throws Exception {
        Assert.assertEquals(ErrorCodes.NAMEERROR.getCode(),
                ServedZones.ask("_tcp.example.com", TYPE_SRV).rcode());
    }
}
