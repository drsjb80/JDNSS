package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Following CNAMEs (RFC 1034 section 4.3.2, step 3a) and handing out
 * referrals at a zone cut (step 3b), against a zone read from text the way
 * a zone file is.
 */
public class CnameAndReferralTest {
    private static final int TYPE_A = 1;
    private static final int TYPE_NS = 2;
    private static final int TYPE_CNAME = 5;
    private static final int TYPE_SOA = 6;
    private static final int TYPE_MX = 15;

    private static final String ZONE = String.join("\n",
            "$ORIGIN example.com.",
            "$TTL 3600",
            "@        IN SOA   ns1.example.com. hostmaster.example.com. ( 1 7200 3600 1209600 3600 )",
            "@        IN NS    ns1.example.com.",
            "ns1      IN A     192.0.2.53",
            "www      IN A     192.0.2.1",
            "mail     IN MX    10 www.example.com.",
            "blog     IN CNAME www",
            "news     IN CNAME blog",
            "post     IN CNAME mail",
            "away     IN CNAME www.example.net.",
            "dangling IN CNAME nothing.example.com.",
            "loop1    IN CNAME loop2",
            "loop2    IN CNAME loop1",
            "lab      IN NS    ns.lab.example.com.",
            "ns.lab   IN A     192.0.2.200");

    private Map<String, Zone> originalZones;

    @Before
    public void setUp() throws Exception {
        originalZones = new HashMap<>(liveZones());
        liveZones().clear();
        BindZone zone = new BindZone("example.com");
        new Parser(new ByteArrayInputStream(ZONE.getBytes(StandardCharsets.UTF_8)), zone, null)
                .RRs();
        liveZones().put("example.com", zone);
    }

    @After
    public void tearDown() throws Exception {
        liveZones().clear();
        liveZones().putAll(originalZones);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Zone> liveZones() throws Exception {
        Field field = JDNSS.class.getDeclaredField("bindZones");
        field.setAccessible(true);
        return (Map<String, Zone>) field.get(null);
    }

    private static DnsMessage ask(final String name, final int type) throws Exception {
        byte[] question = new WireBytes().header(0x1234, 0, 1, 0, 0, 0)
                .name(name).u16(type).u16(1).toByteArray();
        Query query = new Query(question);
        query.parseQueries("192.0.2.99");
        return DnsMessage.parse(new Response(query, true).getBytes());
    }

    /** Each record as "owner type data-name", data only for name-holding types. */
    private static List<String> describe(final List<DnsMessage.WireRecord> records) {
        List<String> described = new ArrayList<>();
        for (DnsMessage.WireRecord record : records) {
            String data = "";
            if (TYPE_CNAME == record.type() || TYPE_NS == record.type()) {
                data = " " + WireNames.toText(record.rdata());
            }
            described.add(WireNames.toText(record.name()) + " " + record.type() + data);
        }
        return described;
    }

    // ---- CNAMEs ----

    @Test
    public void aChainOfCnamesIsFollowedToTheEnd() throws Exception {
        DnsMessage reply = ask("news.example.com", TYPE_A);

        Assert.assertEquals(List.of(
                "news.example.com 5 blog.example.com",
                "blog.example.com 5 www.example.com",
                "www.example.com 1"), describe(reply.answers()));
        Assert.assertEquals(0, reply.rcode());
        Assert.assertTrue(reply.isAuthoritative());
    }

    @Test
    public void aCnameIsFollowedForAnyType() throws Exception {
        DnsMessage reply = ask("post.example.com", TYPE_MX);

        Assert.assertEquals(List.of("post.example.com 5 mail.example.com", "mail.example.com 15"),
                describe(reply.answers()));
    }

    @Test
    public void askingForTheCnameItselfGivesOnlyTheCname() throws Exception {
        DnsMessage reply = ask("news.example.com", TYPE_CNAME);

        Assert.assertEquals(List.of("news.example.com 5 blog.example.com"),
                describe(reply.answers()));
    }

    @Test
    public void aTargetOutsideTheZoneIsLeftToTheResolver() throws Exception {
        // We aren't the authority for example.net, so nothing about it,
        // not even "no such name", is ours to say.
        DnsMessage reply = ask("away.example.com", TYPE_A);

        Assert.assertEquals(List.of("away.example.com 5 www.example.net"),
                describe(reply.answers()));
        Assert.assertEquals(0, reply.rcode());
        for (DnsMessage.WireRecord record : reply.authorities()) {
            Assert.assertNotEquals("no SOA: it would say www.example.net has no address",
                    TYPE_SOA, record.type());
        }
    }

    @Test
    public void aTargetThatDoesNotExistGivesNoSuchName() throws Exception {
        // RFC 6604: the code is about the last name in the chain.
        DnsMessage reply = ask("dangling.example.com", TYPE_A);

        Assert.assertEquals(List.of("dangling.example.com 5 nothing.example.com"),
                describe(reply.answers()));
        Assert.assertEquals(ErrorCodes.NAMEERROR.getCode(), reply.rcode());
        Assert.assertEquals(TYPE_SOA, reply.authorities().get(0).type());
    }

    @Test
    public void aLoopOfCnamesEnds() throws Exception {
        DnsMessage reply = ask("loop1.example.com", TYPE_A);

        Assert.assertTrue(reply.answers().size() <= 8);
    }

    // ---- referrals ----

    @Test
    public void aNameBelowADelegationGetsAReferral() throws Exception {
        DnsMessage reply = ask("www.lab.example.com", TYPE_A);

        Assert.assertEquals(0, reply.rcode());
        Assert.assertFalse("the child zone's servers are the authority", reply.isAuthoritative());
        Assert.assertTrue(reply.answers().isEmpty());
        Assert.assertEquals(List.of("lab.example.com 2 ns.lab.example.com"),
                describe(reply.authorities()));
        Assert.assertTrue("the glue address", describe(reply.additionals())
                .contains("ns.lab.example.com 1"));
    }

    @Test
    public void theDelegatedNameItselfGetsAReferral() throws Exception {
        DnsMessage reply = ask("lab.example.com", TYPE_NS);

        Assert.assertFalse(reply.isAuthoritative());
        Assert.assertTrue(reply.answers().isEmpty());
        Assert.assertEquals(List.of("lab.example.com 2 ns.lab.example.com"),
                describe(reply.authorities()));
    }

    @Test
    public void theZonesOwnNameServersAreAnAnswer() throws Exception {
        DnsMessage reply = ask("example.com", TYPE_NS);

        Assert.assertTrue(reply.isAuthoritative());
        Assert.assertEquals(List.of("example.com 2 ns1.example.com"), describe(reply.answers()));
    }
}
