---
title: "Services: SRV"
parent: Record types
nav_order: 5
---

# Services: SRV
{: .no_toc }

1. TOC
{:toc}

An SRV ("service") record says where a service runs: which host, and
which port. It generalises [MX](mx): where MX says only "mail goes
here", SRV can say "IMAP for this domain is on port 993 of
`mail.example.com`", or the same for SIP, XMPP, LDAP, Kerberos or
Minecraft. It is defined in
[RFC 2782](https://www.rfc-editor.org/rfc/rfc2782).

## In a zone file

```
_imaps._tcp   IN  SRV  0 1 993 mail.example.com.
```

The name says what is being looked for:
`_service._protocol.domain`. The service is its name in
[IANA's registry](https://www.iana.org/assignments/service-names-port-numbers/),
and the protocol is usually `_tcp` or `_udp`. The underscores keep these
names apart from host names, which can't start with one.

The data has four parts:

Field | Meaning
--|--
priority | Like an MX's preference: the lowest is tried first, and the others are backups.
weight | Among records with the same priority, how to share the work. A record with weight 75 is chosen three times as often as one with 25. 0 means "rarely, if there are others".
port | The port the service listens on.
target | The host. As with MX, it needs A or AAAA records and mustn't be an alias. A target of `.` says the service isn't offered at all.

## On the wire

Three 16-bit numbers, then the target's name. Unlike MX, the name is
never compressed (RFC 2782 says so), though some servers do it anyway.

```
0 1 993 mail.example.com.  →  00 00  00 01  03 e1  04 'm' 'a' 'i' 'l' 07 'e' 'x' 'a' 'm' 'p' 'l' 'e' 03 'c' 'o' 'm' 00
```

## Example

This zone is in
[`docs/records/examples/srv/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/srv):

```
{% include_relative examples/srv/example.com %}
```

Serve it:

```sh
java -jar target/jdnss-4.1.1.jar --IPaddresses=UDP@127.0.0.1@5300 docs/records/examples/srv/example.com
```

Where to find IMAP over TLS ([RFC 6186](https://www.rfc-editor.org/rfc/rfc6186)).
As for MX, JDNSS adds the target's address:

```
$ dig @127.0.0.1 -p 5300 _imaps._tcp.example.com SRV +noall +answer +additional
_imaps._tcp.example.com. 3600	IN	SRV	0 1 993 mail.example.com.
ns1.example.com.	3600	IN	A	192.0.2.53
mail.example.com.	3600	IN	A	192.0.2.25
```

Three SIP servers. `sip1` and `sip2` share the calls three to one, and
`sip-backup` is used only when neither answers:

```
$ dig @127.0.0.1 -p 5300 _sip._udp.example.com SRV +noall +answer +additional
_sip._udp.example.com.	3600	IN	SRV	10 75 5060 sip1.example.com.
_sip._udp.example.com.	3600	IN	SRV	10 25 5060 sip2.example.com.
_sip._udp.example.com.	3600	IN	SRV	20 0 5060 sip-backup.example.com.
ns1.example.com.	3600	IN	A	192.0.2.53
sip1.example.com.	3600	IN	A	192.0.2.61
sip2.example.com.	3600	IN	A	192.0.2.62
sip-backup.example.com.	3600	IN	A	192.0.2.63
```

POP3 isn't offered here. Saying so outright saves a client from trying
the name's address on the usual port:

```
$ dig @127.0.0.1 -p 5300 _pop3._tcp.example.com SRV +noall +answer
_pop3._tcp.example.com.	3600	IN	SRV	0 0 0 .
```

### Names with nothing of their own

`_udp.example.com` has no records, but `_sip._udp.example.com`, below it,
does. So it exists, and a question about it is "no data" (status
`NOERROR`), not "no such name" (`NXDOMAIN`). It's called an *empty
non-terminal* ([RFC 8020](https://www.rfc-editor.org/rfc/rfc8020)).

```
$ dig @127.0.0.1 -p 5300 _udp.example.com SRV +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
```

Leave out `+noall +authority` to see the status line.

## Try it

- Add a fourth SIP server with priority 10 and weight 0. When would a
  client use it?
- Ask for `_tcp.example.com`, then `_ldap._tcp.example.com`. Why is one
  `NOERROR` and the other `NXDOMAIN`?
- [mDNS and DNS-SD](../mdns) use SRV records to advertise services on a
  local network, with names like `Lab Web._http._tcp.local`.
