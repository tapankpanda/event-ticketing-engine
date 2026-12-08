# Event Ticketing Engine

A high-concurrency, transaction-safe event ticketing REST API built
with Java 21, Spring Boot, Spring Data JPA, and MySQL.

The system manages event publishing, ticket inventory, and customer
bookings with a strong focus on transactional consistency, concurrency
control, idempotency, and reliable booking lifecycle management.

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
- Organizer account initialization through a development-profile setup.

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
| Unit Testing | JUnit 5, Mockito |
| Integration Testing | Spring Boot Test, MySQL |

## Architecture

The application follows a modular monolith architecture with
a layered backend structure.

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

1. An authenticated customer submits a reservation request.
2. The system validates the request and checks its idempotency key.
3. The ticket inventory is protected using pessimistic database locking.
4. An atomic inventory update reserves the requested quantity.
5. The booking and idempotency record are persisted transactionally.
6. The customer receives a booking response with a temporary hold deadline.

The design ensures that concurrent reservation requests cannot
oversell available ticket inventory.

## Database Design

The application uses MySQL with five core business tables.

| Table | Responsibility |
|---|---|
| `users` | Stores customer and organizer accounts and their roles. |
| `events` | Stores event information, organizer ownership, and publication status. |
| `ticket_types` | Stores event-specific ticket categories, prices, and inventory quantities. |
| `bookings` | Stores customer reservations and their lifecycle information. |
| `idempotency_records` | Stores user-scoped idempotency keys and request payload hashes. |

### Inventory Consistency

Ticket inventory is maintained using four quantities:

- `totalQuantity` — Total tickets configured for a ticket type.
- `availableQuantity` — Tickets available for reservation.
- `reservedQuantity` — Tickets currently held by active bookings.
- `soldQuantity` — Tickets belonging to confirmed bookings.

The system maintains the following inventory invariant:

`totalQuantity = availableQuantity + reservedQuantity + soldQuantity`

Inventory transitions are performed transactionally to preserve this invariant.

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

### Idempotency

Booking reservation requests require an `Idempotency-Key` header.

- Keys are scoped to individual users.
- A unique database constraint prevents duplicate user-key records.
- Request payloads are hashed using SHA-256.
- Repeating a request with the same key and identical payload returns the
  existing booking.
- Reusing the same key with a different payload results in a conflict.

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

**Booking Reservation Requirement**

The reservation endpoint requires an `Idempotency-Key` HTTP header.
The key is used to make retried reservation requests safe and prevent
duplicate bookings.

### Interactive API Documentation

When the application is running locally, access:

- Swagger UI: http://localhost:8080/swagger-ui/index.html
- OpenAPI specification: http://localhost:8080/v3/api-docs

## Prerequisites

Before running the application, ensure the following software is installed:

- Java Development Kit (JDK) 21.
- MySQL Server 8.0 or later.
- Git.
- IntelliJ IDEA or another Java IDE (optional).

Maven does not need to be installed separately because the project
includes the Maven Wrapper.

## Getting Started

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

The development configuration requires:
- MySQL database credentials.
- A strong JWT signing secret.
- Development organizer account credentials.

The test configuration requires:
- Credentials for a dedicated MySQL integration-test database.
- A separate test JWT signing secret.

These local configuration files are excluded from version control to prevent credentials and secrets from being committed.

**Important:** The integration tests use a separate database with Hibernate `create-drop`. Never configure the test profile to use your development database.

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
