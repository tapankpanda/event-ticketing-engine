package com.tapan.eventticketingengine.config;

import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;

import org.springframework.context.annotation.Configuration;

@Configuration
@OpenAPIDefinition(
        info = @Info(
                title = "Event Ticketing Engine API",
                version = "1.0.0",
                description = """
                        A secure, transaction-safe, high-concurrency REST API for
                        event publishing, ticket inventory management, and customer
                        bookings.

                        Organizers can create and publish events, configure ticket
                        types, and manage ticket inventory. Customers can check
                        ticket availability and create, retrieve, confirm, or cancel
                        eligible bookings.

                        The booking workflow is designed to preserve inventory
                        consistency under concurrent requests through transactional
                        processing, pessimistic database locking, and atomic
                        inventory updates. These mechanisms prevent ticket
                        overselling, while idempotency keys ensure that retries
                        using the same key and request payload do not create
                        duplicate bookings.

                        Temporary booking holds are processed automatically after
                        their reservation deadlines have passed, safely releasing
                        reserved inventory back to available stock.

                        Authentication and role-based access control are implemented
                        using Spring Security and JWT, with separate CUSTOMER and
                        ORGANIZER roles.

                        Built with Java 21, Spring Boot, Spring Data JPA, and MySQL.
                        """
        )
)
@SecurityScheme(
        name = "bearerAuth",
        type = SecuritySchemeType.HTTP,
        scheme = "bearer",
        bearerFormat = "JWT",
        description = """
                Enter a valid JWT access token obtained through the login endpoint.
                Do not include the 'Bearer ' prefix.
                Swagger UI will automatically add the Bearer prefix to the
                Authorization header for API operations that require bearerAuth.
                """
)
public class OpenApiConfig {
}