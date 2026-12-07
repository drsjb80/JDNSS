---
title: Home
nav_order: 1
---

# JDNSS
{: .fs-9 }

Three DNS programs in Java, written to be read alongside the RFCs.
{: .fs-6 .fw-300 }

[Get started](getting-started){: .btn .btn-primary .mr-2 }
[View on GitHub](https://github.com/drsjb80/JDNSS){: .btn }

---

DNS is three quite different jobs, and JDNSS keeps them apart, as NSD and
Unbound or the PowerDNS Authoritative Server and Recursor do. Each is its
own program, with its own page here:

| Program | What it does | Ask it with |
|:--|:--|:--|
| [**JDNSS**](server/), the authoritative server | Answers for the zones it is given, from zone files or [a database](server/database), over UDP, TCP, TLS (DoT) and HTTPS (DoH). It never asks anyone else. | `dig @127.0.0.1 -p 5300 www.test.com` |
| [**JDNSSResolver**](resolver), the recursive resolver | Finds the answer to any question, starting at the root servers or asking an upstream resolver, and caches what it learns. It has no zones of its own. | `dig @127.0.0.1 -p 5300 example.com` |
| [**JDNSSmDNS**](mdns), the Multicast DNS responder | Answers for one `.local` name, and a service, on the local network, with no server at all, as printers and phones do. | `dns-sd -G v4 lab3.local` |

All three share one jar and the same message-handling code, so what you
learn reading one carries over to the others.

## What's here

* [Getting started](getting-started): build the jar and run each program.
* The three programs: [server](server/), [resolver](resolver), [mDNS](mdns).
* [Record types](records/): what each kind of record is for, grouped with
  its relatives, with zone files and queries that work.
* [For developers](developers): tests, tools, and how releases are made.
