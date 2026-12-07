---
title: "Mail: MX"
parent: Record types
nav_order: 4
---

# Mail: MX
{: .no_toc }

1. TOC
{:toc}

An MX ("mail exchanger") record says which servers take mail for a
name. To deliver mail to `anyone@example.com`, a mail server asks for
the MX records of `example.com`, not its address. MX is defined in
[RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.3.9),
section 3.3.9, and how mail uses it in
[RFC 5321](https://www.rfc-editor.org/rfc/rfc5321#section-5), section 5.

## In a zone file

```
@   IN  MX  10 mail1.example.com.
@   IN  MX  20 mail2.example.com.
```

Each record has a *preference* and a server's name:

- The lowest preference is tried first. Higher ones are backups, tried if
  the first can't be reached.
- Records with the same preference share the work: a sender picks one
  at random.
- The server's name must have A or AAAA records of its own. It must not
  be an alias (a [CNAME](names#cname-aliases)), and it can't be an IP
  address.
- With no MX records at all, mail goes to the name's own address (the
  "implicit MX"). To say a name takes no mail at all, give it a *null
  MX*, `MX 0 .`, whose server is the root, `.`
  ([RFC 7505](https://www.rfc-editor.org/rfc/rfc7505)).

## On the wire

A 16-bit preference, then the server's name, which may be compressed:

```
10 mail1.example.com.  →  00 0a  05 'm' 'a' 'i' 'l' '1' 07 'e' 'x' 'a' 'm' 'p' 'l' 'e' 03 'c' 'o' 'm' 00
0 .                    →  00 00  00
```

## Example

This zone is in
[`docs/records/examples/mx/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/mx):

```
{% include_relative examples/mx/example.com %}
```

Serve it:

```sh
java -jar target/jdnss-4.1.1.jar --IPaddresses=UDP@127.0.0.1@5300 docs/records/examples/mx/example.com
```

The MX records for the domain, and the *additional* section JDNSS adds.
It holds the mail servers' addresses, saving the sender a question for
each, and the address of the zone's name server, which is named in the
authority section:

```
$ dig @127.0.0.1 -p 5300 example.com MX +noall +answer +additional
example.com.		3600	IN	MX	10 mail1.example.com.
example.com.		3600	IN	MX	20 mail2.example.com.
ns1.example.com.	3600	IN	A	192.0.2.53
mail1.example.com.	3600	IN	A	192.0.2.25
mail1.example.com.	3600	IN	AAAA	2001:db8::25
mail2.example.com.	3600	IN	A	192.0.2.26
```

Two servers sharing the work:

```
$ dig @127.0.0.1 -p 5300 lists.example.com MX +noall +answer
lists.example.com.	3600	IN	MX	10 mail1.example.com.
lists.example.com.	3600	IN	MX	10 mail2.example.com.
```

Mail handled somewhere else. The server's addresses are in another zone,
so there is nothing for JDNSS to add:

```
$ dig @127.0.0.1 -p 5300 support.example.com MX +noall +answer
support.example.com.	3600	IN	MX	10 mx.example.net.
```

A null MX: `www.example.com` is a web server, and mail sent to it fails
at once instead of waiting in a queue:

```
$ dig @127.0.0.1 -p 5300 www.example.com MX +noall +answer
www.example.com.	3600	IN	MX	0 .
```

A mail server's own name usually has no MX records. That's "no data",
with the SOA to say how long to remember it:

```
$ dig @127.0.0.1 -p 5300 mail1.example.com MX +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
```

## Try it

- Swap the preferences of `mail1` and `mail2`, and ask again. Does the
  order of the records in the answer change? (It doesn't have to: the
  numbers, not the order, are what count.)
- Point an MX at `www.example.com`. It works, but why is it a poor idea
  here?
- MX records don't say who may *send* mail for a domain. That is SPF,
  which is a TXT record.
