; Security policy: CAA and TLSA records.
$TTL 3600

@         IN  SOA   ns1.example.com. hostmaster.example.com. (
                    2026120701 ; serial
                    7200       ; refresh
                    3600       ; retry
                    1209600    ; expire
                    300 )      ; minimum
          IN  NS    ns1.example.com.
ns1       IN  A     192.0.2.53

; CAA: which certificate authorities may issue certificates for the domain.
; flags  tag  value
@         IN  CAA   0 issue "letsencrypt.org"
@         IN  CAA   0 issuewild ";"
@         IN  CAA   0 iodef "mailto:security@example.com"

; A name with its own CAA records overrides the domain's.
shop      IN  CAA   0 issue "ca.example.net"
shop      IN  A     192.0.2.80

; TLSA: the certificate a TLS server on this port must present (DANE).
; usage  selector  matching-type  data
www       IN  A     192.0.2.1
_443._tcp.www  IN  TLSA  3 1 1 0C72AC70B745AC19998811B131D662C9AC69DBDBE7CB23E5B514B56664C5D3D6
