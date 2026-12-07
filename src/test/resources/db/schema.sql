-- The two tables JDNSS reads zones from, with the columns it uses.  They
-- match the tables of the same names in PowerDNS's generic SQL schema, so
-- a PowerDNS database works as it is; PowerDNS's other columns and tables
-- are ignored.
--
-- Names are stored in lower case, with no trailing dot: example.com.

CREATE TABLE domains (
    id   INTEGER PRIMARY KEY,
    name VARCHAR(255) NOT NULL UNIQUE
);

CREATE TABLE records (
    id        INTEGER PRIMARY KEY,
    domain_id INTEGER NOT NULL REFERENCES domains(id),
    name      VARCHAR(255) NOT NULL,
    type      VARCHAR(10) NOT NULL,   -- the type's name: A, MX, SOA
    content   VARCHAR(65535) NOT NULL,
    ttl       INTEGER,                -- NULL: use the SOA's minimum
    prio      INTEGER                 -- an MX preference or SRV priority
);

CREATE INDEX records_lookup ON records (domain_id, name, type);
