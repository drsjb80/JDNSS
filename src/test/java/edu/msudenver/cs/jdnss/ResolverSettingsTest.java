package edu.msudenver.cs.jdnss;

import edu.msudenver.cs.jclo.JCLO;
import org.junit.Assert;
import org.junit.Test;

import java.net.InetSocketAddress;
import java.util.List;

public class ResolverSettingsTest {

    private static ResolverSettings settingsFor(final String... commandLine) {
        ResolverArgs args = new ResolverArgs();
        new JCLO(args).parse(commandLine);
        return ResolverSettings.from(args);
    }

    private static String errorFor(final String... commandLine) {
        IllegalArgumentException e = Assert.assertThrows(IllegalArgumentException.class,
                () -> settingsFor(commandLine));
        return e.getMessage();
    }

    @Test
    public void forwardersAreOptional() {
        // No forwarders means resolve iteratively from the root servers.
        Assert.assertTrue(settingsFor().forwarders().isEmpty());
    }

    @Test
    public void defaultsAreLoopbackOnly() {
        ResolverSettings settings = settingsFor("--forwarders=9.9.9.9");

        Assert.assertEquals(List.of("UDP@127.0.0.1@53", "TCP@127.0.0.1@53"), settings.listeners());
        Assert.assertTrue(settings.allowList().allows(IpLiteral.parse("127.0.0.1")));
        Assert.assertTrue(settings.allowList().allows(IpLiteral.parse("::1")));
        Assert.assertFalse(settings.allowList().allows(IpLiteral.parse("192.0.2.1")));
        Assert.assertEquals(100, settings.maxConcurrent());
        Assert.assertEquals(2000, settings.upstreamTimeoutMillis());
        Assert.assertEquals(10_000, settings.cacheSize());
    }

    @Test
    public void acceptsCommaSeparatedAndRepeatedValues() {
        ResolverSettings settings = settingsFor(
                "--forwarders=9.9.9.9,149.112.112.112@53", "--forwarders=2620:fe::fe",
                "--allow=10.0.0.0/8, 192.168.0.0/16");

        Assert.assertEquals(List.of(
                new InetSocketAddress(IpLiteral.parse("9.9.9.9"), 53),
                new InetSocketAddress(IpLiteral.parse("149.112.112.112"), 53),
                new InetSocketAddress(IpLiteral.parse("2620:fe::fe"), 53)), settings.forwarders());
        Assert.assertTrue(settings.allowList().allows(IpLiteral.parse("192.168.4.4")));
        Assert.assertFalse("explicit --allow replaces the loopback default",
                settings.allowList().allows(IpLiteral.parse("127.0.0.1")));
    }

    @Test
    public void explicitListenersReplaceTheDefaults() {
        ResolverSettings settings = settingsFor("--forwarders=9.9.9.9",
                "--IPaddresses=UDP@127.0.0.1@5300");

        Assert.assertEquals(List.of("UDP@127.0.0.1@5300"), settings.listeners());
    }

    @Test
    public void acceptsIpv6Listener() {
        ResolverSettings settings = settingsFor("--forwarders=9.9.9.9",
                "--IPaddresses=TCP@::1@5300");

        Assert.assertEquals(List.of("TCP@::1@5300"), settings.listeners());
    }

    @Test
    public void rejectsListenerProtocolsTheResolverDoesNotServe() {
        for (String protocol : new String[] {"TLS", "HTTPS", "MC"}) {
            String message = errorFor("--forwarders=9.9.9.9",
                    "--IPaddresses=" + protocol + "@127.0.0.1@853");
            Assert.assertTrue(message, message.contains(protocol));
        }
    }

    @Test
    public void rejectsMalformedListener() {
        errorFor("--forwarders=9.9.9.9", "--IPaddresses=UDP@127.0.0.1");
        errorFor("--forwarders=9.9.9.9", "--IPaddresses=UDP@localhost@53");
        errorFor("--forwarders=9.9.9.9", "--IPaddresses=UDP@127.0.0.1@0");
        errorFor("--forwarders=9.9.9.9", "--IPaddresses=UDP@127.0.0.1@99999");
    }

    @Test
    public void rejectsBadForwarderAndAllowEntries() {
        errorFor("--forwarders=dns.quad9.net");
        errorFor("--forwarders=9.9.9.9", "--allow=everyone");
    }

    @Test
    public void rejectsEmptyListEntries() {
        errorFor("--forwarders=9.9.9.9,,1.1.1.1");
    }

    @Test
    public void rejectsNonPositiveLimits() {
        errorFor("--forwarders=9.9.9.9", "--maxConcurrent=0");
        errorFor("--forwarders=9.9.9.9", "--upstreamTimeout=0");
        errorFor("--forwarders=9.9.9.9", "--cacheSize=-1");
    }

    @Test
    public void aCacheSizeOfZeroTurnsTheCacheOff() {
        Assert.assertEquals(0, settingsFor("--cacheSize=0").cacheSize());
    }

    @Test
    public void readsLimits() {
        ResolverSettings settings = settingsFor("--forwarders=9.9.9.9",
                "--maxConcurrent=7", "--upstreamTimeout=1500", "--cacheSize=42");

        Assert.assertEquals(7, settings.maxConcurrent());
        Assert.assertEquals(1500, settings.upstreamTimeoutMillis());
        Assert.assertEquals(42, settings.cacheSize());
    }

    @Test
    public void listsAreCopiedSoSettingsStayImmutable() {
        ResolverSettings settings = settingsFor("--forwarders=9.9.9.9");

        Assert.assertThrows(UnsupportedOperationException.class,
                () -> settings.forwarders().clear());
        Assert.assertThrows(UnsupportedOperationException.class,
                () -> settings.listeners().clear());
    }
}
