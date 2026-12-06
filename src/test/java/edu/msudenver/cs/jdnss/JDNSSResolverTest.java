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

    private static Resolver resolverFor(final String... commandLine) {
        ResolverArgs args = new ResolverArgs();
        new edu.msudenver.cs.jclo.JCLO(args).parse(commandLine);
        return JDNSSResolver.buildResolver(ResolverSettings.from(args));
    }

    /** The resolver behind the cache. */
    private static Resolver behindTheCache(final Resolver resolver) {
        Assert.assertTrue("answers are cached", resolver instanceof CachingResolver);
        return ((CachingResolver) resolver).upstream();
    }

    @Test
    public void withoutForwardersTheResolverIteratesFromTheRoot() {
        Assert.assertTrue(behindTheCache(resolverFor()) instanceof IterativeResolver);
    }

    @Test
    public void withForwardersTheResolverForwards() {
        Assert.assertTrue(behindTheCache(resolverFor("--forwarders=9.9.9.9")) instanceof Forwarder);
    }

    @Test
    public void aCacheSizeOfZeroMeansNoCache() {
        Assert.assertTrue(resolverFor("--forwarders=9.9.9.9", "--cacheSize=0") instanceof Forwarder);
    }
}
