; Services: SRV records.
$TTL 3600

@         IN  SOA   ns1.example.com. hostmaster.example.com. (
                    2026120701 ; serial
                    7200       ; refresh
                    3600       ; retry
                    1209600    ; expire
                    300 )      ; minimum
          IN  NS    ns1.example.com.
ns1       IN  A     192.0.2.53

; The name is _service._protocol.domain.  The data is
;   priority  weight  port  target
; Lower priority first; among equal priorities, weight shares out the work.

; IMAP over TLS (RFC 6186), on one server.
_imaps._tcp     IN  SRV  0 1 993 mail.example.com.

; SIP over UDP: sip1 takes three calls in four, sip2 the rest,
; and sip-backup only when neither answers.
_sip._udp       IN  SRV  10 75 5060 sip1.example.com.
_sip._udp       IN  SRV  10 25 5060 sip2.example.com.
_sip._udp       IN  SRV  20 0  5060 sip-backup.example.com.

; A target of "." says the service isn't offered here at all.
_pop3._tcp      IN  SRV  0 0 0 .

mail        IN  A  192.0.2.25
sip1        IN  A  192.0.2.61
sip2        IN  A  192.0.2.62
sip-backup  IN  A  192.0.2.63
