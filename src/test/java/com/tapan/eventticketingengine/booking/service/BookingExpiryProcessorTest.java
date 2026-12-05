package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;
import com.tapan.eventticketingengine.ticket.entity.TicketType;
import com.tapan.eventticketingengine.ticket.repository.TicketTypeRepository;
import com.tapan.eventticketingengine.user.entity.User;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingExpiryProcessorTest {

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private TicketTypeRepository ticketTypeRepository;

    private BookingExpiryProcessor bookingExpiryProcessor;

    private final Instant fixedTime =
            Instant.parse("2026-11-29T00:20:00Z");

    @BeforeEach
    void setUp() {

        Clock clock = Clock.fixed(
                fixedTime,
                ZoneOffset.UTC
        );

        bookingExpiryProcessor = new BookingExpiryProcessor(
                bookingRepository,
                ticketTypeRepository,
                clock
        );
    }

    @Test
    void shouldExpireOverdueHeldBookingAndReleaseInventory() {

        Long bookingId = 42L;
        Long ticketTypeId = 1L;
        int quantity = 2;

        User user = mock(User.class);
        TicketType ticketType = mock(TicketType.class);

        when(ticketType.getId()).thenReturn(ticketTypeId);

        // The booking expired 10 seconds before the current time
        Instant expiresAt = fixedTime.minusSeconds(10);

        Booking booking = new Booking(
                user,
                ticketType,
                quantity,
                expiresAt
        );

        when(bookingRepository.findByIdForUpdate(bookingId))
                .thenReturn(Optional.of(booking));

        when(ticketTypeRepository.releaseInventory(
                ticketTypeId,
                quantity,
                fixedTime
        )).thenReturn(1);

        boolean expired = bookingExpiryProcessor.expireBooking(bookingId);

        // The processor should report successful expiry
        assertThat(expired).isTrue();

        // The booking's actual state should now be EXPIRED
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.EXPIRED);

        // Verify that the booking was retrieved using the locking query
        verify(bookingRepository).findByIdForUpdate(bookingId);

        // Verify that reserved inventory was released
        verify(ticketTypeRepository).releaseInventory(
                ticketTypeId,
                quantity,
                fixedTime
        );
    }

    @Test
    void shouldNotExpireBookingWhenAlreadyConfirmed() {

        Long bookingId = 42L;

        Booking booking = mock(Booking.class);

        when(bookingRepository.findByIdForUpdate(bookingId))
                .thenReturn(Optional.of(booking));

        when(booking.getStatus())
                .thenReturn(BookingStatus.CONFIRMED);

        boolean expired = bookingExpiryProcessor.expireBooking(bookingId);

        // Confirmed bookings must not be expired
        assertThat(expired).isFalse();

        // Verify that the pessimistic-lock repository method was used
        verify(bookingRepository).findByIdForUpdate(bookingId);

        // No inventory operation should occur
        org.mockito.Mockito.verifyNoInteractions(ticketTypeRepository);
    }

    @Test
    void shouldNotExpireHeldBookingBeforeExpiryTime() {

        Long bookingId = 43L;

        Booking booking = mock(Booking.class);

        // Booking is HELD
        when(bookingRepository.findByIdForUpdate(bookingId))
                .thenReturn(Optional.of(booking));

        when(booking.getStatus())
                .thenReturn(BookingStatus.HELD);

        // Its expiry is 10 seconds after the current fixed time
        when(booking.getExpiresAt())
                .thenReturn(fixedTime.plusSeconds(10));

        boolean expired = bookingExpiryProcessor.expireBooking(bookingId);

        // The processor must report that no expiry occurred
        assertThat(expired).isFalse();

        // Verify that the booking was retrieved using the locking query
        verify(bookingRepository).findByIdForUpdate(bookingId);

        // No inventory release should occur
        org.mockito.Mockito.verifyNoInteractions(ticketTypeRepository);
    }

    @Test
    void shouldExpireHeldBookingWhenCurrentTimeEqualsExpiryTime() {

        Long bookingId = 44L;
        Long ticketTypeId = 1L;
        int quantity = 1;

        User user = mock(User.class);
        TicketType ticketType = mock(TicketType.class);

        when(ticketType.getId()).thenReturn(ticketTypeId);

        // Expiry time is exactly equal to the injected current time
        Booking booking = new Booking(
                user,
                ticketType,
                quantity,
                fixedTime
        );

        when(bookingRepository.findByIdForUpdate(bookingId))
                .thenReturn(Optional.of(booking));

        when(ticketTypeRepository.releaseInventory(
                ticketTypeId,
                quantity,
                fixedTime
        )).thenReturn(1);

        boolean expired = bookingExpiryProcessor.expireBooking(bookingId);

        assertThat(expired).isTrue();
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.EXPIRED);

        verify(bookingRepository).findByIdForUpdate(bookingId);

        verify(ticketTypeRepository).releaseInventory(
                ticketTypeId,
                quantity,
                fixedTime
        );
    }

    @Test
    void shouldReleaseInventoryOnlyOnceWhenExpiryIsProcessedRepeatedly() {

        Long bookingId = 45L;
        Long ticketTypeId = 1L;
        int quantity = 2;

        User user = mock(User.class);
        TicketType ticketType = mock(TicketType.class);

        when(ticketType.getId()).thenReturn(ticketTypeId);

        Booking booking = new Booking(
                user,
                ticketType,
                quantity,
                fixedTime.minusSeconds(10)
        );

        // Both lookups return the same booking instance
        when(bookingRepository.findByIdForUpdate(bookingId))
                .thenReturn(Optional.of(booking), Optional.of(booking));

        when(ticketTypeRepository.releaseInventory(
                ticketTypeId,
                quantity,
                fixedTime
        )).thenReturn(1);

        // First invocation expires the booking
        boolean firstAttempt =
                bookingExpiryProcessor.expireBooking(bookingId);

        // Second invocation must detect that it is no longer HELD
        boolean secondAttempt =
                bookingExpiryProcessor.expireBooking(bookingId);

        assertThat(firstAttempt).isTrue();
        assertThat(secondAttempt).isFalse();

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.EXPIRED);

        verify(bookingRepository, org.mockito.Mockito.times(2))
                .findByIdForUpdate(bookingId);

        // Inventory must be released exactly once
        verify(ticketTypeRepository, org.mockito.Mockito.times(1))
                .releaseInventory(ticketTypeId, quantity, fixedTime);
    }

    @Test
    void shouldThrowExceptionWhenInventoryReleaseFails() {

        Long bookingId = 46L;
        Long ticketTypeId = 1L;
        int quantity = 2;

        User user = mock(User.class);
        TicketType ticketType = mock(TicketType.class);

        when(ticketType.getId()).thenReturn(ticketTypeId);

        Booking booking = new Booking(
                user,
                ticketType,
                quantity,
                fixedTime.minusSeconds(10)
        );

        when(bookingRepository.findByIdForUpdate(bookingId))
                .thenReturn(Optional.of(booking));

        // Simulate an unsuccessful inventory release
        when(ticketTypeRepository.releaseInventory(
                ticketTypeId,
                quantity,
                fixedTime
        )).thenReturn(0);

        assertThatThrownBy(
                () -> bookingExpiryProcessor.expireBooking(bookingId)
        )
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "Failed to release inventory for expired booking ID: "
                                + bookingId
                );

        verify(bookingRepository).findByIdForUpdate(bookingId);

        verify(ticketTypeRepository).releaseInventory(
                ticketTypeId,
                quantity,
                fixedTime
        );
    }

    @Test
    void shouldReturnFalseWhenBookingDoesNotExist() {

        Long bookingId = 999L;

        // The locking query cannot find this booking
        when(bookingRepository.findByIdForUpdate(bookingId))
                .thenReturn(Optional.empty());

        boolean expired = bookingExpiryProcessor.expireBooking(bookingId);

        // No booking means no expiry was performed
        assertThat(expired).isFalse();

        verify(bookingRepository).findByIdForUpdate(bookingId);

        // Inventory must remain untouched
        org.mockito.Mockito.verifyNoInteractions(ticketTypeRepository);
    }
}
