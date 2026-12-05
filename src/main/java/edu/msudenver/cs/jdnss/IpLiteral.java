package edu.msudenver.cs.jdnss;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Parses IP address literals from configuration.
 *
 * InetAddress.getByName() also accepts host names (and does a DNS lookup
 * for them) and legacy forms like "127.1".  For security settings such as
 * allow lists and upstream servers we want exactly what was written, so
 * the text is checked before it is handed to InetAddress.
 */
final class IpLiteral {
    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6_CHARACTERS = Pattern.compile("[0-9A-Fa-f:.]+");

    private IpLiteral() {
        throw new UnsupportedOperationException("Utility class");
    }

    static InetAddress parse(final String text) {
        if (isIpv4(text) || isIpv6Shaped(text)) {
            return toInetAddress(text);
        }
        throw new IllegalArgumentException("Not an IP address literal: " + text);
    }

    private static boolean isIpv4(final String text) {
        if (!IPV4.matcher(text).matches()) {
            return false;
        }
        for (String octet : text.split("\\.")) {
            if (Integer.parseInt(octet) > 255) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIpv6Shaped(final String text) {
        return text.contains(":") && IPV6_CHARACTERS.matcher(text).matches();
    }

    private static InetAddress toInetAddress(final String text) {
        try {
            // Safe: the text is a literal, so this never does a DNS lookup.
            return InetAddress.getByName(text);
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("Not an IP address literal: " + text, e);
        }
    }
}
