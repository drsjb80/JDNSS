package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.nio.ByteBuffer;
import java.time.Instant;

/** An RRSIG record's data on the wire (RFC 4034 section 3.1). */
public class RRSIGTest {
    // A real signature, from dnssec-signzone: 64 bytes for ECDSA P-256.
    private static final String SIGNATURE =
            "73YsZaZTHpLtfqjLSqSAjOIp51HSGowxpfucYqbD4uV2nmCbpZBhI29YVRJJ6nlNcUDiWBHAeHwMU1OBdsPWEw==";
    private static final int EXPIRATION = (int) Instant.parse("2027-01-06T07:24:30Z").getEpochSecond();
    private static final int INCEPTION = (int) Instant.parse("2026-12-07T07:24:30Z").getEpochSecond();

    private static byte[] rdata() {
        return new RRSIG("example.com", 300, RRCode.NSEC, 13, 2, 300, EXPIRATION, INCEPTION,
                64661, "example.com", SIGNATURE).getBytes();
    }

    @Test
    public void everyFieldHasItsSize() {
        // type 2, algorithm 1, labels 1, original TTL 4, expiration 4,
        // inception 4, key tag 2, then the signer's name and the signature.
        int signer = DnsNameCodec.convertString("example.com").length;

        Assert.assertEquals(18 + signer + 64, rdata().length);
    }

    @Test
    public void theTimesAreFourBytesEach() {
        ByteBuffer data = ByteBuffer.wrap(rdata());

        Assert.assertEquals(RRCode.NSEC.getCode(), data.getShort(0));
        Assert.assertEquals(13, data.get(2));
        Assert.assertEquals(2, data.get(3));
        Assert.assertEquals(300, data.getInt(4));
        Assert.assertEquals(EXPIRATION, data.getInt(8));
        Assert.assertEquals(INCEPTION, data.getInt(12));
        Assert.assertEquals(64661, data.getShort(16) & 0xffff);
    }
}
