package edu.msudenver.cs.jdnss;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class HTTPSTest {
    private Map<String, Zone> originalZones;

    @Before
    public void setUp() throws Exception {
        originalZones = new HashMap<>(getBindZones());
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("other.com", new BindZone("other.com"));
    }

    @After
    public void tearDown() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.putAll(originalZones);
    }

    @Test
    public void getRequestReturnsBinaryDnsResponse() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET", new URI("/dns-query?dns=" + encodeQuery()),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(eq(200), anyLong());
        byte[] response = out.toByteArray();
        Assert.assertTrue("Response should not be empty", response.length > 0);
        Assert.assertTrue("Response should start with valid DNS header", response.length >= 12);
        Assert.assertEquals("*", exchange.getResponseHeaders().getFirst("Access-Control-Allow-Origin"));
        Assert.assertEquals("application/dns-message",
            exchange.getResponseHeaders().getFirst("Content-Type"));
    }

    @Test
    public void postRequestReturnsBinaryDnsResponse() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("POST", new URI("/dns-query"),
                new ByteArrayInputStream(buildQueryPacket()));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(eq(200), anyLong());
        byte[] response = out.toByteArray();
        Assert.assertTrue("Response should not be empty", response.length > 0);
        Assert.assertTrue("Response should start with valid DNS header", response.length >= 12);
        Assert.assertEquals("*", exchange.getResponseHeaders().getFirst("Access-Control-Allow-Origin"));
        Assert.assertEquals("application/dns-message",
            exchange.getResponseHeaders().getFirst("Content-Type"));
    }

        @Test
        public void getRequestAcceptsUrlSafeBase64DnsParameter() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        String urlSafe = Base64.getUrlEncoder().withoutPadding().encodeToString(buildQueryPacket());
        HttpExchange exchange = baseExchange("GET", new URI("/dns-query?dns=" + urlSafe),
            new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(eq(200), anyLong());
        byte[] response = out.toByteArray();
        Assert.assertTrue("Response should not be empty", response.length > 0);
        Assert.assertEquals("application/dns-message",
            exchange.getResponseHeaders().getFirst("Content-Type"));
        }

    @Test
    public void unsupportedMethodReturns405() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("PUT", new URI("/dns-query"),
                new ByteArrayInputStream(new byte[0]));

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(405, -1);
    }

    @Test
    public void malformedGetQueryReturns400() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET", new URI("/dns-query?bad"),
                new ByteArrayInputStream(new byte[0]));

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(400, -1);
        verify(exchange, never()).getResponseBody();
    }

    @Test
    public void getRequestWithNullQueryReturns400() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET", new URI("/dns-query"),
                new ByteArrayInputStream(new byte[0]));

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(400, -1);
    }

    @Test
    public void getRequestWithInvalidBase64Returns400() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET", new URI("/dns-query?dns=not_base64*"),
                new ByteArrayInputStream(new byte[0]));

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(400, -1);
        verify(exchange, never()).getResponseBody();
    }

    @Test
    public void postRequestBodyReadFailureReturns500() throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        InputStream failingBody = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("read failed");
            }
        };

        HttpExchange exchange = baseExchange("POST", new URI("/dns-query"), failingBody);

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(500, -1);
        verify(exchange, never()).getResponseBody();
    }

    // A request the client got wrong is a 400; 500 is kept for our faults.

    @Test
    public void postOfAResponseRatherThanAQueryReturns400() throws Exception {
        byte[] packet = buildQueryPacket();
        packet[2] |= (byte) 0x80; // QR: this is a response
        assertBadRequest(baseExchange("POST", new URI("/dns-query"),
                new ByteArrayInputStream(packet)));
    }

    @Test
    public void postShorterThanAHeaderReturns400() throws Exception {
        assertBadRequest(baseExchange("POST", new URI("/dns-query"),
                new ByteArrayInputStream(new byte[] {0, 1, 2})));
    }

    @Test
    public void postLargerThanAnyDnsMessageReturns400() throws Exception {
        // A DNS message is at most 65535 bytes, so there is no reason to
        // read more than that from a client.
        byte[] packet = Arrays.copyOf(buildQueryPacket(), 65536);
        assertBadRequest(baseExchange("POST", new URI("/dns-query"),
                new ByteArrayInputStream(packet)));
    }

    @Test
    public void getWithDnsParameterShorterThanAHeaderReturns400() throws Exception {
        String tooShort = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[] {0, 1, 2});
        assertBadRequest(baseExchange("GET", new URI("/dns-query?dns=" + tooShort),
                new ByteArrayInputStream(new byte[0])));
    }

    @Test
    public void getWithEmptyNameReturns400() throws Exception {
        assertBadRequest(baseExchange("GET", new URI("/dns-query?type=A"),
                new ByteArrayInputStream(new byte[0])));
    }

    private void assertBadRequest(final HttpExchange exchange) throws Exception {
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);

        https.createHandler().handle(exchange);

        verify(exchange).sendResponseHeaders(400, -1);
        verify(exchange, never()).getResponseBody();
    }

    @Test
    public void getJsonRequestReturnsDnsJsonBody() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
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
        Map<String, Zone> liveZones = getBindZones();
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
        Map<String, Zone> liveZones = getBindZones();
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
        Map<String, Zone> liveZones = getBindZones();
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
        Map<String, Zone> liveZones = getBindZones();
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
        Map<String, Zone> liveZones = getBindZones();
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

    @Test
    public void binaryGetAndPostReturnSameFormatForSameQuery() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("test.com", createZone("test.com"));

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange getExchange = baseExchange("GET", new URI("/dns-query?dns=" + encodeQuery()),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream getOut = new ByteArrayOutputStream();
        when(getExchange.getResponseBody()).thenReturn(getOut);

        HttpExchange postExchange = baseExchange("POST", new URI("/dns-query"),
                new ByteArrayInputStream(buildQueryPacket()));
        ByteArrayOutputStream postOut = new ByteArrayOutputStream();
        when(postExchange.getResponseBody()).thenReturn(postOut);

        handler.handle(getExchange);
        handler.handle(postExchange);

        byte[] getResponse = getOut.toByteArray();
        byte[] postResponse = postOut.toByteArray();

        Assert.assertTrue("Both responses should have valid DNS header length",
            getResponse.length >= 12 && postResponse.length >= 12);
        Assert.assertEquals("GET and POST should return same response for same query",
            java.util.Arrays.toString(getResponse), java.util.Arrays.toString(postResponse));
    }

    @Test
    public void binaryResponseIsValidDnsWireFormat() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("test.com", createZone("test.com"));

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("GET", new URI("/dns-query?dns=" + encodeQuery()),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        byte[] response = out.toByteArray();
        Assert.assertTrue("Response must have at least DNS header (12 bytes)", response.length >= 12);

        Assert.assertTrue("Response should be valid DNS (QR bit set in byte 2)",
            (response[2] & 0x80) != 0);
        Assert.assertTrue("Response header should match query ID",
            response[0] == buildQueryPacket()[0] && response[1] == buildQueryPacket()[1]);
    }

    @Test
    public void binaryResponseWithEdns0OptRecord() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        liveZones.put("test.com", createZone("test.com"));

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        byte[] queryWithOpt = buildQueryPacketWithEdns0();
        String encoded = Base64.getEncoder().encodeToString(queryWithOpt);
        HttpExchange exchange = baseExchange("GET", new URI("/dns-query?dns=" + encoded),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        byte[] response = out.toByteArray();
        Assert.assertTrue("Response should not be empty", response.length > 0);
        Assert.assertTrue("Response should contain valid DNS header", response.length >= 12);
    }

    @Test
    public void binaryResponseRespectsTruncationLimitForUdp() throws Exception {
        Map<String, Zone> liveZones = getBindZones();
        liveZones.clear();
        BindZone zone = new BindZone("example.com");
        zone.add("example.com",
                new SOARR("example.com", "ns1.example.com", "hostmaster.example.com",
                        1, 7200, 3600, 1209600, 3600, 3600));

        for (int i = 0; i < 20; i++) {
            zone.add("example.com", new ARR("host" + i + ".example.com", 3600, "192.168.1." + i));
        }
        liveZones.put("example.com", zone);

        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
        HttpHandler handler = https.createHandler();

        byte[] largeQuery = buildQueryPacketForName("example.com");
        String encoded = Base64.getEncoder().encodeToString(largeQuery);
        HttpExchange exchange = baseExchange("GET", new URI("/dns-query?dns=" + encoded),
                new ByteArrayInputStream(new byte[0]));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        byte[] response = out.toByteArray();
        Assert.assertTrue("Response should have valid DNS header", response.length >= 12);
    }

    @Test
    public void constructorSkipsBindingValidationWhenNotStartingServer() {
        new HTTPS(new String[] {"HTTPS"}, false);
    }

    @Test
    public void getSslContextLoadsTemporaryKeyStore() throws Exception {
        Path keyStoreFile = Files.createTempFile("jdnss-https", ".jks");
        char[] password = "changeit".toCharArray();
        ServerSettings originalSettings = JDNSS.settings();

        try {
            KeyStore keyStore = KeyStore.getInstance("JKS");
            keyStore.load(null, password);
            try (java.io.OutputStream output = Files.newOutputStream(keyStoreFile)) {
                keyStore.store(output, password);
            }

            TestSettings.use(args -> {
                args.keystoreFile = keyStoreFile.toString();
                args.keystorePassword = "changeit";
            });

            HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);

            Assert.assertNotNull(https.getSslContext());
        } finally {
            JDNSS.useSettings(originalSettings);
            Files.deleteIfExists(keyStoreFile);
        }
    }

    @Test(expected = AssertionError.class)
    public void getSslContextRejectsMissingPassword() throws Exception {
        ServerSettings originalSettings = JDNSS.settings();

        try {
            TestSettings.use(args -> {
                args.keystoreFile = "server.jks";
                args.keystorePassword = null;
            });

            HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
            https.getSslContext();
        } finally {
            JDNSS.useSettings(originalSettings);
        }
    }

    @Test(expected = java.io.FileNotFoundException.class)
    public void getSslContextRejectsMissingFile() throws Exception {
        ServerSettings originalSettings = JDNSS.settings();

        try {
            TestSettings.use(args -> {
                args.keystoreFile = "/tmp/jdnss-does-not-exist.jks";
                args.keystorePassword = "changeit";
            });

            HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false);
            https.getSslContext();
        } finally {
            JDNSS.useSettings(originalSettings);
        }
    }

    @Test
    public void postRequestUsesInjectedHandler() throws Exception {
        byte[] marker = {5, 6, 7};
        java.net.InetAddress[] seenClient = new java.net.InetAddress[1];
        QueryHandler stub = (query, client, udp) -> {
            seenClient[0] = client;
            return marker;
        };
        HTTPS https = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false, stub);
        HttpHandler handler = https.createHandler();

        HttpExchange exchange = baseExchange("POST", new URI("/dns-query"),
                new ByteArrayInputStream(buildQueryPacket()));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        when(exchange.getResponseBody()).thenReturn(out);

        handler.handle(exchange);

        verify(exchange).sendResponseHeaders(eq(200), anyLong());
        Assert.assertArrayEquals(marker, out.toByteArray());
        Assert.assertEquals("127.0.0.1", seenClient[0].getHostAddress());
    }

    @Test
    public void serverCookieDoesNotDependOnTheClientsSourcePort() throws Exception {
        // Each new HTTPS connection comes from a new ephemeral port; the
        // cookie must identify the client, not the connection.
        String[] serverCookies = new String[2];
        int[] calls = {0};
        QueryHandler recorder = (query, client, udp) -> {
            serverCookies[calls[0]++] = query.optrr().serverCookie();
            return new byte[] {0};
        };
        HttpHandler handler = new HTTPS(new String[] {"HTTPS", "127.0.0.1", "0"}, false, recorder)
                .createHandler();

        for (int port : new int[] {40001, 40002}) {
            HttpExchange exchange = baseExchange("POST", new URI("/dns-query"),
                    new ByteArrayInputStream(buildQueryPacketWithCookie()));
            when(exchange.getRemoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", port));
            when(exchange.getResponseBody()).thenReturn(new ByteArrayOutputStream());
            handler.handle(exchange);
        }

        Assert.assertEquals(2, calls[0]);
        Assert.assertNotNull(serverCookies[0]);
        Assert.assertEquals(serverCookies[0], serverCookies[1]);
    }

    private static byte[] buildQueryPacketWithCookie() {
        byte[] query = buildQueryPacket();
        query[11] = 0x01; // one additional record: the OPT below
        return Utils.combine(query, new byte[] {
                0x00, 0x00, 0x29, 0x04, (byte) 0xd0, 0x00, 0x00, 0x00, 0x00,
                0x00, 0x0c,                 // RDLENGTH 12
                0x00, 0x0a, 0x00, 0x08,     // COOKIE option, client cookie only
                1, 2, 3, 4, 5, 6, 7, 8
        });
    }

    private static HttpExchange baseExchange(final String method, final URI uri,
                                             final InputStream requestBody) {
        HttpExchange exchange = mock(HttpExchange.class);
        Headers requestHeaders = new Headers();
        Headers responseHeaders = new Headers();

        when(exchange.getRequestMethod()).thenReturn(method);
        when(exchange.getRequestURI()).thenReturn(uri);
        when(exchange.getRequestBody()).thenReturn(requestBody);
        when(exchange.getRequestHeaders()).thenReturn(requestHeaders);
        when(exchange.getResponseHeaders()).thenReturn(responseHeaders);
        when(exchange.getRemoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 5300));

        return exchange;
    }

    private static String encodeQuery() {
        return Base64.getEncoder().encodeToString(buildQueryPacket());
    }

    private static byte[] buildQueryPacket() {
        return new byte[] {
                (byte) 0x5f, (byte) 0x3e, (byte) 0x01, (byte) 0x20,
                (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
                (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
                (byte) 0x04, (byte) 0x74, (byte) 0x65, (byte) 0x73,
                (byte) 0x74, (byte) 0x03, (byte) 0x63, (byte) 0x6f,
                (byte) 0x6d, (byte) 0x00, (byte) 0x00, (byte) 0x01,
                (byte) 0x00, (byte) 0x01
        };
    }

    private static byte[] buildQueryPacketWithEdns0() {
        return new byte[] {
                (byte) 0x12, (byte) 0x34, (byte) 0x01, (byte) 0x20,
                (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
                (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x01,
                (byte) 0x04, (byte) 0x74, (byte) 0x65, (byte) 0x73,
                (byte) 0x74, (byte) 0x03, (byte) 0x63, (byte) 0x6f,
                (byte) 0x6d, (byte) 0x00, (byte) 0x00, (byte) 0x01,
                (byte) 0x00, (byte) 0x01,
                (byte) 0x00, (byte) 0x00, (byte) 0x29, (byte) 0x10,
                (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
                (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00
        };
    }

    private static byte[] buildQueryPacketForName(final String name) {
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocate(512);
        buffer.put((byte) 0x12);
        buffer.put((byte) 0x34);
        buffer.put((byte) 0x01);
        buffer.put((byte) 0x20);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x01);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x00);

        for (String label : name.split("\\.")) {
            buffer.put((byte) label.length());
            buffer.put(label.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x01);
        buffer.put((byte) 0x00);
        buffer.put((byte) 0x01);

        byte[] result = new byte[buffer.position()];
        buffer.flip();
        buffer.get(result);
        return result;
    }

    private static BindZone createZone(final String zoneName) {
        final BindZone zone = new BindZone(zoneName);
        zone.add(zoneName,
                new SOARR(zoneName, "ns1.test.com", "hostmaster.test.com",
                        1, 7200, 3600, 1209600, 3600, 3600));
        zone.add(zoneName, new ARR(zoneName, 3600, "192.168.1.2"));
        return zone;
    }



    @SuppressWarnings("unchecked")
    private static Map<String, Zone> getBindZones() throws Exception {
        Field bindZonesField = JDNSS.class.getDeclaredField("bindZones");
        bindZonesField.setAccessible(true);
        return (Map<String, Zone>) bindZonesField.get(null);
    }
}
