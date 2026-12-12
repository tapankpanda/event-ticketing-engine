# Event Ticketing Engine

A high-concurrency, transaction-safe event ticketing REST API built
with Java 21, Spring Boot, Spring Data JPA, and MySQL.

The system manages event publishing, ticket inventory, and customer
bookings with a strong focus on transactional consistency, concurrency
control, idempotency, and reliable booking lifecycle management.

## Table of Contents

- [Overview](#overview)
- [Key Features](#key-features)
- [Technology Stack](#technology-stack)
- [Architecture](#architecture)
  - [Booking Request Architecture](#booking-request-architecture)
  - [Architectural Layers](#architectural-layers)
  - [Core Modules](#core-modules)
  - [Booking Reservation Flow](#booking-reservation-flow)
  - [Database Locking Strategy](#database-locking-strategy)
- [Database Design](#database-design)
  - [Entity Relationships](#entity-relationships)
  - [Inventory Consistency](#inventory-consistency)
    - [Inventory Transition Effects](#inventory-transition-effects)
  - [Booking Lifecycle](#booking-lifecycle)
    - [Booking State Diagram](#booking-state-diagram)
  - [Idempotency](#idempotency)
- [Concurrency and Transaction Testing](#concurrency-and-transaction-testing)
- [API Endpoints](#api-endpoints)
  - [Authentication](#authentication)
  - [Event Management](#event-management)
  - [Ticket Type Management](#ticket-type-management)
  - [Booking Management](#booking-management)
  - [API Usage Examples](#api-usage-examples)
  - [Interactive API Documentation](#interactive-api-documentation)
- [API Error Responses](#api-error-responses)
- [Prerequisites](#prerequisites)
- [Getting Started](#getting-started)

## Overview

The Event Ticketing Engine is a backend application designed to handle
concurrent ticket reservation requests while maintaining accurate
inventory and preventing ticket overselling.

Organizers can create and publish events and configure ticket types
with their inventory quantities. Customers can browse published events,
check ticket availability, and reserve tickets through temporary
booking holds.

The booking workflow uses database transactions, pessimistic locking,
atomic inventory updates, and idempotency protection to maintain
consistent inventory when multiple requests compete for limited
tickets.

The application also supports booking confirmation, cancellation,
and automatic expiration of reservation holds.

## Key Features

### Authentication and Authorization
- Customer registration and login.
- JWT-based authentication.
- Role-based access control using CUSTOMER and ORGANIZER roles.
- Public registration always creates CUSTOMER accounts.
- Automatic development organizer account initialization using locally configured credentials when the `dev` profile is active.

### Event Management
- Organizer-controlled event creation and updates.
- Draft and published event lifecycle.
- Event publishing.
- Public access to published events.
- Published events become immutable after publication.

### Ticket Inventory Management
- Multiple ticket types per event.
- Inventory tracking using total, available, reserved, and sold quantities.
- Ticket availability queries.
- Inventory consistency maintained through atomic database updates.
- Ticket types can only be created for draft events.
- Published events and their ticket configurations are immutable.
- Public ticket-type access is restricted to published events.

### Booking Management
- Temporary ticket reservation holds.
- Booking retrieval and paginated booking history.
- Booking confirmation and cancellation.
- Automatic expiration of booking holds after their reservation deadlines.
- Safe inventory release during cancellation and expiration.
- Booking confirmation is simulated; no payment gateway or payment processing is integrated.

### Concurrency and Transaction Safety
- Transactional booking processing.
- Pessimistic database locking.
- Atomic conditional inventory updates.
- Idempotency-key protection against duplicate booking requests.
- Concurrent reservation handling to prevent ticket overselling.
- Integration tests using MySQL for concurrency and transaction scenarios.

### API Documentation
- OpenAPI 3.1 documentation.
- Swagger UI integration.
- JWT Bearer authentication support in Swagger UI.
- Documented request and response schemas.

## Technology Stack

| Category | Technology |
|---|---|
| Programming Language | Java 21 |
| Backend Framework | Spring Boot 4.1.2 |
| Persistence | Spring Data JPA, Hibernate |
| Database | MySQL 8.0.46 |
| Security | Spring Security, JWT |
| JWT Library | JJWT 0.13.0 |
| API Documentation | Springdoc OpenAPI 3.2.0, Swagger UI |
| Build Tool | Maven Wrapper 3.9.16 |
| Unit Testing | JUnit Jupiter 6.0.3, Mockito 5.23.0, AssertJ 3.27.7 |
| Integration Testing | Spring Boot Test 4.1.2, MySQL 8.0.46 |

## Architecture

The application follows a modular monolith architecture with
a layered backend structure.

### Booking Request Architecture

```mermaid
flowchart TD
    A["Authenticated CUSTOMER submits reservation with Idempotency-Key"] --> B["Validate request and calculate canonical SHA-256 hash"]
    B --> C{"Existing user-scoped idempotency key?"}

    C -->|Yes| D{"Does the stored hash match?"}
    D -->|Yes| E["Return existing booking"]
    D -->|No| F["Return HTTP 409 Conflict"]

    C -->|No| G["Begin reservation transaction"]
    G --> H["Validate published event and matching ticket type"]
    H --> I["Acquire ticket-type pessimistic write lock"]
    I --> J["Calculate hold expiration using UTC Clock"]
    J --> K["Create and flush HELD booking"]
    K --> L["Create and flush idempotency record"]
    L --> M{"Idempotency record inserted successfully?"}

    M -->|No| N["Roll back losing transaction"]
    N --> O["Retrieve winning idempotency record"]
    O --> P{"Does the winning hash match?"}
    P -->|Yes| Q["Return winning booking"]
    P -->|No| F

    M -->|Yes| R["Execute atomic conditional inventory update"]
    R --> S{"Inventory update successful?"}

    S -->|No| T["Roll back transaction"]
    T --> U["Return insufficient inventory response"]

    S -->|Yes| V["Commit transaction"]
    V --> W["Return booking response"]
```

The diagram illustrates the normal reservation workflow. A unique database constraint on the user-scoped idempotency key also protects against concurrent requests using the same key.

### Architectural Layers

- **Controller Layer:** Exposes REST endpoints and handles HTTP requests.
- **Service Layer:** Implements business rules and coordinates transactions.
- **Repository Layer:** Handles database operations using Spring Data JPA.
- **Database Layer:** MySQL stores users, events, ticket types, bookings,
  and idempotency records.

### Core Modules

- `auth` — Registration, login, and authentication.
- `user` — User accounts and roles.
- `event` — Event creation, updates, publishing, and retrieval.
- `ticket` — Ticket types and inventory management.
- `booking` — Reservations, confirmation, cancellation,
  idempotency, and automatic expiration.
- `common` — Shared exceptions and API error handling.
- `config` — Application, security, and infrastructure configuration.

### Booking Reservation Flow

1. An authenticated customer submits a reservation request with an
   `Idempotency-Key` header.
2. The system validates the request and calculates a canonical
   SHA-256 hash of the request payload.
3. The system checks for an existing idempotency record belonging
   to the authenticated customer.
4. If an existing key is found, the system compares the stored payload
   hash. A matching request returns the existing booking; a different
   payload results in HTTP 409 Conflict.
5. For a new reservation, the system validates that the requested
   ticket type belongs to the specified published event.
6. The system obtains a pessimistic write lock on the requested
   ticket type.
7. The system calculates the hold expiration time using the injected
   UTC Clock.
8. The HELD booking is created and flushed to the database.
9. The corresponding idempotency record is created and flushed
   within the same transaction.
10. An atomic conditional inventory update reserves the requested
    quantity only when sufficient tickets are available.
11. If the inventory update fails, the transaction rolls back,
    including the booking and idempotency record.
12. After a successful inventory update, the transaction commits
    and the customer receives the booking response, including
    the hold expiration deadline.

The unique database constraint on `(user_id, idempotency_key)` protects
against concurrent requests that pass the initial idempotency lookup
using the same key. If another request inserts the same key first,
the losing transaction is rolled back when its idempotency record
cannot be inserted.

The service then retrieves the winning idempotency record in a
separate transaction and compares its stored request hash with the
incoming request hash. If the hashes match, the service returns the
booking associated with the winning record. Otherwise, it returns
HTTP 409 Conflict.

### Database Locking Strategy

| Operation | Locking Strategy | Purpose |
|---|---|---|
| Reservation | Pessimistic write lock on the ticket-type row, followed by an atomic conditional inventory update. | Coordinates competing reservations and prevents inventory overselling. |
| Confirmation | Pessimistic write lock on the booking row. | Protects booking state transitions and inventory updates. |
| Cancellation | Pessimistic write lock on the booking row. | Prevents conflicting state transitions and duplicate inventory release. |
| Expiration | Pessimistic write lock on the booking row, followed by a state and expiration-time check. | Prevents expiration from conflicting with confirmation or cancellation. |

## Database Design

The application uses MySQL with five core business tables.

| Table | Responsibility |
|---|---|
| `users` | Stores customer and organizer accounts and their roles. |
| `events` | Stores event information, organizer ownership, and publication status. |
| `ticket_types` | Stores event-specific ticket categories, prices, and inventory quantities. |
| `bookings` | Stores customer reservations and their lifecycle information. |
| `idempotency_records` | Stores user-scoped idempotency keys and request payload hashes. |

### Entity Relationships

The following diagram illustrates the relationships between the
core database entities involved in events, ticket inventory,
bookings, and idempotency.

```mermaid
erDiagram
    USERS ||--o{ BOOKINGS : places
    USERS ||--o{ EVENTS : organizes
    TICKET_TYPES ||--o{ BOOKINGS : referenced_by
    USERS ||--o{ IDEMPOTENCY_RECORDS : owns
    BOOKINGS ||--o| IDEMPOTENCY_RECORDS : associated_with
    EVENTS ||--o{ TICKET_TYPES : offers

    USERS {
        BIGINT id PK
    }

    EVENTS {
        BIGINT id PK
        BIGINT organizer_id FK
    }

    TICKET_TYPES {
        BIGINT id PK
        BIGINT event_id FK
    }

    BOOKINGS {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT ticket_type_id FK
    }

    IDEMPOTENCY_RECORDS {
        BIGINT id PK
        BIGINT user_id FK
        BIGINT booking_id FK
        VARCHAR idempotency_key
        VARCHAR request_hash
    }
```

Each event belongs to exactly one organizer. A user may organize
multiple events.

A booking is associated with its event through its ticket type.
The `bookings` table does not contain a direct `event_id` foreign key.

The `idempotency_records` table enforces a unique constraint on
`(user_id, idempotency_key)` to prevent duplicate keys for the same
user. Its `booking_id` foreign key is also unique, allowing at most
one idempotency record per booking.

The application also validates that an idempotency record belongs
to the same user who owns its associated booking.

### Inventory Consistency

Ticket inventory is maintained using four quantities:

- `totalQuantity` — Total tickets configured for a ticket type.
- `availableQuantity` — Tickets available for reservation.
- `reservedQuantity` — Tickets currently held by active bookings.
- `soldQuantity` — Tickets belonging to confirmed bookings.

The system maintains the following inventory invariant:

`totalQuantity = availableQuantity + reservedQuantity + soldQuantity`

Inventory transitions are performed transactionally to preserve this invariant.

#### Inventory Transition Effects

The following transitions maintain the inventory invariant:

| Operation | Available Quantity | Reserved Quantity | Sold Quantity |
|---|---:|---:|---:|
| Create reservation (`HELD`) | Decreases | Increases | Unchanged |
| Confirm (`HELD` → `CONFIRMED`) | Unchanged | Decreases | Increases |
| Cancel (`HELD` → `CANCELLED`) | Increases | Decreases | Unchanged |
| Expire (`HELD` → `EXPIRED`) | Increases | Decreases | Unchanged |

All quantity changes are performed within database transactions.

### Booking Lifecycle

Bookings support four states:

| Status | Description |
|---|---|
| `HELD` | Tickets are temporarily reserved for the customer. |
| `CONFIRMED` | The booking has been confirmed. |
| `EXPIRED` | The reservation hold expired before confirmation. |
| `CANCELLED` | The customer cancelled the booking while it was eligible for cancellation. |

Temporary holds have a configurable expiration period of 10 minutes by default.
A scheduled process identifies expired bookings and releases their reserved inventory safely.

Confirmation and cancellation are permitted only while a booking
is in the `HELD` state and its hold deadline has not passed.

Confirmation, cancellation, and expiration are mutually exclusive
terminal transitions. Requests to confirm or cancel a booking at
or after its expiration deadline, or after another terminal
transition, result in HTTP 409 Conflict.

#### Booking State Diagram

```mermaid
stateDiagram-v2
    [*] --> HELD : Reservation successful

    HELD --> CONFIRMED : Customer confirms
    HELD --> CANCELLED : Customer cancels
    HELD --> EXPIRED : Hold deadline reached

    CONFIRMED --> [*]
    CANCELLED --> [*]
    EXPIRED --> [*]
```

### Idempotency

Booking reservation requests require an `Idempotency-Key` header.

- Keys are scoped to individual users.
- A unique database constraint prevents duplicate user-key records.
- Request payloads are hashed using SHA-256.
- Repeating a request with the same key and identical payload returns the
  existing booking.
- Reusing the same key with a different payload results in a conflict.
- The SHA-256 request hash includes the authenticated user's ID,
  event ID, ticket type ID, and requested quantity.

## Concurrency and Transaction Testing

The project includes integration tests that use a dedicated MySQL
database to validate transactional behavior, inventory consistency,
and concurrent booking operations.

The concurrency tests use real database transactions and locking
rather than relying on an in-memory database.

### Concurrent Inventory Reservation

A test simulates 100 concurrent customers competing for 10 available
tickets.

Verified result:

- 10 reservation requests succeed.
- 90 requests are rejected because inventory is insufficient.
- No more than 10 tickets are reserved.
- Inventory quantities remain consistent.

### Concurrent Idempotency Requests

A test submits 20 simultaneous reservation requests using the same
customer, idempotency key, and request payload.

Verified result:

- Exactly one booking is created.
- Exactly one idempotency record is created.
- Inventory is reserved only once.
- All successful replays refer to the same booking.

### Booking Lifecycle Race Conditions

The integration tests cover competing operations involving:

- Booking confirmation versus automatic expiration.
- Booking cancellation versus automatic expiration.

These scenarios verify that pessimistic locking and booking-state
validation prevent conflicting transitions and duplicate inventory
updates.

### Transaction Rollback

Integration tests also verify transaction rollback behavior to ensure
that failed booking operations do not leave partially committed
database changes.

### Database Integration

The integration tests use a separate MySQL test database configured
with Hibernate `create-drop`.

This provides database-level validation of:

- Pessimistic row locking.
- Unique database constraints.
- Atomic inventory updates.
- Transaction commit and rollback.
- Concurrent booking operations.

## API Endpoints

All API endpoints use the `/api/v1` base path.

### Authentication

| Method | Endpoint | Access | Description |
|---|---|---|---|
| POST | `/api/v1/auth/register` | Public | Register a customer account |
| POST | `/api/v1/auth/login` | Public | Authenticate and obtain a JWT |

### Event Management

| Method | Endpoint | Access | Description |
|---|---|---|---|
| POST | `/api/v1/organizer/events` | ORGANIZER | Create a draft event |
| PUT | `/api/v1/organizer/events/{eventId}` | ORGANIZER | Update an owned draft event |
| POST | `/api/v1/organizer/events/{eventId}/publish` | ORGANIZER | Publish an event |
| GET | `/api/v1/events` | Public | Retrieve published events |
| GET | `/api/v1/events/{eventId}` | Public | Retrieve a published event |

### Ticket Type Management

| Method | Endpoint | Access | Description |
|---|---|---|---|
| POST | `/api/v1/organizer/events/{eventId}/ticket-types` | ORGANIZER | Create a ticket type |
| GET | `/api/v1/events/{eventId}/ticket-types` | Public | List ticket types for an event |
| GET | `/api/v1/ticket-types/{ticketTypeId}` | Public | Retrieve a ticket type |
| GET | `/api/v1/ticket-types/{ticketTypeId}/availability` | Public | Check ticket availability |

### Booking Management

| Method | Endpoint | Access | Description |
|---|---|---|---|
| POST | `/api/v1/bookings` | CUSTOMER | Reserve tickets |
| GET | `/api/v1/bookings` | CUSTOMER | Retrieve paginated customer bookings |
| GET | `/api/v1/bookings/{bookingId}` | CUSTOMER | Retrieve a booking |
| POST | `/api/v1/bookings/{bookingId}/confirm` | CUSTOMER | Confirm a booking |
| POST | `/api/v1/bookings/{bookingId}/cancel` | CUSTOMER | Cancel an eligible booking |

### API Usage Examples

The following examples demonstrate customer registration,
authentication, and ticket reservation.

Use these HTTP request examples as a reference when submitting
requests through Swagger UI or configuring them in Postman
or another API client.

#### Register a Customer

Registration is public and always creates a CUSTOMER account.

```http
POST http://localhost:8080/api/v1/auth/register
Content-Type: application/json

{
  "fullName": "Jordan Lee",
  "email": "jordan@example.com",
  "password": "ChangeThisToAStrongPassword123!"
}
```

#### Login

Use the registered customer's credentials to obtain a JWT.

```http
POST http://localhost:8080/api/v1/auth/login
Content-Type: application/json

{
  "email": "jordan@example.com",
  "password": "ChangeThisToAStrongPassword123!"
}
```

Use the returned JWT as a Bearer token when accessing protected
customer endpoints.

#### Reserve Tickets

The reservation endpoint requires an authenticated CUSTOMER,
a valid published event, a ticket type belonging to that event,
and an `Idempotency-Key` header.

```http
POST http://localhost:8080/api/v1/bookings
Authorization: Bearer <JWT>
Content-Type: application/json
Idempotency-Key: 7a8f1b2c-4d5e-4f60-9a1b-2c3d4e5f6789

{
  "eventId": 12,
  "ticketTypeId": 34,
  "quantity": 2
}
```

Replace the example event and ticket type IDs with valid IDs from
your database, and replace `<JWT>` with the token obtained during login.

The reservation quantity must be between 1 and 10.

#### Idempotency Behavior

- Use a unique idempotency key for each new logical reservation.
- Reuse the same key and identical request payload when retrying
  a reservation.
- A retry with the same key and payload returns the existing booking
  rather than creating another reservation.
- Reusing the same key with a different request payload results
  in HTTP 409 Conflict.

### Interactive API Documentation

When the application is running locally, access:

- Swagger UI: http://localhost:8080/swagger-ui/index.html
- OpenAPI specification: http://localhost:8080/v3/api-docs

## API Error Responses

The API uses a consistent error response structure represented by
the `ApiErrorResponse` model.

### Error Response Structure

```json
{
  "timestamp": "2026-12-10T00:00:00Z",
  "status": 400,
  "error": "Bad Request",
  "message": "Request validation failed",
  "path": "/api/v1/bookings",
  "fieldErrors": {
    "quantity": "Quantity cannot exceed 10"
  }
}
```

The `fieldErrors` object contains validation messages associated
with individual request fields. It is empty when no field-specific
validation errors apply.

### HTTP Status Codes

| Status Code | Description | Examples |
|---|---|---|
| 400 Bad Request | Invalid request data or malformed JSON. | Validation failures, missing or invalid request body, invalid arguments. |
| 401 Unauthorized | Authentication failure. | Invalid login credentials or missing/invalid authentication on a protected endpoint. |
| 403 Forbidden | Authenticated user lacks the required permission. | CUSTOMER accessing an ORGANIZER-only endpoint. |
| 404 Not Found | Requested resource does not exist. | Event, ticket type, or booking not found. |
| 405 Method Not Allowed | HTTP method is not supported by the endpoint. | Using an unsupported HTTP method. |
| 409 Conflict | Request conflicts with the current application state. | Insufficient inventory, conflicting idempotency key, duplicate email or ticket type, event not in DRAFT state, or invalid booking state. |
| 500 Internal Server Error | Unexpected server-side failure. | An unhandled application exception. |

Authentication and authorization failures also use the
`ApiErrorResponse` structure. The error message depends on whether
the failure occurs during login or when accessing a protected endpoint.

Unexpected exceptions are logged on the server. The client receives
a generic error message rather than internal exception details.

## Prerequisites

Before running the application, ensure the following software is installed:

- Java Development Kit (JDK) 21.
- MySQL Server 8.0 or later.
- Git.
- IntelliJ IDEA or another Java IDE (optional).

Maven does not need to be installed separately because the project
includes the Maven Wrapper.

## Getting Started

The commands below are shown primarily in PowerShell. For Command
Prompt (CMD), use the following equivalents where command syntax differs:

- `Set-Location` → `cd`
- `Copy-Item` → `copy`
- `.\mvnw.cmd` → `mvnw.cmd`

### 1. Clone the Repository

```powershell
git clone https://github.com/tapankpanda/event-ticketing-engine.git
Set-Location event-ticketing-engine
```

### 2. Configure Local Application Properties

Create local configuration files from the provided examples:

```powershell
Copy-Item src/main/resources/application-dev-example.properties src/main/resources/application-dev.properties

Copy-Item src/test/resources/application-test-example.properties src/test/resources/application-test.properties
```

Open both newly created files and replace the placeholder values with your local configuration.

#### Application Profiles

The application uses separate development and test configurations:

- The `dev` profile is the default profile, configured through
  `spring.profiles.default=dev` in `application.properties`.
- The test suite explicitly activates the `test` profile using
  `@ActiveProfiles("test")`.
- The development configuration is loaded from
  `application-dev.properties`.
- The integration-test configuration is loaded from
  `application-test.properties`.

The development configuration requires:
- MySQL database credentials.
- A strong JWT signing secret.
- Development organizer account credentials.

The test configuration requires:
- Credentials for a dedicated MySQL integration-test database.
- A separate test JWT signing secret.

These local configuration files are excluded from version control to prevent credentials and secrets from being committed.

**Important:** The integration-test database uses Hibernate `create-drop`.

Hibernate creates the test database tables when the test application
context starts and drops those tables when the context is closed.
Existing data in those tables may therefore be permanently lost.
The MySQL test database itself must be created separately.

Never configure the test profile to use your development or production
database. Use a dedicated test database and, where possible, a separate
MySQL account with permissions restricted to that database.

### 3. Create the Test Database

Create the dedicated integration-test database in MySQL:

```sql
CREATE DATABASE event_ticketing_test_db;
```

The development database is configured for automatic creation when the MySQL user has the necessary permissions.

### 4. Run the Tests

Execute the complete test suite using the Maven Wrapper:

```powershell
.\mvnw.cmd clean test
```

### 5. Run the Application

Start the Spring Boot application:

```powershell
.\mvnw.cmd spring-boot:run
```

The application starts locally on port `8080`.

### 6. Access API Documentation

Once the application is running:

- Swagger UI: http://localhost:8080/swagger-ui/index.html
- OpenAPI specification: http://localhost:8080/v3/api-docs
