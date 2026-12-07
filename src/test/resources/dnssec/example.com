; File written on Mon Dec  7 08:36:25 2026
; dnssec-signzone version 9.20.31
example.com.				      3600 IN SOA	ns1.example.com. hostmaster.example.com. 2026120701 7200 3600 1209600 300
example.com.				      3600 IN RRSIG	SOA 13 2 3600 20360101000000 20260101000000 49592 example.com. V220SWWoyKa/pisZZMjqSBAHxFMhoS3oQ0rDxf787CPLJyZQWwiR3mRk q96oBh85njMWn8dLCp3hYbeY0YP7qw==
; resign=20360101000000
example.com.				      3600 IN NS	ns1.example.com.
example.com.				      3600 IN RRSIG	NS 13 2 3600 20360101000000 20260101000000 49592 example.com. xJwOF8xsnsF4XX80PTUifDyprf2Avl24Qo3FvYmka6NrI6aXlITVAWjD OzJyc4u7vFWm2UcjzTHBiQLqRIQTAQ==
; resign=20360101000000
example.com.				      3600 IN MX	10 mail.example.com.
example.com.				      3600 IN RRSIG	MX 13 2 3600 20360101000000 20260101000000 49592 example.com. TLRB0uJ01YPqA5GFcT3jTm44Ox5tk3yeqbO+ltyoozIikjBXxsgv5DoD ZJGRwshOYTOKrOjKGCxEaCIPAgyLMA==
; resign=20360101000000
example.com.				      300 IN NSEC	_sip._tcp.example.com. NS SOA MX RRSIG NSEC DNSKEY
example.com.				      300 IN RRSIG	NSEC 13 2 300 20360101000000 20260101000000 49592 example.com. s3Wto3+XErv4ovec0JEImAskex2dG6DwcGQ35duSllDlTxtNs987fCpj wB7ffcUlqzDcrxIvYhUpYE+g2LpyaA==
; resign=20360101000000
example.com.				      3600 IN DNSKEY	256 3 13 XS0FyufrJl9yJklLvA/6W9jahLhGcsQ5RFjMoP9EvyZd2DM2jpCWXSmB k7GehZ/knldKAszrOurphKAfL1NIJg==
example.com.				      3600 IN DNSKEY	257 3 13 LGWL9edF2W5zTPe9MhRtcNnE4av9w9oj51C8jwOqSxPc5xieBoKKunEb OpO9iMgfKOpfFzcP/FgP+IM4bnlHUg==
example.com.				      3600 IN RRSIG	DNSKEY 13 2 3600 20360101000000 20260101000000 49592 example.com. 8NRKEyJHMO7CZhh+1fWiiINdmfkl0v3TSAug+Y3nh667jBi4IB8IJWpE NyDmOUkAfEnb3SJDCZCRKbL66VgXWQ==
example.com.				      3600 IN RRSIG	DNSKEY 13 2 3600 20360101000000 20260101000000 51746 example.com. BqdpFVTaA9PqVnXW5Fq311UNKoSjpqGn6DeGuJJF7kJCVQlKknmL7BkR LcPyhnTT9UxqUlurgfLCRK0RIAzZ8Q==
; resign=20360101000000
_sip._tcp.example.com.			      3600 IN SRV	0 5 5060 www.example.com.
_sip._tcp.example.com.			      3600 IN RRSIG	SRV 13 4 3600 20360101000000 20260101000000 49592 example.com. KkTxu/nWn1I6ZPEoVQLPliOoXnlnviQpDeRjR4WFGiOp9tHUUggzHyv2 RmGgTVWnKXmMCBOUjBpk0FjyKJXN9w==
; resign=20360101000000
_sip._tcp.example.com.			      300 IN NSEC	lab.example.com. SRV RRSIG NSEC
_sip._tcp.example.com.			      300 IN RRSIG	NSEC 13 4 300 20360101000000 20260101000000 49592 example.com. +EtU07aweppvYARPGiIuEdNsUR5Z9KegDp3fB0QpbruIzKAoUug78rbL C/lCs11JPtJqHkv1xBG/EQ3WvZtWlg==
; resign=20360101000000
lab.example.com.			      3600 IN NS	ns1.example.com.
lab.example.com.			      300 IN NSEC	mail.example.com. NS RRSIG NSEC
lab.example.com.			      300 IN RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. xqbMUxdHf58dQhcwIRlnDr7gDXdJwBf7gJFDC6Xlyqsa0N0vj2IIAofx VJOZMnZ2JlC90uvERoibK28XD1FD1A==
; resign=20360101000000
mail.example.com.			      3600 IN A		192.0.2.25
mail.example.com.			      3600 IN RRSIG	A 13 3 3600 20360101000000 20260101000000 49592 example.com. 6aSxKfNSmmAZz8zTFGCZy1FvzKCyu83Rasv8T9zwn0lFCP632W6chf/L nQm8oi8uBUBYWe23OpGtAGbaNRRgvg==
; resign=20360101000000
mail.example.com.			      300 IN NSEC	ns1.example.com. A RRSIG NSEC
mail.example.com.			      300 IN RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. RZxGChXtdEp+pd0ZU/OLbGrI8n3pFY8imko3rPlC43IwDLcrh/+8grFS UjEzUExF6dI8dUypYfQy9RiSs8NUgA==
; resign=20360101000000
ns1.example.com.			      3600 IN A		192.0.2.53
ns1.example.com.			      3600 IN RRSIG	A 13 3 3600 20360101000000 20260101000000 49592 example.com. wjTdJT6km1v0yafjvsDGYVsbCCu88fBYGyGKVjR4UDN5x8I/Sn1vWV7K OVZFKclRROMZxScg380MnzYvKrS5NA==
; resign=20360101000000
ns1.example.com.			      300 IN NSEC	shop.example.com. A RRSIG NSEC
ns1.example.com.			      300 IN RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. ji/zqFvqQHqPvoBTHRUfaV1cioXTK5itBYHhmY7LhEG4KiF4JCXlBvQ6 ORQoFPZkjtN8kveaPDvS5RlBWsXDtw==
; resign=20360101000000
shop.example.com.			      3600 IN NS	ns1.shop.example.com.
shop.example.com.			      3600 IN DS	22684 13 2 308B95B6C62CC68873C1AB5E0851552C5EA376CF45995DF60919F5D6 EAE19F48
shop.example.com.			      3600 IN RRSIG	DS 13 3 3600 20360101000000 20260101000000 49592 example.com. Nws+4QacHe5Qxt2saC8V8d0oph5rt6b33bhH+Sv7HPR98THq/9q4lgT+ ScJT8/zCQiSao9/4vAVawLD8BvbTlg==
; resign=20360101000000
shop.example.com.			      300 IN NSEC	www.example.com. NS DS RRSIG NSEC
shop.example.com.			      300 IN RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. 9NdNd6vUdDQ9wzobZ0RLRglZIsMmhDVenx2HxhM4phVyRDotCoDra5NT /XB6J1fo4MYbW71mUOiFxlJvX7hI8g==
; resign=20360101000000
ns1.shop.example.com.			      3600 IN A		192.0.2.80
www.example.com.			      3600 IN A		192.0.2.1
www.example.com.			      3600 IN RRSIG	A 13 3 3600 20360101000000 20260101000000 49592 example.com. 2cZBTI5X5aE7KiWtxtY5PKXt/YuoYeiZGgb3KPN3DkjUJC/EAXodB4Qv g7AtUMUUDJeFHmEgArbcHm3a8WkEjg==
; resign=20360101000000
www.example.com.			      3600 IN AAAA	2001:db8::1
www.example.com.			      3600 IN RRSIG	AAAA 13 3 3600 20360101000000 20260101000000 49592 example.com. Wk8VAAsOEQUDCM8aV2jBk4OPfxi1xZNxzvR2r1qBcpqr5xxTJqhgPa+0 kCP7OU0pSMN+0XM4fMuzaof9IqxVbA==
; resign=20360101000000
www.example.com.			      300 IN NSEC	example.com. A AAAA RRSIG NSEC
www.example.com.			      300 IN RRSIG	NSEC 13 3 300 20360101000000 20260101000000 49592 example.com. cYTS3a4rqA3OofseBaUnauVP5H2mZnNFBSIGaXK9kYCgt2EyxbDNSqlX xu7ou5ER52RDJ21tgMkBRFw1oJpAbA==
; resign=20360101000000
