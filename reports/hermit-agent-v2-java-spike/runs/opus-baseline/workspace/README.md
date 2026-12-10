# Issue tracker

A small issue tracker: projects, issues on a board with three columns (open, in progress, done) and comments. The backend is plain Java 21 (`com.sun.net.httpserver`, JDBC) on SQLite; the frontend is one Vue 3 page served by the backend. The release bundle needs nothing but Java 21 or newer.

## Run the release

```
unzip issue-tracker-1.0.zip
cd issue-tracker-1.0
./start.sh                       # or: java -jar issue-tracker.jar
```

Then open http://localhost:8080/. Settings come from the environment:

| Variable | Default | Meaning |
|---|---|---|
| `PORT` | `8080` | HTTP port |
| `DB_PATH` | `tracker.db` | SQLite file, created with its schema on the first start |
| `BIND` | `0.0.0.0` | address to listen on (`127.0.0.1` for local use only) |
| `JAVA_OPTS` | | extra JVM options, `start.sh` only |

Example: `PORT=9000 DB_PATH=/var/lib/tracker/tracker.db ./start.sh`. `start.sh` changes into its own folder first, so a relative `DB_PATH` is relative to the folder of the app. Stop the server with Ctrl+C or SIGTERM. To back up the data, copy the database file while the server is stopped.

The app has no login. Put it behind a reverse proxy with authentication, or bind it to `127.0.0.1`, if other people can reach the machine.

## Build

Requirements: JDK 21 or newer, Python 3 (only to write the zip), and three libraries. `build.sh` looks for them at Debian's paths and takes other locations from the environment:

| Variable | Default |
|---|---|
| `SQLITE_JDBC` | `/usr/share/java/sqlite-jdbc.jar` (org.xerial:sqlite-jdbc) |
| `JUNIT_JAR` | `/usr/share/java/junit-platform-console-standalone.jar` (JUnit 5 or 6) |
| `VUE_JS` | `/usr/share/javascript/vue/vue.global.prod.js` (Vue 3, global build) |

```
./build.sh
```

It compiles with all warnings as errors, runs the unit tests, and writes `dist/issue-tracker.jar` (the app, the frontend, Vue and the SQLite driver in one jar) and `dist/issue-tracker-1.0.zip` (the jar, `start.sh` and this README in a folder `issue-tracker-1.0/`). A failing test stops the build.

## Test

| Command | What it does |
|---|---|
| `./build.sh` | JUnit tests of the business rules in `src/test/java`: status moves, required fields, unique names, the delete rule, filters, search and paging, comments |
| `./api-test.sh` | starts `dist/issue-tracker.jar` on a free port with a fresh database, exercises every endpoint with curl (the error cases too) and stops it; exits 1 on any mismatch. Needs curl and jq |
| `./api-test.sh --url http://host:port` | the same against a server that is already running; the test's names carry a random suffix, so existing data doesn't get in the way |
| `./deploy-check.sh` | unzips the bundle into a fresh folder under `/tmp`, starts it there with `start.sh` (`PORT` and `DB_PATH` from the environment) and runs `api-test.sh --url` against it |

## Code

```
src/main/java/tracker/
  Main.java              reads the environment, wires everything, starts the server
  model/                 Project, Issue, Comment, Status (the move rules), Priority, IssueQuery, Page, Stats
  repository/            Database (the connection, the schema, transactions) and one repository per table; prepared statements only
  service/               TrackerService: validation and the business rules; NotFound/Validation/ConflictException
  http/                  ApiHandler (routes), Request (path, query, JSON body), Views (JSON shapes), Json, StaticHandler
src/test/java/tracker/service/TrackerServiceTest.java
static/index.html        the Vue frontend; build.sh adds vue.global.prod.js next to it in the jar
```

The service validates every input and throws one of three exceptions, which the HTTP layer maps to 400 (invalid input), 404 (unknown id) and 409 (a rule says no). All database work for one call runs in one transaction on a single connection.

## API

All bodies are JSON. Errors answer `{"error": "message"}` with 400 (invalid input or malformed JSON), 404 (unknown id or endpoint), 405 (wrong method) or 409 (a business rule).

| Method and path | Body | Answer |
|---|---|---|
| `GET /api/projects` | | `[project]`, by name |
| `POST /api/projects` | `{"name"}` | 201 project; 409 if the name is taken |
| `GET /api/projects/{id}` | | project |
| `PUT` or `PATCH /api/projects/{id}` | `{"name"}` | the renamed project; 409 if the name is taken |
| `DELETE /api/projects/{id}` | | 204; 409 while it has issues that aren't done (done issues and their comments are deleted with it) |
| `GET /api/projects/{id}/issues` | | `{"items": [issue], "total", "limit", "offset"}`, high priority first |
| `POST /api/projects/{id}/issues` | `{"title", "description"?, "priority"?}` | 201 issue, status `open`, priority `medium` unless given |
| `GET /api/projects/{id}/stats` | | `{"projectId", "open", "in_progress", "done", "total"}` |
| `GET /api/issues/{id}` | | issue |
| `PUT` or `PATCH /api/issues/{id}` | any of `{"title", "description", "priority"}` | the updated issue; fields left out stay as they are |
| `PATCH /api/issues/{id}/status` | `{"status"}` | the moved issue; 409 for a move the rules don't allow (PUT and POST work too) |
| `DELETE /api/issues/{id}` | | 204, its comments go with it |
| `GET /api/issues/{id}/comments` | | `[comment]`, oldest first |
| `POST /api/issues/{id}/comments` | `{"body"}` | 201 comment |

Query parameters of the issue list, all optional and combinable: `status` (`open`, `in_progress`, `done`), `priority` (`low`, `medium`, `high`), `q` (case-insensitive text in title or description; `%` and `_` are plain characters), `limit` (1 to 200, default 50) and `offset` (default 0).

The status moves: `open` to `in_progress`, `in_progress` to `done`, and `in_progress` back to `open`. Everything else, a done issue reopened or a move to the status it already has, is a 409 that names the allowed moves. Titles, names and comments are trimmed; a blank one is a 400.

Example:

```
curl -s -X POST localhost:8080/api/projects -H 'Content-Type: application/json' -d '{"name":"Website"}'
curl -s -X POST localhost:8080/api/projects/1/issues -H 'Content-Type: application/json' -d '{"title":"Login fails on Safari","priority":"high"}'
curl -s -X PATCH localhost:8080/api/issues/1/status -H 'Content-Type: application/json' -d '{"status":"done"}'
# 409 {"error":"issue #1 can't move from open to done (allowed: in_progress)"}
```

## Frontend

Pick or create a project in the header, where it can also be renamed or deleted. Create issues in the form above the board. Move an issue with its buttons (Start, Done, Reopen), by dragging it to another column, or with the status list in its details. The server decides: when a move isn't allowed, for example a done issue dragged back to Open, or an issue someone else moved in the meantime, the page shows the server's reason. Details opens an issue to edit it, read and add comments, or delete it. The search box and the two lists filter the board; long lists page by 50.
