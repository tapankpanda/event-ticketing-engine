package com.tapan.eventticketingengine.booking.exception;

public class BookingExpiredException extends RuntimeException {

    public BookingExpiredException(Long bookingId) {
        super("Booking hold has expired for booking ID: " + bookingId);
    }
}
