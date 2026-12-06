package edu.msudenver.cs.jdnss;

import edu.msudenver.cs.jclo.JCLO;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * A Multicast DNS responder (RFC 6762): it answers "what is the address
 * of jdnss.local?" for every host on the local network, with no DNS
 * server involved.  It is separate from JDNSS and JDNSSResolver, and
 * written to be read: MdnsResponder holds the protocol's rules.
 *
 *   java -cp jdnss.jar edu.msudenver.cs.jdnss.JDNSSmDNS --hostname=lab3
 *
 * then, from another machine on the same network:
 *
 *   dns-sd -G v4v6 lab3.local       (macOS)
 *   avahi-resolve -n lab3.local     (Linux; -6 for IPv6 only)
 *   ping lab3.local
 *
 * It answers over IPv4 (224.0.0.251) and IPv6 (FF02::FB), whichever the
 * interface has.
 *
 * With --serviceType it also advertises a service (RFC 6763), so it shows
 * up in service browsers:
 *
 *   java -cp jdnss.jar edu.msudenver.cs.jdnss.JDNSSmDNS --hostname=lab3 \
 *       --serviceType=_http._tcp --servicePort=8080 --serviceName="Lab Web"
 *
 *   dns-sd -B _http._tcp            (macOS)
 *   avahi-browse -r _http._tcp      (Linux)
 */
final class JDNSSmDNS {
    private static final String LOCAL = ".local";
    /** IPv4 link-local (RFC 3927) and IPv6 link-local (RFC 4291) addresses are always on the link. */
    private static final String[] LINK_LOCAL = {"169.254.0.0/16", "fe80::/10"};

    private JDNSSmDNS() {
        throw new UnsupportedOperationException("Run main()");
    }

    public static void main(final String[] args) {
        MdnsArgs mdnsArgs = new MdnsArgs();
        JCLO jclo = new JCLO(mdnsArgs);
        jclo.parse(args);

        if (mdnsArgs.help) {
            System.out.println(jclo.usage());
            return;
        }
        if (mdnsArgs.version) {
            System.out.println(new Version().getVersion());
            return;
        }

        JDNSS.applyLogLevel(mdnsArgs.logLevel);

        try {
            run(mdnsArgs);
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("JDNSSmDNS: " + e.getMessage());
            System.exit(1);
        }
    }

    /**
     * Probes for the name, then answers for it until the program is
     * stopped (Ctrl-C), when it says goodbye.
     */
    private static void run(final MdnsArgs mdnsArgs) throws IOException {
        NetworkInterface networkInterface = chooseInterface(mdnsArgs.interfaceName);
        List<InetAddress> addresses = Collections.list(networkInterface.getInetAddresses());
        String hostName = localName(mdnsArgs.hostname);
        DnssdService service = serviceFrom(mdnsArgs);
        ClientAllowList onLink = onLinkFor(networkInterface);

        // RFC 6762 section 20: a host with both IPv4 and IPv6 takes part in
        // the mDNS of both, each with its own socket and group.
        List<MulticastMdnsLink> links = new ArrayList<>();
        MulticastMdnsLink ipv4 = null;
        if (hasIpv4(networkInterface)) {
            ipv4 = MulticastMdnsLink.openIpv4(networkInterface);
            links.add(ipv4);
        }
        MulticastMdnsLink ipv6 = null;
        if (hasIpv6(networkInterface)) {
            ipv6 = openIpv6IfWeCan(networkInterface);
        }
        if (ipv6 != null) {
            links.add(ipv6);
        }

        EventLoop events = new EventLoop();
        Random random = new Random();
        MdnsHost host = new MdnsHost(hostName, service, addresses, onLink::allows,
                new DualStackSender(ipv4, ipv6), events, random::nextInt,
                message -> System.out.println("JDNSSmDNS: " + message));

        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop(events, host, links)));

        String names = hostName;
        if (service != null) {
            names = hostName + " and " + service.fullName();
        }
        System.out.println("JDNSSmDNS: probing for " + names + " " + addresses
                + " on " + networkInterface.getName() + " over " + familiesOf(links));
        events.execute(host::start);
        // One receiving thread per socket.  Each hands its packets to the
        // event thread, so the host still sees them one at a time.
        for (MulticastMdnsLink link : links) {
            String threadName = link.isIpv6() ? "mdns-ipv6" : "mdns-ipv4";
            new Thread(new MdnsServer(link, events, host::receive), threadName).start();
        }
    }

    /**
     * IPv6 is turned off in some places, such as many containers.  We can
     * still be found over IPv4 there, so a failure is reported, not fatal.
     *
     * @return the link, or null if it couldn't be opened
     */
    static MulticastMdnsLink openIpv6IfWeCan(final NetworkInterface networkInterface) {
        try {
            return MulticastMdnsLink.openIpv6(networkInterface);
        } catch (IOException e) {
            System.out.println("JDNSSmDNS: IPv4 only: can't join FF02::FB: " + e.getMessage());
            return null;
        }
    }

    static String familiesOf(final List<MulticastMdnsLink> links) {
        List<String> families = new ArrayList<>();
        for (MulticastMdnsLink link : links) {
            families.add(link.isIpv6() ? "IPv6" : "IPv4");
        }
        return String.join(" and ", families);
    }

    /** Says goodbye on the event thread, where everything the host does happens. */
    private static void stop(final EventLoop events, final MdnsHost host,
                             final List<MulticastMdnsLink> links) {
        try {
            events.runAndWait(host::stop);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (MulticastMdnsLink link : links) {
            link.close();
        }
    }

    /** The addresses on networkInterface's link. */
    static ClientAllowList onLinkFor(final NetworkInterface networkInterface)
            throws UnknownHostException {
        return onLink(prefixesOf(networkInterface));
    }

    /**
     * The service the options describe, or null if there is none.
     *
     * @throws IllegalArgumentException if the options don't describe a
     *     service DNS-SD allows, such as a type without a port
     */
    static DnssdService serviceFrom(final MdnsArgs mdnsArgs) {
        boolean hasType = !mdnsArgs.serviceType.isEmpty();
        boolean hasOtherOptions = !mdnsArgs.serviceName.isEmpty() || mdnsArgs.servicePort != 0
                || mdnsArgs.serviceText.length > 0;
        if (!hasType) {
            if (hasOtherOptions) {
                throw new IllegalArgumentException("--serviceType is needed to advertise a service");
            }
            return null;
        }
        if (0 == mdnsArgs.servicePort) {
            throw new IllegalArgumentException("--servicePort is needed with --serviceType");
        }

        String instance = mdnsArgs.serviceName;
        if (instance.isEmpty()) {
            // The host's own label: "lab3" for lab3.local.
            instance = localName(mdnsArgs.hostname).split("\\.")[0];
        }
        return new DnssdService(instance, mdnsArgs.serviceType, mdnsArgs.servicePort,
                List.of(mdnsArgs.serviceText));
    }

    /** "lab3" becomes "lab3.local"; "lab3.local" stays as it is. */
    static String localName(final String hostname) {
        if (hostname.toLowerCase(Locale.ROOT).endsWith(LOCAL)) {
            return hostname;
        }
        return hostname + LOCAL;
    }

    /**
     * The addresses on our link: the networks of the interface's own
     * addresses, plus link-local addresses, which are on every link.
     *
     * @param interfacePrefixes CIDR prefixes such as "192.168.1.50/24"
     */
    static ClientAllowList onLink(final List<String> interfacePrefixes) {
        List<String> prefixes = new ArrayList<>(interfacePrefixes);
        Collections.addAll(prefixes, LINK_LOCAL);
        return new ClientAllowList(prefixes.toArray(new String[0]));
    }

    private static List<String> prefixesOf(final NetworkInterface networkInterface)
            throws UnknownHostException {
        List<String> prefixes = new ArrayList<>();
        for (InterfaceAddress address : networkInterface.getInterfaceAddresses()) {
            // Rebuilt from its bytes to drop an IPv6 scope such as "%en0",
            // which isn't part of a CIDR prefix.  No lookup: these are bytes.
            InetAddress plain = InetAddress.getByAddress(address.getAddress().getAddress());
            prefixes.add(plain.getHostAddress() + "/" + address.getNetworkPrefixLength());
        }
        return prefixes;
    }

    /**
     * The interface named, or else the first that is up, isn't loopback,
     * can multicast and has an IPv4 address.
     */
    static NetworkInterface chooseInterface(final String name) throws SocketException {
        if (!name.isEmpty()) {
            NetworkInterface named = NetworkInterface.getByName(name);
            if (named == null) {
                throw new IllegalArgumentException("no network interface named " + name);
            }
            return named;
        }
        for (NetworkInterface candidate : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (candidate.isUp() && !candidate.isLoopback() && candidate.supportsMulticast()
                    && hasIpv4(candidate)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("no network interface can multicast; try --interfaceName");
    }

    static boolean hasIpv4(final NetworkInterface networkInterface) {
        for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
            if (address instanceof Inet4Address) {
                return true;
            }
        }
        return false;
    }

    static boolean hasIpv6(final NetworkInterface networkInterface) {
        for (InetAddress address : Collections.list(networkInterface.getInetAddresses())) {
            if (address instanceof Inet6Address) {
                return true;
            }
        }
        return false;
    }
}
