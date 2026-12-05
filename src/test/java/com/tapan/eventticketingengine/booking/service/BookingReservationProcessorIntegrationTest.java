package com.tapan.eventticketingengine.booking.service;

import com.tapan.eventticketingengine.booking.dto.BookingResponse;
import com.tapan.eventticketingengine.booking.dto.CreateBookingRequest;
import com.tapan.eventticketingengine.booking.entity.Booking;
import com.tapan.eventticketingengine.booking.enums.BookingStatus;
import com.tapan.eventticketingengine.booking.exception.BookingExpiredException;
import com.tapan.eventticketingengine.booking.exception.BookingNotHeldException;
import com.tapan.eventticketingengine.booking.exception.InsufficientInventoryException;
import com.tapan.eventticketingengine.booking.repository.BookingRepository;
import com.tapan.eventticketingengine.booking.repository.IdempotencyRecordRepository;
import com.tapan.eventticketingengine.event.entity.Event;
import com.tapan.eventticketingengine.event.repository.EventRepository;
import com.tapan.eventticketingengine.ticket.entity.TicketType;
import com.tapan.eventticketingengine.ticket.repository.TicketTypeRepository;
import com.tapan.eventticketingengine.user.entity.User;
import com.tapan.eventticketingengine.user.enums.UserRole;
import com.tapan.eventticketingengine.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "booking.expiry.scan-interval-ms=3600000")
@ActiveProfiles("test")
class BookingReservationProcessorIntegrationTest {

    @Autowired
    private BookingService bookingService;

    @Autowired
    private BookingReservationProcessor bookingReservationProcessor;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private TicketTypeRepository ticketTypeRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private IdempotencyRecordRepository idempotencyRecordRepository;

    @Autowired
    private BookingExpiryProcessor bookingExpiryProcessor;

    @Autowired
    private MutableTestClock testClock;


    @BeforeEach
    void resetTestClock() {
        testClock.setInstant(Instant.now());
    }

    // Transaction tests
    @Test
    void shouldRollBackBookingAndIdempotencyRecordWhenInventoryReservationFails() {

        String uniqueSuffix = UUID.randomUUID().toString();

        // Create a customer
        User customer = userRepository.saveAndFlush(
                new User(
                        "Rollback Test Customer",
                        "rollback-customer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.CUSTOMER
                )
        );

        // Create an organizer
        User organizer = userRepository.saveAndFlush(
                new User(
                        "Rollback Test Organizer",
                        "rollback-organizer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.ORGANIZER
                )
        );

        // Create and publish an event
        Event event = new Event(
                "Rollback Test Event",
                "Event for testing transaction rollback",
                "Bhubaneswar",
                Instant.parse("2027-01-01T10:00:00Z"),
                Instant.parse("2027-01-01T11:00:00Z"),
                organizer
        );

        event.publish();

        event = eventRepository.saveAndFlush(event);

        // Create a ticket type with only 2 available tickets
        TicketType ticketType = ticketTypeRepository.saveAndFlush(
                new TicketType(
                        event,
                        "LIMITED",
                        new BigDecimal("100.00"),
                        2
                )
        );

        String idempotencyKey = "rollback-test-" + uniqueSuffix;
        String requestHash = "a".repeat(64);

        // Request 3 tickets when only 2 are available
        Long customerId = customer.getId();
        Long eventId = event.getId();
        Long ticketTypeId = ticketType.getId();

        assertThatThrownBy(() ->
                bookingReservationProcessor.reserve(
                        customerId,
                        eventId,
                        ticketTypeId,
                        3,
                        idempotencyKey,
                        requestHash
                )
        ).isInstanceOf(InsufficientInventoryException.class);

        // Verify that the booking was rolled back
        assertThat(
                bookingRepository.findAllByUser_IdOrderByCreatedAtDesc(
                        customerId,
                        Pageable.unpaged()
                ).getContent()
        ).isEmpty();

        // Verify that the idempotency record was rolled back
        assertThat(
                idempotencyRecordRepository.findByUser_IdAndIdempotencyKey(
                        customerId,
                        idempotencyKey
                )
        ).isEmpty();

        // Reload ticket inventory from the database
        TicketType persistedTicketType = ticketTypeRepository
                .findById(ticketTypeId)
                .orElseThrow();

        // Verify that inventory remains unchanged
        assertThat(persistedTicketType.getTotalQuantity()).isEqualTo(2);
        assertThat(persistedTicketType.getAvailableQuantity()).isEqualTo(2);
        assertThat(persistedTicketType.getReservedQuantity()).isZero();
        assertThat(persistedTicketType.getSoldQuantity()).isZero();
    }

    @Test
    void shouldCommitBookingIdempotencyRecordAndInventoryWhenReservationSucceeds() {

        String uniqueSuffix = UUID.randomUUID().toString();

        User customer = userRepository.saveAndFlush(
                new User(
                        "Successful Reservation Customer",
                        "success-customer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.CUSTOMER
                )
        );

        User organizer = userRepository.saveAndFlush(
                new User(
                        "Successful Reservation Organizer",
                        "success-organizer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.ORGANIZER
                )
        );

        Event event = new Event(
                "Successful Reservation Event",
                "Event for testing successful transaction commit",
                "Bhubaneswar",
                Instant.parse("2027-02-01T10:00:00Z"),
                Instant.parse("2027-02-01T11:00:00Z"),
                organizer
        );

        event.publish();
        event = eventRepository.saveAndFlush(event);

        TicketType ticketType = ticketTypeRepository.saveAndFlush(
                new TicketType(
                        event,
                        "STANDARD",
                        new BigDecimal("500.00"),
                        5
                )
        );

        Long customerId = customer.getId();
        Long eventId = event.getId();
        Long ticketTypeId = ticketType.getId();

        String idempotencyKey = "success-test-" + uniqueSuffix;
        String requestHash = "b".repeat(64);

        // Reserve 2 tickets when 5 are available
        bookingReservationProcessor.reserve(
                customerId,
                eventId,
                ticketTypeId,
                2,
                idempotencyKey,
                requestHash
        );

        // Verify that the booking was committed
        var bookings = bookingRepository.findAllByUser_IdOrderByCreatedAtDesc(
                customerId,
                Pageable.unpaged()
        ).getContent();

        assertThat(bookings).hasSize(1);

        Booking booking = bookings.get(0);

        assertThat(booking.getQuantity()).isEqualTo(2);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.HELD);
        assertThat(booking.getConfirmationReference()).isNull();
        assertThat(booking.getConfirmedAt()).isNull();

        // Verify that the idempotency record was committed
        var idempotencyRecord =
                idempotencyRecordRepository.findByUser_IdAndIdempotencyKey(
                        customerId,
                        idempotencyKey
                );

        assertThat(idempotencyRecord).isPresent();
        assertThat(idempotencyRecord.orElseThrow().getBooking().getId())
                .isEqualTo(booking.getId());

        // Reload inventory from MySQL
        TicketType persistedTicketType = ticketTypeRepository
                .findById(ticketTypeId)
                .orElseThrow();

        assertThat(persistedTicketType.getTotalQuantity()).isEqualTo(5);
        assertThat(persistedTicketType.getAvailableQuantity()).isEqualTo(3);
        assertThat(persistedTicketType.getReservedQuantity()).isEqualTo(2);
        assertThat(persistedTicketType.getSoldQuantity()).isZero();
    }

    // Concurrency tests
    @Test
    void shouldPreventOversellingWhen100CustomersReserveLimitedInventoryConcurrently()
            throws Exception {

        int customerCount = 100;
        int initialInventory = 10;

        String uniqueSuffix = UUID.randomUUID().toString();

        // Create one organizer
        User organizer = userRepository.saveAndFlush(
                new User(
                        "Concurrent Test Organizer",
                        "concurrent-organizer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.ORGANIZER
                )
        );

        // Create and publish one event
        Event event = new Event(
                "Concurrent Reservation Event",
                "Event for testing concurrent inventory reservations",
                "Bhubaneswar",
                Instant.parse("2027-03-01T10:00:00Z"),
                Instant.parse("2027-03-01T11:00:00Z"),
                organizer
        );

        event.publish();
        event = eventRepository.saveAndFlush(event);

        // Create a ticket type with only 10 available tickets
        TicketType ticketType = ticketTypeRepository.saveAndFlush(
                new TicketType(
                        event,
                        "CONCURRENT",
                        new BigDecimal("250.00"),
                        initialInventory
                )
        );

        Long eventId = event.getId();
        Long ticketTypeId = ticketType.getId();

        // Create 100 distinct customers
        List<User> customersToSave = new ArrayList<>();

        for (int i = 1; i <= customerCount; i++) {
            customersToSave.add(
                    new User(
                            "Concurrent Customer " + i,
                            "concurrent-customer-" + i + "-"
                                    + uniqueSuffix + "@example.com",
                            "test-password-hash",
                            UserRole.CUSTOMER
                    )
            );
        }

        List<User> customers = userRepository.saveAllAndFlush(customersToSave);

        assertThat(customers).hasSize(customerCount);

        // Prepare 100 concurrent workers
        ExecutorService executor = Executors.newFixedThreadPool(customerCount);

        // Workers wait here until all 100 are ready
        CountDownLatch readySignal = new CountDownLatch(customerCount);
        CountDownLatch startSignal = new CountDownLatch(1);

        try {
            List<Future<Boolean>> reservationResults = new ArrayList<>();

            for (User customer : customers) {

                Long customerId = customer.getId();

                String idempotencyKey =
                        "concurrent-test-" + uniqueSuffix + "-" + customerId;

                String requestHash = "c".repeat(64);

                Future<Boolean> result = executor.submit(() -> {

                    readySignal.countDown();

                    // Wait until all workers are ready
                    if (!startSignal.await(30, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "Timed out waiting for concurrent reservation start"
                        );
                    }

                    try {
                        bookingReservationProcessor.reserve(
                                customerId,
                                eventId,
                                ticketTypeId,
                                1,
                                idempotencyKey,
                                requestHash
                        );

                        // Reservation succeeded
                        return true;

                    } catch (InsufficientInventoryException exception) {

                        // Inventory was already exhausted
                        return false;
                    }
                });

                reservationResults.add(result);
            }

            // Ensure all workers are waiting before releasing them
            assertThat(readySignal.await(30, TimeUnit.SECONDS))
                    .as("All reservation workers should be ready")
                    .isTrue();

            // Release all workers together
            startSignal.countDown();

            int successfulReservations = 0;
            int rejectedReservations = 0;

            // Collect every reservation result
            List<Boolean> results = new ArrayList<>();

            for (Future<Boolean> result : reservationResults) {

                boolean successful = result.get(60, TimeUnit.SECONDS);

                results.add(successful);

                if (successful) {
                    successfulReservations++;
                } else {
                    rejectedReservations++;
                }
            }

            // Verify reservation outcomes
            assertThat(successfulReservations).isEqualTo(initialInventory);
            assertThat(rejectedReservations)
                    .isEqualTo(customerCount - initialInventory);

            // Verify persisted booking and idempotency records per customer
            for (int i = 0; i < customers.size(); i++) {

                User customer = customers.get(i);

                Long customerId = customer.getId();

                String idempotencyKey =
                        "concurrent-test-" + uniqueSuffix + "-" + customerId;

                var bookings = bookingRepository
                        .findAllByUser_IdOrderByCreatedAtDesc(
                                customerId,
                                Pageable.unpaged()
                        )
                        .getContent();

                var idempotencyRecord =
                        idempotencyRecordRepository
                                .findByUser_IdAndIdempotencyKey(
                                        customerId,
                                        idempotencyKey
                                );

                if (results.get(i)) {

                    // Successful customer must have one HELD booking
                    assertThat(bookings).hasSize(1);

                    Booking booking = bookings.get(0);

                    assertThat(booking.getStatus())
                            .isEqualTo(BookingStatus.HELD);

                    assertThat(booking.getQuantity()).isEqualTo(1);

                    assertThat(idempotencyRecord).isPresent();

                    assertThat(idempotencyRecord.orElseThrow()
                            .getBooking().getId())
                            .isEqualTo(booking.getId());

                } else {

                    // Rejected customer must have no persisted records
                    assertThat(bookings).isEmpty();
                    assertThat(idempotencyRecord).isEmpty();
                }
            }

            // Reload inventory from MySQL
            TicketType persistedTicketType = ticketTypeRepository
                    .findById(ticketTypeId)
                    .orElseThrow();

            // Verify the inventory invariant
            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(initialInventory);

            assertThat(persistedTicketType.getAvailableQuantity()).isZero();

            assertThat(persistedTicketType.getReservedQuantity())
                    .isEqualTo(initialInventory);

            assertThat(persistedTicketType.getSoldQuantity()).isZero();

            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(
                            persistedTicketType.getAvailableQuantity()
                                    + persistedTicketType.getReservedQuantity()
                                    + persistedTicketType.getSoldQuantity()
                    );

        } finally {

            // Release workers even if an assertion or task fails
            startSignal.countDown();

            executor.shutdownNow();
        }
    }

    @Test
    void shouldReturnSameBookingWhen20ConcurrentRequestsUseSameIdempotencyKey()
            throws Exception {

        int requestCount = 20;
        int initialInventory = 5;
        int requestedQuantity = 2;

        String uniqueSuffix = UUID.randomUUID().toString();

        // Create one customer shared by all concurrent requests
        User customer = userRepository.saveAndFlush(
                new User(
                        "Same Key Concurrent Customer",
                        "same-key-customer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.CUSTOMER
                )
        );

        // Create an organizer
        User organizer = userRepository.saveAndFlush(
                new User(
                        "Same Key Concurrent Organizer",
                        "same-key-organizer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.ORGANIZER
                )
        );

        // Create and publish an event
        Event event = new Event(
                "Same Key Concurrent Event",
                "Event for testing concurrent idempotency requests",
                "Bhubaneswar",
                Instant.parse("2027-04-01T10:00:00Z"),
                Instant.parse("2027-04-01T11:00:00Z"),
                organizer
        );

        event.publish();
        event = eventRepository.saveAndFlush(event);

        // Create ticket inventory
        TicketType ticketType = ticketTypeRepository.saveAndFlush(
                new TicketType(
                        event,
                        "SAME-KEY",
                        new BigDecimal("750.00"),
                        initialInventory
                )
        );

        Long customerId = customer.getId();
        Long eventId = event.getId();
        Long ticketTypeId = ticketType.getId();

        // Every request uses exactly the same idempotency key
        String idempotencyKey =
                "same-key-concurrent-" + uniqueSuffix;

        // Prepare 20 concurrent workers
        ExecutorService executor =
                Executors.newFixedThreadPool(requestCount);

        CountDownLatch readySignal =
                new CountDownLatch(requestCount);

        CountDownLatch startSignal =
                new CountDownLatch(1);

        try {

            List<Future<BookingResponse>> reservationResults =
                    new ArrayList<>();

            for (int i = 0; i < requestCount; i++) {

                Future<BookingResponse> result = executor.submit(() -> {

                    readySignal.countDown();

                    // All workers wait for the same starting signal
                    if (!startSignal.await(30, TimeUnit.SECONDS)) {
                        throw new IllegalStateException(
                                "Timed out waiting for concurrent request start"
                        );
                    }

                    // Construct an identical request for every worker
                    CreateBookingRequest request =
                            new CreateBookingRequest();

                    request.setEventId(eventId);
                    request.setTicketTypeId(ticketTypeId);
                    request.setQuantity(requestedQuantity);

                    // Call the real BookingService
                    return bookingService.reserve(
                            customerId,
                            request,
                            idempotencyKey
                    );
                });

                reservationResults.add(result);
            }

            // Wait until all workers are ready
            assertThat(readySignal.await(30, TimeUnit.SECONDS))
                    .as("All concurrent requests should be ready")
                    .isTrue();

            // Release all requests together
            startSignal.countDown();

            // Collect every response
            List<BookingResponse> responses = new ArrayList<>();

            for (Future<BookingResponse> result : reservationResults) {

                responses.add(
                        result.get(60, TimeUnit.SECONDS)
                );
            }

            // Verify that all 20 requests returned successfully
            assertThat(responses).hasSize(requestCount);

            // All responses must reference the same booking
            Long winningBookingId =
                    responses.get(0).getBookingId();

            assertThat(winningBookingId).isNotNull();

            for (BookingResponse response : responses) {

                assertThat(response.getBookingId())
                        .isEqualTo(winningBookingId);

                assertThat(response.getStatus())
                        .isEqualTo(BookingStatus.HELD);

                assertThat(response.getQuantity())
                        .isEqualTo(requestedQuantity);
            }

            // Verify exactly one booking exists for this customer
            var bookings =
                    bookingRepository.findAllByUser_IdOrderByCreatedAtDesc(
                            customerId,
                            Pageable.unpaged()
                    ).getContent();

            assertThat(bookings).hasSize(1);

            Booking persistedBooking = bookings.get(0);

            assertThat(persistedBooking.getId())
                    .isEqualTo(winningBookingId);

            assertThat(persistedBooking.getQuantity())
                    .isEqualTo(requestedQuantity);

            assertThat(persistedBooking.getStatus())
                    .isEqualTo(BookingStatus.HELD);

            // Verify exactly one idempotency record is available for this key
            var idempotencyRecord =
                    idempotencyRecordRepository
                            .findByUser_IdAndIdempotencyKey(
                                    customerId,
                                    idempotencyKey
                            );

            assertThat(idempotencyRecord).isPresent();

            assertThat(idempotencyRecord.orElseThrow()
                    .getBooking().getId())
                    .isEqualTo(winningBookingId);

            // Reload inventory from MySQL
            TicketType persistedTicketType =
                    ticketTypeRepository.findById(ticketTypeId)
                            .orElseThrow();

            // Inventory must be reserved only once
            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(initialInventory);

            assertThat(persistedTicketType.getAvailableQuantity())
                    .isEqualTo(initialInventory - requestedQuantity);

            assertThat(persistedTicketType.getReservedQuantity())
                    .isEqualTo(requestedQuantity);

            assertThat(persistedTicketType.getSoldQuantity())
                    .isZero();

            // Verify the inventory invariant
            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(
                            persistedTicketType.getAvailableQuantity()
                                    + persistedTicketType.getReservedQuantity()
                                    + persistedTicketType.getSoldQuantity()
                    );

        } finally {

            // Release workers even if an assertion or task fails
            startSignal.countDown();

            executor.shutdownNow();
        }
    }

    // Confirmation vs expiry
    @Test
    void shouldExpireBookingWhenConfirmationAndExpiryRaceAtDeadline()
            throws Exception {

        String uniqueSuffix = UUID.randomUUID().toString();

        // Create a customer
        User customer = userRepository.saveAndFlush(
                new User(
                        "Confirmation Race Customer",
                        "confirmation-race-customer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.CUSTOMER
                )
        );

        // Create an organizer
        User organizer = userRepository.saveAndFlush(
                new User(
                        "Confirmation Race Organizer",
                        "confirmation-race-organizer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.ORGANIZER
                )
        );

        // Create and publish an event
        Event event = new Event(
                "Confirmation Race Event",
                "Event for testing confirmation versus expiry",
                "Bhubaneswar",
                Instant.parse("2027-05-01T10:00:00Z"),
                Instant.parse("2027-05-01T11:00:00Z"),
                organizer
        );

        event.publish();
        event = eventRepository.saveAndFlush(event);

        // Create ticket inventory
        int initialInventory = 5;
        int requestedQuantity = 2;

        TicketType ticketType = ticketTypeRepository.saveAndFlush(
                new TicketType(
                        event,
                        "CONFIRM-RACE",
                        new BigDecimal("900.00"),
                        initialInventory
                )
        );

        Long customerId = customer.getId();
        Long eventId = event.getId();
        Long ticketTypeId = ticketType.getId();

        // Establish a deterministic reservation time
        testClock.setInstant(
                Instant.parse("2027-05-01T10:00:00Z")
        );

        // Create the initial HELD booking through the real service
        CreateBookingRequest request = new CreateBookingRequest();
        request.setEventId(eventId);
        request.setTicketTypeId(ticketTypeId);
        request.setQuantity(requestedQuantity);

        BookingResponse reservation = bookingService.reserve(
                customerId,
                request,
                "confirmation-race-" + uniqueSuffix
        );

        Long bookingId = reservation.getBookingId();

        // Retrieve the actual persisted hold deadline
        Instant expiresAt = bookingRepository.findById(bookingId)
                .orElseThrow()
                .getExpiresAt();

        assertThat(reservation.getStatus())
                .isEqualTo(BookingStatus.HELD);

        // Move the clock to the exact expiry deadline
        testClock.setInstant(expiresAt);

        // Prepare two competing operations
        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch readySignal = new CountDownLatch(2);
        CountDownLatch startSignal = new CountDownLatch(1);

        try {

            // Confirmation operation
            Future<RuntimeException> confirmationResult =
                    executor.submit(() -> {

                        readySignal.countDown();

                        if (!startSignal.await(30, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start confirmation"
                            );
                        }

                        try {
                            bookingService.confirmBooking(
                                    customerId,
                                    bookingId
                            );

                            return null;

                        } catch (RuntimeException exception) {
                            return exception;
                        }
                    });

            // Expiry operation
            Future<Boolean> expiryResult =
                    executor.submit(() -> {

                        readySignal.countDown();

                        if (!startSignal.await(30, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start expiry"
                            );
                        }

                        return bookingExpiryProcessor.expireBooking(
                                bookingId
                        );
                    });

            // Ensure both workers are ready
            assertThat(readySignal.await(30, TimeUnit.SECONDS))
                    .as("Both lifecycle operations should be ready")
                    .isTrue();

            // Release both operations together
            startSignal.countDown();

            RuntimeException confirmationFailure =
                    confirmationResult.get(30, TimeUnit.SECONDS);

            boolean expired =
                    expiryResult.get(30, TimeUnit.SECONDS);

            /*
             * At the exact expiry deadline, confirmation cannot succeed.
             *
             * Depending on lock acquisition order:
             * - Confirmation may see the expired deadline.
             * - Or confirmation may see the booking already EXPIRED.
             */
            assertThat(confirmationFailure)
                    .isNotNull()
                    .isInstanceOfAny(
                            BookingExpiredException.class,
                            BookingNotHeldException.class
                    );

            // The expiry operation must successfully expire the booking
            assertThat(expired).isTrue();

            // Verify final persisted booking state
            Booking persistedBooking = bookingRepository.findById(bookingId)
                    .orElseThrow();

            assertThat(persistedBooking.getStatus())
                    .isEqualTo(BookingStatus.EXPIRED);

            assertThat(persistedBooking.getConfirmationReference())
                    .isNull();

            assertThat(persistedBooking.getConfirmedAt())
                    .isNull();

            // Reload inventory from MySQL
            TicketType persistedTicketType =
                    ticketTypeRepository.findById(ticketTypeId)
                            .orElseThrow();

            // Reserved inventory must have been released exactly once
            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(initialInventory);

            assertThat(persistedTicketType.getAvailableQuantity())
                    .isEqualTo(initialInventory);

            assertThat(persistedTicketType.getReservedQuantity())
                    .isZero();

            assertThat(persistedTicketType.getSoldQuantity())
                    .isZero();

            // Verify inventory invariant
            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(
                            persistedTicketType.getAvailableQuantity()
                                    + persistedTicketType.getReservedQuantity()
                                    + persistedTicketType.getSoldQuantity()
                    );

        } finally {

            // Release any waiting worker
            startSignal.countDown();

            executor.shutdownNow();
        }
    }

    // Cancellation vs expiry
    @Test
    void shouldExpireBookingWhenCancellationAndExpiryRaceAtDeadline()
            throws Exception {

        String uniqueSuffix = UUID.randomUUID().toString();

        // Create a customer
        User customer = userRepository.saveAndFlush(
                new User(
                        "Cancellation Race Customer",
                        "cancellation-race-customer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.CUSTOMER
                )
        );

        // Create an organizer
        User organizer = userRepository.saveAndFlush(
                new User(
                        "Cancellation Race Organizer",
                        "cancellation-race-organizer-" + uniqueSuffix + "@example.com",
                        "test-password-hash",
                        UserRole.ORGANIZER
                )
        );

        // Create and publish an event
        Event event = new Event(
                "Cancellation Race Event",
                "Event for testing cancellation versus expiry",
                "Bhubaneswar",
                Instant.parse("2027-06-01T10:00:00Z"),
                Instant.parse("2027-06-01T11:00:00Z"),
                organizer
        );

        event.publish();
        event = eventRepository.saveAndFlush(event);

        int initialInventory = 5;
        int requestedQuantity = 2;

        TicketType ticketType = ticketTypeRepository.saveAndFlush(
                new TicketType(
                        event,
                        "CANCEL-RACE",
                        new BigDecimal("800.00"),
                        initialInventory
                )
        );

        Long customerId = customer.getId();
        Long eventId = event.getId();
        Long ticketTypeId = ticketType.getId();

        // Establish a deterministic reservation time
        testClock.setInstant(
                Instant.parse("2027-06-01T10:00:00Z")
        );

        // Create the HELD booking
        CreateBookingRequest request = new CreateBookingRequest();
        request.setEventId(eventId);
        request.setTicketTypeId(ticketTypeId);
        request.setQuantity(requestedQuantity);

        BookingResponse reservation = bookingService.reserve(
                customerId,
                request,
                "cancellation-race-" + uniqueSuffix
        );

        Long bookingId = reservation.getBookingId();

        // Retrieve the persisted hold deadline
        Instant expiresAt = bookingRepository.findById(bookingId)
                .orElseThrow()
                .getExpiresAt();

        assertThat(reservation.getStatus())
                .isEqualTo(BookingStatus.HELD);

        // Move the clock to the exact expiry deadline
        testClock.setInstant(expiresAt);

        ExecutorService executor = Executors.newFixedThreadPool(2);

        CountDownLatch readySignal = new CountDownLatch(2);
        CountDownLatch startSignal = new CountDownLatch(1);

        try {

            // Cancellation operation
            Future<RuntimeException> cancellationResult =
                    executor.submit(() -> {

                        readySignal.countDown();

                        if (!startSignal.await(30, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start cancellation"
                            );
                        }

                        try {
                            bookingService.cancelBooking(
                                    customerId,
                                    bookingId
                            );

                            return null;

                        } catch (RuntimeException exception) {
                            return exception;
                        }
                    });

            // Expiry operation
            Future<Boolean> expiryResult =
                    executor.submit(() -> {

                        readySignal.countDown();

                        if (!startSignal.await(30, TimeUnit.SECONDS)) {
                            throw new IllegalStateException(
                                    "Timed out waiting to start expiry"
                            );
                        }

                        return bookingExpiryProcessor.expireBooking(
                                bookingId
                        );
                    });

            // Ensure both workers are ready
            assertThat(readySignal.await(30, TimeUnit.SECONDS))
                    .as("Both lifecycle operations should be ready")
                    .isTrue();

            // Release both operations together
            startSignal.countDown();

            RuntimeException cancellationFailure =
                    cancellationResult.get(30, TimeUnit.SECONDS);

            boolean expired =
                    expiryResult.get(30, TimeUnit.SECONDS);

            // Cancellation must not succeed at or after the deadline
            assertThat(cancellationFailure)
                    .isNotNull()
                    .isInstanceOfAny(
                            BookingExpiredException.class,
                            BookingNotHeldException.class
                    );

            // Expiry must successfully transition the booking
            assertThat(expired).isTrue();

            // Verify final persisted booking state
            Booking persistedBooking = bookingRepository.findById(bookingId)
                    .orElseThrow();

            assertThat(persistedBooking.getStatus())
                    .isEqualTo(BookingStatus.EXPIRED);

            assertThat(persistedBooking.getConfirmationReference())
                    .isNull();

            assertThat(persistedBooking.getConfirmedAt())
                    .isNull();

            // Reload inventory from MySQL
            TicketType persistedTicketType =
                    ticketTypeRepository.findById(ticketTypeId)
                            .orElseThrow();

            // Reserved inventory must be released exactly once
            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(initialInventory);

            assertThat(persistedTicketType.getAvailableQuantity())
                    .isEqualTo(initialInventory);

            assertThat(persistedTicketType.getReservedQuantity())
                    .isZero();

            assertThat(persistedTicketType.getSoldQuantity())
                    .isZero();

            // Verify inventory invariant
            assertThat(persistedTicketType.getTotalQuantity())
                    .isEqualTo(
                            persistedTicketType.getAvailableQuantity()
                                    + persistedTicketType.getReservedQuantity()
                                    + persistedTicketType.getSoldQuantity()
                    );

        } finally {

            startSignal.countDown();
            executor.shutdownNow();
        }
    }

    @TestConfiguration
    static class ControlledClockTestConfiguration {

        @Bean
        @Primary
        MutableTestClock controlledClock() {
            return new MutableTestClock(Instant.now());
        }
    }

    static final class MutableTestClock extends Clock {

        private final AtomicReference<Instant> currentInstant;
        private final ZoneId zone;

        MutableTestClock(Instant initialInstant) {
            this(
                    new AtomicReference<>(initialInstant),
                    ZoneOffset.UTC
            );
        }

        private MutableTestClock(
                AtomicReference<Instant> currentInstant,
                ZoneId zone
        ) {
            this.currentInstant = currentInstant;
            this.zone = zone;
        }

        void setInstant(Instant instant) {
            currentInstant.set(instant);
        }

        @Override
        public Instant instant() {
            return currentInstant.get();
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableTestClock(currentInstant, zone);
        }
    }
}
