---
title: "Text: TXT and HINFO"
parent: Record types
nav_order: 6
---

# Text and host information: TXT and HINFO
{: .no_toc }

1. TOC
{:toc}

Both types hold *character strings*: a length byte, then up to 255 bytes
of text.

Type | Holds | Defined in
--|--|--
TXT | one or more strings of any text | [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.3.14), section 3.3.14
HINFO | two strings: the host's hardware ("CPU") and operating system | [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.3.2), section 3.3.2

TXT was meant for notes for people. Today it is mostly read by programs,
because it is an easy place to publish a small piece of data about a
domain:

Use | Where | Defined in
--|--|--
SPF: which servers may send mail for the domain | the domain's own name | [RFC 7208](https://www.rfc-editor.org/rfc/rfc7208)
DMARC: what to do with mail that fails SPF and DKIM | `_dmarc.` + the domain | [RFC 7489](https://www.rfc-editor.org/rfc/rfc7489)
DKIM: the key that signs the domain's mail | *selector*`._domainkey.` + the domain | [RFC 6376](https://www.rfc-editor.org/rfc/rfc6376)
Proving to a service that you control a domain | usually the domain's own name | each service's own rules
DNS-SD: a service's settings, as `key=value` strings | the service instance's name | [RFC 6763](https://www.rfc-editor.org/rfc/rfc6763#section-6), section 6

## In a zone file

```
info   IN  TXT  "Lab machines are rebuilt every Sunday night"
multi  IN  TXT  "first string" "second string"
lab1   IN  HINFO "x86_64" "Linux"
```

- Quotes keep spaces inside one string. A quote or backslash inside a
  string needs a backslash in front: `"She said \"hello\""`.
- One string holds at most 255 bytes, but a TXT record may have many.
  Long text, such as a DKIM key, is written as several strings, which
  programs join with nothing between them. Parentheses let the strings
  go on over several lines. (JDNSS also splits a single string that is
  too long, but other servers refuse one, so it's best to split it
  yourself.)
- Several TXT records at one name form a set, like several A records.
  Each program looks for the one that starts with its own tag, such as
  `v=spf1`.
- Text is sent as UTF-8. dig shows any byte that isn't plain ASCII as a
  backslash and three decimal digits.

## On the wire

Each string is its length, in one byte, and then its bytes. A TXT
record's data is one or more of them, back to back; HINFO's is exactly
two.

```
"first string" "second string"  →  0c 'f' 'i' 'r' 's' 't' ' ' 's' 't' 'r' 'i' 'n' 'g'
                                    0d 's' 'e' 'c' 'o' 'n' 'd' ' ' 's' 't' 'r' 'i' 'n' 'g'
"RFC8482" ""                    →  07 'R' 'F' 'C' '8' '4' '8' '2'  00
```

## Example

This zone is in
[`docs/records/examples/text/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/text):

```
{% include_relative examples/text/example.com %}
```

Serve it:

```sh
java -jar target/jdnss-4.0.0.jar --IPaddresses=UDP@127.0.0.1@5300 docs/records/examples/text/example.com
```

A note, and a record with two strings:

```
$ dig @127.0.0.1 -p 5300 info.example.com TXT +noall +answer
info.example.com.	3600	IN	TXT	"Lab machines are rebuilt every Sunday night"
```

```
$ dig @127.0.0.1 -p 5300 multi.example.com TXT +noall +answer
multi.example.com.	3600	IN	TXT	"first string" "second string"
```

The domain's own TXT records: an SPF policy, saying that only the
domain's mail servers ([MX](mx)) send its mail, and a token proving the
domain to a service:

```
$ dig @127.0.0.1 -p 5300 example.com TXT +noall +answer
example.com.		3600	IN	TXT	"v=spf1 mx -all"
example.com.		3600	IN	TXT	"google-site-verification=abc123"
```

A DMARC policy: reject mail that fails, and send reports to an address:

```
$ dig @127.0.0.1 -p 5300 _dmarc.example.com TXT +noall +answer
_dmarc.example.com.	3600	IN	TXT	"v=DMARC1; p=reject; rua=mailto:dmarc@example.com"
```

A DKIM key, written as two strings over two lines. It's one record, and
a mail server reading it joins the two strings back together:

```
$ dig @127.0.0.1 -p 5300 mail._domainkey.example.com TXT +noall +answer
mail._domainkey.example.com. 3600 IN	TXT	"v=DKIM1; k=ed25519; " "p=11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo="
```

Escapes: a non-ASCII letter (é is two bytes in UTF-8, 195 and 169), and
quotes inside a string:

```
$ dig @127.0.0.1 -p 5300 cafe.example.com TXT +noall +answer
cafe.example.com.	3600	IN	TXT	"Caf\195\169"
```

```
$ dig @127.0.0.1 -p 5300 quoted.example.com TXT +noall +answer
quoted.example.com.	3600	IN	TXT	"She said \"hello\""
```

## HINFO

HINFO says what a host is: its hardware and its operating system.

```
$ dig @127.0.0.1 -p 5300 lab1.example.com HINFO +noall +answer
lab1.example.com.	3600	IN	HINFO	"x86_64" "Linux"
```

It's rarely used now: telling the world which system a host runs helps
attackers more than anyone else. It has found a second life, though, in
answers to ANY.

### ANY

A question of type ANY asks for every record at a name. Replies to it
can be large, and since UDP's sender address is easy to forge, ANY was
used to aim large replies at someone else. So
[RFC 8482](https://www.rfc-editor.org/rfc/rfc8482) lets a server give a
small answer instead. JDNSS gives one made-up HINFO record, whose CPU
string says why:

```
$ dig @127.0.0.1 -p 5300 lab1.example.com ANY +noall +answer
lab1.example.com.	3600	IN	HINFO	"RFC8482" ""
```

A name that doesn't exist is still "no such name":

```
$ dig @127.0.0.1 -p 5300 nothere.example.com ANY +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
```

To see everything at a name, ask for each type. [The
resolver](../resolver) refuses ANY outright.

## Try it

- Write a TXT record with three strings over three lines.
- Add an SPF record for `www.example.com`, which sends no mail:
  `"v=spf1 -all"`.
- Look up real records: `dig _dmarc.gmail.com TXT`, or
  `dig google.com TXT`.
