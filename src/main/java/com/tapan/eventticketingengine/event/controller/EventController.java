package com.tapan.eventticketingengine.event.controller;

import com.tapan.eventticketingengine.event.dto.CreateEventRequest;
import com.tapan.eventticketingengine.event.dto.EventResponse;
import com.tapan.eventticketingengine.event.dto.UpdateEventRequest;
import com.tapan.eventticketingengine.event.service.EventService;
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
public class EventController {

    private final EventService eventService;

    public EventController(EventService eventService) {
        this.eventService = eventService;
    }

    @Operation(
            summary = "Create an event",
            description = "Creates a draft event for the authenticated organizer. Requires the ORGANIZER role.",
            security = @SecurityRequirement(name = "bearerAuth"),
            responses = {
                    @ApiResponse(
                            responseCode = "201",
                            description = "Event created successfully"
                    )
            }
    )
    @PostMapping("/organizer/events")
    public ResponseEntity<EventResponse> createEvent(
            @Valid @RequestBody CreateEventRequest request,
            Authentication authentication
    ) {
        EventResponse response = eventService.createEvent(
                request,
                authentication.getName()
        );

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    @Operation(
            summary = "Update an event",
            description = "Updates an organizer-owned draft event. Requires the ORGANIZER role.",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    @PutMapping("/organizer/events/{eventId}")
    public ResponseEntity<EventResponse> updateEvent(
            @PathVariable Long eventId,
            @Valid @RequestBody UpdateEventRequest request,
            Authentication authentication
    ) {
        EventResponse response = eventService.updateEvent(
                eventId,
                request,
                authentication.getName()
        );

        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "Publish an event",
            description = "Publishes an organizer-owned draft event. Requires the ORGANIZER role.",
            security = @SecurityRequirement(name = "bearerAuth")
    )
    @PostMapping("/organizer/events/{eventId}/publish")
    public ResponseEntity<EventResponse> publishEvent(
            @PathVariable Long eventId,
            Authentication authentication
    ) {
        EventResponse response = eventService.publishEvent(
                eventId,
                authentication.getName()
        );

        return ResponseEntity.ok(response);
    }

    @Operation(
            summary = "List published events",
            description = """
                Retrieves all events that have been published.
                Only events with PUBLISHED status are returned.
                This is a public endpoint and does not require authentication.
                """
    )
    @GetMapping("/events")
    public ResponseEntity<List<EventResponse>> getAllPublishedEvents() {
        return ResponseEntity.ok(
                eventService.getAllPublishedEvents()
        );
    }

    @Operation(
            summary = "Retrieve a published event",
            description = """
                Retrieves the details of a published event using its event ID.
                Draft events are not available through this public endpoint.
                Authentication is not required.
                """
    )
    @GetMapping("/events/{eventId}")
    public ResponseEntity<EventResponse> getPublishedEvent(
            @PathVariable Long eventId
    ) {
        return ResponseEntity.ok(
                eventService.getPublishedEvent(eventId)
        );
    }

}
