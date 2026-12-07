---
title: Record types
nav_order: 6
has_children: true
---

# Record types

A zone is a list of resource records ("RRs"). Each has an owner name, a
TTL (how many seconds others may keep it), a class (`IN`, for Internet,
nearly always) and a type, then data whose shape depends on the type:

```
www.test.com.   3600   IN   A   192.168.1.1
owner           TTL    class type data
```

The pages below group the types JDNSS knows with their relatives, so each
is seen next to the ones it is most often confused with. Each page says
what the records are for and which RFC defines them, shows how they are
written in a zone file and laid out on the wire, and gives a zone and
`dig` commands that work against JDNSS.

Group | Types
--|--
[Addresses](addresses) | A, AAAA
[Names and pointers](names) | NS, CNAME, PTR
[The zone itself](soa) | SOA
[Mail](mx) | MX
[Services](srv) | SRV
[Text and host information](text) | TXT, HINFO
[Security policy](security) | CAA, TLSA
[DNSSEC](dnssec) | DNSKEY, RRSIG, DS, NSEC, NSEC3, NSEC3PARAM
EDNS | OPT, which is never in a zone file

The rest of the group pages are being written; this list links to each
as it arrives.

Every example on these pages is checked: a test
(`RecordExamplesTest`) serves each page's zone files, asks each `dig`
question shown, and compares JDNSS's reply with the output on the page.
