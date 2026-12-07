# Changelog

All notable changes to this project are documented in this file.

## v4.1.0 - 2026-12-07

**Full Changelog**: https://github.com/drsjb80/JDNSS/compare/v4.0.0...v4.1.0

## v4.0.0 - 2026-12-07

Everything since v3.0 (166 commits). JDNSS needs Java 21 or later; run it with `java -jar jdnss-4.0.0.jar`.

### Breaking changes

- **Zones come only from zone files.** The database zone source and its options, `--DBClass`, `--DBURL`, `--DBUser` and `--DBPass`, are gone; a command line that uses them fails.
- **DoH answers a bad request with 400**, not 500, and keeps 500 for the server's own faults. A POST body is read only up to 65535 bytes.
- **DoH answers are never truncated** (RFC 8484 section 5), whether binary or JSON.

### Highlights

- **JDNSSResolver**, a separate resolver program. It forwards to upstream servers given with `--forwarders`, or resolves from the root servers without them, caching answers and referrals. It keeps to a CIDR allow list of clients and an upstream transport hardened against spoofing.
- **JDNSSmDNS**, a multicast DNS responder (RFC 6762) for a `.local` host name over IPv4 and IPv6. It probes, announces and defends its name, answers plain clients such as dig, and can advertise a DNS-SD service (`--serviceType` and related options).
- **DNSSEC**: signed zones in either layout `dnssec-signzone` writes; NSEC and NSEC3 proofs for "no such name" and "no data"; DS records and signed referrals; signature checking with `--dnssecValidationEnabled` and strict mode with `--dnssecRefuseUnsigned`.
- **New record types**: SRV, TLSA, CAA and DS, plus NSEC3 and NSEC3PARAM.
- **Documentation site** on GitHub Pages, with a tested example for each group of records.

### DNS behavior

- Names match in any case, and only within their own zone.
- Delegated names get a referral; CNAME chains are followed for any question type.
- ANY gets the small HINFO answer RFC 8482 describes.
- A name with no records but names below it exists (no data, not no such name).
- Unknown record types are answered rather than dropped (RFC 3597).
- Negative answers carry the SOA with the shorter of its TTL and minimum.
- SRV answers carry their targets' addresses in the additional section.
- Zone transfers (AXFR, IXFR) are refused cleanly.

### EDNS, cookies and transports

- JDNSS builds its own OPT record instead of echoing the client's, and keeps it in a FORMERR reply.
- UDP replies never exceed what the client can take or the 1232 bytes JDNSS advertises; larger ones are truncated so the client retries over TCP.
- DNS cookies (RFC 7873): stale ones are answered normally, malformed ones get FORMERR, a cookie-only query gets a server cookie, and DoH keys cookies on the client's IP, not its source port.
- Requests that are malformed, have several questions, or use an unknown opcode get the right error instead of failing an assertion.
- Listeners exit at startup if their port is taken; idle TCP clients time out.
- The DoH JSON API accepts a type as a name, a number from 1 to 65535, or `TYPEnnn`.

### Zone files

- TXT strings may run over several lines in parentheses and be longer than 255 bytes, and every string is kept.
- The parser reads names spelled with hex digits (`cafe`), a target of `.`, IPv6 addresses with zero groups, CAA with a bare tag, and base64 that looks like numbers.
- A record's own TTL may be lower than the SOA's, and an SOA with no TTL uses its minimum field.

### Code and build

- Lombok is gone: messages, headers, questions, the OPT record, records and settings are immutable Java records.
- Maven is the only build (a brief move to Gradle was undone).
- New tests: unit and integration tests throughout, a system-test script against the real server, and ISC's DNS compliance checker in CI.


## v3.0 - 2026-05-29

Baseline for this summary: historical 2.1 version commit 2a51d34 (no v2.1.0 tag exists in the repository history).

### Highlights

- Refactored core DNS response and parser flows for readability, safer branching, and easier testing.
- Greatly expanded unit and integration coverage across response assembly, parser behavior, transport threads, HTTPS handling, and utility code paths.
- Added and hardened DNS-over-HTTPS support, including JSON-style queries and improved binary request/response handling.
- Improved robustness for EDNS/OPT cookie processing, including malformed-cookie handling without assertion crashes.
- Migrated legacy system shell test cases into JUnit-based integration tests and removed the old shell harness.
- Modernized CI/CD from Travis to GitHub Actions with CI, CD, and release automation.

### Detailed Changes

#### DNS and protocol behavior

- Improved NXDOMAIN/refused and response-code handling in multiple query/response paths.
- Reworked CNAME fallback and DNSSEC response guard logic for clearer behavior and safer section assembly.
- Improved UDP payload and truncation handling through centralized overflow checks.
- Added safer network binding and IP parsing validation for IPv4/IPv6 inputs.

#### DNSSEC and record handling

- Continued DNSSEC support hardening for RRSIG, DNSKEY, and NSEC-related flows.
- Improved authority/additional section record construction and dispatch logic.
- Fixed and tested RRCode lookup and record-specific edge cases.

#### DoH, TLS, and HTTPS

- Added DNS-over-HTTPS JSON endpoint behavior for name/type queries.
- Improved binary DoH handling and content-type behavior.
- Added SSL context and HTTPS handler test coverage, including failure scenarios.
- Expanded coverage around TLS and transport initialization paths.

#### Testing and coverage

- Added JaCoCo coverage tracking and systematically increased coverage in targeted modules.
- Added focused tests for parser directives, response invariants, thread loops, datagram formatting, cookie hashing, and startup wiring.
- Migrated broad system-case coverage to JUnit integration tests for maintainability and repeatability.

#### Tooling and release engineering

- Removed Travis configuration and migrated to GitHub Actions CI/CD workflows.
- Added release automation for tag-driven builds and artifact publication.
- Added Node 24-ready workflow action versions.
- Added automated release-note generation and changelog refresh workflow.
- Bumped project version from 2.1 lineage to 3.0 for release.

### Notable Commit Themes in the 2.1 -> 3.0 window

- Response and parser refactors, testability improvements, and branch simplification.
- Coverage expansion and regression tests for edge-case protocol handling.
- DoH feature completion and polish.
- CI/CD modernization and release-process automation.


