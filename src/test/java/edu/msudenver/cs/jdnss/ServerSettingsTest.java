package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.util.List;

public class ServerSettingsTest {
    private static ServerSettings from(final JdnssArgs args) {
        return ServerSettings.fromMutable(args);
    }

    @Test
    public void defaultArgumentsGiveTheDefaultSettings() {
        ServerSettings settings = from(new JdnssArgs());

        Assert.assertEquals(List.of("TLS@0.0.0.0@853", "TCP@0.0.0.0@53", "UDP@0.0.0.0@53"),
                settings.listeners());
        Assert.assertEquals(10, settings.threads());
        Assert.assertEquals(4, settings.backlog());
        Assert.assertEquals(List.of(), settings.zoneFiles());
        Assert.assertFalse(settings.dnssecValidationEnabled());
        Assert.assertFalse(settings.dnssecRefuseUnsigned());
    }

    @Test
    public void optionsAreCarriedOver() {
        JdnssArgs args = new JdnssArgs();
        args.IPaddresses = new String[] {"UDP@127.0.0.1@5300"};
        args.additional = new String[] {"example.com"};
        args.threads = 3;
        args.dnssecValidationEnabled = true;

        ServerSettings settings = from(args);

        Assert.assertEquals(List.of("UDP@127.0.0.1@5300"), settings.listeners());
        Assert.assertEquals(List.of("example.com"), settings.zoneFiles());
        Assert.assertEquals(3, settings.threads());
        Assert.assertTrue(settings.dnssecValidationEnabled());
    }

    @Test
    public void laterChangesToTheArgumentsDontChangeTheSettings() {
        JdnssArgs args = new JdnssArgs();
        args.additional = new String[] {"example.com"};
        ServerSettings settings = from(args);

        args.additional[0] = "changed.com";

        Assert.assertEquals(List.of("example.com"), settings.zoneFiles());
    }

    @Test
    public void aLongEnoughSecretIsKept() {
        JdnssArgs args = new JdnssArgs();
        args.serverSecret = "0123456789abcdef"; // exactly 16

        Assert.assertEquals("0123456789abcdef", from(args).serverSecret().value());
    }

    @Test
    public void aMissingSecretIsMadeUp() {
        String secret = from(new JdnssArgs()).serverSecret().value();

        Assert.assertNotNull(secret);
        Assert.assertTrue(secret.length() >= 16);
    }

    @Test
    public void aTooShortSecretIsReplaced() {
        JdnssArgs args = new JdnssArgs();
        args.serverSecret = "short";

        String secret = from(args).serverSecret().value();

        Assert.assertNotEquals("short", secret);
        Assert.assertTrue(secret.length() >= 16);
    }

    @Test
    public void madeUpSecretsDiffer() {
        Assert.assertNotEquals(from(new JdnssArgs()).serverSecret(),
                from(new JdnssArgs()).serverSecret());
    }

    @Test
    public void passwordsAndTheSecretNeverAppearWhenSettingsArePrinted() {
        JdnssArgs args = new JdnssArgs();
        args.DBPass = "database-password";
        args.keystorePassword = "keystore-password";
        args.serverSecret = "a-server-secret-of-some-length";

        String printed = from(args).toString();

        Assert.assertFalse(printed, printed.contains("database-password"));
        Assert.assertFalse(printed, printed.contains("keystore-password"));
        Assert.assertFalse(printed, printed.contains("a-server-secret-of-some-length"));
    }
}
