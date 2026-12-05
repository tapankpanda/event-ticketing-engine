package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.dto.BookingResponse;
import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.entity.IdempotencyRecord;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.exception.InsufficientInventoryException;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;
import com.tapan.eventticketingengine.booking.repository.IdempotencyRecordRepository;
import com.tapan.eventticketingengine.event.entity.Event;
import com.tapan.eventticketingengine.event.enums.EventStatus;
import com.tapan.eventticketingengine.ticket.entity.TicketType;
import com.tapan.eventticketingengine.ticket.exception.TicketTypeNotFoundException;
import com.tapan.eventticketingengine.ticket.repository.TicketTypeRepository;
import com.tapan.eventticketingengine.user.entity.User;
import com.tapan.eventticketingengine.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingReservationProcessorTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private TicketTypeRepository ticketTypeRepository;

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private IdempotencyRecordRepository idempotencyRecordRepository;

    private BookingReservationProcessor reservationProcessor;

    private final Instant fixedTime =
            Instant.parse("2026-11-29T00:00:00Z");

    @BeforeEach
    void setUp() {

        Clock clock = Clock.fixed(
                fixedTime,
                ZoneOffset.UTC
        );

        reservationProcessor = new BookingReservationProcessor(
                userRepository,
                ticketTypeRepository,
                bookingRepository,
                idempotencyRecordRepository,
                clock,
                Duration.ofMinutes(10)
        );
    }

    @Test
    void shouldCreateHeldBookingAndReserveInventory() {

        Long userId = 1L;
        Long eventId = 1L;
        Long ticketTypeId = 1L;
        int quantity = 2;

        String idempotencyKey = "key-1";
        String requestHash = "a".repeat(64);

        User user = org.mockito.Mockito.mock(User.class);
        TicketType ticketType = org.mockito.Mockito.mock(TicketType.class);
        Event event = org.mockito.Mockito.mock(Event.class);

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(ticketTypeRepository
                .findByIdAndEvent_IdAndEvent_Status(
                        ticketTypeId,
                        eventId,
                        EventStatus.PUBLISHED
                ))
                .thenReturn(Optional.of(ticketType));

        when(ticketTypeRepository.lockById(ticketTypeId))
                .thenReturn(Optional.of(ticketType));

        when(ticketType.getId()).thenReturn(ticketTypeId);
        when(ticketType.getName()).thenReturn("VIP");
        when(ticketType.getEvent()).thenReturn(event);

        when(event.getId()).thenReturn(eventId);
        when(event.getTitle())
                .thenReturn("Backend Engineering Workshop 2027");

        // Simulate JPA saving the booking and returning the same entity
        when(bookingRepository.saveAndFlush(any(Booking.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        when(ticketTypeRepository.reserveInventory(
                ticketTypeId,
                quantity,
                fixedTime
        )).thenReturn(1);

        BookingResponse response = reservationProcessor.reserve(
                userId,
                eventId,
                ticketTypeId,
                quantity,
                idempotencyKey,
                requestHash
        );

        // Verify the returned response
        assertThat(response.getEventId()).isEqualTo(eventId);
        assertThat(response.getEventTitle())
                .isEqualTo("Backend Engineering Workshop 2027");
        assertThat(response.getTicketTypeId()).isEqualTo(ticketTypeId);
        assertThat(response.getTicketTypeName()).isEqualTo("VIP");
        assertThat(response.getQuantity()).isEqualTo(quantity);
        assertThat(response.getStatus()).isEqualTo(BookingStatus.HELD);
        assertThat(response.getExpiresAt())
                .isEqualTo(fixedTime.plus(Duration.ofMinutes(10)));
        assertThat(response.getConfirmationReference()).isNull();
        assertThat(response.getConfirmedAt()).isNull();

        // Capture the actual booking passed to the repository
        ArgumentCaptor<Booking> bookingCaptor =
                ArgumentCaptor.forClass(Booking.class);

        verify(bookingRepository).saveAndFlush(bookingCaptor.capture());

        Booking savedBooking = bookingCaptor.getValue();

        assertThat(savedBooking.getStatus()).isEqualTo(BookingStatus.HELD);
        assertThat(savedBooking.getQuantity()).isEqualTo(quantity);
        assertThat(savedBooking.getExpiresAt())
                .isEqualTo(fixedTime.plus(Duration.ofMinutes(10)));

        // Verify that the idempotency record was saved
        verify(idempotencyRecordRepository)
                .saveAndFlush(any(IdempotencyRecord.class));

        // Verify the atomic inventory reservation was executed
        verify(ticketTypeRepository)
                .reserveInventory(ticketTypeId, quantity, fixedTime);
    }

    @Test
    void shouldThrowExceptionWhenInventoryIsInsufficient() {

        Long userId = 1L;
        Long eventId = 1L;
        Long ticketTypeId = 1L;
        int quantity = 2;

        String idempotencyKey = "key-2";
        String requestHash = "b".repeat(64);

        User user = org.mockito.Mockito.mock(User.class);
        TicketType ticketType = org.mockito.Mockito.mock(TicketType.class);

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(user));

        when(ticketTypeRepository
                .findByIdAndEvent_IdAndEvent_Status(
                        ticketTypeId,
                        eventId,
                        EventStatus.PUBLISHED
                ))
                .thenReturn(Optional.of(ticketType));

        when(ticketTypeRepository.lockById(ticketTypeId))
                .thenReturn(Optional.of(ticketType));

        // Simulate saving the booking
        when(bookingRepository.saveAndFlush(any(Booking.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        // The atomic inventory update affects zero rows
        when(ticketTypeRepository.reserveInventory(
                ticketTypeId,
                quantity,
                fixedTime
        )).thenReturn(0);

        // The processor must reject the reservation
        assertThatThrownBy(
                () -> reservationProcessor.reserve(
                        userId,
                        eventId,
                        ticketTypeId,
                        quantity,
                        idempotencyKey,
                        requestHash
                )
        )
                .isInstanceOf(InsufficientInventoryException.class);

        // Verify that the booking was created within the transaction
        verify(bookingRepository)
                .saveAndFlush(any(Booking.class));

        // Verify that the idempotency record was also prepared
        verify(idempotencyRecordRepository)
                .saveAndFlush(any(IdempotencyRecord.class));

        // Verify that the atomic inventory update was attempted
        verify(ticketTypeRepository)
                .reserveInventory(ticketTypeId, quantity, fixedTime);
    }

    @Test
    void shouldRejectReservationWhenAuthenticatedCustomerDoesNotExist() {

        Long userId = 99L;
        Long eventId = 1L;
        Long ticketTypeId = 1L;

        when(userRepository.findById(userId))
                .thenReturn(Optional.empty());

        assertThatThrownBy(
                () -> reservationProcessor.reserve(
                        userId,
                        eventId,
                        ticketTypeId,
                        2,
                        "key-3",
                        "c".repeat(64)
                )
        )
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Authenticated customer account no longer exists");

        // Customer lookup must happen.
        verify(userRepository).findById(userId);

        // Processing must stop before accessing these repositories.
        org.mockito.Mockito.verifyNoInteractions(
                ticketTypeRepository,
                bookingRepository,
                idempotencyRecordRepository
        );
    }

    @Test
    void shouldRejectReservationWhenTicketTypeIsNotAvailableForPublishedEvent() {

        Long userId = 1L;
        Long eventId = 1L;
        Long ticketTypeId = 99L;

        User user = org.mockito.Mockito.mock(User.class);

        when(userRepository.findById(userId))
                .thenReturn(Optional.of(user));

        // No ticket type matches the requested ID, event ID and PUBLISHED status
        when(ticketTypeRepository
                .findByIdAndEvent_IdAndEvent_Status(
                        ticketTypeId,
                        eventId,
                        EventStatus.PUBLISHED
                ))
                .thenReturn(Optional.empty());

        assertThatThrownBy(
                () -> reservationProcessor.reserve(
                        userId,
                        eventId,
                        ticketTypeId,
                        2,
                        "key-4",
                        "d".repeat(64)
                )
        )
                .isInstanceOf(TicketTypeNotFoundException.class);

        // Verify customer and ticket-type lookups
        verify(userRepository).findById(userId);

        verify(ticketTypeRepository)
                .findByIdAndEvent_IdAndEvent_Status(
                        ticketTypeId,
                        eventId,
                        EventStatus.PUBLISHED
                );

        // Processing must stop before creating a booking or idempotency record
        org.mockito.Mockito.verifyNoInteractions(
                bookingRepository,
                idempotencyRecordRepository
        );

        // Inventory must not be changed
        org.mockito.Mockito.verify(
                ticketTypeRepository,
                org.mockito.Mockito.never()
        ).reserveInventory(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.any(Instant.class)
        );
    }
}
