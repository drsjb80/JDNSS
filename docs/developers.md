---
title: For developers
nav_order: 7
---

# For developers
{: .no_toc }

1. TOC
{:toc}

## Building and unit tests

```sh
mvn -B verify                  # everything CI runs: tests, coverage, SpotBugs
mvn -B package                 # build and run the unit tests
mvn -B test                    # just the unit tests
```

Tests use JUnit 4 and are in `src/test/java`, one test class per class.
The project aims for 90% line coverage, measured with JaCoCo; the report
is `target/site/jacoco/index.html`. Static analysis is SpotBugs, and
`mvn verify` fails on any finding.

A clean build prints only `[INFO]` lines, so a warning or an error always
means something. A test that makes the server fail on purpose captures
the error with `CapturedLog` and checks it, rather than printing it.

Coding preferences (no setters, Yoda comparisons, small functions, and so
on) are in [`CODE_PREFS.md`](https://github.com/drsjb80/JDNSS/blob/main/CODE_PREFS.md).
Every commit runs through a hook in `.githooks/` that asks before
committing any file over 32K; turn it on with
`git config core.hooksPath .githooks`.

## System tests

`scripts/system-test.sh` starts the real JDNSS and JDNSSResolver on
loopback ports and checks their replies with dig: answers, NXDOMAIN and
NODATA, TCP, EDNS, DNS cookies, the resolver's refusals and allow list, and
that a busy port stops startup. It needs only Java and dig, not the
Internet.

```sh
mvn -B package -DskipTests && scripts/system-test.sh
```

Add `--live` to also resolve real names starting at the root servers.

Checks follow the RFCs. Behavior that is known to be wrong is marked
`known_bug` in the script and reported as XFAIL without failing the run; if
one starts passing it is reported as XPASS, so the mark can be removed.

## Compliance tests

`scripts/compliance-test.sh` checks JDNSS with `genreport`, from ISC's
[DNS Compliance Testing](https://gitlab.isc.org/isc-projects/DNS-Compliance-Testing).
It sends a fixed set of probes (EDNS versions, unknown flags and options,
DO, cookies, TCP, unknown opcodes, many query types) and grades each reply
against the RFCs. The expectations are ISC's, not ours, which makes it a
useful check on the dig tests. CI builds `genreport` from a pinned commit
and runs it on every push. To run it locally:

```sh
git clone https://gitlab.isc.org/isc-projects/DNS-Compliance-Testing.git
cd DNS-Compliance-Testing && autoreconf -fi && ./configure && make
cd - && GENREPORT=/path/to/DNS-Compliance-Testing/genreport scripts/compliance-test.sh
```

Building it needs autoconf, automake, pkg-config and OpenSSL's headers. On
Linux, run `./configure LIBS=-lresolv` (with a recent glibc, configure
otherwise leaves out libresolv, and linking fails). On macOS with Homebrew,
pass `--with-openssl=/opt/homebrew/opt/openssl@3` instead.

## The mDNS live check

`scripts/mdns-live-check.sh` runs JDNSSmDNS on the real network and checks
it with the machine's own mDNS software and dig. It can't run in CI; see
[the mDNS page](mdns#live-check).

## The docs

These pages are Markdown in `docs/`, built by GitHub Pages with Jekyll and
the [Just the Docs](https://just-the-docs.com) theme. There is nothing to
install: push to `main`, and the site is rebuilt. Each page has an "Edit
this page on GitHub" link at the bottom.

## Releases

Release notes and CHANGELOG updates are automated via GitHub Actions.

To cut a new release:

```
git tag -a vX.Y -m "Release vX.Y"
git push origin vX.Y
```

This triggers CD to build artifacts and publish a GitHub Release with generated
release notes, then triggers the changelog workflow to refresh CHANGELOG.md from
published releases.
