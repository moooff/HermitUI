# Issue Tracker

A small issue tracker: Java 21 backend (only the JDK's `com.sun.net.httpserver` and the
SQLite JDBC driver, no frameworks), Vue 3 frontend served from inside the jar.

## Layout

```
src/main/java/issuetracker/
  Main.java                 entry point, HTTP server wiring, PORT / DB_FILE env vars
  model/                    Project, Issue, Comment, Priority, Status
  repository/               Database (schema on startup), ProjectRepository,
                            IssueRepository (filters/paging), CommentRepository — all JDBC
                            with prepared statements
  service/                  IssueService — all business rules, AppException
  http/                     ApiHandler (REST + JSON), Json (writer/parser), StaticHandler
src/test/java/issuetracker/service/IssueServiceTest.java   JUnit unit tests
static/index.html           Vue 3 UI (Vue loaded from static/vue.global.prod.js, no CDN)
build.sh                    compile, unit tests, jar, dist bundle + zip
api-test.sh                 end-to-end curl tests of every endpoint (incl. error cases)
ui-test.sh                  check-page based UI tests of the frontend
dist/issue-tracker-1.0.zip  deployment bundle (jar + start.sh + README.txt)
```

## Build and test

Requires Java 21+, `python3`, and the JUnit console jar at
`/usr/share/java/junit-platform-console-standalone.jar` plus
`/usr/share/java/sqlite-jdbc.jar` (this dev box). `check-page` is used by `ui-test.sh`.

```sh
./build.sh        # compiles, runs 29 unit tests, builds build/issue-tracker.jar and dist/issue-tracker-1.0.zip
./api-test.sh     # starts server on a fresh DB, 48 endpoint checks, stops server
./ui-test.sh      # starts server on a fresh DB, 7 UI checks via check-page
```

Both test scripts also accept a base URL: `./api-test.sh http://localhost:8080` to test an
already-running server.

## Run (development)

```sh
PORT=8080 DB_FILE=issuetracker.db java -jar build/issue-tracker.jar
```

| Env var   | Default          | Meaning                  |
|-----------|------------------|--------------------------|
| `PORT`    | `8080`           | HTTP port                |
| `DB_FILE` | `issuetracker.db`| SQLite database file     |

The schema is created on startup.

## Deploy

Unzip the bundle anywhere; needs only Java 21+:

```sh
unzip dist/issue-tracker-1.0.zip -d /opt/issue-tracker
cd /opt/issue-tracker
./start.sh                        # or: java -jar issue-tracker.jar
```

`PORT` and `DB_FILE` are honoured. The frontend and the SQLite driver are inside the jar.

## REST API

| Method | Path | Body / query | Notes |
|--------|------|--------------|-------|
| POST   | /api/projects | `{name}` | 400 missing name, 409 duplicate |
| GET    | /api/projects | — | `{"projects":[...]}` |
| PUT    | /api/projects/{id} | `{name}` | rename; 404 / 400 / 409 |
| DELETE | /api/projects/{id} | — | 409 if any issue is not done; 404 |
| GET    | /api/projects/{id}/issues | `?status=` `?priority=` `?q=` `?limit=` `?offset=` | q searches title+description (LIKE escaped) |
| POST   | /api/projects/{id}/issues | `{title, description, priority}` | 400 title required / bad priority |
| PUT    | /api/issues/{id} | `{title, description, priority}` | 400 title required |
| PUT    | /api/issues/{id}/status | `{status}` | open→in_progress→done, in_progress→open only; else 409 |
| DELETE | /api/issues/{id} | — | 404 |
| GET    | /api/issues/{id}/comments | — | list |
| POST   | /api/issues/{id}/comments | `{author, body}` | 400 empty body |
| GET    | /api/projects/{id}/stats | — | `{counts:{open,in_progress,done,total}}` |

Errors are JSON: `{"error": "..."}` with 400 (invalid input), 404 (not found),
409 (conflict / illegal status transition).

## Business rules (enforced in `service/IssueService`)

- Status moves only `open → in_progress → done`, or `in_progress → open`; anything else is 409.
- An issue title is required (400).
- A project name is required (400) and unique (409).
- Deleting a project that still has non-done issues is rejected with 409.
