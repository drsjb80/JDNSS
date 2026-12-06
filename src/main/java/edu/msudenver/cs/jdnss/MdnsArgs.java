package edu.msudenver.cs.jdnss;

/**
 * Command line options for JDNSSmDNS, filled in by JCLO (each field is an
 * option: --hostname=lab3).  Only JCLO writes these fields.
 */
class MdnsArgs {
    /** The name to answer for; ".local" is added if it isn't there. */
    String hostname = "jdnss";
    /** The network interface to use, such as en0; empty means the first suitable one. */
    String interfaceName = "";
    JDNSSLogLevels logLevel = JDNSSLogLevels.ERROR;
    boolean help;
    boolean version;
}
