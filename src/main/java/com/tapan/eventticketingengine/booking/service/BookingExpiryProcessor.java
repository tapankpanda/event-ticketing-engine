package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;
import com.tapan.eventticketingengine.ticket.repository.TicketTypeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

@Service
public class BookingExpiryProcessor {

    private final BookingRepository bookingRepository;
    private final TicketTypeRepository ticketTypeRepository;
    private final Clock clock;

    public BookingExpiryProcessor(
            BookingRepository bookingRepository,
            TicketTypeRepository ticketTypeRepository,
            Clock clock
    ) {
        this.bookingRepository = bookingRepository;
        this.ticketTypeRepository = ticketTypeRepository;
        this.clock = clock;
    }

    @Transactional
    public boolean expireBooking(Long bookingId) {

        Booking booking = bookingRepository
                .findByIdForUpdate(bookingId)
                .orElse(null);

        if (booking == null || booking.getStatus() != BookingStatus.HELD) {
            return false;
        }

        Instant now = clock.instant();

        if (now.isBefore(booking.getExpiresAt())) {
            return false;
        }

        booking.expire(now);

        // Release the reserved inventory exactly once
        int updatedRows = ticketTypeRepository.releaseInventory(
                booking.getTicketType().getId(),
                booking.getQuantity(),
                now
        );

        if (updatedRows != 1) {
            throw new IllegalStateException(
                    "Failed to release inventory for expired booking ID: "
                            + bookingId
            );
        }

        return true;
    }
}
