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
An authoritative-only, DNSSEC/TLS/DoH capable, leaf DNS server in Java. See the
issues for the known problems with DNSSEC.

## Release process

Release notes and CHANGELOG updates are automated via GitHub Actions.

To cut a new release:

```
git tag -a vX.Y -m "Release vX.Y"
git push origin vX.Y
```

This triggers CD to build artifacts and publish a GitHub Release with generated
release notes, then triggers the changelog workflow to refresh CHANGELOG.md from
published releases.

It was written to be both more portable and more secure.  It is
currently intended for use as a "leaf" server as it does not do
iterative or recursive lookups for clients, nor does it do any caching.
For recursion, run the separate JDNSSResolver described below.
It reads zone files listed on the command line.  The other command line
arguments are as follows:

Argument            | Use
--------            | ---
--IPaddresses       | Where to listen in the form of "protocol@address@port" where protocol can be TLS, TCP, UDP, and HTTPS.
--threads=#         | The maximum number of threads to allow (default: 10).
--keystoreFile      | The path to the file with the TLS or HTTPS keystore.
--keystorePassword  | The password for the keystore.
--version           | Display the JDNSS version number and exit.
--serverSecret      | Define Server Cookie Secret used. 

> mvn install

should build it for you.

You can then run it via:
> java -jar target/jdnss-3.0.jar [options...] zone..."

where zone... are zone files you want to serve.
For a quick test, run JDNSS with:
> java -jar target/jdnss-3.0.jar --IPaddresses="UDP@127.0.0.1@5300" test.com

You should be able to run the following queries (from a different window):

* nslookup -port=5300 test.com localhost
* nslookup -port=5300 www.test.com localhost
* nslookup -port=5300 -type=SOA test.com localhost
* nslookup -port=5300 -type=NS test.com localhost
* nslookup -port=5300 -type=MX test.com localhost
* nslookup -port=5300 -type=AAAA www.test.com localhost
* nslookup -port=5300 -type=TXT one.test.com localhost
* dig @localhost test.com 
* dig @localhost test.com +cookie="0123456789abcdef"
* dig @localhost www.test.com AAAA
* dig @localhost www.test.com +noedns

## Recursive resolver (JDNSSResolver)

JDNSSResolver is a separate process that answers clients' questions. By
default it finds answers itself, starting at the root servers and following
referrals down to the servers authoritative for each name. Given
`--forwarders`, it passes questions to those upstream resolvers instead. Like
NSD/Unbound or the PowerDNS Authoritative Server and Recursor, it is kept
apart from the authoritative server: it never reads zone files, and JDNSS
never recurses.

> java -cp target/jdnss-3.2.1.jar edu.msudenver.cs.jdnss.JDNSSResolver --IPaddresses=UDP@127.0.0.1@5300,TCP@127.0.0.1@5300

> java -cp target/jdnss-3.2.1.jar edu.msudenver.cs.jdnss.JDNSSResolver --forwarders=9.9.9.9,149.112.112.112 --IPaddresses=UDP@127.0.0.1@5300,TCP@127.0.0.1@5300

> dig @127.0.0.1 -p 5300 example.com

Argument            | Use
--------            | ---
--forwarders        | Upstream resolvers as IP addresses, optionally with a port: 9.9.9.9 or 2620:fe::fe@53. Tried in order. Without this, the resolver starts at the root servers.
--allow             | Clients allowed to use the resolver, as CIDR prefixes (default: 127.0.0.0/8,::1/128). Everyone else gets REFUSED.
--IPaddresses       | Where to listen, UDP and TCP only (default: UDP@127.0.0.1@53,TCP@127.0.0.1@53).
--maxConcurrent=#   | The most lookups in progress at once; more get SERVFAIL immediately (default: 100).
--upstreamTimeout=# | Milliseconds to wait for each upstream server (default: 2000).
--cacheSize=#       | The most answers kept in the cache; 0 turns it off (default: 10000).
--serverSecret      | DNS cookie secret, as for JDNSS.

Lists can be comma separated or given by repeating the option.

Answers are cached, so a question asked again is answered without going
upstream:

* An answer is kept until its shortest-lived record's TTL runs out, and at
  most a day. It is served with its TTLs reduced by the time it has spent in
  the cache.
* "No such name" and "no such data" are kept for the smaller of the SOA
  record's TTL and its MINIMUM field (RFC 2308), and at most three hours.
  Without an SOA they aren't kept.
* Failures (SERVFAIL) are never kept, so a server that recovers is asked
  again at once.
* When the cache is full, the answer used least recently is dropped.

Security notes:

* Do not set `--allow=0.0.0.0/0` on a public address: open resolvers are used
  for DDoS amplification. The resolver logs a warning if you do.
* Each upstream query uses a random ID and a fresh socket (random source
  port), and replies are accepted only if their ID and question match.
* ANY, AXFR and IXFR queries are refused, and so are queries without the
  RD (recursion desired) bit.
* DNSSEC records are passed through for clients that ask (DO bit), but the
  resolver does not validate them and never sets AD.
* When resolving from the root, a server's word is taken only for names in
  its own zone ("bailiwick"): referrals must lead down toward the name, glue
  addresses are used only for name servers inside the referring zone, and
  only authoritative (AA) replies count as answers.
* One client question costs at most 32 upstream queries, follows at most 8
  CNAMEs, and nests name-server lookups at most 4 deep, so a malicious zone
  can't turn the resolver against other servers (NXNSAttack, CVE-2020-12662).
* When resolving from the root, referrals are remembered too, so a later
  question in a known zone goes straight to that zone's servers. Only
  referrals that passed the bailiwick checks are kept, each for the shortest
  TTL of its NS and glue records (at most a day). If a known zone's servers
  stop answering, the lookup starts again at the root.
* Each cached answer is used only for the question it answered. Extra
  records that came with it, such as name server addresses, are never used
  to answer other questions: trusting them that way is how caches get
  poisoned.
* Iterative resolution uses IPv4 only for now.

## Multicast DNS responder (JDNSSmDNS)

JDNSSmDNS answers "what is the address of lab3.local?" for every host on
the local network, with no DNS server involved: the way printers, phones
and laptops find each other (RFC 6762). It is a separate program, written
to be read alongside the RFC, and each rule names the section it comes
from: `MdnsHost` claims and defends the name, and `MdnsResponder` answers
questions about it.

> java -cp target/jdnss-3.2.1.jar edu.msudenver.cs.jdnss.JDNSSmDNS --hostname=lab3

Then, from any machine on the same network:

> dns-sd -G v4v6 lab3.local       (macOS)
> avahi-resolve -n lab3.local     (Linux)
> dig @224.0.0.251 -p 5353 lab3.local
> dig -6 @ff02::fb%13 -p 5353 lab3.local AAAA   (13: the interface's number)
> ping lab3.local

It can also advertise a service, so it shows up in service browsers
(DNS-Based Service Discovery, RFC 6763):

> java -cp target/jdnss-3.2.1.jar edu.msudenver.cs.jdnss.JDNSSmDNS --hostname=lab3 --serviceType=_http._tcp --servicePort=8080 --serviceName="Lab Web" --serviceText=path=/

> dns-sd -B _http._tcp                 (macOS: browse)
> dns-sd -L "Lab Web" _http._tcp       (macOS: look it up)
> avahi-browse -r _http._tcp           (Linux)

A service is four records. Two are its own: an SRV record giving its host
and port, and a TXT record of `key=value` strings. Two are shared with
every other host offering the same kind of service: the browse pointer
(`_http._tcp.local PTR Lab Web._http._tcp.local`) and a pointer listing
the type (`_services._dns-sd._udp.local PTR _http._tcp.local`).

What it does, in order:

1. **Probes** (section 8.1): asks three times, a quarter second apart,
   whether anyone already uses the name, and the service's name if it
   has one, both in each probe. If another host answers, the name is
   taken, so it tries `lab3-2.local`, then `lab3-3.local`, and so on (or
   `Lab Web (2)` for a service), and says which name it ended up with. Two
   hosts probing for the same name at the same moment settle it by
   comparing the records they propose (section 8.2). The shared pointers
   aren't probed for: any number of hosts may have them.
2. **Announces** (section 8.3): once probing is unopposed, it tells the
   whole network its records, twice, a second apart, and prints
   `lab3.local is ours` (and `Lab Web._http._tcp.local is ours`).
3. **Answers** questions about the name, and **defends** it: if another host
   answers for the name with a different address, it probes again to
   settle which of them keeps it (section 9).
4. **Says goodbye** when stopped (Ctrl-C): its records again, with a TTL
   of zero, so other machines forget the name at once instead of two
   minutes later (section 10.1).

It works over IPv4 and IPv6, whichever the interface has. RFC 6762
section 20 treats them as two separate networks that happen to share the
wire, and asks a host with both to take part in both. JDNSSmDNS opens a
socket for each (224.0.0.251 and FF02::FB, both on port 5353), with its
own receiving thread, and uses the same name and records on both
(section 14 allows that): `DualStackSender` sends every multicast to both
groups, and a direct reply on the family it was asked on. If IPv6 can't be
used, as in many containers, it carries on over IPv4 and says so.

Everything except receiving runs on one thread (`EventLoop`): packets and
timers are handled one at a time, so the host's state needs no locks.
Three classes share the work: `MdnsHost` claims and defends the name,
`MdnsResponder` decides what answers a query, and `MdnsOutbox` decides
when, how and whether to send it.

* `--hostname` is the name to answer for; `.local` is added if it isn't
  there. The default is `jdnss`.
* `--serviceType` (such as `_http._tcp` or `_ipp._tcp`), `--servicePort`,
  `--serviceName` (the name people see; the default is the host name) and
  `--serviceText` (one `key=value` string; repeat it for more) describe a
  service to advertise. Without `--serviceType` there is none.
* `--interfaceName` picks the network interface, such as `en0`. The default
  is the first one that is up, isn't loopback, can multicast and has an
  IPv4 address. The answers are that interface's addresses, IPv4 and IPv6.
* It shares port 5353 with the machine's own mDNS daemon (mDNSResponder or
  Avahi), so no root access or configuration is needed.
* Replies have no question section and no error codes: a host that
  doesn't own a name stays silent. A type our name doesn't have (asking
  for its TXT record, say) gets an NSEC record listing the types it does
  have (section 6.1), and an address answer carries one too when the host
  has no addresses of the other family (section 6.2). A shared name, such
  as `_http._tcp.local`, never gets an NSEC: another host may have the
  record we lack.
* Records the asker already lists, with at least half their TTL left, are
  left out (known-answer suppression, section 7.1). The additional section
  holds what the asker will want next: the other address family for an
  address; the host's addresses for an SRV record; and the SRV, TXT and
  addresses for a browse pointer (RFC 6763 section 12), so one query is
  enough to connect.
* When to answer (sections 6, 6.3 and 7.2): at once for a single question
  or a probe; after 20-120 ms for several questions, or when a shared
  record such as a browse pointer answers, since other hosts may answer
  too; after 400-500 ms when the asker has set TC to say
  more known answers are coming, and those can still take records out of
  the answer. Answers waiting together go out in one packet (section 6.4),
  and one that another host sends first isn't sent again (section 7.4).
* Rate limits (section 6): a record is multicast at most once a second,
  or every 250 ms when defending the name against a probe.
* Replies go to the whole network by multicast. A question with the "QU"
  bit set is answered directly instead, but only if the network heard the
  records within the last quarter of their TTL (30 seconds); otherwise
  every cache needs them, so they are multicast (section 5.4). A probe's
  QU question is always answered directly, since the prober has only
  750 ms to hear us.
* A plain DNS client such as dig, which asks from a port other than 5353,
  gets an ordinary DNS reply sent straight back to it ("legacy unicast",
  RFC 6762 section 6.7): its ID and question are repeated, TTLs are at most
  10 seconds, and the cache-flush bit is left off. Send dig's query to the
  group, 224.0.0.251: a query sent to the host's own address may be
  delivered to the machine's mDNS daemon instead, which shares the port.
* Queries from off the local link are ignored (RFC 6762 section 11).
* After fifteen conflicts within ten seconds it waits five seconds between
  tries, so a bug or an attacker can't make it flood the network.
* One service at a time.

`scripts/mdns-live-check.sh` starts JDNSSmDNS and checks it the way other
programs would see it: the machine's own mDNS software and dig (over IPv4
and IPv6) find the name and the service, stopping it makes both disappear at once, and a name another
host already owns (played by `scripts/mdns-defender.py`) is given up for
the next one. It needs a real network, so it isn't part of CI.

## System tests

`scripts/system-test.sh` starts the real JDNSS and JDNSSResolver on
loopback ports and checks their replies with dig: answers, NXDOMAIN and
NODATA, TCP, EDNS, DNS cookies, the resolver's refusals and allow list, and
that a busy port stops startup. It needs only Java and dig, not the
Internet.

> mvn -B package -DskipTests && scripts/system-test.sh

Add `--live` to also resolve real names starting at the root servers.

Checks follow the RFCs. Behavior that is known to be wrong is marked
`known_bug` in the script and reported as XFAIL without failing the run; if
one starts passing it is reported as XPASS, so the mark can be removed.

### Compliance tests

`scripts/compliance-test.sh` checks JDNSS with `genreport`, from ISC's
[DNS Compliance Testing](https://gitlab.isc.org/isc-projects/DNS-Compliance-Testing).
It sends a fixed set of probes (EDNS versions, unknown flags and options,
DO, cookies, TCP, unknown opcodes, many query types) and grades each reply
against the RFCs. The expectations are ISC's, not ours, which makes it a
useful check on the dig tests. CI builds `genreport` from a pinned commit
and runs it on every push. To run it locally:

> git clone https://gitlab.isc.org/isc-projects/DNS-Compliance-Testing.git
> cd DNS-Compliance-Testing && autoreconf -fi && ./configure && make
> cd - && GENREPORT=/path/to/DNS-Compliance-Testing/genreport scripts/compliance-test.sh

Building it needs autoconf, automake, pkg-config and OpenSSL's headers. On
Linux, run `./configure LIBS=-lresolv` (with a recent glibc, configure
otherwise leaves out libresolv, and linking fails). On macOS with Homebrew,
pass `--with-openssl=/opt/homebrew/opt/openssl@3` instead.

## DNS over HTTPS

JDNSS listens on the /dns-query endpoint for HTTPS bindings.

- Binary-style DoH GET: /dns-query?dns=<base64url_dns_wire_query>
- Binary-style DoH POST: raw DNS wire query in request body
- JSON-style DoH GET: /dns-query?name=<fqdn>&type=<rrtype>

The JSON-style GET returns content type application/dns-json and includes
Status, Question, Answer, Authority, and Additional fields.

Current binary-style DoH responses are emitted as base64-encoded DNS wire bytes
with content type application/dns-message.

Example JSON query:

curl "https://127.0.0.1:8443/dns-query?name=test.com&type=A"
