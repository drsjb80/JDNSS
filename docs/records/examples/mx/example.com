; Mail: MX records.
$TTL 3600

@         IN  SOA   ns1.example.com. hostmaster.example.com. (
                    2026120701 ; serial
                    7200       ; refresh
                    3600       ; retry
                    1209600    ; expire
                    300 )      ; minimum
          IN  NS    ns1.example.com.
ns1       IN  A     192.0.2.53

; Mail for anyone@example.com goes to mail1 first: the lower number wins.
; mail2 is the backup, tried if mail1 can't be reached.
@         IN  MX    10 mail1.example.com.
@         IN  MX    20 mail2.example.com.

mail1     IN  A     192.0.2.25
          IN  AAAA  2001:db8::25
mail2     IN  A     192.0.2.26

; Two servers with the same number share the work: senders pick either.
lists     IN  MX    10 mail1.example.com.
lists     IN  MX    10 mail2.example.com.

; Mail for this name is handled by another company's servers.
support   IN  MX    10 mx.example.net.

; A "null MX" (RFC 7505): this name never receives mail.
www       IN  MX    0 .
www       IN  A     192.0.2.1
