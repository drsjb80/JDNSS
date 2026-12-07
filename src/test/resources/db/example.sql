-- Two zones, one inside the other, so tests can check that a name is
-- looked up in the zone nearest to it.

INSERT INTO domains (id, name) VALUES (1, 'example.com');
INSERT INTO domains (id, name) VALUES (2, 'lab.example.com');

-- SOA content: primary server, contact, serial, refresh, retry, expire, minimum.
INSERT INTO records (domain_id, name, type, content, ttl, prio) VALUES
    (1, 'example.com', 'SOA',
     'ns1.example.com hostmaster.example.com 2026120701 7200 3600 1209600 300', 3600, NULL),
    (1, 'example.com', 'NS', 'ns1.example.com', 3600, NULL),
    (1, 'ns1.example.com', 'A', '192.0.2.53', 3600, NULL),
    (1, 'www.example.com', 'A', '192.0.2.1', 3600, NULL),
    (1, 'www.example.com', 'A', '192.0.2.2', 3600, NULL),
    (1, 'www.example.com', 'AAAA', '2001:db8::1', 3600, NULL),
    (1, 'example.com', 'MX', 'mail.example.com', 3600, 10),
    (1, 'mail.example.com', 'A', '192.0.2.25', NULL, NULL),
    (1, 'ftp.example.com', 'CNAME', 'www.example.com', 3600, NULL);

INSERT INTO records (domain_id, name, type, content, ttl, prio) VALUES
    (2, 'lab.example.com', 'SOA',
     'ns1.lab.example.com hostmaster.example.com 1 7200 3600 1209600 60', 3600, NULL),
    (2, 'host.lab.example.com', 'A', '198.51.100.7', 3600, NULL);

-- Content is the record's data as a zone file writes it.  An MX or SRV
-- priority may be in the prio column, as PowerDNS keeps it, or in content.
INSERT INTO records (domain_id, name, type, content, ttl, prio) VALUES
    (1, 'example.com', 'TXT', '"v=spf1 -all" "second string"', 3600, NULL),
    (1, 'www.example.com', 'HINFO', '"PC" "Linux"', 3600, NULL),
    (1, '_sip._udp.example.com', 'SRV', '5 5060 sip.example.com', 3600, 10),
    (1, 'backup.example.com', 'MX', '20 mail.example.com', 3600, NULL),
    (1, 'example.com', 'CAA', '0 issue "letsencrypt.org"', 3600, NULL),
    (1, '_443._tcp.www.example.com', 'TLSA',
     '3 1 1 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef', 3600, NULL),
    (1, 'child.example.com', 'DS',
     '12345 13 2 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef', 3600, NULL);

-- Rows that must be skipped: an MX with no preference (next to a good
-- one), a directive, and two lines in one row.
INSERT INTO records (domain_id, name, type, content, ttl, prio) VALUES
    (1, 'bad.example.com', 'MX', 'mail.example.com', 3600, NULL),
    (1, 'bad.example.com', 'MX', '30 mail.example.com', 3600, NULL),
    (1, 'evil.example.com', 'A', '192.0.2.66 $INCLUDE /etc/hosts', 3600, NULL),
    (1, 'twolines.example.com', 'A',
     '192.0.2.70' || char(10) || 'other.example.com. 60 IN A 192.0.2.71', 3600, NULL);

-- A reverse zone.
INSERT INTO domains (id, name) VALUES (3, '2.0.192.in-addr.arpa');
INSERT INTO records (domain_id, name, type, content, ttl, prio) VALUES
    (3, '2.0.192.in-addr.arpa', 'SOA',
     'ns1.example.com hostmaster.example.com 1 7200 3600 1209600 300', 3600, NULL),
    (3, '1.2.0.192.in-addr.arpa', 'PTR', 'www.example.com', 3600, NULL);
