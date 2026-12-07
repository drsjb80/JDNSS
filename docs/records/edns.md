---
title: "EDNS: OPT"
parent: Record types
nav_order: 9
---

# EDNS: the OPT record
{: .no_toc }

1. TOC
{:toc}

The DNS of RFC 1035 had no room to grow. A UDP message could be at most
512 bytes, the header had a few spare bits, and there was no way to say
"I understand something new". EDNS, "Extension Mechanisms for DNS"
([RFC 6891](https://www.rfc-editor.org/rfc/rfc6891)), adds that room
with one extra record, OPT, in a message's additional section.

OPT is a *pseudo-record*. It is never in a zone file and never cached:
it says something about the message it is in, and the server or client
that sent it, not about a name. A client that sends one gets one back,
from a server that knows EDNS.

## What the OPT record carries

OPT reuses the fields of an ordinary record, for other things:

Field | In an ordinary record | In OPT
--|--|--
name | the owner | always the root, `.` (one zero byte)
type | the type | 41
class | IN, usually | the largest UDP message the sender can take, in bytes
TTL | seconds to cache | four parts, below
data | the record's data | options, each a code, a length and data

The TTL's four bytes:

Byte | Holds
--|--
1 | the *extended RCODE*: the upper eight bits of a 12-bit response code, whose lower four are in the header. So codes above 15 are possible, such as BADVERS (16): 1 here, 0 in the header.
2 | the EDNS *version*: 0. A server that doesn't speak the version asked for answers BADVERS.
3-4 | flags. Only the top bit is used: DO, "DNSSEC OK" ([RFC 3225](https://www.rfc-editor.org/rfc/rfc3225)), asks for the DNSSEC records. The rest must be zero.

On the wire, with no options, from a client that takes 1232 bytes and
wants DNSSEC records:

```
00  00 29  04 d0  00 00 80 00  00 00
.   OPT    1232   ext ver DO   no data
```

## UDP size and truncation

Without EDNS, a UDP reply can't be over 512 bytes. A server with more
to say sends what fits, sets TC ("truncated") in the header, and the
client asks again over TCP, which has no such limit. That costs a round
trip or more, and DNSSEC records make many replies too big.

With EDNS each side says how big a UDP message it can take. Bigger isn't
always better, though: a UDP message over about 1,400 bytes is split
into IP fragments, which firewalls often drop and attackers can forge.
So [DNS Flag Day 2020](https://www.dnsflagday.net/2020/) settled on
1232 bytes, which fits in any IPv6 path without fragments. JDNSS offers
1232, and sends at most the smaller of that and what the client offers;
a size under 512 counts as 512.

When a reply is too big, JDNSS:

1. leaves out the additional section, which is only extra help (such as
   a mail server's addresses), without setting TC (RFC 2181 section 9);
2. if that's still too big, sends only the question, with TC set, so
   the client asks again over TCP. (A server may instead send as many
   records as fit, with TC; BIND does. Either way the client must ask
   again over TCP to get them all.)

Over TCP there is no limit, and the whole reply is sent.

## Options

Each option is a 2-byte code, a 2-byte length, and that many bytes of
data. IANA keeps
[the list](https://www.iana.org/assignments/dns-parameters/dns-parameters.xhtml#dns-parameters-11).
JDNSS knows one, COOKIE (10, [RFC 7873](https://www.rfc-editor.org/rfc/rfc7873)):
a client sends an 8-byte cookie of its own, and the server sends it back
with one made from it and the client's address, as a light defense
against forged replies. [The server page](../server/#dns-cookies) says
how JDNSS makes them.

Others, such as NSID (3, the server's name), the client's subnet (8),
or padding (12), are ignored, as RFC 6891 says unknown options must be.

## Errors

- **BADVERS** (16): the client asked for an EDNS version other than 0.
  The reply has no records, and its OPT record says version 0, so the
  client can ask again with that.
- **FORMERR** (1): two OPT records, an OPT not owned by the root, an
  option that runs past the end of the record, or a COOKIE option of a
  length that can't be right (RFC 7873 section 5.2.2). The reply still
  has an OPT record, if the question's could be read.

## Example

A zone with one name, `big`, whose eight TXT records make a reply of
about 1,900 bytes: too big for 512 bytes, and for 1232. It is in
[`docs/records/examples/edns/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/edns):

```
{% include_relative examples/edns/example.com %}
```

Serve it, over both UDP and TCP:

```sh
java -jar target/jdnss-3.2.1.jar --IPaddresses=UDP@127.0.0.1@5300 --IPaddresses=TCP@127.0.0.1@5300 docs/records/examples/edns/example.com
```

dig's `+noall +comments` shows only the reply's header and its OPT
record, which dig calls the "OPT PSEUDOSECTION". The output below is
from dig 9.20; older versions show a little less, and the id and cookie
are different every time.

### EDNS by default

dig sends an OPT record unless told not to, offering 1232 bytes (dig
before 9.16 offers 4096). The reply has one too: it is the second
record counted in ADDITIONAL, after `ns1`'s address. The COOKIE line is
dig's own cookie and JDNSS's, and "good" means JDNSS's matched:

```
$ dig @127.0.0.1 -p 5300 www.example.com +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 29582
;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 2
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 1232
; COOKIE: 6e70cc1de6437463d20569813484dc29 (good)
```

Without EDNS, the reply has no OPT record either:

```
$ dig @127.0.0.1 -p 5300 www.example.com +noedns +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 45236
;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 1
;; WARNING: recursion requested but not available
```

`+dnssec` sets the DO bit, and the reply's OPT has it too. (This zone
isn't signed, so there are no DNSSEC records to send; see
[DNSSEC](dnssec).)

```
$ dig @127.0.0.1 -p 5300 www.example.com +dnssec +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 26968
;; flags: qr aa rd; QUERY: 1, ANSWER: 1, AUTHORITY: 1, ADDITIONAL: 2
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags: do; udp: 1232
; COOKIE: 1c0e342990b36652c23b295171d7b5e4 (good)
```

### Another version

EDNS version 1 doesn't exist yet, so JDNSS answers BADVERS, with no
records. dig would ask again with version 0 by itself; `+noednsneg`
stops it:

```
$ dig @127.0.0.1 -p 5300 www.example.com +edns=1 +noednsneg +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: BADVERS, id: 10817
;; flags: qr aa rd; QUERY: 1, ANSWER: 0, AUTHORITY: 0, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 1232
; COOKIE: 60d589a3b226aded694fb6b5d15822fe (good)
```

### Too big for UDP

`big`'s records don't fit in 512 bytes, so without EDNS the reply is
only the question, with `tc` set. dig would ask again over TCP by
itself; `+ignore` stops it:

```
$ dig @127.0.0.1 -p 5300 big.example.com TXT +noedns +ignore +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 64393
;; flags: qr aa tc rd; QUERY: 1, ANSWER: 0, AUTHORITY: 0, ADDITIONAL: 0
;; WARNING: recursion requested but not available
```

Nor in 1232:

```
$ dig @127.0.0.1 -p 5300 big.example.com TXT +ignore +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 27701
;; flags: qr aa tc rd; QUERY: 1, ANSWER: 0, AUTHORITY: 0, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 1232
; COOKIE: bb56863309823a8efef3c7b8f3d3b465 (good)
```

Offering 4096 bytes makes no difference: JDNSS sends no more than 1232
over UDP:

```
$ dig @127.0.0.1 -p 5300 big.example.com TXT +bufsize=4096 +ignore +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 63404
;; flags: qr aa tc rd; QUERY: 1, ANSWER: 0, AUTHORITY: 0, ADDITIONAL: 1
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 1232
; COOKIE: dfa828e1d4b35b4a318f0ec93d0cf188 (good)
```

Left to itself, dig sees `tc` and asks again over TCP, where all eight
records come back:

```
$ dig @127.0.0.1 -p 5300 big.example.com TXT +noall +comments
;; Truncated, retrying in TCP mode.
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 33228
;; flags: qr aa rd; QUERY: 1, ANSWER: 8, AUTHORITY: 1, ADDITIONAL: 2
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 1232
; COOKIE: b18c6945e3670b5371066c27e1feb0d5 (good)
```

`+tcp` asks over TCP to begin with:

```
$ dig @127.0.0.1 -p 5300 big.example.com TXT +tcp +noall +comments
;; Got answer:
;; ->>HEADER<<- opcode: QUERY, status: NOERROR, id: 65455
;; flags: qr aa rd; QUERY: 1, ANSWER: 8, AUTHORITY: 1, ADDITIONAL: 2
;; WARNING: recursion requested but not available
;; OPT PSEUDOSECTION:
; EDNS: version: 0, flags:; udp: 1232
; COOKIE: bc6b488ad95b106ed8e12cb7a2b4d55c (good)
```

## Try it

- Ask `big` with `+bufsize=1500 +ignore`, then `+bufsize=511 +ignore`.
  What does each say about the size JDNSS uses?
- Send an option JDNSS doesn't know, such as `+nsid` or
  `+ednsopt=65001:abcd`. What comes back?
- Send a cookie that is too short: `+nocookie +ednsopt=10:0011`.
- Watch the OPT record on the wire: `tcpdump -i lo0 -X udp port 5300`
  (`-i lo` on Linux) while dig asks a question. Find the `00 00 29`.
