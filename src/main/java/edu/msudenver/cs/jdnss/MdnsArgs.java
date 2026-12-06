package edu.msudenver.cs.jdnss;

/**
 * Command line options for JDNSSmDNS, filled in by JCLO (each field is an
 * option: --hostname=lab3).  Only JCLO writes these fields.  JCLO adds one
 * array element each time a flag is repeated, so serviceText's default is
 * null, meaning none.
 */
class MdnsArgs {
    /** The name to answer for; ".local" is added if it isn't there. */
    String hostname = "jdnss";
    /** The network interface to use, such as en0; empty means the first suitable one. */
    String interfaceName = "";
    /** A DNS-SD service type to advertise, such as "_http._tcp"; empty means none. */
    String serviceType = "";
    /** The service's name for people, such as "Lab Web"; empty means the host name. */
    String serviceName = "";
    /** The port the service listens on; needed with serviceType. */
    int servicePort;
    /** "key=value" strings for the service's TXT record; repeat for more. */
    String[] serviceText;
    JDNSSLogLevels logLevel = JDNSSLogLevels.ERROR;
    boolean help;
    boolean version;
}
