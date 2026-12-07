---
title: DNS over HTTPS
parent: Authoritative server
nav_order: 2
---

# DNS over HTTPS (DoH)
{: .no_toc }

1. TOC
{:toc}

DNS over HTTPS (RFC 8484) carries DNS messages in HTTPS requests, so DNS
looks like any other web traffic. JDNSS answers at `/dns-query` on each
`HTTPS@address@port` it listens on. It uses the same keystore as
[DoT](tls).

```sh
java -jar target/jdnss-3.2.1.jar --IPaddresses=HTTPS@127.0.0.1@8443 \
    --keystoreFile=jdnss.jks --keystorePassword=changeit test.com
```

## The RFC 8484 way: DNS messages

The request and the reply are ordinary DNS messages, in binary, with the
content type `application/dns-message`. A request can be:

* a GET, with the message in base64url (no `=` padding) in the `dns`
  parameter: `/dns-query?dns=AAABAAABAAAAAAAAA3d3dwR0ZXN0A2NvbQAAAQAB`;
* a POST, with the message as the request body.

```sh
curl -sk -H 'accept: application/dns-message' \
    'https://127.0.0.1:8443/dns-query?dns=AAABAAABAAAAAAAAA3d3dwR0ZXN0A2NvbQAAAQAB' | xxd
```

(`-k` accepts the self-signed test certificate.) That base64url is the
query for `www.test.com`, type A. The reply is the binary DNS answer,
which `xxd` shows byte by byte.

## The JSON way

For people and scripts, a GET with `name` and `type` gets JSON back
(`application/dns-json`), in the style Google and Cloudflare offer:

```sh
curl -sk 'https://127.0.0.1:8443/dns-query?name=www.test.com&type=A'
```

```json
{"Status":0,"TC":false,"RD":true,"RA":false,"AD":false,"CD":false,
 "Question":[{"name":"www.test.com","type":1}],
 "Answer":[{"name":"www.test.com","type":1,"TTL":86400,"data":"192.168.1.1"},
           {"name":"www.test.com","type":1,"TTL":86400,"data":"192.168.1.2"}],
 "Authority":[{"name":"test.com","type":2,"TTL":86400,"data":"one.test.com"},
              {"name":"test.com","type":2,"TTL":86400,"data":"two.test.com"}],
 "Additional":[]}
```

`type` is the record type's name: `A`, `AAAA`, `MX` and so on. In the
reply, types are numbers: 1 for A, 2 for NS, 28 for AAAA, 15 for MX.
(Google's and Cloudflare's JSON services also take a number for `type`;
JDNSS doesn't yet, and sends back nothing.)
