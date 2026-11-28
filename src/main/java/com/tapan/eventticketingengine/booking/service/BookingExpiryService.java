package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Service
public class BookingExpiryService {

    private static final Logger log =
            LoggerFactory.getLogger(BookingExpiryService.class);

    private final BookingRepository bookingRepository;
    private final BookingExpiryProcessor bookingExpiryProcessor;
    private final Clock clock;

    public BookingExpiryService(
            BookingRepository bookingRepository,
            BookingExpiryProcessor bookingExpiryProcessor,
            Clock clock
    ) {
        this.bookingRepository = bookingRepository;
        this.bookingExpiryProcessor = bookingExpiryProcessor;
        this.clock = clock;
    }

    public int expireOverdueBookings() {

        Instant scanTime = clock.instant();

        // Fetch at most 100 overdue HELD bookings
        List<Booking> overdueBookings = bookingRepository
                .findTop100ByStatusAndExpiresAtLessThanEqualOrderByExpiresAtAsc(
                        BookingStatus.HELD,
                        scanTime
                );

        int expiredCount = 0;

        for (Booking candidate : overdueBookings) {

            Long bookingId = candidate.getId();

            try {
                boolean expired =
                        bookingExpiryProcessor.expireBooking(bookingId);

                if (expired) {
                    expiredCount++;
                }

            } catch (RuntimeException exception) {

                // One failure must not stop processing other bookings
                log.error(
                        "Failed to expire booking ID {}. It will be retried during a later scan.",
                        bookingId,
                        exception
                );
            }
        }

        if (expiredCount > 0) {
            log.info(
                    "Successfully expired {} overdue booking(s).",
                    expiredCount
            );
        }

        return expiredCount;
    }
}
