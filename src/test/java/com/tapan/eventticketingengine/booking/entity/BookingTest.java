package com.tapan.eventticketingengine.booking.entity;

import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.ticket.entity.TicketType;
import com.tapan.eventticketingengine.user.entity.User;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class BookingTest {

    private static final Instant EXPIRES_AT =
            Instant.parse("2026-11-29T00:10:00Z");

    private static final Instant BEFORE_EXPIRY =
            EXPIRES_AT.minusSeconds(1);

    private static final UUID CONFIRMATION_REFERENCE =
            UUID.fromString("123e4567-e89b-12d3-a456-426614174000");

    private Booking createHeldBooking() {

        return new Booking(
                mock(User.class),
                mock(TicketType.class),
                2,
                EXPIRES_AT
        );
    }

    private Booking createConfirmedBooking() {

        Booking booking = createHeldBooking();

        booking.confirm(CONFIRMATION_REFERENCE, BEFORE_EXPIRY);

        return booking;
    }

    private Booking createCancelledBooking() {

        Booking booking = createHeldBooking();

        booking.cancel(BEFORE_EXPIRY);

        return booking;
    }

    private Booking createExpiredBooking() {

        Booking booking = createHeldBooking();

        booking.expire(EXPIRES_AT);

        return booking;
    }

    private void assertTerminalBookingRejectsAllTransitions(
            Booking booking
    ) {

        BookingStatus originalStatus = booking.getStatus();

        assertThatThrownBy(
                () -> booking.confirm(CONFIRMATION_REFERENCE, BEFORE_EXPIRY)
        )
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "Only HELD bookings can be confirmed, cancelled or expired"
                );

        assertThatThrownBy(() -> booking.cancel(BEFORE_EXPIRY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "Only HELD bookings can be confirmed, cancelled or expired"
                );

        assertThatThrownBy(() -> booking.expire(EXPIRES_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage(
                        "Only HELD bookings can be confirmed, cancelled or expired"
                );

        assertThat(booking.getStatus())
                .isEqualTo(originalStatus);
    }

    @Test
    void shouldCreateBookingWithHeldStatus() {

        Booking booking = createHeldBooking();

        assertThat(booking.getStatus())
                .isEqualTo(BookingStatus.HELD);

        assertThat(booking.getQuantity())
                .isEqualTo(2);

        assertThat(booking.getExpiresAt())
                .isEqualTo(EXPIRES_AT);

        assertThat(booking.getConfirmationReference())
                .isNull();

        assertThat(booking.getConfirmedAt())
                .isNull();
    }

    @Test
    void shouldConfirmHeldBookingBeforeExpiry() {

        Booking booking = createHeldBooking();

        booking.confirm(CONFIRMATION_REFERENCE, BEFORE_EXPIRY);

        assertThat(booking.getStatus())
                .isEqualTo(BookingStatus.CONFIRMED);

        assertThat(booking.getConfirmationReference())
                .isEqualTo(CONFIRMATION_REFERENCE.toString());

        assertThat(booking.getConfirmedAt())
                .isEqualTo(BEFORE_EXPIRY);
    }

    @Test
    void shouldCancelHeldBookingBeforeExpiry() {

        Booking booking = createHeldBooking();

        booking.cancel(BEFORE_EXPIRY);

        assertThat(booking.getStatus())
                .isEqualTo(BookingStatus.CANCELLED);

        assertThat(booking.getConfirmationReference())
                .isNull();

        assertThat(booking.getConfirmedAt())
                .isNull();
    }

    @Test
    void shouldExpireHeldBookingAtExpiryTime() {

        Booking booking = createHeldBooking();

        booking.expire(EXPIRES_AT);

        assertThat(booking.getStatus())
                .isEqualTo(BookingStatus.EXPIRED);
    }

    @Test
    void shouldRejectExpiryBeforeExpiryTime() {

        Booking booking = createHeldBooking();

        assertThatThrownBy(() -> booking.expire(BEFORE_EXPIRY))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Booking hold has not expired");

        assertThat(booking.getStatus())
                .isEqualTo(BookingStatus.HELD);
    }

    @Test
    void shouldRejectConfirmationAtExpiryTime() {

        Booking booking = createHeldBooking();

        assertThatThrownBy(
                () -> booking.confirm(CONFIRMATION_REFERENCE, EXPIRES_AT)
        )
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Booking hold has expired");

        assertThat(booking.getStatus())
                .isEqualTo(BookingStatus.HELD);

        assertThat(booking.getConfirmationReference())
                .isNull();
    }

    @Test
    void shouldRejectCancellationAtExpiryTime() {

        Booking booking = createHeldBooking();

        assertThatThrownBy(() -> booking.cancel(EXPIRES_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Booking hold has expired");

        assertThat(booking.getStatus())
                .isEqualTo(BookingStatus.HELD);
    }

    @Test
    void shouldRejectAllTransitionsFromConfirmedBooking() {

        Booking booking = createConfirmedBooking();

        assertTerminalBookingRejectsAllTransitions(booking);
    }

    @Test
    void shouldRejectAllTransitionsFromCancelledBooking() {

        Booking booking = createCancelledBooking();

        assertTerminalBookingRejectsAllTransitions(booking);
    }

    @Test
    void shouldRejectAllTransitionsFromExpiredBooking() {

        Booking booking = createExpiredBooking();

        assertTerminalBookingRejectsAllTransitions(booking);
    }
}
