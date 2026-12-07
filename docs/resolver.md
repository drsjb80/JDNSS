---
title: Recursive resolver
nav_order: 4
---

# Recursive resolver (JDNSSResolver)
{: .no_toc }

1. TOC
{:toc}

JDNSSResolver is a separate process that answers clients' questions. By
default it finds answers itself, starting at the root servers and following
referrals down to the servers authoritative for each name. Given
`--forwarders`, it passes questions to those upstream resolvers instead. Like
NSD/Unbound or the PowerDNS Authoritative Server and Recursor, it is kept
apart from the authoritative server: it never reads zone files, and JDNSS
never recurses.

## Running it

Starting at the root servers:

```sh
java -cp target/jdnss-4.1.0.jar edu.msudenver.cs.jdnss.JDNSSResolver --IPaddresses=UDP@127.0.0.1@5300,TCP@127.0.0.1@5300
```

Or passing every question to Quad9:

```sh
java -cp target/jdnss-4.1.0.jar edu.msudenver.cs.jdnss.JDNSSResolver --forwarders=9.9.9.9,149.112.112.112 --IPaddresses=UDP@127.0.0.1@5300,TCP@127.0.0.1@5300
```

Then, from another window:

```sh
dig @127.0.0.1 -p 5300 example.com
```

## Options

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

## The cache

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

## Security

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
