; Addresses: A (IPv4) and AAAA (IPv6) records.
$TTL 3600

@         IN  SOA   ns1.example.com. hostmaster.example.com. (
                    2026120701 ; serial
                    7200       ; refresh
                    3600       ; retry
                    1209600    ; expire
                    3600 )     ; minimum
          IN  NS    ns1.example.com.

; The zone's own name can have an address, so "example.com" works in a browser.
@         IN  A     192.0.2.10

; One name, two IPv4 addresses: clients may use either.
www       IN  A     192.0.2.1
          IN  A     192.0.2.2

; The same name over IPv6.  Written in full or shortened, it's the same address.
www       IN  AAAA  2001:db8::1
          IN  AAAA  2001:0db8:0000:0000:0000:0000:0000:0002

; A host with only an IPv6 address.
v6only    IN  AAAA  2001:db8:0:1::5

; A record with its own TTL: caches may keep it for only 60 seconds.
changing  60  IN  A  192.0.2.99

ns1       IN  A     192.0.2.53
