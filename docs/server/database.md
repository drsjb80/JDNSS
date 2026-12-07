---
title: Zones in a database
parent: Authoritative server
nav_order: 3
---

# Zones in a database
{: .no_toc }

1. TOC
{:toc}

JDNSS can read zones from a database as well as from zone files. Any
database with a JDBC driver will do, as long as it has the two tables
below. Records are read when they are asked for, so a change to the
database is answered at once, with no restart.

## The tables

```sql
CREATE TABLE domains (
    id   INTEGER PRIMARY KEY,
    name VARCHAR(255) NOT NULL UNIQUE
);

CREATE TABLE records (
    id        INTEGER PRIMARY KEY,
    domain_id INTEGER NOT NULL REFERENCES domains(id),
    name      VARCHAR(255) NOT NULL,
    type      VARCHAR(10) NOT NULL,
    content   VARCHAR(65535) NOT NULL,
    ttl       INTEGER,
    prio      INTEGER
);

CREATE INDEX records_lookup ON records (domain_id, name, type);
```

These are the tables of the same names in PowerDNS's generic SQL schema,
so a PowerDNS database works as it is. JDNSS ignores the other columns
and tables.

Each row of `domains` is a zone. Each row of `records` is one record in
the zone with that `domain_id`:

Column | Holds
--|--
`name` | The record's whole name, in lower case and with no trailing dot: `www.example.com`.
`type` | The type's name: `A`, `MX`, `SOA`.
`content` | The record's data, written as a zone file writes it after the type.
`ttl` | The time to live, in seconds. If it is `NULL`, the SOA's minimum is sent.
`prio` | An MX record's preference or an SRV record's priority. If it is `NULL`, the number must start `content` instead.

Zone names in `domains` are written the same way: lower case, no
trailing dot. Questions are matched whatever their case.

## What goes in content

`content` is what would follow the type on a line of a
[zone file](../records/), so every type works the way its record page
shows. Names in it need no trailing dot. They are complete names
already, because nothing is added to them.

Type | Example content
--|--
SOA | `ns1.example.com hostmaster.example.com 2026120701 7200 3600 1209600 300`
NS, CNAME, PTR | `ns1.example.com`
A | `192.0.2.1`
AAAA | `2001:db8::1`
MX | `mail.example.com` with `prio` 10, or `10 mail.example.com`
SRV | `5 5060 sip.example.com` with `prio` 10, or `10 5 5060 sip.example.com`
TXT, HINFO | `"v=spf1 -all"`; `"PC" "Linux"`
CAA | `0 issue "letsencrypt.org"`
TLSA, DS | `3 1 1 0123...` ; `12345 13 2 0123...`

A row that can't be read is skipped, and a warning is logged. The other
rows are still answered. A row is also skipped if it holds a directive
such as `$INCLUDE` or more than one line. That keeps someone who can
write to the database from making JDNSS read a file.

An example zone:

```sql
INSERT INTO domains (id, name) VALUES (1, 'example.com');
INSERT INTO records (domain_id, name, type, content, ttl, prio) VALUES
    (1, 'example.com', 'SOA',
     'ns1.example.com hostmaster.example.com 2026120701 7200 3600 1209600 300', 3600, NULL),
    (1, 'example.com', 'NS', 'ns1.example.com', 3600, NULL),
    (1, 'ns1.example.com', 'A', '192.0.2.53', 3600, NULL),
    (1, 'www.example.com', 'A', '192.0.2.1', 3600, NULL),
    (1, 'example.com', 'MX', 'mail.example.com', 3600, 10),
    (1, 'mail.example.com', 'A', '192.0.2.25', NULL, NULL);
```

## Running it

The JDNSS jar has no database driver in it. Download the JDBC driver for
your database and put it on the class path with JDNSS. Pass the
database's JDBC URL with `--DBURL`, and a user and password if the
database wants them:

Option | Use
--|--
`--DBURL` | The JDBC URL of the database, such as `jdbc:postgresql://localhost/dns`.
`--DBUser`, `--DBPass` | The user and password to connect with.

`java -jar` ignores the class path, so name JDNSS's main class instead.
On macOS and Linux:

```sh
java -cp target/jdnss-4.0.0.jar:postgresql-42.7.4.jar edu.msudenver.cs.jdnss.JDNSS \
    --DBURL=jdbc:postgresql://localhost/dns --DBUser=jdnss --DBPass=secret \
    --IPaddresses=UDP@127.0.0.1@5300
```

On Windows, separate the jars with `;` instead of `:`.

No zone files are needed, but you can give some too. A zone in a file is
used before the database: for a name in both, the file answers.

SQLite keeps a database in one file, which is handy for trying this out.
Its driver loads native code, which Java 25 warns about unless it is
allowed:

```sh
sqlite3 zones.db < schema.sql
sqlite3 zones.db < example.sql
java --enable-native-access=ALL-UNNAMED \
    -cp target/jdnss-4.0.0.jar:sqlite-jdbc-3.54.1.0.jar edu.msudenver.cs.jdnss.JDNSS \
    --DBURL=jdbc:sqlite:zones.db --IPaddresses=UDP@127.0.0.1@5300
dig @127.0.0.1 -p 5300 www.example.com
```

The `sqlite3` lines read the tables and the example zone above, saved as
`schema.sql` and `example.sql`.

JDNSS connects once at startup and stops if it can't, so a wrong URL or
password shows up straight away. Each worker thread then keeps its own
connection. If one breaks, as it does when the database restarts, the
query is tried again on a new one. If the database can't be reached
while JDNSS is running, the client gets SERVFAIL ("try again later").
It doesn't get an answer saying the name doesn't exist.

A password given on the command line can be seen in `ps` by other users
on the machine. Give JDNSS a database user that can only read the two
tables.

## A jar with the driver in it

To ship one jar, add the driver to `pom.xml` as a dependency with
`runtime` scope, and build again:

```xml
<dependency>
    <groupId>org.postgresql</groupId>
    <artifactId>postgresql</artifactId>
    <version>42.7.4</version>
    <scope>runtime</scope>
</dependency>
```

```sh
mvn -B clean package -DskipTests
java -jar target/jdnss-4.0.0.jar --DBURL=jdbc:postgresql://localhost/dns ...
```

The shade plugin puts every runtime dependency into the jar, so
`java -jar` works again.

## No DNSSEC

Zones in a database aren't signed: RRSIG, NSEC, NSEC3 and DNSKEY rows
are ignored. A DS row is served, for a child zone that is signed
elsewhere. To sign a zone, serve it from a [zone file](../records/dnssec).
