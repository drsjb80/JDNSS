; File written on Mon Dec  7 12:49:21 2026
; dnssec-signzone version 9.20.31
example.com.		3600	IN SOA	ns1.example.com. hostmaster.example.com. (
					2026120701 ; serial
					7200       ; refresh (2 hours)
					3600       ; retry (1 hour)
					1209600    ; expire (2 weeks)
					300        ; minimum (5 minutes)
					)
			3600	RRSIG	SOA 13 2 3600 (
					20360101000000 20260101000000 49592 example.com.
					niHs6yWElKNQsNj0gh78FAxifYAwheHfxybn
					/jAYb5hxOfuMSzSnIlQCmB/x/CkbsWSQo2wh
					+BvxmSV5AeCfEw== )
			3600	NS	ns1.example.com.
			3600	RRSIG	NS 13 2 3600 (
					20360101000000 20260101000000 49592 example.com.
					yYHA9DDVCbGTtiZmQ3H0O3H9VlmAgfHm7fW/
					tiAVUKDwq9c2ZHIWfUTiP2X5rAaiUQ5Px8rP
					mQwMBGDuqFvH+Q== )
			3600	MX	10 mail.example.com.
			3600	RRSIG	MX 13 2 3600 (
					20360101000000 20260101000000 49592 example.com.
					PG9zYvlf0AThFAC2edBsxTJ9AhgBWXWI6Tww
					y/0sdSXKdPswCOcFE5+63WrW67gaG2ERwiNB
					qJQhCXYAxwV2cg== )
			300	NSEC	_sip._tcp.example.com. NS SOA MX RRSIG NSEC DNSKEY
			300	RRSIG	NSEC 13 2 300 (
					20360101000000 20260101000000 49592 example.com.
					rG9y4AJFRslXaN5TUcXPX1ttRzn+qk+6eI/T
					/nr16eFHQaLw8U7IV3PtlIHMjOO2iPMwUq5R
					9FqDOQn5xWgQ/A== )
			3600	DNSKEY	256 3 13 (
					XS0FyufrJl9yJklLvA/6W9jahLhGcsQ5RFjM
					oP9EvyZd2DM2jpCWXSmBk7GehZ/knldKAszr
					OurphKAfL1NIJg==
					) ; ZSK; alg = ECDSAP256SHA256 ; key id = 49592
			3600	DNSKEY	257 3 13 (
					LGWL9edF2W5zTPe9MhRtcNnE4av9w9oj51C8
					jwOqSxPc5xieBoKKunEbOpO9iMgfKOpfFzcP
					/FgP+IM4bnlHUg==
					) ; KSK; alg = ECDSAP256SHA256 ; key id = 51746
			3600	RRSIG	DNSKEY 13 2 3600 (
					20360101000000 20260101000000 49592 example.com.
					IrfiuhTgC59d8nxx8SHNp9oEGsC98TDkxKS3
					Z2ovbGdvv244uj5V0YimudEaxbOjEADXkXuC
					dk1L8kRTWtCc4g== )
			3600	RRSIG	DNSKEY 13 2 3600 (
					20360101000000 20260101000000 51746 example.com.
					y8Ftk5hKSq29urwVhCWk0hPic9Xo5mpCOA05
					mgIX49UjiS3n4yBN8gn6R8yDGQbmaIZw64Oi
					vJo6R1H0juoy+A== )
_sip._tcp.example.com.	3600	IN SRV	0 5 5060 www.example.com.
			3600	RRSIG	SRV 13 4 3600 (
					20360101000000 20260101000000 49592 example.com.
					Nry2J1AOzUTVQc1IpPB7RCqzRBQeUC4Pvpc+
					3JHRuXI2YvQLw9s+Hu+6sKyRGdywYSMNuTxr
					J1a2vUEpXTLtZw== )
			300	NSEC	lab.example.com. SRV RRSIG NSEC
			300	RRSIG	NSEC 13 4 300 (
					20360101000000 20260101000000 49592 example.com.
					INH3qe9pHHrGolfLDw3xkrQEyIJnTUE/9bUJ
					h/c5DT9Uo1mKLBZXKCHyghtn0Xv2utcyvveN
					5bYswaOWA+gsGg== )
lab.example.com.	3600	IN NS	ns1.example.com.
			300	NSEC	mail.example.com. NS RRSIG NSEC
			300	RRSIG	NSEC 13 3 300 (
					20360101000000 20260101000000 49592 example.com.
					pTU2UhTSqCnFjv1BpUTYFJihEBAYuQ4qrOzQ
					tPhlR9ViRFcjk81oum+vTDyQ5us82tAKBydw
					G34V1hgZihiy1Q== )
mail.example.com.	3600	IN A	192.0.2.25
			3600	RRSIG	A 13 3 3600 (
					20360101000000 20260101000000 49592 example.com.
					VjO/k2pS+ByMJ21GmLjGZNOdPtJA6pDZ82wu
					IdZNyQ66lYy5whhJqf5i3VhMFev5s+R63GJB
					y5J0d5dAP9/oww== )
			300	NSEC	ns1.example.com. A RRSIG NSEC
			300	RRSIG	NSEC 13 3 300 (
					20360101000000 20260101000000 49592 example.com.
					pIymn0FcLvlHQ6HwbkwHVs8LMHVPJtJry+vv
					ZUPwaZhGRZSO6tH8Ckv61Zo9HGouJhbcfz42
					PF//sDO1SL+Srg== )
ns1.example.com.	3600	IN A	192.0.2.53
			3600	RRSIG	A 13 3 3600 (
					20360101000000 20260101000000 49592 example.com.
					8NSm7r3WeKW3+wk0kBwJHTiNj8DnoDk1zs09
					6EWcdM4usF/Tzu+EPflAMDtnIYMm9HXuHsZ/
					+1qj3mGVgbCdGw== )
			300	NSEC	shop.example.com. A RRSIG NSEC
			300	RRSIG	NSEC 13 3 300 (
					20360101000000 20260101000000 49592 example.com.
					eU3+DNnY3p8ZLHtAt4KFNWlJxANU/jQKIHpJ
					zrQcq1PM08U5JGPa9nMzCW25F6msuhJcjePx
					DGR393A3Xup23w== )
shop.example.com.	3600	IN NS	ns1.shop.example.com.
			3600	DS	22684 13 2 (
					308B95B6C62CC68873C1AB5E0851552C5EA3
					76CF45995DF60919F5D6EAE19F48 )
			3600	RRSIG	DS 13 3 3600 (
					20360101000000 20260101000000 49592 example.com.
					cULjiZbsut7/FK0URn9TbQbtgGnZLKAMwQ6P
					Z+bmQsynbx3kQ/UaiSYA57qjKfOau9y5jitK
					B0TZJXKfVyzwYQ== )
			300	NSEC	www.example.com. NS DS RRSIG NSEC
			300	RRSIG	NSEC 13 3 300 (
					20360101000000 20260101000000 49592 example.com.
					M1eGTt9I6BX+/Br0n7C3AfN+hK4kalIIgcuD
					z3iCw8iVSB6CDZRa170/vG6FLNf/ozXSDWpA
					U1i0tVcqBxaZWg== )
ns1.shop.example.com.	3600	IN A	192.0.2.80
www.example.com.	3600	IN A	192.0.2.1
			3600	RRSIG	A 13 3 3600 (
					20360101000000 20260101000000 49592 example.com.
					eNXDd7BXZzbdS9QAm8PvKKYTogeX3YpRh0Ub
					zH6eWtnazyIqindnrxBilu6Z37Q9kj3ZChJ8
					qT+HS8hkrtwNzw== )
			3600	AAAA	2001:db8::1
			3600	RRSIG	AAAA 13 3 3600 (
					20360101000000 20260101000000 49592 example.com.
					5tms+DWUzwR/PwBxLgVxP91gcngcEmGEnagM
					bFr8P89nQJVdggQ9V6zRqlBOabdJqGE4n8Bf
					B+zzs4xbwoXoqA== )
			300	NSEC	example.com. A AAAA RRSIG NSEC
			300	RRSIG	NSEC 13 3 300 (
					20360101000000 20260101000000 49592 example.com.
					u3qhIo08fHQynQNU+ZzxG55vuEZ+vzPhARyx
					yr0BDa9J43+BhQ30YcV8lKX8lsl3bJ0VLBmY
					YW7ZTnZu31ZknQ== )
