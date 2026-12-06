package edu.msudenver.cs.jdnss;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;

/**
 * One service to advertise with DNS-SD (RFC 6763), such as a web server:
 * a name for people ("Lab Web"), a type for programs ("_http._tcp"), the
 * port it listens on, and some "key=value" strings for its TXT record.
 *
 * Checked when made, so a bad command line is caught at startup rather
 * than producing records other hosts can't read.
 *
 * @param instance    the name people see; any text up to 63 bytes of UTF-8 (section 4.1.1)
 * @param serviceType "_name._tcp" or "_name._udp" (section 7)
 * @param port        where the service listens
 * @param text        the TXT record's strings, "key=value" or a bare "key" (section 6)
 */
record DnssdService(String instance, String serviceType, int port, List<String> text) {
    private static final int MAX_LABEL_BYTES = 63;
    private static final int MAX_SERVICE_NAME = 15;
    private static final int MAX_STRING_BYTES = 255;
    // Section 6.2: larger TXT records are NOT RECOMMENDED.
    private static final int MAX_TEXT_BYTES = 1300;
    private static final int MAX_PORT = 65_535;

    DnssdService {
        text = List.copyOf(text);
        checkInstance(instance);
        checkServiceType(serviceType);
        if (port < 1 || port > MAX_PORT) {
            throw new IllegalArgumentException("not a port: " + port);
        }
        checkText(text);
    }

    /** The two labels of the type: "_http._tcp" gives "_http" and "_tcp". */
    List<String> typeLabels() {
        return List.of(serviceType.split("\\."));
    }

    /** The instance's whole name, for people: "Lab Web._http._tcp.local". */
    String fullName() {
        return instance + "." + serviceType + ".local";
    }

    /**
     * The TXT record's data: each string with a length byte in front.
     * With no strings it is a single zero byte, since a TXT record may not
     * be empty (section 6.1).
     */
    byte[] textRdata() {
        if (text.isEmpty()) {
            return new byte[] {0};
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (String string : text) {
            byte[] bytes = string.getBytes(StandardCharsets.UTF_8);
            out.write(bytes.length);
            out.writeBytes(bytes);
        }
        return out.toByteArray();
    }

    /**
     * The same service under a new name, after a conflict (RFC 6762
     * section 9): "Lab Web" becomes "Lab Web (2)".  The name is shortened,
     * a whole character at a time, if it would pass 63 bytes.
     */
    DnssdService numbered(final int number) {
        String suffix = " (" + number + ")";
        String shortened = instance;
        while (utf8Length(shortened + suffix) > MAX_LABEL_BYTES) {
            int lastCharacter = shortened.offsetByCodePoints(shortened.length(), -1);
            shortened = shortened.substring(0, lastCharacter);
        }
        return new DnssdService(shortened + suffix, serviceType, port, text);
    }

    // ---- checks ----

    /** Section 4.1.1: any text, but no ASCII control characters. */
    private static void checkInstance(final String instance) {
        int length = utf8Length(instance);
        if (length < 1 || length > MAX_LABEL_BYTES) {
            throw new IllegalArgumentException("a service name must be 1 to 63 bytes of UTF-8: "
                    + instance);
        }
        for (char c : instance.toCharArray()) {
            if (c < 0x20 || 0x7f == c) {
                throw new IllegalArgumentException("a service name may not hold control "
                        + "characters");
            }
        }
    }

    /**
     * Section 7: an underscore and 1-15 letters, digits and hyphens (at
     * least one letter, a letter or digit at each end, no "--"), then
     * "._tcp" or "._udp".
     */
    private static void checkServiceType(final String serviceType) {
        String[] labels = serviceType.split("\\.", -1);
        boolean shaped = 2 == labels.length && labels[0].startsWith("_")
                && isServiceName(labels[0].substring(1));
        String protocol = 2 == labels.length ? labels[1].toLowerCase(Locale.ROOT) : "";
        if (!shaped || !("_tcp".equals(protocol) || "_udp".equals(protocol))) {
            throw new IllegalArgumentException("a service type looks like _http._tcp: "
                    + serviceType);
        }
    }

    private static boolean isServiceName(final String name) {
        if (name.isEmpty() || name.length() > MAX_SERVICE_NAME || name.contains("--")
                || name.startsWith("-") || name.endsWith("-")) {
            return false;
        }
        boolean hasLetter = false;
        for (char c : name.toCharArray()) {
            boolean letter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
            boolean digit = c >= '0' && c <= '9';
            if (!letter && !digit && '-' != c) {
                return false;
            }
            hasLetter |= letter;
        }
        return hasLetter;
    }

    /** Section 6.4: a key of printable ASCII, not starting with '='. */
    private static void checkText(final List<String> text) {
        int total = 0;
        for (String string : text) {
            int equals = string.indexOf('=');
            String key = equals < 0 ? string : string.substring(0, equals);
            if (key.isEmpty()) {
                throw new IllegalArgumentException("a TXT string needs a key: \"" + string + "\"");
            }
            for (char c : key.toCharArray()) {
                if (c < 0x20 || c > 0x7e) {
                    throw new IllegalArgumentException("a TXT key must be printable ASCII: "
                            + key);
                }
            }
            int length = utf8Length(string);
            if (length > MAX_STRING_BYTES) {
                throw new IllegalArgumentException("a TXT string may be at most 255 bytes");
            }
            total += 1 + length;
        }
        if (total > MAX_TEXT_BYTES) {
            throw new IllegalArgumentException("the TXT record would be over 1300 bytes");
        }
    }

    private static int utf8Length(final String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
