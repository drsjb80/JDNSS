package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.UnsupportedEncodingException;
import java.util.HexFormat;

public class OPTRRTest {
    private final byte[] bytes = {(byte) 0x00, (byte) 0x00, (byte) 0x29, (byte) 0x10,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x80,
            (byte) 0x00, (byte) 0x00, (byte) 0x0c, (byte) 0x00,
            (byte) 0x0a, (byte) 0x00, (byte) 0x08, (byte) 0x33,
            (byte) 0x9c, (byte) 0xd1, (byte) 0xf3, (byte) 0xaf,
            (byte) 0x36, (byte) 0x46, (byte) 0x21};
    private final byte[] cookie = {(byte) 0x33,
            (byte) 0x9c, (byte) 0xd1, (byte) 0xf3, (byte) 0xaf,
            (byte) 0x36, (byte) 0x46, (byte) 0x21};
    private final byte[] buffer = {(byte) 0x6b, (byte) 0xcd, (byte) 0x01, (byte) 0x20,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x01,
            (byte) 0x03, (byte) 0x77, (byte) 0x77, (byte) 0x77,
            (byte) 0x04, (byte) 0x74, (byte) 0x65, (byte) 0x73,
            (byte) 0x74, (byte) 0x03, (byte) 0x63, (byte) 0x6f,
            (byte) 0x6d, (byte) 0x00, (byte) 0x00, (byte) 0x01,
            (byte) 0x00, (byte) 0x01, (byte) 0x00, (byte) 0x00,
            (byte) 0x29, (byte) 0x10, (byte) 0x00, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x00, (byte) 0x00,
            (byte) 0x0c, (byte) 0x00, (byte) 0x0a, (byte) 0x00,
            (byte) 0x08, (byte) 0xc2, (byte) 0x0f, (byte) 0xef,
            (byte) 0xfa, (byte) 0xb4, (byte) 0xa5, (byte) 0xdf,
            (byte) 0x5e};

    private OPTRR optrr;
    private Query query;

    @Before
    public void setUp() {
        this.optrr = OPTRR.parse(bytes);
        this.query = new Query(buffer);
        query.parseQueries("/0:0:0:0:0:");
    }

    @Test
    public void optrrTest() {
        Assert.assertTrue(optrr.dnssecOk());
        Assert.assertEquals(HexFormat.of().formatHex(cookie), optrr.clientCookie());
    }


    /** Our reply's OPT: root name, type 41, UDP size 1232, rcode/version 0, the given flags and data. */
    private static byte[] replyOpt(final int flags, final byte[] options) {
        return Utils.combine(new byte[] {0, 0, 41, 0x04, (byte) 0xd0, 0, 0,
                (byte) (flags >> 8), (byte) flags,
                (byte) (options.length >> 8), (byte) options.length}, options);
    }

    @Test
    public void replyCarriesTheCookiesAndDoBitButOurOwnUdpSize() throws Exception {
        OPTRR reply = optrr.withServerCookie("/192.0.2.1");
        byte[] option = Utils.combine(new byte[] {0, 10, 0, 16},
                Utils.combine(cookie, HexFormat.of().parseHex(reply.serverCookie())));

        Assert.assertArrayEquals(replyOpt(0x8000, option), reply.getBytes());
    }

    @Test
    public void unknownFlagsAndOptionsAreNotEchoed() {
        // RFC 6891: flags we don't know must be zero in the reply (6.1.4) and
        // options we don't know are ignored (6.1.2), not sent back.
        byte[] request = {0, 0, 41, 0x10, 0, 0, 0, 0x00, 0x40, 0, 6,
                0, 100, 0, 2, (byte) 0xab, (byte) 0xcd};

        Assert.assertArrayEquals(replyOpt(0, new byte[0]), OPTRR.parse(request).getBytes());
    }

    @Test
    public void cookieIsFoundAmongOtherOptions() {
        // An unknown option after the cookie must not hide it or change how
        // its length is checked.
        byte[] request = Utils.combine(new byte[] {0, 0, 41, 0x10, 0, 0, 0, 0, 0, 0, 18,
                0, 10, 0, 8}, Utils.combine(cookie, new byte[] {0, 100, 0, 2, 1, 2}));
        OPTRR opt = OPTRR.parse(request);

        Assert.assertTrue(opt.hasCookie());
        Assert.assertEquals(HexFormat.of().formatHex(cookie), opt.clientCookie());
        Assert.assertFalse(opt.hasFormErr());
    }

    @Test
    public void createServerCookieIsStableForTheSameClient() throws UnsupportedEncodingException {
        OPTRR first = query.getOptrr();
        Assert.assertEquals(first, first.withServerCookie("/0:0:0:0:0:"));
    }

    @Test
    public void wrongServerCookieGetsAFreshOneAndNoError() throws UnsupportedEncodingException {
        // RFC 7873 section 5.2.3: without a policy requiring cookies, a bad
        // server cookie is treated as if only the client cookie was sent.
        OPTRR opt = query.getOptrr();
        String header = query.getHeader().toString();

        OPTRR fresh = opt.withServerCookie("/192.0.2.1");

        Assert.assertEquals(header, query.getHeader().toString());
        Assert.assertEquals(0, fresh.getBytes()[5]); // extended RCODE
        Assert.assertNotNull(fresh.serverCookie());
        Assert.assertNotEquals(opt.serverCookie(), fresh.serverCookie());
    }
}
