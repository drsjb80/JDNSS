---
title: "Names: NS, CNAME and PTR"
parent: Record types
nav_order: 2
---

# Names and pointers: NS, CNAME and PTR
{: .no_toc }

1. TOC
{:toc}

These three types all hold a single name, so they look the same on the
wire. What that name means is quite different.

Type | Holds | Defined in
--|--|--
NS | a name server for the zone, or for a part of it handed to others | [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.3.11), section 3.3.11
CNAME | the real ("canonical") name, of which this name is an alias | [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.3.1), section 3.3.1
PTR | the name for an address, in a reverse zone | [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.3.12), section 3.3.12

## On the wire

The data is one domain name, written as labels: each part's length,
then its letters, ending with a zero.

```
www.example.com.  →  03 'w' 'w' 'w'  07 'e' 'x' 'a' 'm' 'p' 'l' 'e'  03 'c' 'o' 'm'  00
```

In these three types the name may be *compressed*: a part already in
the message can be replaced by a two-byte pointer to it
([RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-4.1.4),
section 4.1.4).

## The example zones

This page uses the zones in
[`docs/records/examples/names/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/names):
`example.com`, and two reverse zones, described with PTR below. Serve all
three:

```sh
java -jar target/jdnss-3.2.1.jar --IPaddresses=UDP@127.0.0.1@5300 docs/records/examples/names/*
```

```
{% include_relative examples/names/example.com %}
```

## NS: name servers

A zone's NS records, at its own name, list the servers that answer for
it. A domain's registrar puts the same list in the parent zone (`com`),
which is how resolvers find them. There should be at least two, on
different networks.

```
$ dig @127.0.0.1 -p 5300 example.com NS +noall +answer +additional
example.com.		3600	IN	NS	ns1.example.com.
example.com.		3600	IN	NS	ns2.example.net.
ns1.example.com.	3600	IN	A	192.0.2.53
```

JDNSS adds the address of `ns1.example.com` in the *additional* section,
since anyone asking for the servers will want to reach them next. It
has none for `ns2.example.net`, which belongs to another zone.

### Delegation

NS records at a name *below* the zone's own hand that part of the tree to
other servers: `lab.example.com` belongs to `ns.lab.example.com`, not to
us. The place where one zone ends and the next begins is a *zone cut*.

Asked about any name there, JDNSS answers with a *referral*: no answer,
the NS records in the authority section, and their addresses in the
additional section.

```
$ dig @127.0.0.1 -p 5300 www.lab.example.com A +noall +authority +additional
lab.example.com.	3600	IN	NS	ns.lab.example.com.
ns.lab.example.com.	3600	IN	A	192.0.2.200
```

dig's flags line (leave out `+noall` to see it) has no `aa`: JDNSS isn't
the authority for `lab.example.com`. A resolver now asks
`192.0.2.200` the same question.

The A record for `ns.lab.example.com` is *glue*. That name is inside the
part handed over, so without an address here nobody could reach the
server to ask it for its own address.

## CNAME: aliases

A CNAME says that a name is another name for something else. Asked for
`web.example.com`, JDNSS gives the CNAME and then the answer for the
name it points to:

```
$ dig @127.0.0.1 -p 5300 web.example.com A +noall +answer
web.example.com.	3600	IN	CNAME	www.example.com.
www.example.com.	3600	IN	A	192.0.2.1
```

An alias can point to another alias. JDNSS follows the chain to its end,
for any type of question:

```
$ dig @127.0.0.1 -p 5300 news.example.com AAAA +noall +answer
news.example.com.	3600	IN	CNAME	blog.example.com.
blog.example.com.	3600	IN	CNAME	www.example.com.
www.example.com.	3600	IN	AAAA	2001:db8::1
```

Asking for the CNAME itself gives only that:

```
$ dig @127.0.0.1 -p 5300 news.example.com CNAME +noall +answer
news.example.com.	3600	IN	CNAME	blog.example.com.
```

The rules:

- A name with a CNAME has no other records
  ([RFC 2181](https://www.rfc-editor.org/rfc/rfc2181#section-10.1),
  section 10.1). So the zone's own name, which needs its SOA and NS
  records, can't be an alias. (JDNSS doesn't check this.)
- If the chain leads out of the zone, JDNSS stops there, and the
  resolver asks the servers for the other zone.
- A chain is followed for at most 8 links, so a loop of aliases ends.
- MX and NS records should name a host's real name, not an alias
  ([RFC 2181](https://www.rfc-editor.org/rfc/rfc2181#section-10.3),
  section 10.3).

## PTR: from addresses back to names

Turning an address into a name ("reverse lookup") uses an ordinary
question, of type PTR, for a name built from the address under a special
domain:

- IPv4: the four numbers backwards, then `in-addr.arpa`. `192.0.2.1` is
  `1.2.0.192.in-addr.arpa`. Backwards, so that the network is on the
  right, where the zone's name is.
- IPv6: all 32 hex digits, one per label and backwards, then `ip6.arpa`
  ([RFC 3596](https://www.rfc-editor.org/rfc/rfc3596#section-2.5),
  section 2.5).

JDNSS takes a zone's name from its file name. A `.db` file named for a
network, such as `192.0.2.db`, serves that network's reverse zone,
`2.0.192.in-addr.arpa`. An IPv6 reverse zone's file has the zone's whole
name:

```
{% include_relative examples/names/192.0.2.db %}
```

```
{% include_relative examples/names/8.b.d.0.1.0.0.2.ip6.arpa %}
```

`dig -x` builds the name for you:

```
$ dig @127.0.0.1 -p 5300 -x 192.0.2.1 +noall +answer
1.2.0.192.in-addr.arpa.	3600	IN	PTR	www.example.com.
```

```
$ dig @127.0.0.1 -p 5300 -x 2001:db8::1 +noall +answer
1.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.0.8.b.d.0.1.0.0.2.ip6.arpa. 3600 IN PTR www.example.com.
```

Nothing makes a PTR record match the A or AAAA records for the name, and
reverse zones are often run by whoever owns the network, not the name.
Some mail servers do check that the two agree.

## Try it

- Add `ftp IN CNAME www` to `example.com`, and ask for `ftp.example.com`.
- Point a CNAME at a name that doesn't exist. What status does dig show?
- Add a PTR record for `192.0.2.200`, and look it up with `dig -x`.
