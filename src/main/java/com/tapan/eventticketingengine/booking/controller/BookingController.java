package com.tapan.eventticketingengine.booking.controller;

import com.tapan.eventticketingengine.booking.dto.BookingResponse;
import com.tapan.eventticketingengine.booking.dto.CreateBookingRequest;
import com.tapan.eventticketingengine.booking.service.BookingService;
import com.tapan.eventticketingengine.user.entity.User;
import com.tapan.eventticketingengine.user.repository.UserRepository;

import jakarta.validation.Valid;

import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;

import java.net.URI;

@RestController
@RequestMapping("/api/v1/bookings")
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

    @PostMapping
    public ResponseEntity<BookingResponse> reserveBooking(

            @Valid @RequestBody CreateBookingRequest request,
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
