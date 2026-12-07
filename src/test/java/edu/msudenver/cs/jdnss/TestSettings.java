package edu.msudenver.cs.jdnss;

import java.util.function.Consumer;

/** Server settings for a test: the defaults, with a few options changed. */
final class TestSettings {
    private TestSettings() {
    }

    /**
     * Makes settings from default arguments with change applied, as if they
     * had been given on the command line, and has the server use them.
     * Save JDNSS.settings() first, and give it back to JDNSS.useSettings
     * when the test ends.
     */
    static void use(final Consumer<JdnssArgs> change) {
        final JdnssArgs args = new JdnssArgs();
        change.accept(args);
        JDNSS.useSettings(ServerSettings.fromMutable(args));
    }
}
