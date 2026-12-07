package edu.msudenver.cs.jdnss;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Holds what the server logs while it is open, instead of printing it.
 *
 * A test that makes the server fail on purpose would otherwise print an
 * ERROR and a stack trace on every build, and a build that always shows
 * errors teaches us to stop reading them.  With this, the test checks
 * that the error was logged, and the build shows only real errors.
 *
 * <pre>
 * try (CapturedLog log = CapturedLog.start()) {
 *     ... make something fail ...
 *     Assert.assertTrue(log.hasError("Failed to answer"));
 * }
 * </pre>
 *
 * Tests run one at a time, so one capture is open at once.
 */
final class CapturedLog implements AutoCloseable {
    private static final String LOGGER = "JDNSS";

    private final List<LogEvent> events = new CopyOnWriteArrayList<>();
    private final LoggerContext context;
    private final LoggerConfig loggerConfig;
    private final boolean addedLoggerConfig;
    private final boolean wasAdditive;
    private final AbstractAppender appender;

    private CapturedLog() {
        context = (LoggerContext) LogManager.getContext(false);
        final Configuration configuration = context.getConfiguration();

        // JDNSS's logger may share the root's settings, or have its own
        // once its level has been set; capture from its own either way.
        final LoggerConfig current = configuration.getLoggerConfig(LOGGER);
        addedLoggerConfig = !LOGGER.equals(current.getName());
        if (addedLoggerConfig) {
            loggerConfig = new LoggerConfig(LOGGER, current.getLevel(), false);
            configuration.addLogger(LOGGER, loggerConfig);
        } else {
            loggerConfig = current;
        }
        wasAdditive = loggerConfig.isAdditive();

        appender = new AbstractAppender("CapturedLog", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                // Log4j reuses event objects; keep a copy.
                events.add(event.toImmutable());
            }
        };
        appender.start();
        loggerConfig.addAppender(appender, null, null);
        // Not passed on to the root logger, which would print it.
        loggerConfig.setAdditive(false);
        context.updateLoggers();
    }

    static CapturedLog start() {
        return new CapturedLog();
    }

    /** True if an ERROR whose message contains the text was logged. */
    boolean hasError(final String text) {
        for (LogEvent event : events) {
            if (event.getLevel() == Level.ERROR
                    && event.getMessage().getFormattedMessage().contains(text)) {
                return true;
            }
        }
        return false;
    }

    /** True if an ERROR carrying this exception (or one caused by it) was logged. */
    boolean hasErrorCausedBy(final Throwable cause) {
        for (LogEvent event : events) {
            for (Throwable t = event.getThrown(); t != null; t = t.getCause()) {
                if (event.getLevel() == Level.ERROR && t == cause) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void close() {
        loggerConfig.removeAppender(appender.getName());
        if (addedLoggerConfig) {
            context.getConfiguration().removeLogger(LOGGER);
        } else {
            loggerConfig.setAdditive(wasAdditive);
        }
        context.updateLoggers();
        appender.stop();
    }
}
