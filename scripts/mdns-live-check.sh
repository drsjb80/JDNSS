#!/usr/bin/env bash
#
# Live check of the mDNS responder: start JDNSSmDNS on the real network,
# then look its name up the way other programs here would.  The unit
# tests can't do this, because the machine's mDNS daemon shares port 5353
# with us.
#
# Usage:
#   mvn -B package -DskipTests        # build the jar first
#   scripts/mdns-live-check.sh [interface]
#
# Checks, each skipped if its tool isn't installed:
#   1. the system's mDNS software finds the name (dns-sd on macOS,
#      avahi-resolve on Linux, with avahi-daemon running);
#   2. dig finds it, as a plain DNS client (legacy unicast), over IPv4
#      and, if JDNSSmDNS is on IPv6 too, over IPv6 (needs python3 to look
#      up the interface's number);
#   3. the system's mDNS software finds the DNS-SD service JDNSSmDNS
#      advertises, with its host and port (dns-sd, or avahi-browse);
#   4. dig finds the service's SRV record;
#   5. stopping JDNSSmDNS says goodbye, so the system forgets the name and
#      the service at once (dns-sd only);
#   6. a name another host already owns (scripts/mdns-defender.py, which
#      needs python3) is given up for the next one.
# Exit status: 0 if every check run passed, 1 otherwise.

set -u
cd "$(dirname "$0")/.." || exit 1

HOST="jdnss-check-$$"
# A space, to check that it survives in an instance name (RFC 6763 section 4.3).
INSTANCE="JDNSS check $$"
SERVICE_PORT=8080
SCRATCH=$(mktemp -d)
PIDS=()
trap 'kill ${PIDS[@]+"${PIDS[@]}"} 2>/dev/null; wait 2>/dev/null; rm -rf "$SCRATCH"' EXIT
FAILURES=0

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

fail() {
    echo "FAIL: $1" >&2
    FAILURES=$((FAILURES + 1))
}

# start_responder NAME LOG [OPTION...]: starts JDNSSmDNS for NAME, with
# any further options, and waits until it says which name it has claimed,
# after probing (about a second).  Sets RESPONDER_PID.
start_responder() {
    local name=$1 log=$2
    shift 2
    java -cp "$JAR" edu.msudenver.cs.jdnss.JDNSSmDNS --hostname="$name" \
        ${INTERFACE_ARG[@]+"${INTERFACE_ARG[@]}"} "$@" > "$log" 2>&1 &
    RESPONDER_PID=$!
    PIDS+=("$RESPONDER_PID")
    for _ in $(seq 1 50); do
        if grep -q " is ours" "$log" || ! kill -0 "$RESPONDER_PID" 2>/dev/null; then
            break
        fi
        sleep 0.2
    done
    # The service's " is ours" follows the host's at once.
    sleep 0.2
    cat "$log"
}

# check NAME ANSWER_FILE: passes if the answer gives one of the IPv4
# addresses JDNSSmDNS said it has.
check() {
    for address in $OUR_ADDRESSES; do
        if grep -q "$HOST.local.*[[:space:]]$address\([[:space:]]\|$\)" "$2"; then
            echo "PASS: $1: $HOST.local resolved to $address"
            return
        fi
    done
    fail "$1: $HOST.local didn't resolve to our address:"
    cat "$2" >&2
}

start_responder "$HOST" "$SCRATCH/mdns.log" --serviceType=_http._tcp \
    --servicePort="$SERVICE_PORT" --serviceName="$INSTANCE" --serviceText=path=/
if ! grep -q "$HOST.local is ours" "$SCRATCH/mdns.log"; then
    echo "FAIL: JDNSSmDNS didn't claim $HOST.local" >&2
    exit 1
fi
OUR_ADDRESSES=$(grep -o '/[0-9]*\.[0-9]*\.[0-9]*\.[0-9]*' "$SCRATCH/mdns.log" | tr -d /)

# 1. Through the system's mDNS software.  dns-sd -G never exits by itself:
# it keeps watching, and is used for check 3 before being stopped.
WATCH_PID=""
if command -v dns-sd > /dev/null; then
    dns-sd -G v4 "$HOST.local" > "$SCRATCH/system" 2>&1 &
    WATCH_PID=$!
    PIDS+=("$WATCH_PID")
    sleep 2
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

    # FF02::FB is on every link, so dig must be told which: by the
    # interface's number, as in ff02::fb%13.
    IFACE=$(sed -n 's/.* on \([^ ]*\) over .*/\1/p' "$SCRATCH/mdns.log")
    if ! grep -q "over .*IPv6" "$SCRATCH/mdns.log"; then
        echo "SKIP: dig over IPv6: JDNSSmDNS isn't on IPv6 here"
    elif ! command -v python3 > /dev/null; then
        echo "SKIP: dig over IPv6: needs python3"
    else
        INDEX=$(python3 -I -c 'import socket, sys; print(socket.if_nametoindex(sys.argv[1]))' \
            "$IFACE")
        dig +time=3 +tries=1 -6 "@ff02::fb%$INDEX" -p 5353 "$HOST.local" AAAA \
            > "$SCRATCH/dig6" 2>&1
        if grep -q "^$HOST.local.*AAAA" "$SCRATCH/dig6"; then
            echo "PASS: dig over IPv6: $HOST.local has an AAAA record"
        else
            fail "dig over IPv6: no AAAA record for $HOST.local:"
            cat "$SCRATCH/dig6" >&2
        fi
    fi
else
    echo "SKIP: dig is not installed"
fi

# 3. The service, through the system's mDNS software: browse for
# _http._tcp, then look our instance up.  The browse keeps watching, for
# check 5.
BROWSE_PID=""
if command -v dns-sd > /dev/null; then
    dns-sd -B _http._tcp local. > "$SCRATCH/browse" 2>&1 &
    BROWSE_PID=$!
    PIDS+=("$BROWSE_PID")
    dns-sd -L "$INSTANCE" _http._tcp local. > "$SCRATCH/lookup" 2>&1 &
    PIDS+=("$!")
    sleep 2
    if grep -q "Add.*_http._tcp.*$INSTANCE" "$SCRATCH/browse" \
            && grep -q "reached at $HOST.local.:$SERVICE_PORT" "$SCRATCH/lookup"; then
        echo "PASS: dns-sd: found \"$INSTANCE\" at $HOST.local:$SERVICE_PORT"
    else
        fail "dns-sd: didn't find \"$INSTANCE\" at $HOST.local:$SERVICE_PORT:"
        cat "$SCRATCH/browse" "$SCRATCH/lookup" >&2
    fi
elif command -v avahi-browse > /dev/null; then
    # -p prints one line per service, fields split by ";", with the
    # instance's space as \032.
    timeout 5 avahi-browse -t -r -p _http._tcp > "$SCRATCH/browse" 2>&1
    if grep -q "^=;.*;$HOST.local;.*;$SERVICE_PORT;" "$SCRATCH/browse"; then
        echo "PASS: avahi-browse: found our service at $HOST.local:$SERVICE_PORT"
    else
        fail "avahi-browse: didn't find our service at $HOST.local:$SERVICE_PORT:"
        cat "$SCRATCH/browse" >&2
    fi
else
    echo "SKIP: service: neither dns-sd nor avahi-browse is installed"
fi

# 4. The service's SRV record, through dig.  The browse pointer
# (_http._tcp.local PTR) is shared, so every web server on the network
# answers it, and dig shows only the first reply; the SRV is ours alone.
if command -v dig > /dev/null; then
    DIG_NAME="${INSTANCE// /\\032}._http._tcp.local"
    dig +time=3 +tries=1 @224.0.0.251 -p 5353 "$DIG_NAME" SRV > "$SCRATCH/dig-srv" 2>&1
    if grep -q "SRV.*0 0 $SERVICE_PORT $HOST.local." "$SCRATCH/dig-srv"; then
        echo "PASS: dig: $DIG_NAME SRV gives $HOST.local:$SERVICE_PORT"
    else
        fail "dig: $DIG_NAME SRV didn't give $HOST.local:$SERVICE_PORT:"
        cat "$SCRATCH/dig-srv" >&2
    fi
else
    echo "SKIP: dig is not installed"
fi

# 5. Goodbye (RFC 6762 section 10.1): dns-sd reports the name and the
# service removed ("Rmv") as soon as JDNSSmDNS stops, not minutes later.
# A cache keeps a record for one second after its goodbye, so we wait 3.
# TERM, not INT: a script starts its background jobs with SIGINT ignored.
# Both run the shutdown hook that sends the goodbye.
kill -TERM "$RESPONDER_PID"
wait "$RESPONDER_PID" 2>/dev/null
if [ -n "$WATCH_PID" ]; then
    sleep 3
    kill "$WATCH_PID" ${BROWSE_PID:+"$BROWSE_PID"} 2>/dev/null
    wait "$WATCH_PID" ${BROWSE_PID:+"$BROWSE_PID"} 2>/dev/null
    if grep -q "Rmv.*$HOST.local" "$SCRATCH/system"; then
        echo "PASS: goodbye: $HOST.local was forgotten when JDNSSmDNS stopped"
    else
        fail "goodbye: $HOST.local wasn't forgotten when JDNSSmDNS stopped:"
        cat "$SCRATCH/system" >&2
    fi
    if grep -q "Rmv.*_http._tcp.*$INSTANCE" "$SCRATCH/browse"; then
        echo "PASS: goodbye: \"$INSTANCE\" was forgotten when JDNSSmDNS stopped"
    else
        fail "goodbye: \"$INSTANCE\" wasn't forgotten when JDNSSmDNS stopped:"
        cat "$SCRATCH/browse" >&2
    fi
else
    echo "SKIP: goodbye: needs dns-sd"
fi

# 6. Conflict (RFC 6762 sections 8.1 and 9): another host already owns
# the name, so JDNSSmDNS must take the next one.
if command -v python3 > /dev/null; then
    TAKEN="$HOST-taken"
    python3 -I scripts/mdns-defender.py "$TAKEN.local" 10.99.99.99 \
        > "$SCRATCH/defender" 2>&1 &
    PIDS+=("$!")
    sleep 0.5
    start_responder "$TAKEN" "$SCRATCH/conflict.log"
    if grep -q "$TAKEN-2.local is ours" "$SCRATCH/conflict.log"; then
        echo "PASS: conflict: $TAKEN.local was in use, so $TAKEN-2.local was claimed"
    else
        fail "conflict: JDNSSmDNS didn't move on to $TAKEN-2.local"
        cat "$SCRATCH/defender" >&2
    fi
else
    echo "SKIP: conflict: needs python3"
fi

if [ "$FAILURES" -ne 0 ]; then
    exit 1
fi
