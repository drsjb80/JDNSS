package edu.msudenver.cs.jdnss;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.junit.Assert;
import org.junit.Rule;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.util.Map;

import static edu.msudenver.cs.jdnss.HTTPSTestSupport.baseExchange;
import static edu.msudenver.cs.jdnss.HTTPSTestSupport.createZone;
import static edu.msudenver.cs.jdnss.HTTPSTestSupport.liveZones;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** DoH's JSON API: GET with name= and type=, answered as application/dns-json. */
public class HTTPSJsonTest {
    @Rule
    public final HTTPSTestSupport.SavedZones savedZones = new HTTPSTestSupport.SavedZones();

    @Test
    public void getJsonRequestReturnsDnsJsonBody() throws Exception {
        Map<String, Zone> liveZones = liveZones();
        liveZones.clear();
        liveZones.put("test.com", createZone("test.com"));

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET",
                new URI("/dns-query?name=test.com&type=A"),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(eq(200), anyLong());
        Assert.assertEquals("application/dns-json; charset=utf-8",
                exchange.getResponseHeaders().getFirst("Content-Type"));

        String body = out.toString(java.nio.charset.StandardCharsets.UTF_8);
        Assert.assertTrue(body.contains("\"Status\":0"));
        Assert.assertTrue(body.contains("\"Question\""));
        Assert.assertTrue(body.contains("\"Answer\""));
        Assert.assertTrue(body.contains("\"name\":\"test.com\""));
    }

    @Test
    public void getJsonRequestWithInvalidTypeReturns400() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET",
                new URI("/dns-query?name=test.com&type=NOTATYPE"),
                new ByteArrayInputStream(new byte[0]));

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(400, -1);
        verify(exchange, never()).getResponseBody();
    }

    // The type parameter may be a mnemonic in any case, a decimal number
    // from 1 to 65535, or RFC 3597's TYPEnnn, as Google's JSON API allows.

    @Test
    public void jsonTypeAcceptsADecimalNumber() throws Exception {
        String body = jsonBodyFor("/dns-query?name=test.com&type=28");
        Assert.assertTrue(body, body.contains("\"Question\":[{\"name\":\"test.com\",\"type\":28}]"));
    }

    @Test
    public void jsonTypeAcceptsALowercaseMnemonic() throws Exception {
        String body = jsonBodyFor("/dns-query?name=test.com&type=aaaa");
        Assert.assertTrue(body, body.contains("\"type\":28}"));
    }

    @Test
    public void jsonTypeAcceptsANumberThisServerHasNoNameFor() throws Exception {
        // 65 is the HTTPS record, which JDNSS doesn't implement: the
        // question should still be asked, and answered with no records.
        String body = jsonBodyFor("/dns-query?name=test.com&type=65");
        Assert.assertTrue(body, body.contains("\"type\":65}"));
        Assert.assertTrue(body, body.contains("\"Status\":0"));
    }

    @Test
    public void jsonTypeAcceptsRfc3597Notation() throws Exception {
        String body = jsonBodyFor("/dns-query?name=test.com&type=TYPE65");
        Assert.assertTrue(body, body.contains("\"type\":65}"));
    }

    @Test
    public void jsonTypeOutOfRangeIsRejected() throws Exception {
        assertJsonTypeRejected("0");
        assertJsonTypeRejected("65536");
        assertJsonTypeRejected("-1");
        assertJsonTypeRejected("TYPE0");
        assertJsonTypeRejected("99999999999");
    }

    @Test
    public void jsonTypeThatIsOnlyAZoneFileTokenIsRejected() throws Exception {
        // RRCode also holds zone-file parser tokens, which have no type code.
        assertJsonTypeRejected("STRING");
        assertJsonTypeRejected("INCLUDE");
    }

    private String jsonBodyFor(final String uri) throws Exception {
        Map<String, Zone> liveZones = liveZones();
        liveZones.clear();
        liveZones.put("test.com", createZone("test.com"));

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpExchange exchange = baseExchange("GET", new URI(uri),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        https.createHandler().handle(exchange);

        verify(exchange).sendResponseHeaders(eq(200), anyLong());
        return out.toString(java.nio.charset.StandardCharsets.UTF_8);
    }

    private void assertJsonTypeRejected(final String type) throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpExchange exchange = baseExchange("GET",
                new URI("/dns-query?name=test.com&type=" + type),
                new ByteArrayInputStream(new byte[0]));

        https.createHandler().handle(exchange);

        verify(exchange).sendResponseHeaders(400, -1);
        verify(exchange, never()).getResponseBody();
    }

    @Test
    public void jsonQuestionHasNoClassField() throws Exception {
        Map<String, Zone> liveZones = liveZones();
        liveZones.clear();
        liveZones.put("test.com", createZone("test.com"));

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET",
                new URI("/dns-query?name=test.com&type=A"),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        String body = out.toString(java.nio.charset.StandardCharsets.UTF_8);
        Assert.assertFalse("Question should not contain 'class' field", body.contains("\"class\":"));
    }

    @Test
    public void jsonSoaRecordIsHumanReadable() throws Exception {
        Map<String, Zone> liveZones = liveZones();
        liveZones.clear();
        BindZone zone = new BindZone("example.com");
        zone.add("example.com",
                new SOARR("example.com", "ns1.example.com", "hostmaster.example.com",
                        2024010101, 7200, 3600, 1209600, 3600, 3600));
        liveZones.put("example.com", zone);

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET",
                new URI("/dns-query?name=example.com&type=SOA"),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        String body = out.toString(java.nio.charset.StandardCharsets.UTF_8);
        Assert.assertTrue("SOA data should contain mname", body.contains("ns1.example.com"));
        Assert.assertTrue("SOA data should contain rname", body.contains("hostmaster.example.com"));
        Assert.assertTrue("SOA data should contain serial", body.contains("2024010101"));
    }

    @Test
    public void jsonHinfoRecordIsHumanReadable() throws Exception {
        Map<String, Zone> liveZones = liveZones();
        liveZones.clear();
        BindZone zone = new BindZone("example.com");
        zone.add("example.com",
                new SOARR("example.com", "ns1.example.com", "hostmaster.example.com",
                        1, 7200, 3600, 1209600, 3600, 3600));
        zone.add("example.com", new HINFORR("example.com", 3600, "Intel-PC", "Linux"));
        liveZones.put("example.com", zone);

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET",
                new URI("/dns-query?name=example.com&type=HINFO"),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        String body = out.toString(java.nio.charset.StandardCharsets.UTF_8);
        Assert.assertTrue("HINFO data should contain CPU and OS", body.contains("Intel-PC") && body.contains("Linux"));
    }

    @Test
    public void jsonTxtMultiStringConcatenates() throws Exception {
        Map<String, Zone> liveZones = liveZones();
        liveZones.clear();
        BindZone zone = new BindZone("example.com");
        zone.add("example.com",
                new SOARR("example.com", "ns1.example.com", "hostmaster.example.com",
                        1, 7200, 3600, 1209600, 3600, 3600));
        zone.add("example.com", new TXTRR("example.com", 3600, "part1part2"));
        liveZones.put("example.com", zone);

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET",
                new URI("/dns-query?name=example.com&type=TXT"),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        String body = out.toString(java.nio.charset.StandardCharsets.UTF_8);
        Assert.assertTrue("TXT data should contain the text", body.contains("part1part2"));
    }
}
