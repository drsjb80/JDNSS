#!/usr/bin/env bash
#
# Live check of the mDNS responder: start JDNSSmDNS on the real network,
# then look its name up through this machine's own mDNS software, the way
# any other program here would.  The unit tests can't do this, because
# the machine's mDNS daemon shares port 5353 with us.
#
# Usage:
#   mvn -B package -DskipTests        # build the jar first
#   scripts/mdns-live-check.sh [interface]
#
# Uses dns-sd (macOS) or avahi-resolve (Linux, with avahi-daemon running).
# Also asks with dig, as a plain DNS client, if dig is installed.
# Exit status: 0 if every lookup gave one of our addresses, 1 otherwise.

set -u
cd "$(dirname "$0")/.." || exit 1

HOST="jdnss-check-$$"
SCRATCH=$(mktemp -d)
trap 'kill "$MDNS_PID" 2>/dev/null; rm -rf "$SCRATCH"' EXIT
MDNS_PID=""

# The shaded jar, not the original-jdnss-*.jar Maven also leaves behind.
JAR=""
for candidate in target/jdnss-*.jar; do
    if [ -f "$candidate" ]; then
        JAR=$candidate
    fi
done
if [ -z "$JAR" ]; then
    echo "No jar in target/: run 'mvn -B package -DskipTests' first" >&2
    exit 1
fi

INTERFACE_ARG=()
if [ -n "${1:-}" ]; then
    INTERFACE_ARG=("--interfaceName=$1")
fi

java -cp "$JAR" edu.msudenver.cs.jdnss.JDNSSmDNS --hostname="$HOST" \
    ${INTERFACE_ARG[@]+"${INTERFACE_ARG[@]}"} > "$SCRATCH/mdns.log" 2>&1 &
MDNS_PID=$!

# Wait for the startup line, which lists the addresses we answer with.
for _ in $(seq 1 50); do
    if grep -q "answering for" "$SCRATCH/mdns.log"; then
        break
    fi
    if ! kill -0 "$MDNS_PID" 2>/dev/null; then
        break
    fi
    sleep 0.2
done
if ! grep -q "answering for" "$SCRATCH/mdns.log"; then
    echo "FAIL: JDNSSmDNS didn't start:" >&2
    cat "$SCRATCH/mdns.log" >&2
    exit 1
fi
cat "$SCRATCH/mdns.log"

FAILURES=0
OUR_ADDRESSES=$(grep -o '/[0-9]*\.[0-9]*\.[0-9]*\.[0-9]*' "$SCRATCH/mdns.log" | tr -d /)

# check NAME ANSWER_FILE: passes if the answer gives one of the IPv4
# addresses JDNSSmDNS said it has.
check() {
    for address in $OUR_ADDRESSES; do
        if grep -q "$HOST.local.*[[:space:]]$address\([[:space:]]\|$\)" "$2"; then
            echo "PASS: $1: $HOST.local resolved to $address"
            return
        fi
    done
    echo "FAIL: $1: $HOST.local didn't resolve to our address:" >&2
    cat "$2" >&2
    FAILURES=$((FAILURES + 1))
}

# 1. Through the system's mDNS software.  dns-sd -G never exits by itself,
# so it runs in the background and is stopped after a few seconds.
if command -v dns-sd > /dev/null; then
    dns-sd -G v4 "$HOST.local" > "$SCRATCH/system" 2>&1 &
    LOOKUP_PID=$!
    sleep 3
    kill "$LOOKUP_PID" 2>/dev/null
    wait "$LOOKUP_PID" 2>/dev/null
    check "dns-sd" "$SCRATCH/system"
elif command -v avahi-resolve > /dev/null; then
    timeout 5 avahi-resolve -4 -n "$HOST.local" > "$SCRATCH/system" 2>&1
    check "avahi-resolve" "$SCRATCH/system"
else
    echo "SKIP: neither dns-sd nor avahi-resolve is installed"
fi

# 2. As a plain DNS client (legacy unicast, RFC 6762 section 6.7): dig
# sends from an ordinary port to the mDNS group, and we reply to it alone.
if command -v dig > /dev/null; then
    dig +time=3 +tries=1 @224.0.0.251 -p 5353 "$HOST.local" A > "$SCRATCH/dig" 2>&1
    check "dig" "$SCRATCH/dig"
else
    echo "SKIP: dig is not installed"
fi

if [ "$FAILURES" -ne 0 ]; then
    exit 1
fi
