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
# Needs dns-sd (macOS) or avahi-resolve (Linux, with avahi-daemon running).
# Exit status: 0 if the name resolved to one of our addresses, 1 otherwise.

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

# Ask through the system's mDNS software.  dns-sd -G never exits by
# itself, so it runs in the background and is stopped after a few seconds.
if command -v dns-sd > /dev/null; then
    dns-sd -G v4 "$HOST.local" > "$SCRATCH/answer" 2>&1 &
    LOOKUP_PID=$!
    sleep 3
    kill "$LOOKUP_PID" 2>/dev/null
elif command -v avahi-resolve > /dev/null; then
    timeout 5 avahi-resolve -4 -n "$HOST.local" > "$SCRATCH/answer" 2>&1
else
    echo "SKIP: neither dns-sd nor avahi-resolve is installed" >&2
    exit 0
fi

# The answer must be one of the IPv4 addresses JDNSSmDNS said it has.
for address in $(grep -o '/[0-9]*\.[0-9]*\.[0-9]*\.[0-9]*' "$SCRATCH/mdns.log" | tr -d /); do
    if grep -q "$HOST.local.*[[:space:]]$address\([[:space:]]\|$\)" "$SCRATCH/answer"; then
        echo "PASS: $HOST.local resolved to $address"
        exit 0
    fi
done
echo "FAIL: $HOST.local didn't resolve to our address:" >&2
cat "$SCRATCH/answer" >&2
exit 1
