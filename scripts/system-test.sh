#!/usr/bin/env bash
#
# System tests: start the real JDNSS and JDNSSResolver programs and check
# their replies with dig, the way a person debugging a DNS server would.
# The unit tests check the pieces; these check the whole program, over a
# real network socket, as other DNS software sees it.
#
# Usage:
#   mvn -B package -DskipTests      # build the jar first
#   scripts/system-test.sh          # authoritative server + resolver (no Internet needed)
#   scripts/system-test.sh --live   # also resolve real names from the root servers
#
# Expectations follow the RFCs.  Behavior that is known to be wrong is
# marked known_bug: it is reported as XFAIL and does not fail the run.  If
# a known bug starts passing, the run reports XPASS so the mark can be
# removed and the check made a normal one.
#
# Ports can be changed with AUTH_PORT, RESOLVER_PORT, REFUSING_PORT and
# LIVE_PORT.  Exit status: 0 if every check passed (or failed as known),
# 1 otherwise.

set -u
cd "$(dirname "$0")/.." || exit 1

AUTH_PORT=${AUTH_PORT:-15301}
RESOLVER_PORT=${RESOLVER_PORT:-15302}
REFUSING_PORT=${REFUSING_PORT:-15303}
LIVE_PORT=${LIVE_PORT:-15304}

LIVE=0
if [ "${1:-}" = "--live" ]; then
    LIVE=1
fi

# The shaded jar, not the original-jdnss-*.jar Maven also leaves behind.
JAR=""
for candidate in target/jdnss-*.jar; do
    if [ -f "$candidate" ]; then
        JAR=$candidate
    fi
done
if [ -z "$JAR" ]; then
    echo "No jar in target/: run 'mvn -B package -DskipTests' first." >&2
    exit 1
fi
if ! command -v dig >/dev/null; then
    echo "dig is not installed (on Debian/Ubuntu: apt-get install dnsutils)." >&2
    exit 1
fi

LOG_DIR=$(mktemp -d "${TMPDIR:-/tmp}/jdnss-system-test.XXXXXX")
PIDS=()

# shellcheck disable=SC2329  # called by the trap below
stop_servers() {
    if [ ${#PIDS[@]} -gt 0 ]; then
        kill "${PIDS[@]}" 2>/dev/null
        # Wait until they have exited, so their ports are free for the next run.
        wait "${PIDS[@]}" 2>/dev/null
    fi
}
trap stop_servers EXIT

# ---------------------------------------------------------------- dig ----

# Newer versions of dig (9.11 and later) add a cookie of their own and, on
# BADVERS, quietly retry with EDNS version 0.  Either would hide what the
# server really did, so turn them off where this dig knows the options.
DIG_OPTS=(+time=3 +tries=1)
for option in +nocookie +noednsnegotiation; do
    if ! dig "$option" -v 2>&1 | grep -q "Invalid option"; then
        DIG_OPTS+=("$option")
    fi
done

OUT=""

# ask PORT dig-arguments...: query the server on 127.0.0.1:PORT, keeping
# dig's whole output in OUT for the expect_ functions to examine.
ask() {
    local port=$1
    shift
    OUT=$(dig @127.0.0.1 -p "$port" "${DIG_OPTS[@]}" "$@" 2>&1)
}

# ------------------------------------------------------------- checks ----

PASSED=0
FAILED=0
KNOWN_FAILED=0
UNEXPECTED_PASSES=0

NAME=""
OK=1
KNOWN=""
REASONS=()

begin() {
    NAME=$1
    OK=1
    KNOWN=""
    REASONS=()
}

# known_bug "why": this check is expected to fail until the bug is fixed.
# Unused while there are no known bugs; kept for the next one found.
# shellcheck disable=SC2329
known_bug() {
    KNOWN=$1
}

failed_because() {
    OK=0
    REASONS+=("$1")
}

expect_status() {
    if ! grep -q "status: $1," <<<"$OUT"; then
        local got
        got=$(grep -o "status: [A-Z]*" <<<"$OUT" || true)
        failed_because "expected status $1, got ${got:-no reply}"
    fi
}

# Flags appear as ";; flags: qr aa rd; QUERY: ...".
expect_flag() {
    grep -qE ";; flags:( [a-z]+)* $1[ ;]" <<<"$OUT" || failed_because "flag $1 not set"
}

expect_no_flag() {
    if grep -qE ";; flags:( [a-z]+)* $1[ ;]" <<<"$OUT"; then
        failed_because "flag $1 should not be set"
    fi
}

# expect_count ANSWER 2: the header line reports that many records.
expect_count() {
    grep -qE "[ ,]$1: $2(,|$)" <<<"$OUT" || failed_because "expected $1: $2"
}

expect_text() {
    grep -qE "$1" <<<"$OUT" || failed_because "no line matching /$1/"
}

expect_no_text() {
    if grep -qE "$1" <<<"$OUT"; then
        failed_because "unexpected line matching /$1/"
    fi
}

finish() {
    if [ -n "$KNOWN" ]; then
        if [ $OK -eq 1 ]; then
            echo "XPASS $NAME  (known bug now passes: remove known_bug)"
            UNEXPECTED_PASSES=$((UNEXPECTED_PASSES + 1))
        else
            echo "XFAIL $NAME  (known bug: $KNOWN)"
            KNOWN_FAILED=$((KNOWN_FAILED + 1))
        fi
        return
    fi

    if [ $OK -eq 1 ]; then
        echo "pass  $NAME"
        PASSED=$((PASSED + 1))
    else
        echo "FAIL  $NAME"
        local reason
        for reason in "${REASONS[@]}"; do
            echo "        $reason"
        done
        FAILED=$((FAILED + 1))
    fi
}

# ------------------------------------------------------------ servers ----

# start NAME command...: run a server in the background, logging to LOG_DIR.
# The command must be a program (java), not a shell function: $! would
# then be a subshell, and killing it would leave Java running.
start() {
    local name=$1
    shift
    "$@" >"$LOG_DIR/$name.log" 2>&1 &
    PIDS+=($!)
}

# The JVM takes a moment to start and the servers have no "ready" signal,
# so ask until one answers.  Bounded, so a server that never starts fails
# the run instead of hanging it.
wait_for() {
    local port=$1
    local name=$2
    for _ in $(seq 1 50); do
        if dig @127.0.0.1 -p "$port" +time=1 +tries=1 test.com 2>&1 | grep -q "status:"; then
            return 0
        fi
        sleep 0.2
    done
    echo "$name did not start on port $port; its log:" >&2
    cat "$LOG_DIR/$name.log" >&2
    exit 1
}

RESOLVER=(java -cp "$JAR" edu.msudenver.cs.jdnss.JDNSSResolver)

start auth java -jar "$JAR" \
    --IPaddresses="UDP@127.0.0.1@$AUTH_PORT" --IPaddresses="TCP@127.0.0.1@$AUTH_PORT" test.com
start resolver "${RESOLVER[@]}" --forwarders="127.0.0.1@$AUTH_PORT" \
    --IPaddresses="UDP@127.0.0.1@$RESOLVER_PORT,TCP@127.0.0.1@$RESOLVER_PORT"
start refusing "${RESOLVER[@]}" --forwarders="127.0.0.1@$AUTH_PORT" --allow=192.0.2.0/24 \
    --IPaddresses="UDP@127.0.0.1@$REFUSING_PORT"

wait_for "$AUTH_PORT" auth
wait_for "$RESOLVER_PORT" resolver
wait_for "$REFUSING_PORT" refusing

# ------------------------------------------- authoritative server ----
echo "== JDNSS (authoritative) on port $AUTH_PORT, zone test.com"

begin "A record at the zone apex"
ask "$AUTH_PORT" test.com A
expect_status NOERROR
expect_flag aa
expect_text "^test\.com\.[[:space:]]+[0-9]+[[:space:]]+IN[[:space:]]+A[[:space:]]+192\.168\.1\.2$"
finish

begin "two A records for www"
ask "$AUTH_PORT" www.test.com A
expect_status NOERROR
expect_count ANSWER 2
finish

begin "AAAA records, duplicates removed"
# The zone file lists nine AAAA lines, but three repeat an address in
# another notation; an RRset holds each record once (RFC 2181 section 5).
ask "$AUTH_PORT" www.test.com AAAA
expect_status NOERROR
expect_count ANSWER 6
expect_text "AAAA[[:space:]]+::1$"
finish

begin "MX records"
ask "$AUTH_PORT" test.com MX
expect_count ANSWER 2
expect_text "MX[[:space:]]+10 one\.test\.com\.$"
finish

begin "NS records"
ask "$AUTH_PORT" test.com NS
expect_count ANSWER 2
finish

begin "TXT record"
ask "$AUTH_PORT" one.test.com TXT
expect_text '"this is a test"'
finish

# test.com has no $TTL and no TTL on its SOA line, so the SOA's TTL comes
# from its minimum field (86400).  It was once sent as 4294967295.
begin "SOA TTL comes from its minimum field"
ask "$AUTH_PORT" test.com SOA
expect_status NOERROR
expect_text "^test\.com\.[[:space:]]+86400[[:space:]]+IN[[:space:]]+SOA"
finish

begin "missing name: NXDOMAIN with the SOA"
ask "$AUTH_PORT" nope.test.com A
expect_status NXDOMAIN
expect_flag aa
expect_count ANSWER 0
expect_count AUTHORITY 1
expect_text "IN[[:space:]]+SOA"
finish

begin "existing name, missing type: NODATA with the SOA"
ask "$AUTH_PORT" one.test.com A
expect_status NOERROR
expect_count ANSWER 0
expect_count AUTHORITY 1
finish

begin "unknown type (HTTPS, 65): NODATA, not silence"
ask "$AUTH_PORT" test.com TYPE65
expect_status NOERROR
expect_count ANSWER 0
expect_count AUTHORITY 1
finish

begin "zone we don't serve: REFUSED"
ask "$AUTH_PORT" example.org A
expect_status REFUSED
finish

begin "CHAOS class: REFUSED"
ask "$AUTH_PORT" version.bind TXT CH
expect_status REFUSED
finish

# Zone transfers are left out of JDNSS on purpose, so they're refused.
# dig doesn't print the status of a failed transfer, so check that no
# records came back.  (Before, a lone SOA came back and the transfer hung.)
begin "zone transfer (AXFR): refused, no records"
ask "$AUTH_PORT" test.com AXFR
expect_text "Transfer failed"
expect_no_text "IN[[:space:]]+SOA"
finish

begin "query over TCP"
ask "$AUTH_PORT" www.test.com A +tcp
expect_status NOERROR
expect_count ANSWER 2
finish

begin "no EDNS in the query: no OPT record in the reply"
ask "$AUTH_PORT" test.com A +noedns
expect_status NOERROR
expect_no_text "OPT PSEUDOSECTION"
finish

begin "EDNS query: OPT record, version 0"
ask "$AUTH_PORT" test.com A
expect_text "EDNS: version: 0"
finish

begin "EDNS version 1: BADVERS (RFC 6891 section 6.1.3)"
ask "$AUTH_PORT" test.com A +edns=1
expect_status BADVERS
expect_text "EDNS: version: 0"
finish

begin "unknown EDNS flag is not echoed back (RFC 6891 section 6.1.4)"
ask "$AUTH_PORT" test.com A +ednsflags=0x40
expect_status NOERROR
expect_no_text "MBZ"
finish

begin "unknown EDNS option is ignored, not echoed (RFC 6891 section 6.1.2)"
ask "$AUTH_PORT" test.com A +ednsopt=100:abcd
expect_status NOERROR
expect_no_text "OPT=100"
finish

begin "client cookie: reply adds a server cookie (RFC 7873)"
ask "$AUTH_PORT" test.com A +ednsopt=10:0102030405060708
expect_status NOERROR
expect_text "COOKIE: 0102030405060708[0-9a-f]{16}"
finish

begin "stale server cookie: normal answer and a fresh cookie"
ask "$AUTH_PORT" test.com A +ednsopt=10:0102030405060708aaaaaaaaaaaaaaaa
expect_status NOERROR
expect_count ANSWER 1
expect_text "COOKIE: 0102030405060708[0-9a-f]{16}"
expect_no_text "COOKIE: 0102030405060708aaaaaaaaaaaaaaaa"
finish

begin "malformed cookie (12 bytes): FORMERR"
ask "$AUTH_PORT" test.com A +ednsopt=10:010203040506070809101112
expect_status FORMERR
expect_count ANSWER 0
finish

# A query with no question, just a cookie, asks for a server cookie.  dig
# sends one with +header-only, which older versions (9.10) don't have.
if dig +header-only -v 2>&1 | grep -q "Invalid option"; then
    echo "skip  cookie-only query (this dig has no +header-only)"
else
    begin "cookie-only query: NOERROR and a server cookie (RFC 7873 section 5.4)"
    ask "$AUTH_PORT" +header-only +ednsopt=10:0102030405060708
    expect_status NOERROR
    expect_count QUERY 0
    expect_text "COOKIE: 0102030405060708[0-9a-f]{16}"
    finish
fi

begin "a second server on a port in use exits with status 1"
java -jar "$JAR" --IPaddresses="UDP@127.0.0.1@$AUTH_PORT" test.com >"$LOG_DIR/second.log" 2>&1 &
second=$!
# If the fix regressed, the second server would run forever: give it a
# few seconds to exit, then stop it.
for _ in $(seq 1 50); do
    kill -0 "$second" 2>/dev/null || break
    sleep 0.2
done
if kill -0 "$second" 2>/dev/null; then
    kill "$second"
    failed_because "still running after 10 seconds"
else
    wait "$second"
    status=$?
    [ "$status" -eq 1 ] || failed_because "exit status $status, expected 1"
    grep -q "Cannot listen on UDP 127.0.0.1@$AUTH_PORT" "$LOG_DIR/second.log" \
        || failed_because "no 'Cannot listen' message"
fi
finish

# --------------------------------------------------------- resolver ----
echo "== JDNSSResolver on port $RESOLVER_PORT, forwarding to JDNSS"

begin "forwarded answer: RA set, AA clear"
ask "$RESOLVER_PORT" www.test.com A
expect_status NOERROR
expect_flag ra
expect_no_flag aa
expect_count ANSWER 2
finish

# JDNSS always answers with TTL 86400, so an answer whose TTL has counted
# down came from the resolver's cache.  Waiting is the only way to see it,
# so this one check sleeps, briefly.
begin "cached answer: its TTL counts down"
ask "$RESOLVER_PORT" www.test.com A
sleep 2
ask "$RESOLVER_PORT" www.test.com A
expect_status NOERROR
expect_text "^www\.test\.com\.[[:space:]]+8639[0-8][[:space:]]+IN[[:space:]]+A"
finish

begin "forwarded NXDOMAIN keeps the SOA"
ask "$RESOLVER_PORT" nope.test.com A
expect_status NXDOMAIN
expect_count AUTHORITY 1
finish

begin "query over TCP"
ask "$RESOLVER_PORT" www.test.com A +tcp
expect_status NOERROR
expect_count ANSWER 2
finish

begin "ANY is refused (amplification, RFC 8482)"
ask "$RESOLVER_PORT" test.com ANY
expect_status REFUSED
finish

begin "recursion not desired: REFUSED (there is no cache to answer from)"
ask "$RESOLVER_PORT" test.com A +norecurse
expect_status REFUSED
finish

begin "CHAOS class: REFUSED"
ask "$RESOLVER_PORT" version.bind TXT CH
expect_status REFUSED
finish

begin "unknown EDNS flags and options are not echoed"
ask "$RESOLVER_PORT" test.com A +ednsflags=0x40 +ednsopt=100:abcd
expect_status NOERROR
expect_no_text "MBZ"
expect_no_text "OPT=100"
finish

begin "malformed cookie (12 bytes): FORMERR"
ask "$RESOLVER_PORT" test.com A +ednsopt=10:010203040506070809101112
expect_status FORMERR
finish

begin "EDNS version 1: BADVERS"
ask "$RESOLVER_PORT" test.com A +edns=1
expect_status BADVERS
finish

begin "client not on the allow list: REFUSED"
ask "$REFUSING_PORT" www.test.com A
expect_status REFUSED
expect_count ANSWER 0
finish

# ------------------------------------------------------------- live ----
if [ $LIVE -eq 1 ]; then
    echo "== JDNSSResolver on port $LIVE_PORT, resolving from the root servers (live)"
    start live "${RESOLVER[@]}" --IPaddresses="UDP@127.0.0.1@$LIVE_PORT,TCP@127.0.0.1@$LIVE_PORT"
    wait_for "$LIVE_PORT" live
    DIG_OPTS=(+time=15 +tries=1 "${DIG_OPTS[@]:2}") # real lookups can take a while

    begin "example.com (its name servers are in another zone)"
    ask "$LIVE_PORT" example.com A
    expect_status NOERROR
    expect_flag ra
    expect_text "^example\.com\.[[:space:]].*IN[[:space:]]+A[[:space:]]"
    finish

    begin "CNAME into another zone is followed"
    ask "$LIVE_PORT" www.wikipedia.org A
    expect_status NOERROR
    expect_text "IN[[:space:]]+CNAME"
    expect_text "IN[[:space:]]+A[[:space:]]"
    finish

    begin "made-up name: NXDOMAIN with the com SOA"
    ask "$LIVE_PORT" "no-such-name-$RANDOM$RANDOM.com" A
    expect_status NXDOMAIN
    expect_text "^com\.[[:space:]].*SOA"
    finish

    begin "DNSSEC signatures for clients that ask"
    ask "$LIVE_PORT" cloudflare.com A +dnssec
    expect_status NOERROR
    expect_text "IN[[:space:]]+RRSIG"
    finish

    begin "query over TCP"
    ask "$LIVE_PORT" example.com A +tcp
    expect_status NOERROR
    finish
fi

# ---------------------------------------------------------- summary ----
echo
echo "$PASSED passed, $FAILED failed, $KNOWN_FAILED known bugs, $UNEXPECTED_PASSES known bugs now passing"
echo "Server logs: $LOG_DIR"
if [ $FAILED -gt 0 ]; then
    exit 1
fi
exit 0
