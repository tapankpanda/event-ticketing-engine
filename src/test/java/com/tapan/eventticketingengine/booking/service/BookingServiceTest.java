package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.dto.BookingResponse;
import com.tapan.eventticketingengine.booking.dto.CreateBookingRequest;
import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.entity.IdempotencyRecord;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.exception.IdempotencyKeyConflictException;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;
import com.tapan.eventticketingengine.booking.repository.IdempotencyRecordRepository;
import com.tapan.eventticketingengine.event.entity.Event;
import com.tapan.eventticketingengine.ticket.entity.TicketType;
import com.tapan.eventticketingengine.ticket.repository.TicketTypeRepository;

import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.Optional;


@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

    @Mock
    private BookingReservationProcessor reservationProcessor;

    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private TicketTypeRepository ticketTypeRepository;

    private BookingService bookingService;

    @BeforeEach
    void setUp() {

        Clock clock = Clock.fixed(
                Instant.parse("2026-11-29T00:00:00Z"),
                ZoneOffset.UTC
        );

        bookingService = new BookingService(
                reservationProcessor,
                idempotencyRecordRepository,
                bookingRepository,
                ticketTypeRepository,
                clock
        );
    }

    private CreateBookingRequest createValidRequest() {

        CreateBookingRequest request = new CreateBookingRequest();

        request.setEventId(1L);
        request.setTicketTypeId(1L);
        request.setQuantity(2);

        return request;
    }

    private Booking createExistingBooking() {

        Booking booking = mock(Booking.class);
        TicketType ticketType = mock(TicketType.class);
        Event event = mock(Event.class);

        when(booking.getId()).thenReturn(42L);
        when(booking.getTicketType()).thenReturn(ticketType);

        when(ticketType.getId()).thenReturn(1L);
        when(ticketType.getName()).thenReturn("VIP");
        when(ticketType.getEvent()).thenReturn(event);

        when(event.getId()).thenReturn(1L);
        when(event.getTitle())
                .thenReturn("Backend Engineering Workshop 2027");

        when(booking.getQuantity()).thenReturn(2);
        when(booking.getStatus()).thenReturn(BookingStatus.HELD);

        when(booking.getExpiresAt())
                .thenReturn(Instant.parse("2026-11-29T00:10:00Z"));

        when(booking.getConfirmationReference()).thenReturn(null);
        when(booking.getConfirmedAt()).thenReturn(null);

        when(booking.getCreatedAt())
                .thenReturn(Instant.parse("2026-11-29T00:00:00Z"));

        return booking;
    }

    private String generateRequestHash(
            Long userId,
            Long eventId,
            Long ticketTypeId,
            int quantity
    ) throws Exception {

        String canonicalRequest =
                "userId=" + userId + "\n" +
                        "eventId=" + eventId + "\n" +
                        "ticketTypeId=" + ticketTypeId + "\n" +
                        "quantity=" + quantity;

        byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(canonicalRequest.getBytes(StandardCharsets.UTF_8));

        return HexFormat.of().formatHex(hash);
    }

    private void verifyNoCollaboratorInteractions() {

        verifyNoInteractions(
                reservationProcessor,
                idempotencyRecordRepository,
                bookingRepository,
                ticketTypeRepository
        );
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = {0L, -1L})
    void shouldRejectInvalidCustomerId(Long userId) {

        assertThatThrownBy(
                () -> bookingService.reserve(
                        userId,
                        createValidRequest(),
                        "key-1"
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Authenticated user ID must be valid");

        verifyNoCollaboratorInteractions();
    }

    @Test
    void shouldRejectNullReservationRequest() {

        assertThatThrownBy(
                () -> bookingService.reserve(1L, null, "key-1")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reservation request fields are required");

        verifyNoCollaboratorInteractions();
    }

    @Test
    void shouldRejectRequestWithMissingEventId() {

        CreateBookingRequest request = createValidRequest();
        request.setEventId(null);

        assertThatThrownBy(
                () -> bookingService.reserve(1L, request, "key-1")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reservation request fields are required");

        verifyNoCollaboratorInteractions();
    }

    @Test
    void shouldRejectRequestWithMissingTicketTypeId() {

        CreateBookingRequest request = createValidRequest();
        request.setTicketTypeId(null);

        assertThatThrownBy(
                () -> bookingService.reserve(1L, request, "key-1")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reservation request fields are required");

        verifyNoCollaboratorInteractions();
    }

    @Test
    void shouldRejectRequestWithMissingQuantity() {

        CreateBookingRequest request = createValidRequest();
        request.setQuantity(null);

        assertThatThrownBy(
                () -> bookingService.reserve(1L, request, "key-1")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reservation request fields are required");

        verifyNoCollaboratorInteractions();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    void shouldRejectNonPositiveEventId(Long eventId) {

        CreateBookingRequest request = createValidRequest();
        request.setEventId(eventId);

        assertThatThrownBy(
                () -> bookingService.reserve(1L, request, "key-1")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Event ID and ticket type ID must be positive");

        verifyNoCollaboratorInteractions();
    }

    @ParameterizedTest
    @ValueSource(longs = {0L, -1L})
    void shouldRejectNonPositiveTicketTypeId(Long ticketTypeId) {

        CreateBookingRequest request = createValidRequest();
        request.setTicketTypeId(ticketTypeId);

        assertThatThrownBy(
                () -> bookingService.reserve(1L, request, "key-1")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Event ID and ticket type ID must be positive");

        verifyNoCollaboratorInteractions();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 11})
    void shouldRejectQuantityOutsideAllowedRange(int quantity) {

        CreateBookingRequest request = createValidRequest();
        request.setQuantity(quantity);

        assertThatThrownBy(
                () -> bookingService.reserve(1L, request, "key-1")
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Reservation quantity must be between 1 and 10");

        verifyNoCollaboratorInteractions();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " ", "\t"})
    void shouldRejectMissingOrBlankIdempotencyKey(String idempotencyKey) {

        assertThatThrownBy(
                () -> bookingService.reserve(
                        1L,
                        createValidRequest(),
                        idempotencyKey
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Idempotency-Key header is required");

        verifyNoCollaboratorInteractions();
    }

    @Test
    void shouldRejectIdempotencyKeyExceeding128Characters() {

        String idempotencyKey = "k".repeat(129);

        assertThatThrownBy(
                () -> bookingService.reserve(
                        1L,
                        createValidRequest(),
                        idempotencyKey
                )
        )
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Idempotency key cannot exceed 128 characters");

        verifyNoCollaboratorInteractions();
    }

    @Test
    void shouldReturnOriginalBookingWhenSameKeyAndSamePayloadAreReplayed()
            throws Exception {

        String idempotencyKey = "key-1";

        String requestHash = generateRequestHash(
                1L,
                1L,
                1L,
                2
        );

        IdempotencyRecord existingRecord = mock(IdempotencyRecord.class);
        Booking existingBooking = createExistingBooking();

        when(idempotencyRecordRepository
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey))
                .thenReturn(Optional.of(existingRecord));

        when(existingRecord.getRequestHash()).thenReturn(requestHash);
        when(existingRecord.getBooking()).thenReturn(existingBooking);

        BookingResponse response = bookingService.reserve(
                1L,
                createValidRequest(),
                idempotencyKey
        );

        assertThat(response.getBookingId()).isEqualTo(42L);
        assertThat(response.getEventId()).isEqualTo(1L);
        assertThat(response.getTicketTypeId()).isEqualTo(1L);
        assertThat(response.getQuantity()).isEqualTo(2);
        assertThat(response.getStatus()).isEqualTo(BookingStatus.HELD);

        verify(idempotencyRecordRepository)
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey);

        verifyNoInteractions(
                reservationProcessor,
                bookingRepository,
                ticketTypeRepository
        );
    }

    @Test
    void shouldRejectSameKeyWhenRequestPayloadIsDifferent() {

        IdempotencyRecord existingRecord = mock(IdempotencyRecord.class);

        when(idempotencyRecordRepository
                .findByUser_IdAndIdempotencyKey(1L, "key-1"))
                .thenReturn(Optional.of(existingRecord));

        when(existingRecord.getRequestHash())
                .thenReturn("different-request-hash");

        assertThatThrownBy(
                () -> bookingService.reserve(
                        1L,
                        createValidRequest(),
                        "key-1"
                )
        )
                .isInstanceOf(IdempotencyKeyConflictException.class);

        verifyNoInteractions(
                reservationProcessor,
                bookingRepository,
                ticketTypeRepository
        );
    }

    @Test
    void shouldReturnWinningBookingWhenDuplicateIdempotencyKeyIsDetected()
            throws Exception {

        String idempotencyKey = "key-1";

        CreateBookingRequest request = createValidRequest();

        String requestHash = generateRequestHash(
                1L,
                1L,
                1L,
                2
        );

        // Simulate the idempotency record created by the winning request
        IdempotencyRecord existingRecord = mock(IdempotencyRecord.class);
        Booking existingBooking = createExistingBooking();

        // First lookup returns empty
        // Second lookup returns the record created by the concurrent request
        when(idempotencyRecordRepository
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey))
                .thenReturn(
                        Optional.empty(),
                        Optional.of(existingRecord)
                );

        when(existingRecord.getRequestHash()).thenReturn(requestHash);
        when(existingRecord.getBooking()).thenReturn(existingBooking);

        // Simulate the exact database unique constraint violation
        ConstraintViolationException constraintException =
                mock(ConstraintViolationException.class);

        when(constraintException.getConstraintName())
                .thenReturn("uk_idempotency_user_key");

        DataIntegrityViolationException duplicateKeyException =
                new DataIntegrityViolationException(
                        "Duplicate idempotency key",
                        constraintException
                );

        // Simulate the losing request encountering the duplicate key
        doThrow(duplicateKeyException)
                .when(reservationProcessor)
                .reserve(
                        1L,       // userId
                        1L,             // eventId
                        1L,             // ticketTypeId
                        2,              // quantity
                        idempotencyKey,
                        requestHash
                );

        // Execute the reservation request
        BookingResponse response = bookingService.reserve(
                1L,
                request,
                idempotencyKey
        );

        // The original booking should be returned
        assertThat(response.getBookingId()).isEqualTo(42L);
        assertThat(response.getStatus()).isEqualTo(BookingStatus.HELD);

        // Verify that the idempotency record was looked up twice
        verify(idempotencyRecordRepository, times(2))
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey);

        // Verify that the reservation processor was invoked once
        verify(reservationProcessor)
                .reserve(
                        1L,
                        1L,
                        1L,
                        2,
                        idempotencyKey,
                        requestHash
                );

        // These repositories should not be accessed directly by BookingService
        verifyNoInteractions(
                bookingRepository,
                ticketTypeRepository
        );
    }

    @Test
    void shouldRejectDuplicateIdempotencyKeyWhenConcurrentPayloadIsDifferent()
            throws Exception {

        String idempotencyKey = "key-1";

        CreateBookingRequest request = createValidRequest();

        String requestHash = generateRequestHash(
                1L,
                1L,
                1L,
                2
        );

        // Simulate the idempotency record created by another request
        IdempotencyRecord existingRecord = mock(IdempotencyRecord.class);

        // First lookup: no record exists
        // Second lookup: the concurrent request's record is found
        when(idempotencyRecordRepository
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey))
                .thenReturn(
                        Optional.empty(),
                        Optional.of(existingRecord)
                );

        // The winning request used a different payload
        when(existingRecord.getRequestHash())
                .thenReturn("different-request-hash");

        // Simulate the exact database unique constraint violation.
        ConstraintViolationException constraintException =
                mock(ConstraintViolationException.class);

        when(constraintException.getConstraintName())
                .thenReturn("uk_idempotency_user_key");

        DataIntegrityViolationException duplicateKeyException =
                new DataIntegrityViolationException(
                        "Duplicate idempotency key",
                        constraintException
                );

        // The losing request attempts to reserve with its own payload
        doThrow(duplicateKeyException)
                .when(reservationProcessor)
                .reserve(
                        1L,       // userId
                        1L,             // eventId
                        1L,             // ticketTypeId
                        2,              // quantity
                        idempotencyKey,
                        requestHash
                );

        // The service must reject the request because the hashes differ
        assertThatThrownBy(
                () -> bookingService.reserve(
                        1L,
                        request,
                        idempotencyKey
                )
        )
                .isInstanceOf(IdempotencyKeyConflictException.class);

        // Verify that the service performed both lookups
        verify(idempotencyRecordRepository, times(2))
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey);

        // Verify that the reservation processor was called once
        verify(reservationProcessor)
                .reserve(
                        1L,
                        1L,
                        1L,
                        2,
                        idempotencyKey,
                        requestHash
                );

        // BookingService must not access these repositories directly
        verifyNoInteractions(
                bookingRepository,
                ticketTypeRepository
        );
    }

    @Test
    void shouldRethrowUnrelatedDatabaseConstraintViolation()
            throws Exception {

        String idempotencyKey = "key-1";

        CreateBookingRequest request = createValidRequest();

        String requestHash = generateRequestHash(
                1L,
                1L,
                1L,
                2
        );

        // No existing idempotency record
        when(idempotencyRecordRepository
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey))
                .thenReturn(Optional.empty());

        // Simulate a database constraint violation unrelated to the idempotency key
        ConstraintViolationException constraintException =
                mock(ConstraintViolationException.class);

        when(constraintException.getConstraintName())
                .thenReturn("uk_ticket_types_event_name");

        DataIntegrityViolationException databaseException =
                new DataIntegrityViolationException(
                        "Unrelated database constraint violation",
                        constraintException
                );

        doThrow(databaseException)
                .when(reservationProcessor)
                .reserve(
                        1L,
                        1L,
                        1L,
                        2,
                        idempotencyKey,
                        requestHash
                );

        // BookingService must rethrow the original exception
        assertThatThrownBy(
                () -> bookingService.reserve(
                        1L,
                        request,
                        idempotencyKey
                )
        )
                .isSameAs(databaseException);

        // Only the initial lookup should happen
        verify(idempotencyRecordRepository)
                .findByUser_IdAndIdempotencyKey(1L, idempotencyKey);

        // Reservation processor should be called once
        verify(reservationProcessor)
                .reserve(
                        1L,
                        1L,
                        1L,
                        2,
                        idempotencyKey,
                        requestHash
                );

        verifyNoInteractions(
                bookingRepository,
                ticketTypeRepository
        );
    }
}
