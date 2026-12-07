---
title: mDNS responder
nav_order: 5
---

# Multicast DNS responder (JDNSSmDNS)
{: .no_toc }

1. TOC
{:toc}

JDNSSmDNS answers "what is the address of lab3.local?" for every host on
the local network, with no DNS server involved: the way printers, phones
and laptops find each other (RFC 6762). It is a separate program, written
to be read alongside the RFC, and each rule names the section it comes
from: `MdnsHost` claims and defends the name, and `MdnsResponder` answers
questions about it.

## Running it

```sh
java -cp target/jdnss-3.2.1.jar edu.msudenver.cs.jdnss.JDNSSmDNS --hostname=lab3
```

Then, from any machine on the same network:

```sh
dns-sd -G v4v6 lab3.local   # macOS
avahi-resolve -n lab3.local   # Linux
dig @224.0.0.251 -p 5353 lab3.local
dig -6 @ff02::fb%13 -p 5353 lab3.local AAAA   # 13: the interface's number
ping lab3.local
```

## Advertising a service (DNS-SD)

It can also advertise a service, so it shows up in service browsers
(DNS-Based Service Discovery, RFC 6763):

```sh
java -cp target/jdnss-3.2.1.jar edu.msudenver.cs.jdnss.JDNSSmDNS --hostname=lab3 --serviceType=_http._tcp --servicePort=8080 --serviceName="Lab Web" --serviceText=path=/
```

```sh
dns-sd -B _http._tcp   # macOS: browse
dns-sd -L "Lab Web" _http._tcp   # macOS: look it up
avahi-browse -r _http._tcp   # Linux
```

A service is four records. Two are its own: an SRV record giving its host
and port, and a TXT record of `key=value` strings. Two are shared with
every other host offering the same kind of service: the browse pointer
(`_http._tcp.local PTR Lab Web._http._tcp.local`) and a pointer listing
the type (`_services._dns-sd._udp.local PTR _http._tcp.local`).

## What it does

In order:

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

## IPv4 and IPv6

It works over IPv4 and IPv6, whichever the interface has. RFC 6762
section 20 treats them as two separate networks that happen to share the
wire, and asks a host with both to take part in both. JDNSSmDNS opens a
socket for each (224.0.0.251 and FF02::FB, both on port 5353), with its
own receiving thread, and uses the same name and records on both
(section 14 allows that): `DualStackSender` sends every multicast to both
groups, and a direct reply on the family it was asked on. If IPv6 can't be
used, as in many containers, it carries on over IPv4 and says so.

## How the code is organized

Everything except receiving runs on one thread (`EventLoop`): packets and
timers are handled one at a time, so the host's state needs no locks.
Three classes share the work: `MdnsHost` claims and defends the name,
`MdnsResponder` decides what answers a query, and `MdnsOutbox` decides
when, how and whether to send it.

## Options and rules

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

## Live check

`scripts/mdns-live-check.sh` starts JDNSSmDNS and checks it the way other
programs would see it: the machine's own mDNS software and dig (over IPv4
and IPv6) find the name and the service, stopping it makes both disappear at once, and a name another
host already owns (played by `scripts/mdns-defender.py`) is given up for
the next one. It needs a real network, so it isn't part of CI.
