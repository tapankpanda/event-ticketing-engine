package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.dto.BookingResponse;
import com.tapan.eventticketingengine.booking.dto.CreateBookingRequest;
import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.entity.IdempotencyRecord;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.exception.BookingExpiredException;
import com.tapan.eventticketingengine.booking.exception.BookingNotFoundException;
import com.tapan.eventticketingengine.booking.exception.BookingNotHeldException;
import com.tapan.eventticketingengine.booking.exception.IdempotencyKeyConflictException;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;
import com.tapan.eventticketingengine.booking.repository.IdempotencyRecordRepository;
import com.tapan.eventticketingengine.event.entity.Event;
import com.tapan.eventticketingengine.ticket.entity.TicketType;

import com.tapan.eventticketingengine.ticket.repository.TicketTypeRepository;
import org.hibernate.exception.ConstraintViolationException;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Service
public class BookingService {

    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 128;

    private static final String IDEMPOTENCY_UNIQUE_CONSTRAINT =
            "uk_idempotency_user_key";

    private final BookingReservationProcessor reservationProcessor;
    private final IdempotencyRecordRepository idempotencyRecordRepository;
    private final BookingRepository bookingRepository;
    private final TicketTypeRepository ticketTypeRepository;
    private final Clock clock;

    public BookingService(
            BookingReservationProcessor reservationProcessor,
            IdempotencyRecordRepository idempotencyRecordRepository,
            BookingRepository bookingRepository,
            TicketTypeRepository ticketTypeRepository,
            Clock clock
    ) {
        this.reservationProcessor = reservationProcessor;
        this.idempotencyRecordRepository = idempotencyRecordRepository;
        this.bookingRepository = bookingRepository;
        this.ticketTypeRepository = ticketTypeRepository;
        this.clock = clock;
    }

    public BookingResponse reserve(
            Long userId,
            CreateBookingRequest request,
            String idempotencyKey
    ) {

        validateRequest(userId, request);
        validateIdempotencyKey(idempotencyKey);

        Long eventId = request.getEventId();
        Long ticketTypeId = request.getTicketTypeId();
        int quantity = request.getQuantity();

        // Generate a canonical SHA-256 request hash
        String requestHash = generateRequestHash(
                userId,
                eventId,
                ticketTypeId,
                quantity
        );

        // Check whether this customer has already used this key
        Optional<IdempotencyRecord> existingRecord =
                idempotencyRecordRepository.findByUser_IdAndIdempotencyKey(
                        userId,
                        idempotencyKey
                );

        if (existingRecord.isPresent()) {
            return resolveExistingRequest(
                    existingRecord.get(),
                    requestHash
            );
        }

        // Attempt a new reservation in a separate transaction
        try {
            return reservationProcessor.reserve(
                    userId,
                    eventId,
                    ticketTypeId,
                    quantity,
                    idempotencyKey,
                    requestHash
            );

        } catch (DataIntegrityViolationException exception) {

            // Only recover from a duplicate idempotency-key violation
            if (!isIdempotencyKeyConstraintViolation(exception)) {
                throw exception;
            }

            // The processor transaction has rolled back
            // Retrieve the winning request in a fresh transaction
            IdempotencyRecord winningRecord =
                    idempotencyRecordRepository
                            .findByUser_IdAndIdempotencyKey(
                                    userId,
                                    idempotencyKey
                            )
                            .orElseThrow(() -> exception);

            return resolveExistingRequest(
                    winningRecord,
                    requestHash
            );
        }
    }

    @Transactional(readOnly = true)
    public BookingResponse getBooking(Long userId, Long bookingId) {

        validateCustomerId(userId);

        if (bookingId == null || bookingId <= 0) {
            throw new IllegalArgumentException(
                    "Booking ID must be positive"
            );
        }

        Booking booking = bookingRepository
                .findByIdAndUser_Id(bookingId, userId)
                .orElseThrow(() -> new BookingNotFoundException(bookingId));

        return toResponse(booking);
    }

    @Transactional(readOnly = true)
    public Page<BookingResponse> getBookings(
            Long userId,
            int page,
            int size
    ) {

        validateCustomerId(userId);

        if (page < 0) {
            throw new IllegalArgumentException(
                    "Page number cannot be negative"
            );
        }

        if (size < 1 || size > 100) {
            throw new IllegalArgumentException(
                    "Page size must be between 1 and 100"
            );
        }

        return bookingRepository
                .findAllByUser_IdOrderByCreatedAtDesc(
                        userId,
                        PageRequest.of(page, size)
                )
                .map(this::toResponse);
    }

    @Transactional
    public BookingResponse confirmBooking(
            Long userId,
            Long bookingId
    ) {

        validateCustomerId(userId);

        if (bookingId == null || bookingId <= 0) {
            throw new IllegalArgumentException(
                    "Booking ID must be positive"
            );
        }

        Booking booking = bookingRepository
                .findByIdForUpdate(bookingId)
                .orElseThrow(() -> new BookingNotFoundException(bookingId));

        // Do not reveal whether another customer's booking exists
        if (!booking.getUser().getId().equals(userId)) {
            throw new BookingNotFoundException(bookingId);
        }

        // Only HELD bookings can be confirmed
        if (booking.getStatus() != BookingStatus.HELD) {
            throw new BookingNotHeldException(bookingId);
        }

        Instant now = Instant.now(clock);

        if (!now.isBefore(booking.getExpiresAt())) {
            throw new BookingExpiredException(bookingId);
        }

        UUID confirmationReference = UUID.randomUUID();

        booking.confirm(confirmationReference, now);

        // Transfer inventory atomically: RESERVED -> SOLD
        int updatedRows = ticketTypeRepository.confirmInventory(
                booking.getTicketType().getId(),
                booking.getQuantity(),
                now
        );

        // Any failure must roll back the booking state transition too
        if (updatedRows != 1) {
            throw new IllegalStateException(
                    "Failed to transfer reserved inventory for booking ID: "
                            + bookingId
            );
        }

        return toResponse(booking);
    }

    @Transactional
    public BookingResponse cancelBooking(
            Long userId,
            Long bookingId
    ) {

        validateCustomerId(userId);

        if (bookingId == null || bookingId <= 0) {
            throw new IllegalArgumentException(
                    "Booking ID must be positive"
            );
        }

        Booking booking = bookingRepository
                .findByIdForUpdate(bookingId)
                .orElseThrow(() -> new BookingNotFoundException(bookingId));

        // Verify ownership
        if (!booking.getUser().getId().equals(userId)) {
            throw new BookingNotFoundException(bookingId);
        }

        if (booking.getStatus() != BookingStatus.HELD) {
            throw new BookingNotHeldException(bookingId);
        }

        Instant now = Instant.now(clock);

        // Reject cancellation after the hold deadline
        if (!now.isBefore(booking.getExpiresAt())) {
            throw new BookingExpiredException(bookingId);
        }

        booking.cancel(now);

        // Release inventory: RESERVED -> AVAILABLE
        int updatedRows = ticketTypeRepository.releaseInventory(
                booking.getTicketType().getId(),
                booking.getQuantity(),
                now
        );

        // Roll back the entire transaction if inventory release fails
        if (updatedRows != 1) {
            throw new IllegalStateException(
                    "Failed to release reserved inventory for booking ID: "
                            + bookingId
            );
        }

        return toResponse(booking);
    }

    private void validateCustomerId(Long userId) {

        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException(
                    "Authenticated customer ID must be valid"
            );
        }
    }

    private BookingResponse resolveExistingRequest(
            IdempotencyRecord existingRecord,
            String requestHash
    ) {

        // Same key with different request data is not allowed
        if (!existingRecord.getRequestHash().equals(requestHash)) {
            throw new IdempotencyKeyConflictException();
        }

        // Same key and same request: return the original booking
        return toResponse(existingRecord.getBooking());
    }

    private String generateRequestHash(
            Long userId,
            Long eventId,
            Long ticketTypeId,
            int quantity
    ) {

        // Stable canonical representation of the request
        String canonicalRequest =
                "userId=" + userId + "\n" +
                        "eventId=" + eventId + "\n" +
                        "ticketTypeId=" + ticketTypeId + "\n" +
                        "quantity=" + quantity;

        try {
            MessageDigest messageDigest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = messageDigest.digest(
                    canonicalRequest.getBytes(StandardCharsets.UTF_8)
            );

            return HexFormat.of().formatHex(hash);

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 algorithm is unavailable",
                    exception
            );
        }
    }

    private boolean isIdempotencyKeyConstraintViolation(
            DataIntegrityViolationException exception
    ) {

        Throwable cause = exception;

        while (cause != null) {

            if (cause instanceof ConstraintViolationException violation) {

                String constraintName = violation.getConstraintName();

                if (constraintName != null &&
                        constraintName.endsWith(
                                IDEMPOTENCY_UNIQUE_CONSTRAINT
                        )) {
                    return true;
                }
            }

            if (cause instanceof SQLException sqlException) {

                // MySQL error 1062 means duplicate entry
                if (sqlException.getErrorCode() == 1062 &&
                        sqlException.getMessage() != null &&
                        sqlException.getMessage().contains(
                                IDEMPOTENCY_UNIQUE_CONSTRAINT
                        )) {
                    return true;
                }
            }

            cause = cause.getCause();
        }

        return false;
    }

    private BookingResponse toResponse(Booking booking) {

        TicketType ticketType = booking.getTicketType();
        Event event = ticketType.getEvent();

        return new BookingResponse(
                booking.getId(),
                event.getId(),
                event.getTitle(),
                ticketType.getId(),
                ticketType.getName(),
                booking.getQuantity(),
                booking.getStatus(),
                booking.getExpiresAt(),
                booking.getConfirmationReference(),
                booking.getConfirmedAt(),
                booking.getCreatedAt()
        );
    }

    private void validateRequest(
            Long userId,
            CreateBookingRequest request
    ) {

        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException(
                    "Authenticated user ID must be valid"
            );
        }

        if (request == null ||
                request.getEventId() == null ||
                request.getTicketTypeId() == null ||
                request.getQuantity() == null) {
            throw new IllegalArgumentException(
                    "Reservation request fields are required"
            );
        }

        if (request.getEventId() <= 0 ||
                request.getTicketTypeId() <= 0) {
            throw new IllegalArgumentException(
                    "Event ID and ticket type ID must be positive"
            );
        }

        if (request.getQuantity() < 1 ||
                request.getQuantity() > 10) {
            throw new IllegalArgumentException(
                    "Reservation quantity must be between 1 and 10"
            );
        }
    }

    private void validateIdempotencyKey(String idempotencyKey) {

        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new IllegalArgumentException(
                    "Idempotency-Key header is required"
            );
        }

        if (idempotencyKey.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new IllegalArgumentException(
                    "Idempotency key cannot exceed 128 characters"
            );
        }
    }
}
