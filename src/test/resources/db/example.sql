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
