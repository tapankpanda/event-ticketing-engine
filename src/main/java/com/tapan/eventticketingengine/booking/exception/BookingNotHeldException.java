package com.tapan.eventticketingengine.booking.exception;

public class BookingNotHeldException extends RuntimeException {

    public BookingNotHeldException(Long bookingId) {
        super("Booking " + bookingId + " is not in HELD status");
    }
}
