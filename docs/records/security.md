---
title: "Security policy: CAA and TLSA"
parent: Record types
nav_order: 7
---

# Security policy: CAA and TLSA
{: .no_toc }

1. TOC
{:toc}

Both types publish rules about certificates, the ones TLS uses to prove
that a server is who it says it is. They work at different times:

Type | Says | Read by | Defined in
--|--|--|--
CAA | which certificate authorities (CAs) may *issue* certificates for the domain | a CA, before it issues one | [RFC 8659](https://www.rfc-editor.org/rfc/rfc8659)
TLSA | which certificate a server must *present* | a client, when it connects (DANE) | [RFC 6698](https://www.rfc-editor.org/rfc/rfc6698), [RFC 7671](https://www.rfc-editor.org/rfc/rfc7671)

## CAA: who may issue certificates

Every public CA must look up a domain's CAA records before issuing a
certificate for it, and refuse if they don't name it. With no CAA
records, any CA may issue.

```
@   IN  CAA  0 issue "letsencrypt.org"
```

Field | Meaning
--|--
flags | 0, usually. 128 marks the record *critical*: a CA that doesn't understand its tag must not issue.
tag | `issue`: may issue certificates for this name. `issuewild`: may issue wildcard certificates (`*.example.com`). `iodef`: where to report a refused request, as a `mailto:` or `https:` address.
value | The CA's domain name, as the CA documents it, in quotes. `";"` names no CA, so nobody may issue.

A CA looks for CAA records at the name in the certificate, and if there
are none, at its parent, and so on up the tree. So a domain's records
cover all its names, and a name with records of its own overrides them.

### On the wire

The flags byte, the tag as a length and its letters, then the value,
which has no length of its own: it runs to the end of the record.

```
0 issue "letsencrypt.org"  →  00  05 'i' 's' 's' 'u' 'e'  'l' 'e' 't' 's' 'e' 'n' 'c' 'r' 'y' 'p' 't' '.' 'o' 'r' 'g'
```

## TLSA: which certificate a server presents

TLSA records pin the certificate, or its public key, that a server on a
given port must present. A client that checks them (DANE, "DNS-based
Authentication of Named Entities") needn't rely on CAs at all. It must
trust the TLSA records themselves, though, so they are only of use in a
zone signed with DNSSEC. DANE is used mostly between mail servers
([RFC 7672](https://www.rfc-editor.org/rfc/rfc7672)).

The record's name is the port and protocol, then the host:
`_443._tcp.www.example.com` is for HTTPS on `www.example.com`.

```
_443._tcp.www  IN  TLSA  3 1 1 0C72AC70B745AC19998811B131D662C9AC69DBDBE7CB23E5B514B56664C5D3D6
```

Field | Values
--|--
usage | 0 or 1: a CA, or the certificate, that must also pass the usual checks. 2 or 3: a CA, or the certificate, to trust on its own. 3 ("DANE-EE") is the most used.
selector | 0: the whole certificate. 1: only its public key, which stays the same when the certificate is renewed.
matching type | 0: the data itself. 1: its SHA-256 hash. 2: its SHA-512 hash.
data | in hexadecimal

So `3 1 1` means "the server's own key, whose SHA-256 hash is this". For
a server's certificate in `cert.pem`, `openssl` prints the hash:

```sh
openssl x509 -in cert.pem -noout -pubkey | openssl pkey -pubin -outform DER | openssl dgst -sha256
```

### On the wire

Three bytes, for usage, selector and matching type, then the data as
bytes:

```
3 1 1 0C72AC70...  →  03 01 01  0c 72 ac 70 ...
```

## Example

This zone is in
[`docs/records/examples/security/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/security).
Its TLSA hash is made up:

```
{% include_relative examples/security/example.com %}
```

Serve it:

```sh
java -jar target/jdnss-3.2.1.jar --IPaddresses=UDP@127.0.0.1@5300 docs/records/examples/security/example.com
```

The domain's CAA records. Let's Encrypt may issue ordinary certificates,
nobody may issue wildcard ones, and refused requests are reported by
mail:

```
$ dig @127.0.0.1 -p 5300 example.com CAA +noall +answer
example.com.		3600	IN	CAA	0 issue "letsencrypt.org"
example.com.		3600	IN	CAA	0 issuewild ";"
example.com.		3600	IN	CAA	0 iodef "mailto:security@example.com"
```

`shop.example.com` has its own CAA record, so for it only
`ca.example.net` may issue:

```
$ dig @127.0.0.1 -p 5300 shop.example.com CAA +noall +answer
shop.example.com.	3600	IN	CAA	0 issue "ca.example.net"
```

`www.example.com` has none. A CA gets "no data", then asks about
`example.com`, and finds the records above:

```
$ dig @127.0.0.1 -p 5300 www.example.com CAA +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
```

The TLSA record for HTTPS on `www`. Some versions of dig break long hex
data into pieces with a space between them:

```
$ dig @127.0.0.1 -p 5300 _443._tcp.www.example.com TLSA +noall +answer
_443._tcp.www.example.com. 3600	IN	TLSA	3 1 1 0C72AC70B745AC19998811B131D662C9AC69DBDBE7CB23E5B514B566 64C5D3D6
```

## Try it

- Look up a real domain's CAA records: `dig google.com CAA`.
- Make `issue` critical (flags 128) with a made-up tag. What should a CA
  do with it?
- Find a real TLSA record: `dig _25._tcp.mail.ietf.org TLSA`.
