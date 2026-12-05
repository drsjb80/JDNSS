package edu.msudenver.cs.jdnss;

import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

public class JDNSSResolverTest {
    private PrintStream originalOut;
    private ByteArrayOutputStream captured;

    @Before
    public void captureStandardOut() {
        originalOut = System.out;
        captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
    }

    @After
    public void restoreStandardOut() {
        System.setOut(originalOut);
    }

    @Test
    public void helpListsTheResolverOptions() {
        JDNSSResolver.main(new String[] {"--help"});

        String usage = captured.toString(StandardCharsets.UTF_8);
        Assert.assertTrue(usage, usage.contains("forwarders"));
        Assert.assertTrue(usage, usage.contains("allow"));
        Assert.assertTrue(usage, usage.contains("maxConcurrent"));
    }

    @Test
    public void versionPrintsTheVersion() {
        JDNSSResolver.main(new String[] {"--version"});

        Assert.assertEquals(new Version().getVersion(),
                captured.toString(StandardCharsets.UTF_8).trim());
    }
}
