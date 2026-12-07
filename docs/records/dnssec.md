---
title: "DNSSEC: DNSKEY, RRSIG, DS, NSEC, NSEC3"
parent: Record types
nav_order: 8
---

# DNSSEC: DNSKEY, RRSIG, DS, NSEC, NSEC3
{: .no_toc }

1. TOC
{:toc}

DNS answers are not secret, but without DNSSEC nothing shows they are
genuine: anyone who can get a reply to a resolver first can make one up.
DNSSEC ("DNS Security Extensions") signs a zone's records, so a resolver
that checks ("validates") them knows they came from the zone's owner and
haven't been changed. It signs "no" answers too, so even "there is no
such name" can't be forged.

Type | Holds | Defined in
--|--|--
DNSKEY | the zone's public keys | [RFC 4034](https://www.rfc-editor.org/rfc/rfc4034) section 2
RRSIG | a signature over one set of records | RFC 4034 section 3
DS | in the parent zone, a hash of a child zone's key | RFC 4034 section 5
NSEC | the next name in the zone, and the types this name has, to prove a "no" | RFC 4034 section 4
NSEC3, NSEC3PARAM | the same with the names hashed, and how they were hashed | [RFC 5155](https://www.rfc-editor.org/rfc/rfc5155)

How a server uses them is in
[RFC 4035](https://www.rfc-editor.org/rfc/rfc4035) and RFC 5155 section 7.

## How the pieces fit

A *signature* is made with a private key and checked with the matching
public key. Each set of records with the same name and type (an
"RRset") has an RRSIG, made with one of the zone's private keys; the
public keys are in the zone's DNSKEY records, which are signed too.

That only moves the question: why trust the DNSKEY? Because the parent
zone vouches for it. `com` holds a DS record for `example.com`, a hash of
`example.com`'s key, and the DS is signed with `com`'s key. `com`'s key
has a DS in the root zone, and the root's key is built into validating
resolvers as a *trust anchor*. So from the root down, each zone vouches
for the next: the *chain of trust*.

Most zones have two keys. The *key-signing key* (KSK, flags 257) signs
only the DNSKEY records, and is the one the parent's DS names. The
*zone-signing key* (ZSK, flags 256) signs everything else. The ZSK can be
changed without asking the parent to change its DS.

## JDNSS serves zones signed beforehand

JDNSS doesn't sign anything. A zone is signed with tools such as BIND's
`dnssec-keygen` and `dnssec-signzone`, which write the signed zone as an
ordinary zone file with the new records in it, and JDNSS serves that
file. With no BIND installed, its Docker image has the tools:

```sh
docker run --rm -it -v "$PWD":/w -w /w --entrypoint sh internetsystemsconsortium/bind9:9.20
```

Then, for a zone in the file `example.com`:

```sh
dnssec-keygen -a ECDSAP256SHA256 -f KSK example.com   # the key-signing key
dnssec-keygen -a ECDSAP256SHA256 example.com          # the zone-signing key
dnssec-signzone -S -o example.com -f example.com.signed example.com      # with NSEC
dnssec-signzone -3 - -S -o example.com -f example.com.signed example.com # or with NSEC3
```

Each key is a `.key` file (the DNSKEY record) and a `.private` file,
which must be kept safe. `-S` finds the keys; `-3 -` uses NSEC3 with no
salt, as [RFC 9276](https://www.rfc-editor.org/rfc/rfc9276) recommends.

Signatures expire: `dnssec-signzone` makes them good for 30 days by
default, so a real zone is signed again, every week or so. The examples
here were signed to be good from 2026 to 2036.

JDNSS sends the DNSSEC records only to a client that sets the "DNSSEC
OK" (DO) bit in its question, as `dig +dnssec` does. A resolver that
doesn't validate needn't get them.

## DNSKEY: the zone's keys

```
example.com.  3600  IN  DNSKEY  257 3 13 LGWL9edF2W5zTPe9...IM4bnlHUg==
```

Field | Meaning
--|--
flags | 256: a zone key (ZSK). 257: a zone key that is also a "secure entry point" (KSK).
protocol | always 3
algorithm | 13 is ECDSA with the P-256 curve and SHA-256, the most used today. 8 is RSA with SHA-256; 15 is Ed25519 ([RFC 8624](https://www.rfc-editor.org/rfc/rfc8624) lists them all).
public key | in base64

A key is known by its *key tag*, a 16-bit checksum of the record, which
RRSIG and DS records use to say which key they mean.

On the wire: flags (2 bytes), protocol, algorithm, then the key.

## RRSIG: a signature

```
www.example.com.  3600  IN  RRSIG  A 13 3 3600 20360101000000 20260101000000 49592 example.com. eNXDd7BX...rtwNzw==
```

Field | Meaning
--|--
type covered | the type of the RRset it signs: `A`
algorithm | the key's algorithm: 13
labels | how many labels the owner name has (`www.example.com` has 3), so a wildcard's answer can be recognized
original TTL | the RRset's TTL when signed. The TTL a resolver sees has been counting down; this hasn't.
expiration, inception | when the signature is good, in UTC
key tag | which DNSKEY made it: 49592
signer | the zone whose key it is
signature | in base64

The signature is over the RRSIG's own fields, then each record of the
set in a fixed form: names in lower case, the original TTL, records in
order (RFC 4034 sections 3.1.8.1 and 6). On the wire: type covered (2
bytes), algorithm, labels, original TTL (4 bytes), expiration and
inception (4 bytes each, seconds since 1970), key tag (2 bytes), the
signer's name, then the signature.

## DS: a child zone's key, in the parent

```
shop.example.com.  3600  IN  DS  22684 13 2 308B95B6C62CC68873C1AB5E0851552C5EA376CF45995DF60919F5D6EAE19F48
```

Field | Meaning
--|--
key tag | the child's KSK: 22684
algorithm | the key's algorithm
digest type | 2 is SHA-256; 4 is SHA-384
digest | the hash of the child's DNSKEY record, in hex

The DS belongs to the parent zone, and is signed with the parent's key,
though its name is the child's. `dnssec-dsfromkey` makes it from the
child's `.key` file. On the wire: key tag (2 bytes), algorithm, digest
type, then the digest.

## NSEC: proving a "no"

A server can't sign "there is no `nothere.example.com`" in advance, since
it can't know every name that will be asked about, and signing on demand
would need the private key on the server. So instead the zone's names are
put in order (RFC 4034 section 6.1: label by label from the right, so
`example.com` comes before all the names in it), and each has an NSEC
record naming the next, and listing its own types:

```
mail.example.com.  300  IN  NSEC  ns1.example.com. A RRSIG NSEC
```

This says: after `mail` comes `ns1`, so nothing is between them; and
`mail` has A records (and the RRSIG and NSEC), but no others. The last
name's NSEC points back to the zone's name, closing the chain. The NSEC's
TTL is the SOA's minimum, as for any "no" ([RFC 2308](https://www.rfc-editor.org/rfc/rfc2308)).

The proofs (RFC 4035 section 3.1.3):

- **No data** (the name exists, without that type): the name's NSEC,
  whose types don't include the one asked for.
- **No such name**: the NSEC whose owner and next name fall either side
  of it, and the NSEC that shows there is no wildcard (`*.example.com`)
  that could have answered for it.
- **A delegation with no DS**: the delegation's NSEC, which lists NS
  but not DS. So the child zone isn't signed, and a resolver knows not
  to expect signatures there.

On the wire: the next name, then the types as bitmaps: types are split
into windows of 256, and each window is its number, its length, and one
bit per type (RFC 4034 section 4.1.2).

The chain has a cost: anyone can follow it, asking for each next name, and
list the whole zone ("zone walking").

## NSEC3 and NSEC3PARAM: hashed names

NSEC3 links hashes of the names instead (RFC 5155). Each name, in lower
case, is hashed with SHA-1, along with a salt, and the hash is written
as a label in base32hex (0-9, then A-V):

```
VFK8SU5VEGU02JM1OH6UND5IK7BKHF35.example.org.  300  IN  NSEC3  1 0 0 - 292I1NQITK72AV4CTSA23JEMUIEDVDIG A AAAA RRSIG
```

That's the hash of `www.example.org`. The chain is in the order of the
hashes, so it no longer gives names away, though a list of hashes can
still be guessed at, name by name, offline.

Field | Meaning
--|--
hash algorithm | 1, SHA-1, the only one
flags | 1 is *opt-out*: unsigned delegations between this hash and the next may have no NSEC3 of their own. Big zones with many unsigned children, like `com`, use it to keep the chain short.
iterations | how many more times the hash is hashed. RFC 9276: 0, since more only slows down servers and resolvers.
salt | hex added to each hash, or `-` for none. RFC 9276: none.
next hash | the next hash in order, in base32hex
types | the types the original name has

The zone's NSEC3PARAM record says how its hashes were made (algorithm,
flags, iterations and salt), so a server can hash a name it is asked
about:

```
example.org.  0  IN  NSEC3PARAM  1 0 0 -
```

The proofs (RFC 5155 section 7.2) are like NSEC's, with hashes:

- **No data**: the NSEC3 at the name's hash.
- **No such name**: the *closest encloser proof*: the NSEC3 at the hash
  of the nearest name above that does exist, and the NSEC3 covering the
  hash of the *next closer* name, one label longer on the way down.
  Then the NSEC3 covering the wildcard at the closest encloser.
- **A delegation with no DS**: the delegation's NSEC3. With opt-out, it
  may not have one, so the closest encloser proof instead, whose NSEC3
  has the opt-out flag.

Unlike NSEC, an "empty non-terminal", a name such as `_tcp.example.org`
with no records but names below it, has an NSEC3 of its own, with no
types. And the hashed names aren't names in the zone: a question about
one is answered "no such name", even if it asks for its NSEC3.

On the wire: hash algorithm, flags, iterations (2 bytes), the salt's
length and the salt, the hash's length and the hash (20 bytes, not in
base32hex), then the types as for NSEC. NSEC3PARAM is the same up to the
salt.

## Example

The same zone, signed both ways. This is it before signing; `shop` is
a signed child zone, with a DS added by `dnssec-dsfromkey`, and `lab` an
unsigned one:

```
$ORIGIN example.com.
$TTL 3600
@         SOA   ns1 hostmaster 2026120701 7200 3600 1209600 300
@         NS    ns1
@         MX    10 mail
ns1       A     192.0.2.53
www       A     192.0.2.1
www       AAAA  2001:db8::1
mail      A     192.0.2.25
_sip._tcp SRV   0 5 5060 www
shop      NS    ns1.shop
ns1.shop  A     192.0.2.80
lab       NS    ns1
```

`example.com` was signed with NSEC, and `example.org`, the same zone
under another name, with NSEC3. Both are in
[`docs/records/examples/dnssec/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/dnssec).
Signing makes them long:

<details markdown="1">
<summary>example.com, signed with NSEC</summary>

```
{% include_relative examples/dnssec/example.com %}
```
</details>

<details markdown="1">
<summary>example.org, signed with NSEC3</summary>

```
{% include_relative examples/dnssec/example.org %}
```
</details>

Serve them both:

```sh
java -jar target/jdnss-4.1.1.jar --IPaddresses=UDP@127.0.0.1@5300 \
    docs/records/examples/dnssec/example.com docs/records/examples/dnssec/example.org
```

Some versions of dig break long base64 and hex data into pieces with a
space between them, as below; others don't.

### Signatures

Without the DO bit, a signed zone answers as any other:

```
$ dig @127.0.0.1 -p 5300 www.example.com A +noall +answer
www.example.com.	3600	IN	A	192.0.2.1
```

With it, each RRset comes with its signature:

```
$ dig @127.0.0.1 -p 5300 www.example.com A +dnssec +noall +answer
www.example.com.	3600	IN	A	192.0.2.1
www.example.com.	3600	IN	RRSIG	A 13 3 3600 20360101000000 20260101000000 49592 example.com. eNXDd7BXZzbdS9QAm8PvKKYTogeX3YpRh0UbzH6eWtnazyIqindnrxBi lu6Z37Q9kj3ZChJ8qT+HS8hkrtwNzw==
```

The keys. Both sign them: 51746 is the KSK, 49592 the ZSK:

```
$ dig @127.0.0.1 -p 5300 example.com DNSKEY +dnssec +noall +answer
example.com.		3600	IN	DNSKEY	256 3 13 XS0FyufrJl9yJklLvA/6W9jahLhGcsQ5RFjMoP9EvyZd2DM2jpCWXSmB k7GehZ/knldKAszrOurphKAfL1NIJg==
example.com.		3600	IN	DNSKEY	257 3 13 LGWL9edF2W5zTPe9MhRtcNnE4av9w9oj51C8jwOqSxPc5xieBoKKunEb OpO9iMgfKOpfFzcP/FgP+IM4bnlHUg==
example.com.		3600	IN	RRSIG	DNSKEY 13 2 3600 20360101000000 20260101000000 49592 example.com. IrfiuhTgC59d8nxx8SHNp9oEGsC98TDkxKS3Z2ovbGdvv244uj5V0Yim udEaxbOjEADXkXuCdk1L8kRTWtCc4g==
example.com.		3600	IN	RRSIG	DNSKEY 13 2 3600 20360101000000 20260101000000 51746 example.com. y8Ftk5hKSq29urwVhCWk0hPic9Xo5mpCOA05mgIX49UjiS3n4yBN8gn6 R8yDGQbmaIZw64OivJo6R1H0juoy+A==
```

### Delegations

`shop` is signed, so the parent has its DS:

```
$ dig @127.0.0.1 -p 5300 shop.example.com DS +noall +answer
shop.example.com.	3600	IN	DS	22684 13 2 308B95B6C62CC68873C1AB5E0851552C5EA376CF45995DF60919F5D6 EAE19F48
```

and a referral to it carries the DS and its signature, so the resolver
can go on to check `shop`'s keys:

```
$ dig @127.0.0.1 -p 5300 shop.example.com A +dnssec +noall +authority
shop.example.com.	3600	IN	NS	ns1.shop.example.com.
shop.example.com.	3600	IN	DS	22684 13 2 308B95B6C62CC68873C1AB5E0851552C5EA376CF45995DF60919F5D6 EAE19F48
shop.example.com.	3600	IN	RRSIG	DS 13 3 3600 20360101000000 20260101000000 49592 example.com. cULjiZbsut7/FK0URn9TbQbtgGnZLKAMwQ6PZ+bmQsynbx3kQ/UaiSYA 57qjKfOau9y5jitKB0TZJXKfVyzwYQ==
```

`lab` isn't signed. A referral to it carries `lab`'s NSEC instead,
whose types have NS and no DS:

```
$ dig @127.0.0.1 -p 5300 x.lab.example.com A +dnssec +noall +authority
lab.example.com.	3600	IN	NS	ns1.example.com.
lab.example.com.	300	IN	NSEC	mail.example.com. NS RRSIG NSEC
lab.example.com.	300	IN	RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. pTU2UhTSqCnFjv1BpUTYFJihEBAYuQ4qrOzQtPhlR9ViRFcjk81oum+v TDyQ5us82tAKBydwG34V1hgZihiy1Q==
```

### "No" with NSEC

`www` has no MX. The proof is `www`'s own NSEC, whose types are A, AAAA,
RRSIG and NSEC. It is the last in the chain, so its next name is the
zone's:

```
$ dig @127.0.0.1 -p 5300 www.example.com MX +dnssec +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
example.com.		300	IN	RRSIG	SOA 13 2 3600 20360101000000 20260101000000 49592 example.com. niHs6yWElKNQsNj0gh78FAxifYAwheHfxybn/jAYb5hxOfuMSzSnIlQC mB/x/CkbsWSQo2wh+BvxmSV5AeCfEw==
www.example.com.	300	IN	NSEC	example.com. A AAAA RRSIG NSEC
www.example.com.	300	IN	RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. u3qhIo08fHQynQNU+ZzxG55vuEZ+vzPhARyxyr0BDa9J43+BhQ30YcV8 lKX8lsl3bJ0VLBmYYW7ZTnZu31ZknQ==
```

`nothere` doesn't exist. `nothere` comes between `mail` and `ns1`, so
`mail`'s NSEC proves it isn't there; `*.example.com` would come between
`example.com` and `_sip._tcp` (`*` sorts before `_` and letters), so the
zone's own NSEC proves there's no wildcard either:

```
$ dig @127.0.0.1 -p 5300 nothere.example.com A +dnssec +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
example.com.		300	IN	RRSIG	SOA 13 2 3600 20360101000000 20260101000000 49592 example.com. niHs6yWElKNQsNj0gh78FAxifYAwheHfxybn/jAYb5hxOfuMSzSnIlQC mB/x/CkbsWSQo2wh+BvxmSV5AeCfEw==
mail.example.com.	300	IN	NSEC	ns1.example.com. A RRSIG NSEC
mail.example.com.	300	IN	RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. pIymn0FcLvlHQ6HwbkwHVs8LMHVPJtJry+vvZUPwaZhGRZSO6tH8Ckv6 1Zo9HGouJhbcfz42PF//sDO1SL+Srg==
example.com.		300	IN	NSEC	_sip._tcp.example.com. NS SOA MX RRSIG NSEC DNSKEY
example.com.		300	IN	RRSIG	NSEC 13 2 300 20360101000000 20260101000000 49592 example.com. rG9y4AJFRslXaN5TUcXPX1ttRzn+qk+6eI/T/nr16eFHQaLw8U7IV3Pt lIHMjOO2iPMwUq5R9FqDOQn5xWgQ/A==
```

`_tcp` exists, since `_sip._tcp` is below it, but has no records and so
no NSEC. The NSEC that covers it, from `example.com` to `_sip._tcp`,
shows it has no types at all:

```
$ dig @127.0.0.1 -p 5300 _tcp.example.com A +dnssec +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
example.com.		300	IN	RRSIG	SOA 13 2 3600 20360101000000 20260101000000 49592 example.com. niHs6yWElKNQsNj0gh78FAxifYAwheHfxybn/jAYb5hxOfuMSzSnIlQC mB/x/CkbsWSQo2wh+BvxmSV5AeCfEw==
example.com.		300	IN	NSEC	_sip._tcp.example.com. NS SOA MX RRSIG NSEC DNSKEY
example.com.		300	IN	RRSIG	NSEC 13 2 300 20360101000000 20260101000000 49592 example.com. rG9y4AJFRslXaN5TUcXPX1ttRzn+qk+6eI/T/nr16eFHQaLw8U7IV3Pt lIHMjOO2iPMwUq5R9FqDOQn5xWgQ/A==
```

### "No" with NSEC3

`example.org`'s hashes were made this way: SHA-1, no more iterations, no
salt. dnssec-signzone gives NSEC3PARAM a TTL of 0, since only servers
need it:

```
$ dig @127.0.0.1 -p 5300 example.org NSEC3PARAM +noall +answer
example.org.		0	IN	NSEC3PARAM 1 0 0 -
```

`www` has no MX. The proof is the NSEC3 at `www`'s hash, `VFK8...`:

```
$ dig @127.0.0.1 -p 5300 www.example.org MX +dnssec +noall +authority
example.org.		300	IN	SOA	ns1.example.org. hostmaster.example.org. 2026120701 7200 3600 1209600 300
example.org.		300	IN	RRSIG	SOA 13 2 3600 20360101000000 20260101000000 15996 example.org. +XUteekE8Hqc68IdLMM6CaAXKsqmULYYHDT8H8HfvMFCfsnc+WtRBKHS 4eWfSBHhWfjAFtfrGtGQrptyE2jvfA==
VFK8SU5VEGU02JM1OH6UND5IK7BKHF35.example.org. 300 IN NSEC3 1 0 0 - 292I1NQITK72AV4CTSA23JEMUIEDVDIG  A AAAA RRSIG
VFK8SU5VEGU02JM1OH6UND5IK7BKHF35.example.org. 300 IN RRSIG NSEC3 13 3 300 20360101000000 20260101000000 15996 example.org. 6yyO5VnChQXuu5qxvNeYGRHC258fJQAu1nukmt0b8i0sh1atpByyDKmb /Qlaf8kIP1Jl3AcIsZ/TvYxqqUH+Yw==
```

`nothere` doesn't exist. Its closest encloser is `example.org`, whose
hash is `8UM1...`; the next closer name is `nothere.example.org` itself,
hash `4RIS...`, which falls between `292I...` and `8UM1...`; the
wildcard `*.example.org`, hash `DPHJ...`, falls between `92HK...` and
`KPIL...`. So three NSEC3 records:

```
$ dig @127.0.0.1 -p 5300 nothere.example.org A +dnssec +noall +authority
example.org.		300	IN	SOA	ns1.example.org. hostmaster.example.org. 2026120701 7200 3600 1209600 300
example.org.		300	IN	RRSIG	SOA 13 2 3600 20360101000000 20260101000000 15996 example.org. +XUteekE8Hqc68IdLMM6CaAXKsqmULYYHDT8H8HfvMFCfsnc+WtRBKHS 4eWfSBHhWfjAFtfrGtGQrptyE2jvfA==
8UM1KJCJMOFVVMQ7CB0OP7JT39LG8R9J.example.org. 300 IN NSEC3 1 0 0 - 92HKCG4EKUVGGDBRHQU4Q2PBQGBEEI8O  NS SOA MX RRSIG DNSKEY NSEC3PARAM
8UM1KJCJMOFVVMQ7CB0OP7JT39LG8R9J.example.org. 300 IN RRSIG NSEC3 13 3 300 20360101000000 20260101000000 15996 example.org. 0awM5Xc4ffVWnZQtGEP9e3aNnki/YbQb7InaSx+Cut3xMrNCOjpLS5rG cbnkPFQS7zU31ona8o5bS24vBlP1kw==
292I1NQITK72AV4CTSA23JEMUIEDVDIG.example.org. 300 IN NSEC3 1 0 0 - 8UM1KJCJMOFVVMQ7CB0OP7JT39LG8R9J 
292I1NQITK72AV4CTSA23JEMUIEDVDIG.example.org. 300 IN RRSIG NSEC3 13 3 300 20360101000000 20260101000000 15996 example.org. 6DoaoK6MOtridxw1y54nVLLOJVIX4b9/20f0NaxWzSVuF7cn9TYHygnY /j4PVXQSqw0ew1rV4Z+sVGi7BUtmUw==
92HKCG4EKUVGGDBRHQU4Q2PBQGBEEI8O.example.org. 300 IN NSEC3 1 0 0 - KPIL5NVDVJ3DAMEDJ3EG6NRKJ9OL5V7B  A RRSIG
92HKCG4EKUVGGDBRHQU4Q2PBQGBEEI8O.example.org. 300 IN RRSIG NSEC3 13 3 300 20360101000000 20260101000000 15996 example.org. kkTsAVNjy+9l/WiPdh4wzkhJjZNnKwFUFRN+xTNmhjeajB8hYOZXOjcj WZkdhzHqGh5S2svX/2DZYD3m9C6cKA==
```

The `292I...` record is `_tcp`'s, an empty non-terminal with an NSEC3
of its own and no types. It is the proof that `_tcp` has no A records:

```
$ dig @127.0.0.1 -p 5300 _tcp.example.org A +dnssec +noall +authority
example.org.		300	IN	SOA	ns1.example.org. hostmaster.example.org. 2026120701 7200 3600 1209600 300
example.org.		300	IN	RRSIG	SOA 13 2 3600 20360101000000 20260101000000 15996 example.org. +XUteekE8Hqc68IdLMM6CaAXKsqmULYYHDT8H8HfvMFCfsnc+WtRBKHS 4eWfSBHhWfjAFtfrGtGQrptyE2jvfA==
292I1NQITK72AV4CTSA23JEMUIEDVDIG.example.org. 300 IN NSEC3 1 0 0 - 8UM1KJCJMOFVVMQ7CB0OP7JT39LG8R9J 
292I1NQITK72AV4CTSA23JEMUIEDVDIG.example.org. 300 IN RRSIG NSEC3 13 3 300 20360101000000 20260101000000 15996 example.org. 6DoaoK6MOtridxw1y54nVLLOJVIX4b9/20f0NaxWzSVuF7cn9TYHygnY /j4PVXQSqw0ew1rV4Z+sVGi7BUtmUw==
```

### Validating

dig shows the records but doesn't check them. BIND's `delv` does. These
zones have no parent to vouch for them, so `delv` is given each zone's
KSK as a trust anchor, in a file `anchor.conf`:

```
trust-anchors {
    example.com. static-key 257 3 13 "LGWL9edF2W5zTPe9MhRtcNnE4av9w9oj51C8jwOqSxPc5xieBoKKunEb OpO9iMgfKOpfFzcP/FgP+IM4bnlHUg==";
    example.org. static-key 257 3 13 "nBWXYsGytGw7rk5sbtzx+OblLVmkefi3rMRUWx28aqhhsUrbSCdTOxb8 u4uTIjzuyVGGchqbDVt9ndq7fBwJ1w==";
};
```

and told to start there, not at the root. (From the Docker image, use
`host.docker.internal` in place of `127.0.0.1`, and JDNSS on
`0.0.0.0`.)

```
$ delv @127.0.0.1 -p 5300 -a anchor.conf +root=example.com www.example.com A
; fully validated
www.example.com.	3600	IN	A	192.0.2.1
www.example.com.	3600	IN	RRSIG	A 13 3 3600 20360101000000 20260101000000 49592 example.com. eNXDd7BXZzbdS9QAm8PvKKYTogeX3YpRh0UbzH6eWtnazyIqindnrxBi lu6Z37Q9kj3ZChJ8qT+HS8hkrtwNzw==
```

A "no" validates too:

```
$ delv @127.0.0.1 -p 5300 -a anchor.conf +root=example.org nothere.example.org A
;; resolution failed: ncache nxdomain
; negative response, fully validated
; nothere.example.org.	300	IN	\-ANY	;-$NXDOMAIN
...
```

## Checking signatures in JDNSS

Two options make JDNSS check the signatures it sends, as a test of a
signed zone. Each answer to a question with the DO bit is checked against
its signature with the zone's keys, and the result logged (at
`--logLevel=DEBUG` for a pass, `WARN` for a failure):

Option | Effect
--|--
`--dnssecValidationEnabled` | Check each answer's signature. A failed check is logged; the answer is still sent.
`--dnssecRefuseUnsigned` | With the above, answer SERVFAIL for an RRset that has no signature at all. "No" answers are sent as they are.

It knows algorithms 5, 7, 8 and 10 (RSA), and 13 and 14 (ECDSA).

## What JDNSS doesn't do

- **Sign zones**, or sign again as signatures run out: that's done
  beforehand, as above.
- **Wildcards**: JDNSS doesn't answer from `*` records, so the proofs
  that go with a wildcard answer aren't needed.
- **Zones from a database** have no NSEC or NSEC3 records, so their "no"
  answers come without proofs.
- **Validate other servers' answers**: the resolver passes DNSSEC
  records on but doesn't check them (see [the resolver](../resolver)).

## Try it

- Find the chain of trust for a real name, from the root down:
  `dig +dnssec . DNSKEY`, `dig com DS`, `dig +dnssec ietf.org DNSKEY`.
- Change a digit of `www`'s address in `example.com`, serve it, and run
  `delv` again. What does it say? Start JDNSS with
  `--dnssecValidationEnabled --logLevel=DEBUG` and ask again.
- Follow the NSEC chain of `example.com` with `dig +dnssec`, asking for
  each next name's NSEC. Which names does it reveal? Try the same with
  `example.org`.
- Sign the zone again with a salt and opt-out
  (`dnssec-signzone -3 AABBCCDD -A ...`). Which delegation loses its
  NSEC3, and what does a referral to it carry now?
