; Names and pointers: NS, CNAME and PTR records.  The PTR records are in the
; reverse zones beside this file, 192.0.2.db and 8.b.d.0.1.0.0.2.ip6.arpa.
$TTL 3600

@         IN  SOA    ns1.example.com. hostmaster.example.com. (
                     2026120701 ; serial
                     7200       ; refresh
                     3600       ; retry
                     1209600    ; expire
                     3600 )     ; minimum

; The zone's name servers.  One is inside the zone, so it needs an address
; here; the other is in another zone, which gives its address.
@         IN  NS     ns1.example.com.
@         IN  NS     ns2.example.net.
ns1       IN  A      192.0.2.53

www       IN  A      192.0.2.1
          IN  AAAA   2001:db8::1

; Aliases.  A CNAME's target can be written in full, with the final dot,
; or relative to the zone, without it.
web       IN  CNAME  www.example.com.
blog      IN  CNAME  www

; An alias to an alias: a resolver follows both.
news      IN  CNAME  blog

; Handing lab.example.com to other servers: a delegation.  Their name is
; inside the part handed over, so the address goes here too ("glue").
lab       IN  NS     ns.lab.example.com.
ns.lab    IN  A      192.0.2.200
