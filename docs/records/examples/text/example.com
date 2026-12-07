; Text and host information: TXT and HINFO records.
$TTL 3600

@         IN  SOA   ns1.example.com. hostmaster.example.com. (
                    2026120701 ; serial
                    7200       ; refresh
                    3600       ; retry
                    1209600    ; expire
                    300 )      ; minimum
          IN  NS    ns1.example.com.
ns1       IN  A     192.0.2.53

; Free text.  Quotes keep the spaces in one string.
info      IN  TXT   "Lab machines are rebuilt every Sunday night"

; One record can hold several strings: each is at most 255 bytes.
multi     IN  TXT   "first string" "second string"

; Several TXT records at one name are a set, like several A records.
@         IN  TXT   "v=spf1 mx -all"
@         IN  TXT   "google-site-verification=abc123"

; Mail policy is published in TXT records at agreed names.
_dmarc    IN  TXT   "v=DMARC1; p=reject; rua=mailto:dmarc@example.com"

; A DKIM key (RFC 6376) is often longer than one string can hold, so it is
; written as several strings, in parentheses to spread them over lines.
; The strings are joined with nothing between them when read.
mail._domainkey  IN  TXT  ( "v=DKIM1; k=ed25519; "
                            "p=11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=" )

; Text is UTF-8: dig shows each byte of a non-ASCII letter as \DDD.
cafe      IN  TXT   "Café"

; A quote or backslash inside a string is escaped with a backslash.
quoted    IN  TXT   "She said \"hello\""

; HINFO: the host's hardware and operating system, as two strings.
lab1      IN  HINFO "x86_64" "Linux"
lab1      IN  A     192.0.2.11
