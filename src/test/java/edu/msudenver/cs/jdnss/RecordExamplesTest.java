package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Keeps the record-type pages of the documentation honest.  Each page,
 * docs/records/NAME.md, has zone files in docs/records/examples/NAME/ and
 * shows dig commands with their output, like this:
 *
 * <pre>
 * $ dig @127.0.0.1 -p 5300 www.example.com A +noall +answer
 * www.example.com.  3600  IN  A  192.0.2.1
 * </pre>
 *
 * This serves the zones, asks each question, writes the reply the way dig
 * does, and checks it against the page.  So a page can't show output that
 * JDNSS doesn't give, and a change to JDNSS that alters an answer shows up
 * here as well as on the page.
 */
public class RecordExamplesTest {
    private static final File RECORDS = new File("docs/records");
    private static final File EXAMPLES = new File(RECORDS, "examples");

    private static final Map<String, Integer> TYPES = Map.ofEntries(
            Map.entry("A", 1), Map.entry("NS", 2), Map.entry("CNAME", 5), Map.entry("SOA", 6),
            Map.entry("PTR", 12), Map.entry("HINFO", 13), Map.entry("MX", 15),
            Map.entry("TXT", 16), Map.entry("AAAA", 28), Map.entry("SRV", 33),
            Map.entry("TLSA", 52), Map.entry("CAA", 257), Map.entry("ANY", 255),
            Map.entry("DS", 43), Map.entry("RRSIG", 46), Map.entry("NSEC", 47),
            Map.entry("DNSKEY", 48), Map.entry("NSEC3", 50), Map.entry("NSEC3PARAM", 51));
    private static final int TYPE_OPT = 41;

    /**
     * One "$ dig" block from a page: the question, how it is asked, and the
     * lines shown after it.  {@code edns} is null for a question without an
     * OPT record (+noedns).
     */
    private record Example(String page, String command, String name, int type,
                           ServedZones.Edns edns, boolean tcp, boolean retryOverTcp,
                           boolean comments, List<String> sections, List<String> expected) { }

    // dig's own defaults: EDNS version 0 with a 1232-byte UDP size, as dig
    // has sent since 9.16, and "recursion desired" set.
    private static final int DIG_UDP_SIZE = 1232;

    @Test
    public void everyExampleOnEveryPageIsWhatJdnssAnswers() throws Exception {
        File[] groups = EXAMPLES.listFiles(File::isDirectory);
        Assert.assertNotNull("no " + EXAMPLES, groups);
        Arrays.sort(groups);

        List<String> wrong = new ArrayList<>();
        for (File group : groups) {
            wrong.addAll(checkPage(group));
        }

        Assert.assertTrue(String.join("\n\n", wrong), wrong.isEmpty());
    }

    @Test
    public void everyPageShowsTheZoneFilesItIsCheckedAgainst() throws Exception {
        File[] groups = EXAMPLES.listFiles(File::isDirectory);
        Assert.assertNotNull(groups);

        for (File group : groups) {
            String page = Files.readString(pageFor(group).toPath(), StandardCharsets.UTF_8);
            for (File zoneFile : zoneFiles(group)) {
                String include = "include_relative examples/" + group.getName() + "/"
                        + zoneFile.getName();
                Assert.assertTrue(pageFor(group) + " should show " + zoneFile,
                        page.contains(include));
            }
        }
    }

    // ---- reading a page ----

    private static File pageFor(final File group) {
        return new File(RECORDS, group.getName() + ".md");
    }

    private static File[] zoneFiles(final File group) {
        File[] files = group.listFiles(File::isFile);
        Assert.assertNotNull(files);
        Arrays.sort(files);
        return files;
    }

    private static List<String> checkPage(final File group) throws Exception {
        File page = pageFor(group);
        Assert.assertTrue(page + " is missing", page.isFile());

        List<Example> examples = examplesOn(page);
        Assert.assertFalse(page + " has no \"$ dig\" examples", examples.isEmpty());

        ServedZones served = new ServedZones();
        List<String> wrong = new ArrayList<>();
        try {
            served.addFiles(zoneFiles(group));
            for (Example example : examples) {
                List<String> actual = digOutput(example);
                if (!normalized(example.expected()).equals(normalized(actual))) {
                    wrong.add(example.page() + ": " + example.command()
                            + "\n  the page shows:\n    " + String.join("\n    ", example.expected())
                            + "\n  JDNSS gives:\n    " + String.join("\n    ", actual));
                }
            }
        } finally {
            served.restore();
        }
        return wrong;
    }

    /** The fenced code blocks whose first line is a dig command. */
    private static List<Example> examplesOn(final File page) throws Exception {
        List<Example> examples = new ArrayList<>();
        List<String> block = null;

        for (String line : Files.readAllLines(page.toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith("```")) {
                if (null == block) {
                    block = new ArrayList<>();
                } else {
                    if (!block.isEmpty() && block.get(0).startsWith("$ dig ")) {
                        examples.add(parse(page.getName(), block));
                    }
                    block = null;
                }
            } else if (null != block && !line.isBlank()) {
                block.add(line);
            }
        }
        return examples;
    }

    /**
     * Reads "$ dig @127.0.0.1 -p 5300 NAME [TYPE] [options] +noall +answer ..."
     * or "$ dig ... -x ADDRESS ...".  Only the dig options the pages use are
     * understood; any other is an error, so every example is checked.
     */
    private static Example parse(final String page, final List<String> block) {
        String command = block.get(0);
        List<String> words = new ArrayList<>(Arrays.asList(command.substring(2).trim().split("\\s+")));
        words.remove(0); // "dig"

        String name = null;
        int type = TYPES.get("A");
        List<String> sections = new ArrayList<>();
        boolean noall = false;
        boolean comments = false;
        boolean useEdns = true;
        int ednsVersion = 0;
        int udpSize = DIG_UDP_SIZE;
        boolean dnssec = false;
        boolean tcp = false;
        boolean retryOverTcp = true;

        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (word.startsWith("@")) {
                continue;
            } else if ("-p".equals(word)) {
                i++;
            } else if ("-x".equals(word)) {
                name = ReverseNames.of(words.get(++i));
                type = TYPES.get("PTR");
            } else if ("+noall".equals(word)) {
                noall = true;
            } else if ("+comments".equals(word)) {
                // The header, flags and OPT lines; see DigFormat.comments.
                comments = true;
            } else if ("+dnssec".equals(word)) {
                // Sets the DO bit: send DNSSEC records too.
                dnssec = true;
            } else if ("+noedns".equals(word)) {
                useEdns = false;
            } else if (word.startsWith("+edns=")) {
                ednsVersion = Integer.parseInt(word.substring("+edns=".length()));
            } else if (word.startsWith("+bufsize=")) {
                udpSize = Integer.parseInt(word.substring("+bufsize=".length()));
            } else if ("+noednsneg".equals(word)) {
                // dig would otherwise ask again with version 0 after BADVERS.
                continue;
            } else if ("+tcp".equals(word)) {
                tcp = true;
            } else if ("+ignore".equals(word)) {
                // dig would otherwise ask again over TCP after a truncated reply.
                retryOverTcp = false;
            } else if (List.of("+answer", "+authority", "+additional").contains(word)) {
                sections.add(word.substring(1));
            } else if (word.startsWith("+") || word.startsWith("-")) {
                throw new AssertionError(page + ": the test doesn't know dig's " + word
                        + " in: " + command);
            } else if (null == name) {
                name = word;
            } else if (TYPES.containsKey(word)) {
                type = TYPES.get(word);
            } else {
                throw new AssertionError(page + ": the test doesn't know the type " + word
                        + " in: " + command);
            }
        }

        if (!noall || (sections.isEmpty() && !comments) || null == name) {
            throw new AssertionError(page + ": an example needs a name, +noall and a section, "
                    + "such as +answer or +comments: " + command);
        }
        ServedZones.Edns edns = useEdns ? new ServedZones.Edns(ednsVersion, udpSize, dnssec) : null;
        return new Example(page, command, name, type, edns, tcp, retryOverTcp, comments, sections,
                block.subList(1, block.size()));
    }

    // ---- writing a reply the way dig does ----

    private static List<String> digOutput(final Example example) throws Exception {
        DnsMessage reply = ServedZones.ask(example.name(), example.type(), example.edns(), true,
                !example.tcp());
        if (reply.isTruncated() && !example.tcp() && example.retryOverTcp()) {
            // As dig does: ask again over TCP, and show that reply.
            reply = ServedZones.ask(example.name(), example.type(), example.edns(), true, false);
        }
        List<String> lines = new ArrayList<>();
        if (example.comments()) {
            lines.addAll(DigFormat.comments(reply));
        }
        // dig prints the sections in this order, whatever order they were asked for in.
        if (example.sections().contains("answer")) {
            lines.addAll(DigFormat.records(reply.answers()));
        }
        if (example.sections().contains("authority")) {
            lines.addAll(DigFormat.records(reply.authorities()));
        }
        if (example.sections().contains("additional")) {
            List<DnsMessage.WireRecord> additionals = new ArrayList<>();
            for (DnsMessage.WireRecord record : reply.additionals()) {
                // dig shows the OPT record only as its "pseudosection".
                if (TYPE_OPT != record.type()) {
                    additionals.add(record);
                }
            }
            lines.addAll(DigFormat.records(additionals));
        }
        return lines;
    }

    /*
    The comment lines checked: the status, the flags, and the OPT record.
    dig prints others, such as a COOKIE line whose value changes every time,
    or a warning; a page may show them, but they aren't compared.
    */
    private static final List<String> CHECKED_COMMENTS = List.of(";; ->>HEADER<<-", ";; flags:",
            "; EDNS:");

    /**
     * dig lines up columns with tabs, so only the words matter.  dig also
     * breaks long hex and base64 data into pieces; DigFormat.words joins them.
     * A message's id is different every time, so it is left out.
     */
    private static List<String> normalized(final List<String> lines) {
        List<String> words = new ArrayList<>();
        for (String line : lines) {
            if (line.startsWith(";") && CHECKED_COMMENTS.stream().noneMatch(line::startsWith)) {
                continue;
            }
            words.add(DigFormat.words(line).replaceFirst("id: \\d+", "id: N"));
        }
        return words;
    }
}
