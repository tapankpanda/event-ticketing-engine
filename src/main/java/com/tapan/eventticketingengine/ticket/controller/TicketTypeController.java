package com.tapan.eventticketingengine.ticket.controller;

import com.tapan.eventticketingengine.ticket.dto.CreateTicketTypeRequest;
import com.tapan.eventticketingengine.ticket.dto.TicketTypeAvailabilityResponse;
import com.tapan.eventticketingengine.ticket.dto.TicketTypeResponse;
import com.tapan.eventticketingengine.ticket.service.TicketTypeService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class TicketTypeController {

    private final TicketTypeService ticketTypeService;

    public TicketTypeController(TicketTypeService ticketTypeService) {
        this.ticketTypeService = ticketTypeService;
    }

    @Operation(
            summary = "Create a ticket type",
            description = "Creates a ticket type and initializes its inventory for the specified event. Requires the ORGANIZER role.",
            security = @SecurityRequirement(name = "bearerAuth"),
            responses = {
                    @ApiResponse(
                            responseCode = "201",
                            description = "Ticket type created successfully"
                    )
            }
    )
    @PostMapping("/organizer/events/{eventId}/ticket-types")
    public ResponseEntity<TicketTypeResponse> createTicketType(
            @PathVariable Long eventId,
            @Valid @RequestBody CreateTicketTypeRequest request,
            Authentication authentication
    ) {

        TicketTypeResponse response = ticketTypeService.createTicketType(
                eventId,
                request,
                authentication.getName()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @Operation(
            summary = "List event ticket types",
            description = """
                Retrieves the ticket types configured for the specified event.
                Returns the ticket categories and their inventory information.
                This is a public endpoint and does not require authentication.
                """
    )
    @GetMapping("/events/{eventId}/ticket-types")
    public ResponseEntity<List<TicketTypeResponse>> getTicketTypesByEvent(
            @PathVariable Long eventId
    ) {

        return ResponseEntity.ok(
                ticketTypeService.getTicketTypesByEvent(eventId)
        );
    }

    @Operation(
            summary = "Retrieve a ticket type",
            description = """
                Retrieves the details of a ticket type using its ticket type ID,
                including its price and inventory quantities.
                This is a public endpoint and does not require authentication.
                """
    )
    @GetMapping("/ticket-types/{ticketTypeId}")
    public ResponseEntity<TicketTypeResponse> getTicketType(
            @PathVariable Long ticketTypeId
    ) {

        return ResponseEntity.ok(
                ticketTypeService.getTicketType(ticketTypeId)
        );
    }

    @Operation(
            summary = "Check ticket availability",
            description = """
                Retrieves the total and currently available ticket quantities
                for the specified ticket type.
                This is a public endpoint and does not require authentication.
                """
    )
    @GetMapping("/ticket-types/{ticketTypeId}/availability")
    public ResponseEntity<TicketTypeAvailabilityResponse> getTicketTypeAvailability(
            @PathVariable Long ticketTypeId
    ) {

        return ResponseEntity.ok(
                ticketTypeService.getTicketTypeAvailability(ticketTypeId)
        );
    }
}
