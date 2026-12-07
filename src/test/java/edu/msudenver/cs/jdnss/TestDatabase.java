package edu.msudenver.cs.jdnss;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * A fresh SQLite zone database for a test, built from the SQL in
 * src/test/resources/db, so the data is readable text in the repository
 * rather than a binary database file.
 */
final class TestDatabase {
    private TestDatabase() {
    }

    /** A new database holding schema.sql and example.sql; returns its JDBC URL. */
    static String create() throws IOException, SQLException {
        final Path file = Files.createTempFile("jdnss-zones", ".sqlite");
        file.toFile().deleteOnExit();

        final String url = "jdbc:sqlite:" + file;
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            for (String sql : statementsIn("/db/schema.sql")) {
                statement.execute(sql);
            }
            for (String sql : statementsIn("/db/example.sql")) {
                statement.execute(sql);
            }
        }
        return url;
    }

    // The files are simple enough to split by hand: "--" starts a comment,
    // and ";" ends a statement (neither appears inside the data).
    private static String[] statementsIn(final String resource) throws IOException {
        final String text;
        try (InputStream in = TestDatabase.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IOException("no resource " + resource);
            }
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        final StringBuilder withoutComments = new StringBuilder();
        for (String line : text.split("\n")) {
            final int comment = line.indexOf("--");
            withoutComments.append(comment < 0 ? line : line.substring(0, comment)).append('\n');
        }

        return java.util.Arrays.stream(withoutComments.toString().split(";"))
                .map(String::strip)
                .filter(sql -> !sql.isEmpty())
                .toArray(String[]::new);
    }
}
