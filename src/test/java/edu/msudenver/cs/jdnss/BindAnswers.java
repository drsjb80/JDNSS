package edu.msudenver.cs.jdnss;

import org.junit.Assert;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * BIND's replies to questions about a signed zone, as dig showed them, read
 * from a bind-answers.txt file, so a test can ask JDNSS the same questions
 * and compare.  In the file, '== NAME TYPE' starts a question and
 * '-- SECTION' one of the reply's sections; lines starting with '#' are
 * comments.  Only the sections listed are compared.
 */
final class BindAnswers {
    static final int NOERROR = 0;
    static final int NXDOMAIN = 3;

    private static final int TYPE_OPT = 41;

    /** BIND's reply to each question: section name to its lines. */
    private final Map<String, Map<String, List<String>>> answers = new LinkedHashMap<>();

    BindAnswers(final File file) throws IOException {
        Map<String, List<String>> sections = null;
        List<String> lines = null;

        for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isBlank()) {
                continue;
            } else if (line.startsWith("== ")) {
                sections = new LinkedHashMap<>();
                answers.put(line.substring(3), sections);
            } else if (line.startsWith("-- ")) {
                lines = new ArrayList<>();
                sections.put(line.substring(3), lines);
            } else {
                lines.add(line);
            }
        }
    }

    /** Asks JDNSS, which must be serving the zone, and compares with BIND. */
    void check(final String question, final int rcode) throws Exception {
        Map<String, List<String>> expected = answers.get(question);
        Assert.assertNotNull("bind-answers.txt has no " + question, expected);

        String[] nameAndType = question.split(" ");
        DnsMessage reply = ServedZones.askWithDnssec(nameAndType[0],
                RRCode.valueOf(nameAndType[1]).getCode());

        Assert.assertEquals(question + ": rcode", rcode, reply.rcode());
        for (Map.Entry<String, List<String>> section : expected.entrySet()) {
            Assert.assertEquals(question + ": " + section.getKey(),
                    sorted(section.getValue()),
                    sorted(DigFormat.records(records(reply, section.getKey()))));
        }
    }

    private static List<DnsMessage.WireRecord> records(final DnsMessage reply,
                                                       final String section) {
        switch (section) {
            case "answer":
                return reply.answers();
            case "authority":
                return reply.authorities();
            case "additional":
                // dig shows the OPT record apart, not with the additional records.
                List<DnsMessage.WireRecord> additionals = new ArrayList<>();
                for (DnsMessage.WireRecord record : reply.additionals()) {
                    if (TYPE_OPT != record.type()) {
                        additionals.add(record);
                    }
                }
                return additionals;
            default:
                throw new IllegalArgumentException(section);
        }
    }

    /** Order within a section doesn't matter, nor how dig spaces things. */
    private static List<String> sorted(final List<String> lines) {
        List<String> words = new ArrayList<>();
        for (String line : lines) {
            words.add(DigFormat.words(line));
        }
        Collections.sort(words);
        return words;
    }
}
