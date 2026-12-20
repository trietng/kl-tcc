#!/usr/bin/env bash
set -euo pipefail

BASE_URL="${BASE_URL:-http://localhost:8080/api/v1}"
BASE_URL="${BASE_URL%/}"

for cmd in curl jq date; do
  if ! command -v "$cmd" >/dev/null 2>&1; then
    echo "ERROR: Required command '$cmd' is not installed." >&2
    exit 1
  fi
done

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

RESP_HEADERS=""
RESP_BODY=""
RESP_STATUS=""

call_api() {
  local method="$1"
  local url="$2"
  shift 2

  RESP_HEADERS="$TMP_DIR/headers.txt"
  RESP_BODY="$TMP_DIR/body.json"
  : >"$RESP_HEADERS"
  : >"$RESP_BODY"

  RESP_STATUS="$(curl -sS -X "$method" \
    -H "Content-Type: application/json" \
    -D "$RESP_HEADERS" \
    -o "$RESP_BODY" \
    -w "%{http_code}" \
    "$@" \
    "$url")"
}

get_etag() {
  grep -i '^etag:' "$RESP_HEADERS" | tail -n 1 | sed -E 's/^[Ee][Tt][Aa][Gg]:[[:space:]]*//; s/\r$//'
}

assert_status() {
  local expected="$1"
  local step="$2"
  if [[ "$RESP_STATUS" != "$expected" ]]; then
    echo "[$step] ERROR: Expected HTTP $expected, got HTTP $RESP_STATUS" >&2
    cat "$RESP_BODY" >&2 || true
    echo >&2
    exit 1
  fi
}

next_weekday() {
  local offset=1
  local dow date_str
  while true; do
    if date -d "+${offset} day" "+%u" >/dev/null 2>&1; then
      dow="$(date -d "+${offset} day" "+%u")"
      date_str="$(date -d "+${offset} day" "+%Y-%m-%d")"
    else
      dow="$(date -v+"${offset}"d "+%u")"
      date_str="$(date -v+"${offset}"d "+%Y-%m-%d")"
    fi
    if [[ "$dow" -le 5 ]]; then
      echo "$date_str"
      return
    fi
    offset=$((offset + 1))
  done
}

RUN_SUFFIX="$(date "+%H%M%S")"

echo "=== Unified Service Scheduler Demo Harness ($BASE_URL) ==="

# Step 1: List dealerships
echo
echo "[Step 1] GET /dealerships"
call_api "GET" "$BASE_URL/dealerships"
echo "HTTP $RESP_STATUS"
assert_status "200" "Step 1"
MAN_NORTH_ID="$(jq -r '.[] | select(.code == "MAN-NORTH") | .id' "$RESP_BODY" | head -n 1)"
if [[ -z "$MAN_NORTH_ID" ]]; then
  echo "[Step 1] ERROR: Dealership MAN-NORTH not found." >&2
  exit 1
fi
echo "Selected dealership: MAN-NORTH (id=$MAN_NORTH_ID)"

# Step 2: List service types
echo
echo "[Step 2] GET /service-types"
call_api "GET" "$BASE_URL/service-types"
echo "HTTP $RESP_STATUS"
assert_status "200" "Step 2"
EV_SERVICE_ID="$(jq -r '.[] | select(.code == "EV_BATTERY_DIAG") | .id' "$RESP_BODY" | head -n 1)"
if [[ -z "$EV_SERVICE_ID" ]]; then
  echo "[Step 2] ERROR: Service type EV_BATTERY_DIAG not found." >&2
  exit 1
fi
echo "Selected service type: EV_BATTERY_DIAG (id=$EV_SERVICE_ID)"

# Step 3: Check availability for tomorrow (next weekday)
TARGET_DATE="$(next_weekday)"
echo
echo "[Step 3] GET /dealerships/$MAN_NORTH_ID/availability?serviceTypeId=$EV_SERVICE_ID&date=$TARGET_DATE"
call_api "GET" "$BASE_URL/dealerships/$MAN_NORTH_ID/availability?serviceTypeId=$EV_SERVICE_ID&date=$TARGET_DATE"
echo "HTTP $RESP_STATUS"
assert_status "200" "Step 3"
START_TIME="$(jq -r '[.slots[] | select(.bookable == true)][0].startTime // empty' "$RESP_BODY")"
END_TIME="$(jq -r '[.slots[] | select(.bookable == true)][0].endTime // empty' "$RESP_BODY")"
if [[ -z "$START_TIME" ]]; then
  echo "[Step 3] ERROR: No bookable slot available for MAN-NORTH EV_BATTERY_DIAG on $TARGET_DATE." >&2
  exit 1
fi
echo "Selected slot: startTime=$START_TIME, endTime=$END_TIME"

# Step 4: Book EV diagnostics appointment at MAN-NORTH with Idempotency-Key
IDEMPOTENCY_KEY_1="demo-ev-1-$RUN_SUFFIX"
VIN_1="1HGCM82633A${RUN_SUFFIX}"
PAYLOAD_1="$(jq -n \
  --argjson dealershipId "$MAN_NORTH_ID" \
  --argjson serviceTypeId "$EV_SERVICE_ID" \
  --arg startTime "$START_TIME" \
  --arg email "demo.one.${RUN_SUFFIX}@example.com" \
  --arg vin "$VIN_1" \
  '{
    dealershipId: $dealershipId,
    serviceTypeId: $serviceTypeId,
    startTime: $startTime,
    customer: {
      fullName: "Demo Driver One",
      email: $email,
      phone: "+442079460901"
    },
    vehicle: {
      vin: $vin,
      make: "Polestar",
      model: "2",
      modelYear: 2025
    }
  }')"

echo
echo "[Step 4] POST /appointments (Idempotency-Key: $IDEMPOTENCY_KEY_1)"
call_api "POST" "$BASE_URL/appointments" \
  -H "Idempotency-Key: $IDEMPOTENCY_KEY_1" \
  -H "X-Request-ID: demo-step-4-$RUN_SUFFIX" \
  -d "$PAYLOAD_1"
ETAG="$(get_etag)"
echo "HTTP $RESP_STATUS | ETag: $ETAG"
assert_status "201" "Step 4"
APPOINTMENT_ID="$(jq -r '.id' "$RESP_BODY")"
if [[ -z "$ETAG" ]]; then
  echo "[Step 4] ERROR: Missing ETag header on created appointment." >&2
  exit 1
fi
echo "Booked appointment id=$APPOINTMENT_ID, status=$(jq -r '.status' "$RESP_BODY"), bay=$(jq -r '.bayNumber' "$RESP_BODY"), tech=$(jq -r '.technicianName' "$RESP_BODY")"

# Step 5: Replay the same Idempotency-Key
echo
echo "[Step 5] POST /appointments replay (Idempotency-Key: $IDEMPOTENCY_KEY_1)"
call_api "POST" "$BASE_URL/appointments" \
  -H "Idempotency-Key: $IDEMPOTENCY_KEY_1" \
  -H "X-Request-ID: demo-step-5-$RUN_SUFFIX" \
  -d "$PAYLOAD_1"
echo "HTTP $RESP_STATUS | ETag: $(get_etag)"
if [[ "$RESP_STATUS" != "201" && "$RESP_STATUS" != "200" ]]; then
  echo "[Step 5] ERROR: Expected HTTP 201 (or 200), got HTTP $RESP_STATUS" >&2
  cat "$RESP_BODY" >&2 || true
  echo >&2
  exit 1
fi
REPLAY_ID="$(jq -r '.id' "$RESP_BODY")"
if [[ "$REPLAY_ID" != "$APPOINTMENT_ID" ]]; then
  echo "[Step 5] ERROR: Idempotent replay returned different id: expected $APPOINTMENT_ID, got $REPLAY_ID" >&2
  exit 1
fi
echo "Verified idempotent replay returned identical appointment id=$REPLAY_ID"

# Step 6: Attempt booking a second distinct vehicle at the same slot (expect 409 Conflict)
IDEMPOTENCY_KEY_2="demo-ev-2-$RUN_SUFFIX"
VIN_2="2HGFA16586H${RUN_SUFFIX}"
PAYLOAD_2="$(jq -n \
  --argjson dealershipId "$MAN_NORTH_ID" \
  --argjson serviceTypeId "$EV_SERVICE_ID" \
  --arg startTime "$START_TIME" \
  --arg email "demo.two.${RUN_SUFFIX}@example.com" \
  --arg vin "$VIN_2" \
  '{
    dealershipId: $dealershipId,
    serviceTypeId: $serviceTypeId,
    startTime: $startTime,
    customer: {
      fullName: "Demo Driver Two",
      email: $email,
      phone: "+442079460902"
    },
    vehicle: {
      vin: $vin,
      make: "Tesla",
      model: "Model Y",
      modelYear: 2025
    }
  }')"

echo
echo "[Step 6] POST /appointments second vehicle same slot (expect 409 Conflict)"
call_api "POST" "$BASE_URL/appointments" \
  -H "Idempotency-Key: $IDEMPOTENCY_KEY_2" \
  -H "X-Request-ID: demo-step-6-$RUN_SUFFIX" \
  -d "$PAYLOAD_2"
echo "HTTP $RESP_STATUS"
assert_status "409" "Step 6"
echo "RFC 9457 ProblemDetail: title='$(jq -r '.title // ""' "$RESP_BODY")', errorCode='$(jq -r '.errorCode // ""' "$RESP_BODY")', detail='$(jq -r '.detail // ""' "$RESP_BODY")'"

# Step 7: Cancel using If-Match ETag
echo
echo "[Step 7] POST /appointments/$APPOINTMENT_ID/cancel (If-Match: $ETAG)"
call_api "POST" "$BASE_URL/appointments/$APPOINTMENT_ID/cancel" \
  -H "If-Match: $ETAG" \
  -H "X-Request-ID: demo-step-7-$RUN_SUFFIX"
echo "HTTP $RESP_STATUS | ETag: $(get_etag)"
assert_status "200" "Step 7"
echo "Cancelled appointment id=$(jq -r '.id' "$RESP_BODY"), status=$(jq -r '.status' "$RESP_BODY"), version=$(jq -r '.version' "$RESP_BODY")"

# Step 8: Re-book the freed slot
IDEMPOTENCY_KEY_3="demo-ev-3-$RUN_SUFFIX"
echo
echo "[Step 8] POST /appointments re-book freed slot (Idempotency-Key: $IDEMPOTENCY_KEY_3)"
call_api "POST" "$BASE_URL/appointments" \
  -H "Idempotency-Key: $IDEMPOTENCY_KEY_3" \
  -H "X-Request-ID: demo-step-8-$RUN_SUFFIX" \
  -d "$PAYLOAD_2"
echo "HTTP $RESP_STATUS | ETag: $(get_etag)"
assert_status "201" "Step 8"
echo "Re-booked freed slot: appointment id=$(jq -r '.id' "$RESP_BODY"), status=$(jq -r '.status' "$RESP_BODY"), bay=$(jq -r '.bayNumber' "$RESP_BODY"), tech=$(jq -r '.technicianName' "$RESP_BODY")"

echo
echo "=== All 8 demo steps completed successfully! ==="
