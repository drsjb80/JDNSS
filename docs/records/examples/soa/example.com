; The zone itself: the SOA ("start of authority") record.
$TTL 3600

; Every zone starts with exactly one SOA record, at the zone's own name (@).
@   IN  SOA  ns1.example.com. hostmaster.example.com. (
             2026120701 ; serial: raise it on every change; a date and a count is usual
             7200       ; refresh: how often secondary servers check the serial
             3600       ; retry: how soon they try again after failing to reach us
             1209600    ; expire: when they stop answering, if they can't reach us
             300 )      ; minimum: how long others may remember "no such name"

@   IN  NS   ns1.example.com.
ns1 IN  A    192.0.2.53
www IN  A    192.0.2.1
