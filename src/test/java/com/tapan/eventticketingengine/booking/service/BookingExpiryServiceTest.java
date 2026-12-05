package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookingExpiryServiceTest {

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private BookingExpiryProcessor bookingExpiryProcessor;

    private BookingExpiryService bookingExpiryService;

    private final Instant fixedTime =
            Instant.parse("2026-11-29T00:30:00Z");

    @BeforeEach
    void setUp() {

        Clock clock = Clock.fixed(
                fixedTime,
                ZoneOffset.UTC
        );

        bookingExpiryService = new BookingExpiryService(
                bookingRepository,
                bookingExpiryProcessor,
                clock
        );
    }

    @Test
    void shouldScanOverdueHeldBookingsAndCountSuccessfulExpiries() {

        Booking booking1 = mock(Booking.class);
        Booking booking2 = mock(Booking.class);
        Booking booking3 = mock(Booking.class);

        when(booking1.getId()).thenReturn(101L);
        when(booking2.getId()).thenReturn(102L);
        when(booking3.getId()).thenReturn(103L);

        when(bookingRepository
                .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                        BookingStatus.HELD,
                        fixedTime
                ))
                .thenReturn(List.of(booking1, booking2, booking3));

        // First and third bookings expire successfully
        when(bookingExpiryProcessor.expireBooking(101L))
                .thenReturn(true);

        // Second booking is no longer eligible when its lock is acquired
        when(bookingExpiryProcessor.expireBooking(102L))
                .thenReturn(false);

        when(bookingExpiryProcessor.expireBooking(103L))
                .thenReturn(true);

        int expiredCount = bookingExpiryService.expireOverdueBookings();

        // Only successful expiries should be counted
        assertThat(expiredCount).isEqualTo(2);

        // Verify the overdue HELD booking scan uses the injected Clock
        verify(bookingRepository)
                .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                        BookingStatus.HELD,
                        fixedTime
                );

        // Verify all three candidates were processed
        verify(bookingExpiryProcessor).expireBooking(101L);
        verify(bookingExpiryProcessor).expireBooking(102L);
        verify(bookingExpiryProcessor).expireBooking(103L);
    }

    @Test
    void shouldContinueProcessingWhenOneBookingExpiryFails() {

        Booking booking1 = mock(Booking.class);
        Booking booking2 = mock(Booking.class);
        Booking booking3 = mock(Booking.class);

        when(booking1.getId()).thenReturn(201L);
        when(booking2.getId()).thenReturn(202L);
        when(booking3.getId()).thenReturn(203L);

        when(bookingRepository
                .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                        BookingStatus.HELD,
                        fixedTime
                ))
                .thenReturn(List.of(booking1, booking2, booking3));

        // First booking expires successfully
        when(bookingExpiryProcessor.expireBooking(201L))
                .thenReturn(true);

        // Second booking encounters a processing failure
        when(bookingExpiryProcessor.expireBooking(202L))
                .thenThrow(new IllegalStateException("Simulated expiry failure"));

        // Third booking must still be processed successfully
        when(bookingExpiryProcessor.expireBooking(203L))
                .thenReturn(true);

        int expiredCount = bookingExpiryService.expireOverdueBookings();

        // The failed booking must not be counted
        assertThat(expiredCount).isEqualTo(2);

        // Verify that processing continued after the failure
        verify(bookingExpiryProcessor).expireBooking(201L);
        verify(bookingExpiryProcessor).expireBooking(202L);
        verify(bookingExpiryProcessor).expireBooking(203L);
    }

    @Test
    void shouldReturnZeroWhenNoOverdueBookingsAreFound() {

        when(bookingRepository
                .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                        BookingStatus.HELD,
                        fixedTime
                ))
                .thenReturn(List.of());

        int expiredCount = bookingExpiryService.expireOverdueBookings();

        assertThat(expiredCount).isZero();

        verify(bookingRepository)
                .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                        BookingStatus.HELD,
                        fixedTime
                );

        org.mockito.Mockito.verifyNoInteractions(bookingExpiryProcessor);
    }
}
