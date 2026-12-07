---
title: Getting started
nav_order: 2
---

# Getting started
{: .no_toc }

1. TOC
{:toc}

## What you need

* Java 21 or later.
* Maven, to build.
* `dig`, to ask questions. It comes with macOS, and on Linux is in the
  `dnsutils` (Debian, Ubuntu) or `bind-utils` (Fedora) package.

## Build

From the top of the repository:

```sh
mvn -B package -DskipTests
```

This makes `target/jdnss-4.1.1.jar` (the number changes with each
release), with everything the three programs need inside it. Leave out
`-DskipTests` to run the unit tests too.

## Run the authoritative server

`test.com`, at the top of the repository, is a small zone file to start
with. Serve it on port 5300, so you don't need to be root:

```sh
java -jar target/jdnss-4.1.1.jar --IPaddresses=UDP@127.0.0.1@5300 test.com
```

Then, from another window:

```sh
dig @127.0.0.1 -p 5300 www.test.com
dig @127.0.0.1 -p 5300 test.com MX
dig @127.0.0.1 -p 5300 www.test.com AAAA
dig @127.0.0.1 -p 5300 one.test.com TXT
dig @127.0.0.1 -p 5300 nothing.test.com
```

The last one gets NXDOMAIN: no such name. Press Ctrl-C in the first
window to stop the server. [The server's page](server/) has the rest.

## Run the resolver

```sh
java -cp target/jdnss-4.1.1.jar edu.msudenver.cs.jdnss.JDNSSResolver --IPaddresses=UDP@127.0.0.1@5300
dig @127.0.0.1 -p 5300 example.com
```

It needs the Internet: it starts at the root servers. See
[the resolver's page](resolver).

## Run the mDNS responder

```sh
java -cp target/jdnss-4.1.1.jar edu.msudenver.cs.jdnss.JDNSSmDNS --hostname=lab3
```

Then, from any machine on the same network, `ping lab3.local`. See
[the mDNS page](mdns).
