---
title: Authoritative server
nav_order: 3
has_children: true
---

# Authoritative server (JDNSS)
{: .no_toc }

1. TOC
{:toc}

JDNSS answers for the zones it is given, and only those: it is
*authoritative*, and never asks another server. (For that, run
[the resolver](../resolver).) It reads its zones from files in the
format BIND uses, or from [a database](database), and answers over UDP, TCP, TLS ([DoT](tls)) and HTTPS
([DoH](doh)).

## Running it

```sh
java -jar target/jdnss-4.0.0.jar [options...] zone-file...
```

For example, to serve `test.com` on UDP and TCP port 5300:

```sh
java -jar target/jdnss-4.0.0.jar --IPaddresses=UDP@127.0.0.1@5300 --IPaddresses=TCP@127.0.0.1@5300 test.com
dig @127.0.0.1 -p 5300 www.test.com
dig @127.0.0.1 -p 5300 www.test.com +tcp
```

A zone's name comes from its file's name: `test.com` serves test.com, and
so does `test.com.db`. A `.db` file named for a network, such as
`192.168.1.db`, serves that network's reverse zone,
`1.168.192.in-addr.arpa`, where PTR records turn addresses back into
names. Inside the file, `$ORIGIN` changes the name that relative names
are completed with, and `$TTL` sets the default TTL. The kinds of record
a zone can hold, with examples, are on the [record types](../records/)
pages.

## Options

Option | Use
--|--
`--IPaddresses` | Where to listen, as `protocol@address@port`; the protocol is `UDP`, `TCP`, `TLS` or `HTTPS`. Repeat the option for more than one: JDNSS doesn't split at commas. The default is `TLS@0.0.0.0@853`, `TCP@0.0.0.0@53` and `UDP@0.0.0.0@53`, which needs root (ports below 1024) and a keystore (TLS).
`--threads=10` | The most queries answered at once.
`--backlog=4` | How many TCP, TLS or HTTPS connections may wait to be accepted.
`--keystoreFile`, `--keystorePassword` | The Java keystore holding the certificate and key for TLS and HTTPS. See [DoT](tls).
`--debugSSL` | Log the TLS handshake, to see why a client can't connect.
`--serverSecret` | The secret for [DNS cookies](#dns-cookies), at least 16 characters. Without one, or with a shorter one, a random secret is made at startup.
`--dnssecValidationEnabled`, `--dnssecRefuseUnsigned` | Check the signatures of signed zones as answers are sent, and refuse unsigned ones. See [DNSSEC](../records/dnssec#checking-signatures-in-jdnss).
`--DBURL`, `--DBUser`, `--DBPass` | Read zones from a database too, as well as any zone files. See [zones in a database](database).
`--once` | Answer one query, then stop. Handy in tests.
`--logLevel=ERROR` | How much to log: `OFF`, `FATAL`, `ERROR`, `WARN`, `INFO`, `DEBUG`, `TRACE` or `ALL`.
`--help`, `--version` | Show the options, or the version, and stop.

## DNS cookies

JDNSS supports DNS cookies (RFC 7873), a light defense against forged
replies and amplification. A client that sends a cookie gets one back,
made by hashing (SHA-256) the client's cookie, its address and the
server's secret:

```sh
dig @127.0.0.1 -p 5300 test.com +cookie=0123456789abcdef
```

Several servers answering for the same zone should share a
`--serverSecret`, so a cookie from one is good at the others.
