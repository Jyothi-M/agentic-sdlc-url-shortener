#!/usr/bin/env bash
# Smoke test against a running instance: checks readiness, creates a link, follows the redirect,
# waits for the click to be recorded, and prints the stats.
#
# Usage: scripts/smoke-test.sh [base-url]          (default: $BASE_URL or http://localhost:8080)
# Needs: bash, curl. Exits non-zero on the first failed check.
set -euo pipefail

BASE_URL="${1:-${BASE_URL:-http://localhost:8080}}"
BASE_URL="${BASE_URL%/}"
TARGET_URL="https://example.com/smoke-test?run=$(date +%s)"

step() { printf '\n==> %s\n' "$*"; }
fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }
# Extracts a top-level string or number field from a flat JSON object (enough for these responses).
json_field() { grep -o "\"$1\":\"\{0,1\}[^\",}]*" | head -n 1 | sed 's/.*:"\{0,1\}//'; }

step "Readiness: $BASE_URL/actuator/health/readiness"
readiness=$(curl -fsS "$BASE_URL/actuator/health/readiness") || fail "service not reachable or not ready"
echo "$readiness"
[[ "$readiness" == *'"UP"'* ]] || fail "readiness is not UP"

step "Create a short link for $TARGET_URL"
response=$(curl -sS -w '\n%{http_code}' -H 'Content-Type: application/json' \
    -d "{\"url\":\"$TARGET_URL\"}" "$BASE_URL/api/v1/links")
status=$(printf '%s' "$response" | tail -n 1)
body=$(printf '%s' "$response" | sed '$d')
echo "HTTP $status $body"
[[ "$status" == "201" ]] || fail "expected 201 from create, got $status"
code=$(printf '%s' "$body" | json_field shortCode)
[[ -n "$code" ]] || fail "no shortCode in create response"

step "Redirect: GET $BASE_URL/$code (not followed)"
headers=$(curl -sS -o /dev/null -D - "$BASE_URL/$code" | tr -d '\r')
echo "$headers" | grep -iE '^(HTTP/|location:|cache-control:)'
echo "$headers" | head -n 1 | grep -q ' 302' || fail "expected 302"
echo "$headers" | grep -qi "^location: $TARGET_URL\$" || fail "Location is not the long URL"
echo "$headers" | grep -qi '^cache-control: no-store' || fail "expected Cache-Control: no-store"

step "Stats: $BASE_URL/api/v1/links/$code/stats (clicks are recorded asynchronously)"
for _ in 1 2 3 4 5 6 7 8 9 10; do
    stats=$(curl -fsS "$BASE_URL/api/v1/links/$code/stats")
    total=$(printf '%s' "$stats" | json_field totalClicks)
    [[ "${total:-0}" -ge 1 ]] && break
    sleep 0.5
done
echo "$stats"
[[ "${total:-0}" -ge 1 ]] || fail "click was not recorded within 5 seconds"

printf '\nOK: smoke test passed against %s\n' "$BASE_URL"
