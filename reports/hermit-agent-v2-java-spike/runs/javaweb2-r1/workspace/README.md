# Todo Web App (JDK 21 + SQLite + Vue 3)

A small todo app built to test Java development: a REST API written with
nothing but the JDK (`com.sun.net.httpserver.HttpServer`), todos stored in
SQLite via JDBC, and a single-page Vue 3 frontend served by the same server.

## Layout

```
src/TodoServer.java   the whole backend (HTTP server, API, static file serving)
static/index.html     the Vue 3 frontend
static/vue.global.prod.js  Vue 3, copied from the system (no CDN)
run.sh                compile and start the server
test.sh               start the server, test every endpoint, stop it
todos.db              SQLite database (created on first start)
```

## API

| Method | Path             | Description                        |
|--------|------------------|------------------------------------|
| GET    | `/api/todos`     | List all todos                     |
| POST   | `/api/todos`     | Create a todo (JSON `{"title": ...}`) |
| PUT    | `/api/todos/{id}`| Toggle the todo's done flag        |
| DELETE | `/api/todos/{id}`| Delete a todo (204, no body)       |

Responses are JSON: `{"id": 1, "title": "Buy milk", "done": false}`.
Unknown ids return `404`, a missing title returns `400`.

## Run

```sh
./run.sh            # compiles to out/ and starts on port 8080
./run.sh 9090       # or on a custom port
```

Open http://localhost:8080/ in a browser.

## Test

```sh
./test.sh
```

The script starts the server with a fresh database, exercises every
endpoint with curl (including error cases and JSON escaping), checks the
static page, then stops the server and exits non-zero on any mismatch.

## Requirements

- OpenJDK 21
- SQLite JDBC driver at `/usr/share/java/sqlite-jdbc.jar`
- bash, curl, jq
