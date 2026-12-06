#!/usr/bin/env bash
#
# Compliance tests: start the real JDNSS and check it with genreport, ISC's
# DNS Compliance Testing tool (https://gitlab.isc.org/isc-projects/DNS-Compliance-Testing).
# genreport sends a fixed set of probes (EDNS versions, unknown flags and
# options, DO, cookies, TCP, odd opcodes, many query types) and grades
# each reply against the RFCs.  Unlike scripts/system-test.sh, the
# expectations are ISC's, not ours.
#
# Usage:
#   mvn -B package -DskipTests        # build the jar first
#   GENREPORT=/path/to/genreport scripts/compliance-test.sh
#
# GENREPORT defaults to genreport on the PATH.  To build it:
#   git clone https://gitlab.isc.org/isc-projects/DNS-Compliance-Testing.git
#   cd DNS-Compliance-Testing && autoreconf -fi && ./configure && make
# (needs autoconf, automake, pkg-config and OpenSSL's headers; on Linux,
# use ./configure LIBS=-lresolv; on macOS with Homebrew, use
# ./configure --with-openssl=/opt/homebrew/opt/openssl@3).
#
# The port can be changed with COMPLIANCE_PORT.  Exit status: 0 if every
# genreport test passed, 1 otherwise.

set -u
cd "$(dirname "$0")/.." || exit 1

PORT=${COMPLIANCE_PORT:-15311}
GENREPORT=${GENREPORT:-genreport}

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
if ! command -v "$GENREPORT" >/dev/null; then
    echo "genreport not found: set GENREPORT (see the comment at the top of $0)." >&2
    exit 1
fi
if ! command -v dig >/dev/null; then
    echo "dig is not installed (on Debian/Ubuntu: apt-get install dnsutils)." >&2
    exit 1
fi

LOG=$(mktemp "${TMPDIR:-/tmp}/jdnss-compliance.XXXXXX")
SERVER_PID=""

# shellcheck disable=SC2329  # called by the trap below
stop_server() {
    if [ -n "$SERVER_PID" ]; then
        kill "$SERVER_PID" 2>/dev/null
        wait "$SERVER_PID" 2>/dev/null
    fi
}
trap stop_server EXIT

java -jar "$JAR" --IPaddresses="UDP@127.0.0.1@$PORT" --IPaddresses="TCP@127.0.0.1@$PORT" \
    test.com >"$LOG" 2>&1 &
SERVER_PID=$!

# The JVM takes a moment to start and JDNSS has no "ready" signal, so ask
# until it answers.  Bounded, so a server that never starts fails the run.
started=0
for _ in $(seq 1 50); do
    if dig @127.0.0.1 -p "$PORT" +time=1 +tries=1 test.com 2>&1 | grep -q "status:"; then
        started=1
        break
    fi
    sleep 0.2
done
if [ $started -eq 0 ]; then
    echo "JDNSS did not start on port $PORT; its log:" >&2
    cat "$LOG" >&2
    exit 1
fi

# genreport reads "zone server-name address" lines.  The server name is
# only a label in the report.
TARGET="test.com ns.test.com 127.0.0.1"
FAILED=0

# run_tests NAME genreport-options...: run one group of tests and report
# every result.  genreport always exits 0, so read its report instead: a
# test passed when its result starts with "ok" (for example "ok,cookie").
run_tests() {
    local name=$1
    shift
    local report
    report=$(echo "$TARGET" | "$GENREPORT" "$@" -P "$PORT")
    if [ -z "$report" ]; then
        # Not even the server's label: genreport itself failed.
        echo "$name: FAIL, genreport printed nothing"
        FAILED=$((FAILED + 1))
        return
    fi
    if [ -z "${report#*:}" ]; then
        # With -B (bad tests only), nothing after the colon means no failures.
        echo "$name: all ok"
        return
    fi
    echo "$name: ${report#*: }"

    # Everything after "test.com. @127.0.0.1 (ns.): " is a list of
    # test=result pairs.
    local result
    for result in ${report#*: }; do
        case "${result#*=}" in
            ok*) ;;
            *)
                echo "  FAIL ${result}"
                FAILED=$((FAILED + 1))
                ;;
        esac
    done
}

# -f is the full set (which includes the EDNS tests), -c adds the common
# queries.  -t, the query-type tests, replaces those, so it's its own run;
# its list is long, so -B reports only the types that fail.
run_tests "full and common" -f -c
run_tests "query types" -t -B

if [ $FAILED -eq 0 ]; then
    echo "All genreport tests passed."
    exit 0
fi
echo "$FAILED genreport test(s) failed."
exit 1
