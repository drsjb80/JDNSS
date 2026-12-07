[![CI](https://github.com/drsjb80/JDNSS/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/drsjb80/JDNSS/actions/workflows/ci.yml)
[![CD](https://github.com/drsjb80/JDNSS/actions/workflows/cd.yml/badge.svg)](https://github.com/drsjb80/JDNSS/actions/workflows/cd.yml)
[![Changelog](https://github.com/drsjb80/JDNSS/actions/workflows/changelog.yml/badge.svg)](https://github.com/drsjb80/JDNSS/actions/workflows/changelog.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](https://opensource.org/licenses/MIT)

<table>
<tr>
<td>
<img src="https://github.com/drsjb80/JDNSS/blob/ae7f76240c07cbab1f9f39fe8957207f2f866598/NowWithDNSSEC.png" width="200">
</td>
<td>
<img src="https://github.com/drsjb80/JDNSS/blob/ae7f76240c07cbab1f9f39fe8957207f2f866598/NowWithTLS.png" width="200">
</td>
<td>
<img src="https://github.com/drsjb80/JDNSS/blob/ae7f76240c07cbab1f9f39fe8957207f2f866598/DOH.jpg" width="200">
</td>
</tr>
</table>

# JDNSS

Three DNS programs in Java, written to be read alongside the RFCs:

* **JDNSS**, an authoritative server: answers for its zones, from BIND
  zone files or any database with a JDBC driver, over UDP, TCP, TLS (DoT)
  and HTTPS (DoH), serving zones signed with DNSSEC (NSEC or NSEC3).
* **JDNSSResolver**, a recursive resolver: finds any answer, starting at
  the root servers or asking an upstream resolver, and caches it.
* **JDNSSmDNS**, a Multicast DNS responder: answers for a `.local` name and
  advertises a service (DNS-SD) on the local network, over IPv4 and IPv6.

**Documentation: <https://drsjb80.github.io/JDNSS/>**, including what
every record type is for, with examples that work.

## Quick start

```sh
mvn -B package -DskipTests
java -jar target/jdnss-4.1.1.jar --IPaddresses=UDP@127.0.0.1@5300 test.com
dig @127.0.0.1 -p 5300 www.test.com        # from another window
```

The [docs](https://drsjb80.github.io/JDNSS/) cover the resolver, the mDNS
responder, the tests and the release process. Their source is the
Markdown in [`docs/`](docs/).

JDNSS is MIT licensed.
