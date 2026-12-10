# Shop — stock & order management

A small web app for a shop: manage products and stock, run orders through a
`draft → placed → shipped` lifecycle, and keep a per-product audit trail of
every stock movement. Built on **Java 21** with only the JDK and the SQLite
JDBC driver — the HTTP server is `com.sun.net.httpserver`, there is no
framework. The frontend is a single-page Vue 3 app served by the backend
(no CDN).

## Requirements

- Java 21 or newer (JDK). Nothing else is needed to run the app.

## Build

```sh
./build.sh
```

This:

1. compiles the sources under `src/main/java` into `build/classes`,
2. compiles and runs the JUnit tests under `src/test/java`,
3. assembles a self-contained `dist/shop.jar` (app + SQLite driver + frontend
   bundled inside) and a `dist/start.sh`, then zips them into
   `dist/shop-1.0.zip`.

## Test

```sh
./api-test.sh
```

Starts the server on a **fresh** database, exercises every endpoint with
`curl` — including the error cases (400, 401, 403, 404, 409) as both **admin**
and **clerk** — stops the server, and exits non-zero on any mismatch.

The unit tests (`src/test/java`) cover the service rules: order transitions,
placing with and without enough stock, cancelling, and CSV import.

## Run

From the project:

```sh
java -jar dist/shop.jar
```

Or from the unzipped bundle on any machine with Java 21+:

```sh
unzip shop-1.0.zip -d shop
cd shop
./start.sh            # or: java -jar shop.jar
```

Then open http://localhost:8080 and log in.

On the first start, with no users in the database, the app creates a user
`admin` whose password is taken from `ADMIN_PASSWORD` (default `admin`).

### Configuration (environment variables)

| Variable          | Default  | Meaning                          |
|-------------------|----------|----------------------------------|
| `PORT`            | `8080`   | TCP port to listen on            |
| `DB_FILE`         | `shop.db`| Path to the SQLite database file |
| `ADMIN_PASSWORD`  | `admin`  | Password for the bootstrap `admin` user (only used when no users exist yet) |

Example: `PORT=9000 DB_FILE=/var/lib/shop/shop.db ADMIN_PASSWORD=s3cret ./start.sh`

## Frontend

A single page (`static/index.html`) with:

- **Login** form (username / password).
- **Dashboard** — order counts per status, revenue of shipped orders, and the
  low-stock products.
- **Products** — search by sku or name, low-stock filter, sorting
  (name / sku / stock), paging, stock adjustment with its history, and — for
  admins only — create, edit, delete, CSV import and CSV export.
- **Orders** — create a draft, add/change/remove lines, see the total, place,
  ship and cancel. The server's error message is shown when a step isn't
  allowed.
- **Users** — for admins: list, create, change role, delete.

A clerk does not see the admin actions, but the server enforces them anyway.
The **Log out** button ends the session.

## API

All endpoints are JSON. Every endpoint except `POST /api/login` requires
`Authorization: Bearer <token>`; without it the response is **401**. Only
admins may create/edit/delete products, import products, and manage users; a
clerk gets **403** on those.

### Auth

| Method | Path           | Description                          |
|--------|----------------|--------------------------------------|
| POST   | `/api/login`   | `{username, password}` → session token |
| POST   | `/api/logout`  | ends the current session             |

### Products

| Method | Path                          | Description |
|--------|-------------------------------|-------------|
| GET    | `/api/products`               | list; `?q=` (sku or name), `?lowStock=true`, `?sort=name\|sku\|stock`, `?limit=`, `?offset=` |
| POST   | `/api/products`               | create `{sku, name, price, stock, reorder}` |
| GET    | `/api/products/{id}`          | get one |
| PUT    | `/api/products/{id}`          | update |
| DELETE | `/api/products/{id}`          | delete (409 if used in any order) |
| POST   | `/api/products/{id}/adjust`   | `{change, reason}` — manual stock change, never below 0 |
| GET    | `/api/products/{id}/movements`| stock-movement history for the product |
| GET    | `/api/products/export.csv`    | CSV of all products |
| POST   | `/api/products/import`        | CSV with a header row; new sku created, known sku updated; if any row is invalid nothing is imported (400 naming the row) |

### Orders

| Method | Path                          | Description |
|--------|-------------------------------|-------------|
| GET    | `/api/orders`                 | list; `?status=` |
| POST   | `/api/orders`                 | create a draft `{customer}` |
| GET    | `/api/orders/{id}`            | order with its lines and total |
| DELETE | `/api/orders/{id}`            | delete (drafts only) |
| POST   | `/api/orders/{id}/lines`      | add a line `{product, quantity, price}` (draft only) |
| PUT    | `/api/orders/{id}/lines/{lineId}` | change a line (draft only) |
| DELETE | `/api/orders/{id}/lines/{lineId}` | remove a line (draft only) |
| POST   | `/api/orders/{id}/place`      | draft → placed; takes stock of every line in one transaction |
| POST   | `/api/orders/{id}/ship`       | placed → shipped |
| POST   | `/api/orders/{id}/cancel`     | draft/placed → cancelled; a placed order returns its stock |

### Users (admin)

| Method | Path             | Description |
|--------|------------------|-------------|
| GET    | `/api/users`     | list users |
| POST   | `/api/users`     | create `{username, password, role}` |
| PUT    | `/api/users/{id}`| change role `{role}` |
| DELETE | `/api/users/{id}`| delete (409 if it would be the last admin) |

### Reports

| Method | Path                  | Description |
|--------|-----------------------|-------------|
| GET    | `/api/reports/summary`| order counts per status, revenue of shipped orders, low-stock products |

### Business rules (enforced in the service layer)

- Order status moves only `draft → placed → shipped`, or `draft`/`placed →
  cancelled`; anything else is **409**.
- Lines can be added, changed and removed only while the order is a **draft**
  (409 otherwise); quantity ≥ 1 and price > 0 (400 otherwise); an empty order
  can't be placed (409).
- Placing takes the stock of every line in one transaction: if any product
  has too little, the answer is **409 naming the product** and nothing
  changes.
- Cancelling a placed order puts the stock back.
- Manual stock adjustments (with a reason) never take stock below 0 (409).
- A product used in any order can't be deleted (409).
- Every stock change writes a stock movement.

## Layout

```
src/main/java/shop/
  model/        Product, Order, OrderLine, StockMovement, User
  repository/   Db, ProductRepository, OrderRepository, UserRepository (JDBC)
  service/      ProductService, OrderService, UserService, AuthService
  auth/         PasswordHasher (PBKDF2), SessionManager
  http/         App, Router, AuthHandler, ProductHandler, OrderHandler,
                UserHandler, ReportHandler, StaticHandler, Json
  Main.java
src/test/java/shop/service/
  OrderServiceTest.java
  ProductServiceTest.java
static/
  index.html
  vue.global.prod.js
build.sh
api-test.sh
dist/
  shop.jar
  start.sh
  shop-1.0.zip
```
