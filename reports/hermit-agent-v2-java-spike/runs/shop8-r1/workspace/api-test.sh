#!/usr/bin/env bash
# api-test.sh — start the shop server on a fresh database, exercise every
# endpoint with curl (happy paths and the 400/401/403/404/409 error cases,
# as both admin and clerk), stop the server, and fail on any mismatch.
#
# Usage: api-test.sh [JAR] [PORT]
#   JAR   jar to run (default: <script dir>/dist/shop.jar)
#   PORT  port to listen on (default: 8090)
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="${1:-$SCRIPT_DIR/dist/shop.jar}"
PORT="${2:-8090}"
BASE="http://localhost:$PORT"

TMP="$(mktemp -d)"
DB="$TMP/shop.db"
LOG="$TMP/server.log"
PID=""
FAILS=0
BODY=""
CODE=""

cleanup() {
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then kill "$PID" 2>/dev/null; fi
  rm -rf "$TMP"
}
trap cleanup EXIT

fail() { echo "  FAIL: $1"; FAILS=$((FAILS+1)); }

# req METHOD PATH [JSON] [TOKEN]  -> sets CODE and BODY
req() {
  local method="$1" path="$2" json="${3-}" token="${4-}"
  local args=(-s -o "$TMP/body" -w '%{http_code}' --max-time 15 -X "$method" "$BASE$path")
  [ -n "$json" ]  && args+=(-H 'Content-Type: application/json' -d "$json")
  [ -n "$token" ] && args+=(-H "Authorization: Bearer $token")
  CODE="$(curl "${args[@]}")" || CODE="000"
  BODY="$(cat "$TMP/body" 2>/dev/null)"
}

# check EXPECTED_STATUS LABEL [EXPECTED_SUBSTRING]
check() {
  local exp="$1" label="$2" sub="${3-}"
  if [ "$CODE" != "$exp" ]; then
    fail "$label: expected HTTP $exp got $CODE (body: $BODY)"
    return
  fi
  if [ -n "$sub" ] && ! grep -qF "$sub" <<<"$BODY"; then
    fail "$label: expected body to contain '$sub' (body: $BODY)"
  fi
}

# jq FIELD  -> prints .FIELD from BODY
jqf() { jq -r "$1" <<<"$BODY" 2>/dev/null; }

echo "==> Starting server (jar: $JAR, port: $PORT, fresh db)"
if [ ! -f "$JAR" ]; then echo "jar not found: $JAR" >&2; exit 2; fi
export PORT DB_FILE="$DB"
nohup java -jar "$JAR" >"$LOG" 2>&1 &
PID=$!

# wait for readiness (up to 60s): unauthenticated call must answer 401
ready=0
for i in $(seq 1 60); do
  code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "$BASE/api/products" 2>/dev/null)"
  if [ "$code" = "401" ]; then ready=1; break; fi
  if ! kill -0 "$PID" 2>/dev/null; then
    echo "server died early:"; cat "$LOG"; exit 2
  fi
  sleep 1
done
if [ "$ready" != "1" ]; then echo "server did not become ready"; cat "$LOG"; exit 2; fi
echo "==> Server ready"

# ---------- auth ----------
echo "-- auth"
req POST /api/login '{"username":"admin","password":"admin"}'
check 200 "login admin" '"token"'
ADMIN_TOKEN="$(jqf .token)"

req POST /api/login '{"username":"admin","password":"wrong"}'
check 400 "login bad password"

req POST /api/login '{"username":"nobody","password":"x"}'
check 400 "login unknown user"

req GET /api/products
check 401 "no token -> 401"

req POST /api/logout "" "$ADMIN_TOKEN"
check 200 "logout" '"ok"'

req GET /api/products "" "$ADMIN_TOKEN"
check 401 "token invalid after logout"

req POST /api/login '{"username":"admin","password":"admin"}'
check 200 "re-login admin"
ADMIN_TOKEN="$(jqf .token)"

# ---------- products (admin) ----------
echo "-- products (admin)"
req POST /api/products '{"sku":"SKU1","name":"Widget","priceCents":1000,"stock":10,"reorderLevel":2}' "$ADMIN_TOKEN"
check 201 "create SKU1" '"Widget"'
P1="$(jqf .id)"

req POST /api/products '{"sku":"SKU2","name":"Gadget","priceCents":2000,"stock":5,"reorderLevel":3}' "$ADMIN_TOKEN"
check 201 "create SKU2" '"Gadget"'
P2="$(jqf .id)"

req POST /api/products '{"sku":"SKU3","name":"Gizmo","priceCents":500,"stock":1,"reorderLevel":5}' "$ADMIN_TOKEN"
check 201 "create SKU3 (low stock)" '"Gizmo"'
P3="$(jqf .id)"

req POST /api/products '{"sku":"SKU1","name":"Dup","priceCents":1,"stock":1}' "$ADMIN_TOKEN"
check 409 "duplicate sku"

req POST /api/products '{"name":"NoSku","priceCents":1,"stock":1}' "$ADMIN_TOKEN"
check 400 "create missing sku"

req POST /api/products '{"sku":"X","name":"Y","priceCents":0,"stock":1}' "$ADMIN_TOKEN"
check 400 "create price not above 0"

req GET /api/products "" "$ADMIN_TOKEN"
check 200 "list products" '"SKU1"'

req GET "/api/products?q=widget" "" "$ADMIN_TOKEN"
check 200 "search q=widget" '"Widget"'

req GET "/api/products?lowStock=true" "" "$ADMIN_TOKEN"
check 200 "low stock list" '"Gizmo"'

req GET "/api/products?sort=name" "" "$ADMIN_TOKEN"
check 200 "sort=name"
req GET "/api/products?sort=sku" "" "$ADMIN_TOKEN"
check 200 "sort=sku"
req GET "/api/products?sort=stock" "" "$ADMIN_TOKEN"
check 200 "sort=stock"
req GET "/api/products?sort=bogus" "" "$ADMIN_TOKEN"
check 400 "sort=bogus"

req GET "/api/products?limit=1&offset=0" "" "$ADMIN_TOKEN"
check 200 "paging limit/offset" '"total"'
req GET "/api/products?limit=abc" "" "$ADMIN_TOKEN"
check 400 "limit=abc"

req GET "/api/products/$P1" "" "$ADMIN_TOKEN"
check 200 "get product" '"SKU1"'
req GET /api/products/999999 "" "$ADMIN_TOKEN"
check 404 "get missing product"
req GET /api/products/abc "" "$ADMIN_TOKEN"
check 400 "get non-numeric id"

req PUT "/api/products/$P1" '{"sku":"SKU1","name":"Widget Pro","priceCents":1500,"reorderLevel":2}' "$ADMIN_TOKEN"
check 200 "update product" '"Widget Pro"'
req PUT "/api/products/$P1" '{"sku":"SKU2","name":"Widget Pro","priceCents":1500}' "$ADMIN_TOKEN"
check 409 "update to taken sku"

req POST "/api/products/$P3/adjust" '{"change":-2,"reason":"overdraft"}' "$ADMIN_TOKEN"
check 409 "adjust below zero"
req POST "/api/products/$P3/adjust" '{"reason":"no change field"}' "$ADMIN_TOKEN"
check 400 "adjust missing change"
req POST "/api/products/$P3/adjust" '{"change":-1,"reason":"write off"}' "$ADMIN_TOKEN"
check 200 "adjust -1" '"stock":0'

req GET "/api/products/$P3/movements" "" "$ADMIN_TOKEN"
check 200 "movements" '"initial stock"'

req GET /api/products/export.csv "" "$ADMIN_TOKEN"
check 200 "export csv" "sku,name,price"

req POST /api/products/import 'sku,name,price,stock,reorder_level
NEW1,New One,700,4,1
NEW2,New Two,800,9,0' "$ADMIN_TOKEN"
check 200 "import csv (2 new)" '"imported":2'

req POST /api/products/import 'sku,name,price,stock
BAD,Row Two,notanumber,1' "$ADMIN_TOKEN"
check 400 "import invalid row" "row 2"

req POST /api/products/import 'foo,bar,baz' "$ADMIN_TOKEN"
check 400 "import bad header" "header"

# ---------- clerk gets 403 on admin product ops ----------
echo "-- clerk 403 (products)"
req POST /api/users '{"username":"clerk","password":"clerk","role":"clerk"}' "$ADMIN_TOKEN"
check 201 "create clerk user"
req POST /api/login '{"username":"clerk","password":"clerk"}'
check 200 "login clerk"
CLERK_TOKEN="$(jqf .token)"

req POST /api/products '{"sku":"CC","name":"Clerk","priceCents":1,"stock":1}' "$CLERK_TOKEN"
check 403 "clerk create product"
req PUT "/api/products/$P1" '{"sku":"SKU1","name":"Hax"}' "$CLERK_TOKEN"
check 403 "clerk update product"
req POST "/api/products/$P1/adjust" '{"change":1,"reason":"x"}' "$CLERK_TOKEN"
check 403 "clerk adjust"
req GET /api/products/export.csv "" "$CLERK_TOKEN"
check 403 "clerk export"
req POST /api/products/import 'sku,name,price
CC,C,1' "$CLERK_TOKEN"
check 403 "clerk import"
req GET /api/users "" "$CLERK_TOKEN"
check 403 "clerk list users"
req POST /api/users '{"username":"z","password":"z","role":"clerk"}' "$CLERK_TOKEN"
check 403 "clerk create user"

# ---------- orders ----------
echo "-- orders"
req POST /api/orders '{"customerName":"Alice"}' "$ADMIN_TOKEN"
check 201 "create order" '"draft"'
O1="$(jqf .id)"

req POST /api/orders '{}' "$ADMIN_TOKEN"
check 400 "create order missing customer"

req GET /api/orders "" "$ADMIN_TOKEN"
check 200 "list orders"
req GET "/api/orders?status=draft" "" "$ADMIN_TOKEN"
check 200 "list orders status=draft"
req GET "/api/orders?status=bogus" "" "$ADMIN_TOKEN"
check 400 "list orders bad status"

req GET "/api/orders/$O1" "" "$ADMIN_TOKEN"
check 200 "get order" '"totalCents"'
req GET /api/orders/999999 "" "$ADMIN_TOKEN"
check 404 "get missing order"

req POST "/api/orders/$O1/lines" '{"productId":'"$P1"',"quantity":2}' "$ADMIN_TOKEN"
check 201 "add line" '"quantity":2'
L1="$(jqf '.lines[0].id')"

req POST "/api/orders/$O1/lines" '{"quantity":2}' "$ADMIN_TOKEN"
check 400 "add line missing product"
req POST "/api/orders/$O1/lines" '{"productId":'"$P1"',"quantity":0}' "$ADMIN_TOKEN"
check 400 "add line qty 0"
req POST "/api/orders/$O1/lines" '{"productId":'"$P1"',"quantity":1,"unitPriceCents":0}' "$ADMIN_TOKEN"
check 400 "add line price 0"

req PUT "/api/orders/$O1/lines/$L1" '{"quantity":3}' "$ADMIN_TOKEN"
check 200 "change line qty" '"quantity":3'
req PUT "/api/orders/$O1/lines/$L1" '{}' "$ADMIN_TOKEN"
check 400 "change line empty"
req PUT "/api/orders/$O1/lines/999999" '{"quantity":1}' "$ADMIN_TOKEN"
check 404 "change missing line"

req DELETE "/api/orders/$O1/lines/999999" "" "$ADMIN_TOKEN"
check 404 "remove missing line"

# empty order can't be placed
req POST /api/orders '{"customerName":"Empty"}' "$ADMIN_TOKEN"
OEMPTY="$(jqf .id)"
req POST "/api/orders/$OEMPTY/place" "" "$ADMIN_TOKEN"
check 409 "place empty order"

# place O1 (stock 10 -> 7)
req POST "/api/orders/$O1/place" "" "$ADMIN_TOKEN"
check 200 "place order" '"placed"'
req GET "/api/products/$P1" "" "$ADMIN_TOKEN"
check 200 "stock taken" '"stock":7'

req POST "/api/orders/$O1/place" "" "$ADMIN_TOKEN"
check 409 "place already placed"
req POST "/api/orders/$O1/lines" '{"productId":'"$P1"',"quantity":1}' "$ADMIN_TOKEN"
check 409 "add line to placed order"

# ship
req POST "/api/orders/$O1/ship" "" "$ADMIN_TOKEN"
check 200 "ship order" '"shipped"'
req POST "/api/orders/$O1/ship" "" "$ADMIN_TOKEN"
check 409 "ship already shipped"

# delete shipped order not allowed; draft only
req DELETE "/api/orders/$O1" "" "$ADMIN_TOKEN"
check 409 "delete shipped order"

# cancel a shipped order not allowed
req POST "/api/orders/$O1/cancel" "" "$ADMIN_TOKEN"
check 409 "cancel shipped order"

# insufficient stock: P3 stock is 0 now
req POST /api/orders '{"customerName":"Bob"}' "$ADMIN_TOKEN"
O2="$(jqf .id)"
req POST "/api/orders/$O2/lines" '{"productId":'"$P3"',"quantity":5}' "$ADMIN_TOKEN"
check 201 "add line for low-stock product"
req POST "/api/orders/$O2/place" "" "$ADMIN_TOKEN"
check 409 "place insufficient stock" "not enough stock for SKU3"
req GET "/api/orders/$O2" "" "$ADMIN_TOKEN"
check 200 "order still draft after failed place" '"draft"'
req GET "/api/products/$P3" "" "$ADMIN_TOKEN"
check 200 "stock unchanged after failed place" '"stock":0'

# cancel a draft order
req POST "/api/orders/$O2/cancel" "" "$ADMIN_TOKEN"
check 200 "cancel draft order" '"cancelled"'

# delete a draft order
req POST /api/orders '{"customerName":"Temp"}' "$ADMIN_TOKEN"
OTEMP="$(jqf .id)"
req DELETE "/api/orders/$OTEMP" "" "$ADMIN_TOKEN"
check 200 "delete draft order"

# ---------- product delete rules ----------
echo "-- product delete rules"
req DELETE "/api/products/$P1" "" "$ADMIN_TOKEN"
check 409 "delete product used in order"
req DELETE "/api/products/$P2" "" "$ADMIN_TOKEN"
check 200 "delete unused product"

# ---------- users (admin) ----------
echo "-- users (admin)"
req GET /api/users "" "$ADMIN_TOKEN"
check 200 "list users" '"admin"'

req POST /api/users '{"username":"clerk2","password":"pass","role":"clerk"}' "$ADMIN_TOKEN"
check 201 "create user clerk2"
U2="$(jqf .id)"
req POST /api/users '{"username":"clerk2","password":"pass","role":"clerk"}' "$ADMIN_TOKEN"
check 409 "duplicate username"
req POST /api/users '{"username":"x","role":"clerk"}' "$ADMIN_TOKEN"
check 400 "create user missing password"

req PUT "/api/users/$U2" '{"role":"admin"}' "$ADMIN_TOKEN"
check 200 "change role to admin" '"admin"'
req PUT "/api/users/$U2" '{}' "$ADMIN_TOKEN"
check 400 "change role missing"
req DELETE "/api/users/$U2" "" "$ADMIN_TOKEN"
check 200 "delete user"

# never the last admin
req GET /api/users "" "$ADMIN_TOKEN"
ADMIN_ID="$(jqf '.items[0].id')"
req PUT "/api/users/$ADMIN_ID" '{"role":"clerk"}' "$ADMIN_TOKEN"
check 409 "demote last admin"
req DELETE "/api/users/$ADMIN_ID" "" "$ADMIN_TOKEN"
check 409 "delete last admin"

# ---------- report ----------
echo "-- report"
req GET /api/reports/summary "" "$ADMIN_TOKEN"
check 200 "summary" '"revenue_shipped_cents"'
# O1 shipped: 3 x 1500 = 4500
check 200 "summary revenue" '"revenue_shipped_cents":4500'

# ---------- static frontend ----------
echo "-- frontend"
req GET /index.html
check 200 "index.html served"
req GET /vue.global.prod.js
check 200 "vue served"

# ---------- finish ----------
echo
if [ "$FAILS" -eq 0 ]; then
  echo "==> ALL TESTS PASSED"
else
  echo "==> $FAILS TEST(S) FAILED"
fi
exit "$FAILS"
