package com.tapan.eventticketingengine.booking.controller;

import com.tapan.eventticketingengine.booking.dto.BookingResponse;
import com.tapan.eventticketingengine.booking.dto.CreateBookingRequest;
import com.tapan.eventticketingengine.booking.service.BookingService;
import com.tapan.eventticketingengine.user.entity.User;
import com.tapan.eventticketingengine.user.repository.UserRepository;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@RestController
@RequestMapping("/api/v1/bookings")
@SecurityRequirement(name = "bearerAuth")
public class BookingController {

    private final BookingService bookingService;
    private final UserRepository userRepository;

    public BookingController(
            BookingService bookingService,
            UserRepository userRepository
    ) {
        this.bookingService = bookingService;
        this.userRepository = userRepository;
    }

    @Operation(
            summary = "Reserve tickets",
            description = """
                Creates a time-limited booking hold for the authenticated customer.
                Requires an Idempotency-Key header to prevent duplicate reservations
                when requests are retried.
                """,
            responses = {
                    @ApiResponse(
                            responseCode = "201",
                            description = "Booking successfully created"
                    )
            }
    )
    @PostMapping
    public ResponseEntity<BookingResponse> reserveBooking(

            @Valid @RequestBody CreateBookingRequest request,
            @Parameter(
                    name = "Idempotency-Key",
                    in = ParameterIn.HEADER,
                    required = true,
                    description = "Unique key required for booking reservations. Reusing the same key and payload safely returns the existing booking."
            )
            @RequestHeader(
                    name = "Idempotency-Key",
                    required = false
            )
            String idempotencyKey,

            @AuthenticationPrincipal UserDetails userDetails

    ) {

        User customer = getAuthenticatedCustomer(userDetails);

        BookingResponse response = bookingService.reserve(
                customer.getId(),
                request,
                idempotencyKey
        );

        // Return HTTP 201 Created with the booking resource location
        URI location = URI.create(
                "/api/v1/bookings/" + response.getBookingId()
        );

        return ResponseEntity
                .created(location)
                .body(response);
    }

    @GetMapping("/{bookingId}")
    public ResponseEntity<BookingResponse> getBooking(
            @PathVariable Long bookingId,
            @AuthenticationPrincipal UserDetails userDetails
    ) {

        User customer = getAuthenticatedCustomer(userDetails);

        BookingResponse response = bookingService.getBooking(
                customer.getId(),
                bookingId
        );

        return ResponseEntity.ok(response);
    }

    @GetMapping
    public ResponseEntity<Page<BookingResponse>> getBookings(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal UserDetails userDetails
    ) {

        User customer = getAuthenticatedCustomer(userDetails);

        Page<BookingResponse> response = bookingService.getBookings(
                customer.getId(),
                page,
                size
        );

        return ResponseEntity.ok(response);
    }

    @PostMapping("/{bookingId}/confirm")
    public ResponseEntity<BookingResponse> confirmBooking(
            @PathVariable Long bookingId,
            @AuthenticationPrincipal UserDetails userDetails
    ) {

        User customer = getAuthenticatedCustomer(userDetails);

        BookingResponse response = bookingService.confirmBooking(
                customer.getId(),
                bookingId
        );

        return ResponseEntity.ok(response);
    }

    @PostMapping("/{bookingId}/cancel")
    public ResponseEntity<BookingResponse> cancelBooking(
            @PathVariable Long bookingId,
            @AuthenticationPrincipal UserDetails userDetails
    ) {

        User customer = getAuthenticatedCustomer(userDetails);

        BookingResponse response = bookingService.cancelBooking(
                customer.getId(),
                bookingId
        );

        return ResponseEntity.ok(response);
    }

    private User getAuthenticatedCustomer(UserDetails userDetails) {

        String authenticatedEmail = userDetails.getUsername();

        return userRepository.findByEmail(authenticatedEmail)
                .orElseThrow(() -> new IllegalStateException(
                        "Authenticated customer account no longer exists"
                ));
    }
}
