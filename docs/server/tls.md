---
title: DNS over TLS
parent: Authoritative server
nav_order: 1
---

# DNS over TLS (DoT)
{: .no_toc }

1. TOC
{:toc}

DNS over TLS (RFC 7858) is DNS over TCP inside an encrypted TLS
connection, normally on port 853. Each message has a two-byte length in
front of it, just as over plain TCP. Nobody on the path can read or
change the questions and answers.

## A certificate

TLS needs a certificate and its private key, in a Java keystore. For
testing, make a self-signed one with `keytool`, which comes with Java:

```sh
keytool -genkeypair -alias jdnss -keyalg RSA -keysize 2048 \
    -dname CN=localhost -validity 365 \
    -keystore jdnss.jks -storepass changeit -keypass changeit
```

A real server needs a certificate from a certificate authority that its
clients trust, imported into the keystore. Keep the keystore, and its
password, out of version control.

## Running it

```sh
java -jar target/jdnss-4.1.1.jar --IPaddresses=TLS@127.0.0.1@8853 \
    --keystoreFile=jdnss.jks --keystorePassword=changeit test.com
```

`--debugSSL` logs the handshake, which helps when a client won't connect.

## Asking it

`kdig`, from Knot DNS, speaks DoT (`brew install knot` on macOS; the
`knot-dnsutils` package on Debian and Ubuntu). So does `dig` from BIND 9.18
on; the `dig` that comes with macOS is older and doesn't.

```sh
kdig +tls -p 8853 @127.0.0.1 www.test.com
dig +tls -p 8853 @127.0.0.1 www.test.com
```

`kdig -d` shows the certificate's SHA-256 "pin". A client can insist on
that exact key, which is how it trusts a self-signed certificate safely:

```sh
kdig +tls-pin=<the pin> -p 8853 @127.0.0.1 www.test.com
```

`openssl` shows what certificate the server presents:

```sh
openssl s_client -connect 127.0.0.1:8853
```
