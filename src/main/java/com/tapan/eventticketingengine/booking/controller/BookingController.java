package com.tapan.eventticketingengine.booking.controller;

import com.tapan.eventticketingengine.booking.dto.BookingResponse;
import com.tapan.eventticketingengine.booking.dto.CreateBookingRequest;
import com.tapan.eventticketingengine.booking.service.BookingService;
import com.tapan.eventticketingengine.common.exception.ApiErrorResponse;
import com.tapan.eventticketingengine.user.entity.User;
import com.tapan.eventticketingengine.user.repository.UserRepository;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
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
    @ApiResponses({
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid request, validation failure, or missing Idempotency-Key",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication is required",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "The authenticated user does not have the CUSTOMER role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Event or ticket type not found",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Insufficient inventory or Idempotency-Key conflict",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "Unexpected server error",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            )
    })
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

    @Operation(
            summary = "Retrieve a booking",
            description = """
                Retrieves a booking belonging to the authenticated customer
                using its booking ID. Requires the CUSTOMER role.
                """,
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "Booking retrieved successfully",
                            useReturnTypeSchema = true
                    )
            }
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication is required",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "The authenticated user does not have the CUSTOMER role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Booking not found for the authenticated customer",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "Unexpected server error",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            )
    })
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

    @Operation(
            summary = "Retrieve customer bookings",
            description = """
                Retrieves the authenticated customer's booking history
                in paginated form. The default page index is 0 and the
                default page size is 20. Requires the CUSTOMER role.
                """,
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "Customer bookings retrieved successfully",
                            useReturnTypeSchema = true
                    )
            }
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "400",
                    description = "Invalid pagination parameters",
                    content = @Content(
                            schema = @Schema(implementation = ApiErrorResponse.class)
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication is required",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "The authenticated user does not have the CUSTOMER role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "Unexpected server error",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            )
    })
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

    @Operation(
            summary = "Confirm a booking",
            description = """
                Confirms an eligible HELD booking belonging to the
                authenticated customer. Successful confirmation changes
                the booking status to CONFIRMED and generates a confirmation
                reference and confirmation timestamp. Confirmation is
                simulated; no payment processing is performed.
                Requires the CUSTOMER role.
                """,
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "Booking confirmed successfully",
                            useReturnTypeSchema = true
                    )
            }
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication is required",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "The authenticated user does not have the CUSTOMER role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Booking not found for the authenticated customer",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Booking has expired or is no longer in the HELD state",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "Unexpected server error",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            )
    })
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

    @Operation(
            summary = "Cancel a booking",
            description = """
                Cancels an eligible HELD booking belonging to the
                authenticated customer and releases its reserved ticket
                inventory. Bookings that are no longer in the HELD state
                cannot be cancelled. Requires the CUSTOMER role.
                """,
            responses = {
                    @ApiResponse(
                            responseCode = "200",
                            description = "Booking cancelled successfully",
                            useReturnTypeSchema = true
                    )
            }
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "401",
                    description = "Authentication is required",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "403",
                    description = "The authenticated user does not have the CUSTOMER role",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "Booking not found for the authenticated customer",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "409",
                    description = "Booking has expired or is no longer in the HELD state",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "Unexpected server error",
                    content = @Content(schema = @Schema(implementation = ApiErrorResponse.class))
            )
    })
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
