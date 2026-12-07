package edu.msudenver.cs.jdnss;

import edu.msudenver.cs.jclo.JCLO;
import org.junit.Assert;
import org.junit.Test;

public class JdnssArgsJcloParseTest {
    @Test
    public void parseWiresBooleanAndScalarOptions() {
        JdnssArgs args = new JdnssArgs();

        new JCLO(args).parse(new String[] {
                "--threads=7",
                "--once",
                "--help",
                "--version"
        });

        Assert.assertEquals(7, args.threads);
        Assert.assertTrue(args.once);
        Assert.assertTrue(args.help);
        Assert.assertTrue(args.version);
    }

    @Test
    public void parseCollectsOnlyTheGivenIpAddresses() {
        // The defaults are ServerSettings', so JCLO has nothing to append to.
        JdnssArgs args = new JdnssArgs();

        new JCLO(args).parse(new String[] {"--IPaddresses=UDP@127.0.0.1@5300"});

        Assert.assertArrayEquals(new String[] {"UDP@127.0.0.1@5300"}, args.IPaddresses);
    }

    @Test
    public void parseCapturesPositionalZonesAsAdditional() {
        JdnssArgs args = new JdnssArgs();

        new JCLO(args).parse(new String[] {"test.com", "example.com"});

        Assert.assertArrayEquals(new String[] {"test.com", "example.com"}, args.additional);
    }

    @Test
    public void parseWiresAdditionalReflectedFields() {
        JdnssArgs args = new JdnssArgs();

        new JCLO(args).parse(new String[] {
                "--backlog=9",
                "--logLevel=DEBUG",
                "--serverSecret=0123456789abcdef",
                "--keystoreFile=server.jks",
                "--keystorePassword=changeit",
                "--debugSSL"
        });

        Assert.assertEquals(9, args.backlog);
        Assert.assertEquals(JDNSSLogLevels.DEBUG, args.logLevel);
        Assert.assertEquals("0123456789abcdef", args.serverSecret);
        Assert.assertEquals("server.jks", args.keystoreFile);
        Assert.assertEquals("changeit", args.keystorePassword);
        Assert.assertTrue(args.debugSSL);
    }
}
