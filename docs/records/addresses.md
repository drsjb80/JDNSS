---
title: "Addresses: A and AAAA"
parent: Record types
nav_order: 1
---

# Addresses: A and AAAA
{: .no_toc }

1. TOC
{:toc}

An address record says where a name is on the network: it is what a
browser looks up before it can connect to `www.example.com`.

Type | Holds | Defined in
--|--|--
A | an IPv4 address, such as `192.0.2.1` | [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.4.1), section 3.4.1
AAAA | an IPv6 address, such as `2001:db8::1` | [RFC 3596](https://www.rfc-editor.org/rfc/rfc3596)

The name AAAA ("quad A") is because an IPv6 address is four times the size
of an IPv4 one.

## In a zone file

```
www       IN  A     192.0.2.1
www       IN  AAAA  2001:db8::1
```

- A name may have several addresses of each kind. They form a *set* that
  is always handed out together, and the client picks one; a set never
  holds the same address twice.
- A name may have both kinds. A client that can use IPv6 usually asks for
  both and prefers IPv6 ("Happy Eyeballs",
  [RFC 8305](https://www.rfc-editor.org/rfc/rfc8305)).
- An IPv6 address may be written in full or shortened: leading zeros in a
  group may be left out, and one run of zero groups may be written `::`.
  `2001:0db8:0000:0000:0000:0000:0000:0002` and `2001:db8::2` are the same
  address, and dig shows the short form
  ([RFC 5952](https://www.rfc-editor.org/rfc/rfc5952)).
- The zone's own name (`@`) can have an address too, so that
  `example.com`, not only `www.example.com`, works in a browser.

## On the wire

The data is the address itself, in network byte order, with nothing
else: 4 bytes for A and 16 for AAAA.

```
192.0.2.1    →  c0 00 02 01
2001:db8::1  →  20 01 0d b8 00 00 00 00 00 00 00 00 00 00 00 01
```

## Example

This zone is in
[`docs/records/examples/addresses/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/addresses):

```
{% include_relative examples/addresses/example.com %}
```

Serve it on port 5300:

```sh
java -jar target/jdnss-4.0.0.jar --IPaddresses=UDP@127.0.0.1@5300 docs/records/examples/addresses/example.com
```

In another terminal, ask for `www`'s IPv4 addresses. `+noall +answer`
asks dig to show only the records in the answer. (An older dig also
prints a few lines about itself first; add `+nocmd` to leave them out.)

```
$ dig @127.0.0.1 -p 5300 www.example.com A +noall +answer
www.example.com.	3600	IN	A	192.0.2.1
www.example.com.	3600	IN	A	192.0.2.2
```

Each line is a record: its name, its TTL (how many seconds it may be
kept), its class and type, then its data. Both addresses come back.

Its IPv6 addresses, the second written in full in the zone file but
shown in the short form:

```
$ dig @127.0.0.1 -p 5300 www.example.com AAAA +noall +answer
www.example.com.	3600	IN	AAAA	2001:db8::1
www.example.com.	3600	IN	AAAA	2001:db8::2
```

The zone's own name:

```
$ dig @127.0.0.1 -p 5300 example.com A +noall +answer
example.com.		3600	IN	A	192.0.2.10
```

A name with only an IPv6 address:

```
$ dig @127.0.0.1 -p 5300 v6only.example.com AAAA +noall +answer
v6only.example.com.	3600	IN	AAAA	2001:db8:0:1::5
```

Asking it for an IPv4 address gets no records: the name exists, but
has no A record. That's called a "no data" answer. dig's status line
says `NOERROR`, and the answer section is empty. Instead the zone's SOA
record comes back in the *authority* section, to say how long the
"no" may be remembered (see [the SOA page](soa)):

```
$ dig @127.0.0.1 -p 5300 v6only.example.com A +noall +authority
example.com.		3600	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 3600
```

A record with a TTL of its own, rather than the zone's `$TTL`. A short
TTL is usual before an address changes, so that caches let go of the
old one quickly:

```
$ dig @127.0.0.1 -p 5300 changing.example.com A +noall +answer
changing.example.com.	60	IN	A	192.0.2.99
```

## Try it

- Add a third address for `www`, restart JDNSS, and ask again.
- Ask for `WWW.EXAMPLE.COM`: names are the same whatever their case
  ([RFC 4343](https://www.rfc-editor.org/rfc/rfc4343)).
- Ask for `nothere.example.com`. The status is `NXDOMAIN`, "no such name",
  which isn't the same as the "no data" answer above.

The addresses here come from ranges set aside for documentation, which
are never used on the real Internet: `192.0.2.0/24`
([RFC 5737](https://www.rfc-editor.org/rfc/rfc5737)) and `2001:db8::/32`
([RFC 3849](https://www.rfc-editor.org/rfc/rfc3849)). The name
`example.com` is set aside the same way
([RFC 2606](https://www.rfc-editor.org/rfc/rfc2606)).
