package com.tapan.eventticketingengine.booking.scheduler;

import com.tapan.eventticketingengine.booking.service.BookingExpiryService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class BookingExpiryScheduler {

    private final BookingExpiryService bookingExpiryService;

    public BookingExpiryScheduler(
            BookingExpiryService bookingExpiryService
    ) {
        this.bookingExpiryService = bookingExpiryService;
    }

    @Scheduled(
            fixedDelayString = "${booking.expiry.scan-interval-ms}"
    )
    public void processExpiredBookings() {

        bookingExpiryService.expireOverdueBookings();
    }
}
