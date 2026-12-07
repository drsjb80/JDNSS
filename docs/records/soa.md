---
title: "The zone: SOA"
parent: Record types
nav_order: 3
---

# The zone itself: SOA
{: .no_toc }

1. TOC
{:toc}

Every zone has exactly one SOA ("start of authority") record, at the
zone's own name. It says who runs the zone, gives the zone a version
number, and says how long a "no" from the zone may be remembered. It is
defined in [RFC 1035](https://www.rfc-editor.org/rfc/rfc1035#section-3.3.13),
section 3.3.13, and its last field was given a new meaning by
[RFC 2308](https://www.rfc-editor.org/rfc/rfc2308).

## In a zone file

This zone is in
[`docs/records/examples/soa/`](https://github.com/drsjb80/JDNSS/tree/main/docs/records/examples/soa):

```
{% include_relative examples/soa/example.com %}
```

The parentheses let one record go on over several lines, so each number
can have a comment.

Field | Example | Meaning
--|--|--
MNAME | `ns1.example.com.` | The zone's main ("primary") name server.
RNAME | `hostmaster.example.com.` | Who to write to about the zone: the first dot stands for the `@`, so this is `hostmaster@example.com`. A dot before the `@` is written `\.`.
SERIAL | `2026120701` | The zone's version. It must go up with every change. The date and a count for the day, as here, is a common way to choose it.
REFRESH | `7200` | How often, in seconds, secondary servers check whether the serial has gone up.
RETRY | `3600` | How soon they try again if they couldn't reach the primary.
EXPIRE | `1209600` | How long they go on answering if they can't reach it at all. Two weeks, here.
MINIMUM | `300` | How long others may remember that a name, or a type of record, doesn't exist.

Refresh, retry and expire are for secondary servers that copy the zone
by zone transfers. JDNSS leaves zone transfers out on purpose, so to
JDNSS they are only numbers to serve; other servers may use them.

Watch for the final dots. A name in a zone file without one has the
zone's name added, so `hostmaster.example.com` (no dot) would become
`hostmaster.example.com.example.com.`.

## On the wire

Two names, written as on [the names page](names#on-the-wire), then five
unsigned 32-bit numbers:

```
MNAME (a name)  RNAME (a name)  SERIAL  REFRESH  RETRY  EXPIRE  MINIMUM
                                4 bytes 4 bytes  4 bytes 4 bytes 4 bytes
```

## Example

Serve the zone:

```sh
java -jar target/jdnss-4.1.0.jar --IPaddresses=UDP@127.0.0.1@5300 docs/records/examples/soa/example.com
```

Ask for the SOA, and dig shows all seven fields on one line:

```
$ dig @127.0.0.1 -p 5300 example.com SOA +noall +answer
example.com.		3600	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
```

### Negative answers

When the answer is "no", JDNSS puts the SOA in the authority section.
That says which zone said "no", and for how long a resolver may
remember it: the *lesser* of the SOA's TTL and its MINIMUM field
([RFC 2308](https://www.rfc-editor.org/rfc/rfc2308#section-3), section 3).
The SOA's TTL is 3600 and its MINIMUM is 300, so it comes back with a
TTL of 300.

There are two kinds of "no". "No such name", for a name that doesn't
exist at all (dig's status: `NXDOMAIN`):

```
$ dig @127.0.0.1 -p 5300 nothere.example.com A +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
```

And "no data", for a name that exists without records of the type asked
for (status: `NOERROR`, with an empty answer). `www` has an A record but
no AAAA:

```
$ dig @127.0.0.1 -p 5300 www.example.com AAAA +noall +authority
example.com.		300	IN	SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
```

Before RFC 2308, MINIMUM was the least TTL any record in the zone could
have. Older zone files, and older books, still use it that way.

## Try it

- Change the serial, restart JDNSS, and ask for the SOA again.
- Make MINIMUM larger than the SOA's TTL. Which number does a negative
  answer use now?
- Take the final dot off RNAME, and see what dig shows.
