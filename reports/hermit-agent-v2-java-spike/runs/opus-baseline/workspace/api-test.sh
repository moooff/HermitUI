#!/usr/bin/env bash
# End-to-end API test with curl and jq.
#   ./api-test.sh                  start dist/issue-tracker.jar on a fresh database, test it, stop it
#   ./api-test.sh --jar PATH       the same with another jar
#   ./api-test.sh --url URL        test a server that is already running (it is left running)
# Exits 1 on any mismatch. Names carry a per-run suffix, so a non-empty database is fine with --url.
set -uo pipefail
cd "$(dirname "$0")"
command -v jq >/dev/null || { echo "api-test.sh needs jq" >&2; exit 2; }

JAR=dist/issue-tracker.jar URL="" PID="" TMP=$(mktemp -d)
while [ $# -gt 0 ]; do
  case $1 in
    --jar) JAR=$2; shift 2 ;;
    --url) URL=${2%/}; shift 2 ;;
    *) echo "usage: $0 [--jar PATH | --url URL]" >&2; exit 2 ;;
  esac
done

cleanup() {
  if [ -n "$PID" ]; then kill "$PID" 2>/dev/null; wait "$PID" 2>/dev/null; fi
  rm -rf "$TMP"
}
trap cleanup EXIT

if [ -z "$URL" ]; then
  [ -f "$JAR" ] || { echo "no $JAR: run ./build.sh first" >&2; exit 2; }
  PORT=$((20000 + RANDOM % 20000))
  URL=http://127.0.0.1:$PORT
  echo "starting $JAR on port $PORT with a fresh database"
  PORT=$PORT DB_PATH=$TMP/test.db java -jar "$JAR" > "$TMP/server.log" 2>&1 &
  PID=$!
fi
for _ in $(seq 1 120); do
  curl -s --max-time 2 -o /dev/null "$URL/api/projects" && break
  if [ -n "$PID" ] && ! kill -0 "$PID" 2>/dev/null; then echo "server died:"; cat "$TMP/server.log"; exit 1; fi
  sleep 0.5
done
curl -s --max-time 2 -o /dev/null "$URL/api/projects" || { echo "no server at $URL"; exit 1; }
echo "testing $URL"

PASS=0 FAIL=0 CODE="" B=$TMP/body
# req METHOD PATH [JSON]: sets CODE, the body goes to $B
req() {
  local args=(-s --max-time 10 -o "$B" -w '%{http_code}' -X "$1")
  [ $# -ge 3 ] && args+=(-H 'Content-Type: application/json' --data-binary "$3")
  CODE=$(curl "${args[@]}" "$URL$2") || CODE="curl-failed"
}
ok()   { PASS=$((PASS + 1)); echo "  ok   $1"; }
bad()  { FAIL=$((FAIL + 1)); echo "  FAIL $1"; echo "       got: HTTP $CODE $(head -c 300 "$B")"; }
# check STATUS LABEL [JQ-EXPR EXPECTED]...: the status and each jq expression's raw output must match
check() {
  local want=$1 label=$2; shift 2
  [ "$CODE" = "$want" ] || { bad "$label (want HTTP $want)"; return; }
  while [ $# -ge 2 ]; do
    local got; got=$(jq -r "$1" "$B" 2>/dev/null)
    [ "$got" = "$2" ] || { bad "$label ($1 = '$got', want '$2')"; return; }
    shift 2
  done
  ok "$label"
}
id() { jq -r .id "$B"; }

S=$RANDOM$RANDOM
echo "projects"
req GET /api/projects;                                check 200 "list projects" 'type' array
req POST /api/projects "{\"name\":\"Alpha $S\"}";     check 201 "create project" .name "Alpha $S"; P=$(id)
req POST /api/projects "{\"name\":\"Beta $S\"}";      check 201 "create a second project"; P2=$(id)
req POST /api/projects "{\"name\":\" Alpha $S \"}";   check 409 "duplicate name is 409 (after trimming)" '.error|length>0' true
req POST /api/projects '{"name":"  "}';               check 400 "blank name is 400" '.error' "name is required"
req POST /api/projects '{}';                          check 400 "missing name is 400"
req POST /api/projects '{"name": 5}';                 check 400 "non-string name is 400"
req POST /api/projects '{"name": "x"';                check 400 "malformed JSON is 400"
req POST /api/projects '[1]';                         check 400 "JSON that isn't an object is 400"
req GET /api/projects;                                check 200 "list shows both" "[.[]|select(.id==$P or .id==$P2)]|length" 2
req GET /api/projects/$P;                             check 200 "get project" .name "Alpha $S"
req GET /api/projects/999999;                         check 404 "unknown project is 404"
req GET /api/projects/abc;                            check 404 "non-numeric id is 404"
req PUT /api/projects/$P "{\"name\":\"Gamma $S\"}";   check 200 "rename project" .name "Gamma $S"
req GET /api/projects/$P;                             check 200 "rename is stored" .name "Gamma $S"
req PUT /api/projects/$P "{\"name\":\"Beta $S\"}";    check 409 "rename to a taken name is 409"
req PUT /api/projects/$P '{"name":""}';               check 400 "rename to blank is 400"
req PUT /api/projects/999999 '{"name":"x"}';          check 404 "rename unknown project is 404"
req DELETE /api/projects;                             check 405 "DELETE on the collection is 405"

echo "issues"
req POST /api/projects/$P/issues '{"title":"Login fails","description":"Only on Safari","priority":"high"}'
check 201 "create issue" .status open .priority high .projectId "$P"; I1=$(id)
req POST /api/projects/$P/issues '{"title":"Write docs"}'
check 201 "create issue: priority defaults to medium" .priority medium .description ""; I2=$(id)
req POST /api/projects/$P/issues '{"title":"Fix CSS","description":"button is 100% wide","priority":"low"}'
check 201 "create a third issue"; I3=$(id)
req POST /api/projects/$P/issues '{"description":"no title"}'; check 400 "missing title is 400" .error "title is required"
req POST /api/projects/$P/issues '{"title":"   "}';            check 400 "blank title is 400"
req POST /api/projects/$P/issues '{"title":"x","priority":"urgent"}'; check 400 "unknown priority is 400"
req POST /api/projects/999999/issues '{"title":"x"}';          check 404 "issue in an unknown project is 404"
req GET /api/issues/$I1;                                       check 200 "get issue" .title "Login fails"
req GET /api/issues/999999;                                    check 404 "unknown issue is 404"
req PATCH /api/issues/$I2 '{"description":"API and deploy","priority":"low"}'
check 200 "update only the given fields" .title "Write docs" .description "API and deploy" .priority low
req PUT /api/issues/$I2 '{"title":"Write the docs"}';          check 200 "update the title" .title "Write the docs"
req PUT /api/issues/$I2 '{"title":""}';                        check 400 "update to a blank title is 400"
req PUT /api/issues/$I2 '{"status":"done"}';                   check 400 "status can't be set by an update"
req PUT /api/issues/999999 '{"title":"x"}';                    check 404 "update unknown issue is 404"

echo "status moves"
req PATCH /api/issues/$I1/status '{"status":"done"}';          check 409 "open -> done is 409" '.error|test("open to done")' true
req GET /api/issues/$I1;                                       check 200 "a refused move changes nothing" .status open
req PATCH /api/issues/$I1/status '{"status":"open"}';          check 409 "open -> open is 409"
req PATCH /api/issues/$I1/status '{"status":"in_progress"}';   check 200 "open -> in_progress" .status in_progress
req PATCH /api/issues/$I1/status '{"status":"open"}';          check 200 "in_progress -> open" .status open
req PATCH /api/issues/$I1/status '{"status":"in_progress"}';   check 200 "open -> in_progress again" .status in_progress
req PATCH /api/issues/$I1/status '{"status":"done"}';          check 200 "in_progress -> done" .status done
req PATCH /api/issues/$I1/status '{"status":"open"}';          check 409 "done -> open is 409"
req PATCH /api/issues/$I1/status '{"status":"in_progress"}';   check 409 "done -> in_progress is 409"
req PATCH /api/issues/$I3/status '{"status":"in_progress"}';   check 200 "start a second issue" .status in_progress
req PATCH /api/issues/$I2/status '{"status":"closed"}';        check 400 "unknown status is 400"
req PATCH /api/issues/$I2/status '{}';                         check 400 "missing status is 400"
req PATCH /api/issues/999999/status '{"status":"done"}';       check 404 "move unknown issue is 404"
req GET /api/issues/$I2/status;                                check 405 "GET on /status is 405"

echo "listing, filters, paging, stats"
L=/api/projects/$P/issues
req GET "$L";                          check 200 "list all" .total 3 '.items|length' 3 '.items[0].title' "Login fails"
req GET "$L?status=open";              check 200 "?status=open" .total 1 '.items[0].id' "$I2"
req GET "$L?status=in_progress";       check 200 "?status=in_progress" .total 1 '.items[0].id' "$I3"
req GET "$L?priority=high";            check 200 "?priority=high" .total 1 '.items[0].id' "$I1"
req GET "$L?q=SAFARI";                 check 200 "?q searches the description, case-insensitive" .total 1 '.items[0].id' "$I1"
req GET "$L?q=docs";                   check 200 "?q searches the title" .total 1 '.items[0].id' "$I2"
req GET "$L?q=100%25";                 check 200 "?q treats % literally" .total 1 '.items[0].id' "$I3"
req GET "$L?q=nothing-like-this";      check 200 "?q without a match" .total 0 '.items|length' 0
req GET "$L?status=done&priority=high&q=login"; check 200 "filters combine" .total 1
req GET "$L?limit=1";                  check 200 "?limit=1" .total 3 '.items|length' 1 .limit 1
req GET "$L?limit=2&offset=2";         check 200 "?offset=2" '.items|length' 1 .offset 2
req GET "$L?offset=10";                check 200 "offset past the end is an empty page" '.items|length' 0 .total 3
req GET "$L?status=closed";            check 400 "?status unknown is 400"
req GET "$L?priority=urgent";          check 400 "?priority unknown is 400"
req GET "$L?limit=0";                  check 400 "?limit=0 is 400"
req GET "$L?limit=abc";                check 400 "?limit not a number is 400"
req GET "$L?offset=-1";                check 400 "negative offset is 400"
req GET /api/projects/999999/issues;   check 404 "issues of an unknown project is 404"
req GET /api/projects/$P/stats;        check 200 "stats" .open 1 .in_progress 1 .done 1 .total 3
req GET /api/projects/$P2/stats;       check 200 "stats of an empty project" .open 0 .total 0
req GET /api/projects/999999/stats;    check 404 "stats of an unknown project is 404"

echo "comments"
req POST /api/issues/$I2/comments '{"body":"Started on the API part"}'; check 201 "add comment" .issueId "$I2" .body "Started on the API part"
req POST /api/issues/$I2/comments '{"body":"Quotes \" and <tags> survive"}'; check 201 "add a second comment"
req POST /api/issues/$I2/comments '{"body":" "}';      check 400 "blank comment is 400"
req POST /api/issues/999999/comments '{"body":"x"}';   check 404 "comment on an unknown issue is 404"
req GET /api/issues/$I2/comments;                      check 200 "list comments, oldest first" length 2 '.[1].body' 'Quotes " and <tags> survive'
req GET /api/issues/999999/comments;                   check 404 "comments of an unknown issue is 404"

echo "deleting"
req DELETE /api/projects/$P;                  check 409 "delete a project with unfinished issues is 409" '.error|test("2 issues")' true
req GET /api/projects/$P;                     check 200 "the refused delete changes nothing"
req DELETE /api/issues/$I2;                   check 204 "delete issue"
req GET /api/issues/$I2;                      check 404 "deleted issue is gone"
req GET /api/issues/$I2/comments;             check 404 "its comments are gone"
req DELETE /api/issues/$I2;                   check 404 "delete it again is 404"
req DELETE /api/projects/$P;                  check 409 "still one issue in progress: 409" '.error|test("1 issue")' true
req PATCH /api/issues/$I3/status '{"status":"done"}'; check 200 "finish it"
req DELETE /api/projects/$P;                  check 204 "delete a project whose issues are all done"
req GET /api/projects/$P;                     check 404 "deleted project is gone"
req GET /api/issues/$I1;                      check 404 "its done issues went with it"
req DELETE /api/projects/$P2;                 check 204 "delete an empty project"
req DELETE /api/projects/999999;              check 404 "delete unknown project is 404"

echo "routing and the frontend"
req GET /api/nothing;                         check 404 "unknown endpoint is 404" '.error|length>0' true
req GET /;  if [ "$CODE" = 200 ] && grep -q createApp "$B"; then ok "GET / serves the Vue page"; else bad "GET / serves the Vue page"; fi
req GET /vue.global.prod.js; if [ "$CODE" = 200 ] && grep -q createApp "$B"; then ok "Vue is served locally"; else bad "Vue is served locally"; fi
req GET /nothing.html;                        check 404 "unknown static file is 404"
req GET /%2e%2e/%2e%2e/etc/passwd;                   check 404 "no path traversal"

echo
echo "$PASS passed, $FAIL failed"
if [ "$FAIL" -gt 0 ]; then
  [ -n "$PID" ] && { echo "server log:"; tail -20 "$TMP/server.log"; }
  exit 1
fi
