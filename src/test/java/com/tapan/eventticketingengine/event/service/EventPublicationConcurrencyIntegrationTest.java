package com.tapan.eventticketingengine.event.service;

import com.tapan.eventticketingengine.event.dto.UpdateEventRequest;
import com.tapan.eventticketingengine.event.entity.Event;
import com.tapan.eventticketingengine.event.enums.EventStatus;
import com.tapan.eventticketingengine.event.exception.EventNotDraftException;
import com.tapan.eventticketingengine.event.repository.EventRepository;
import com.tapan.eventticketingengine.ticket.dto.CreateTicketTypeRequest;
import com.tapan.eventticketingengine.ticket.dto.TicketTypeResponse;
import com.tapan.eventticketingengine.ticket.repository.TicketTypeRepository;
import com.tapan.eventticketingengine.ticket.service.TicketTypeService;
import com.tapan.eventticketingengine.user.entity.User;
import com.tapan.eventticketingengine.user.enums.UserRole;
import com.tapan.eventticketingengine.user.repository.UserRepository;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class EventPublicationConcurrencyIntegrationTest {

    @Autowired
    private EventService eventService;

    @Autowired
    private TicketTypeService ticketTypeService;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private TicketTypeRepository ticketTypeRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void shouldRejectTicketTypeCreationWhenPublicationGetsEventLockFirst() {

        EventFixture fixture = createDraftEvent();

        CountDownLatch workerStarted = new CountDownLatch(1);

        AtomicReference<Future<TicketTypeResponse>> creationFuture =
                new AtomicReference<>();

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {

            TransactionTemplate transactionTemplate =
                    new TransactionTemplate(transactionManager);

            transactionTemplate.executeWithoutResult(transactionStatus -> {

                // Publish the event while keeping the transaction open.
                eventService.publishEvent(
                        fixture.eventId(),
                        fixture.organizerEmail()
                );

                // Start ticket-type creation on a separate thread
                Future<TicketTypeResponse> future = executor.submit(() -> {

                    workerStarted.countDown();

                    return ticketTypeService.createTicketType(
                            fixture.eventId(),
                            new CreateTicketTypeRequest(
                                    "GENERAL",
                                    new BigDecimal("250.00"),
                                    10
                            ),
                            fixture.organizerEmail()
                    );
                });

                creationFuture.set(future);

                // Confirm that the worker has started
                awaitWorkerStart(workerStarted);

                // It must remain blocked while publication holds the lock
                assertFutureIsBlocked(future);
            });

            // Publication has committed. Ticket creation must now fail
            assertThatThrownBy(() ->
                    creationFuture.get().get(10, TimeUnit.SECONDS)
            )
                    .isInstanceOf(ExecutionException.class)
                    .hasCauseInstanceOf(EventNotDraftException.class);

            // Verify the published event remains unchanged
            Event persistedEvent = eventRepository
                    .findById(fixture.eventId())
                    .orElseThrow();

            assertThat(persistedEvent.getStatus())
                    .isEqualTo(EventStatus.PUBLISHED);

            // No ticket type should have been created
            assertThat(ticketTypeRepository
                    .findAllByEvent_IdOrderByNameAsc(fixture.eventId()))
                    .isEmpty();

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldAllowPublicationAfterTicketTypeCreationCompletes()
            throws InterruptedException, ExecutionException, TimeoutException {

        EventFixture fixture = createDraftEvent();

        CountDownLatch workerStarted = new CountDownLatch(1);

        AtomicReference<Future<?>> publicationFuture =
                new AtomicReference<>();

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {

            TransactionTemplate transactionTemplate =
                    new TransactionTemplate(transactionManager);

            transactionTemplate.executeWithoutResult(transactionStatus -> {

                // Create ticket type while holding the event lock.
                ticketTypeService.createTicketType(
                        fixture.eventId(),
                        new CreateTicketTypeRequest(
                                "GENERAL",
                                new BigDecimal("250.00"),
                                10
                        ),
                        fixture.organizerEmail()
                );

                // Start publication on another thread.
                Future<?> future = executor.submit(() -> {

                    workerStarted.countDown();

                    eventService.publishEvent(
                            fixture.eventId(),
                            fixture.organizerEmail()
                    );
                });

                publicationFuture.set(future);

                awaitWorkerStart(workerStarted);

                // Publication must wait for ticket creation to commit
                assertFutureIsBlocked(future);
            });

            // Publication should succeed after the first transaction commits
            publicationFuture.get().get(10, TimeUnit.SECONDS);

            Event persistedEvent = eventRepository
                    .findById(fixture.eventId())
                    .orElseThrow();

            assertThat(persistedEvent.getStatus())
                    .isEqualTo(EventStatus.PUBLISHED);

            var ticketTypes = ticketTypeRepository
                    .findAllByEvent_IdOrderByNameAsc(fixture.eventId());

            assertThat(ticketTypes).hasSize(1);
            assertThat(ticketTypes.get(0).getName()).isEqualTo("GENERAL");
            assertThat(ticketTypes.get(0).getTotalQuantity()).isEqualTo(10);

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldPublishUpdatedEventAfterUpdateTransactionCompletes()
            throws InterruptedException, ExecutionException, TimeoutException {

        EventFixture fixture = createDraftEvent();

        CountDownLatch workerStarted = new CountDownLatch(1);

        AtomicReference<Future<?>> publicationFuture =
                new AtomicReference<>();

        ExecutorService executor = Executors.newSingleThreadExecutor();

        try {

            TransactionTemplate transactionTemplate =
                    new TransactionTemplate(transactionManager);

            transactionTemplate.executeWithoutResult(transactionStatus -> {

                // Update the event while holding the event lock
                eventService.updateEvent(
                        fixture.eventId(),
                        new UpdateEventRequest(
                                "Updated Event Title",
                                "Updated event details before publication",
                                "Cuttack",
                                Instant.parse("2027-03-02T10:00:00Z"),
                                Instant.parse("2027-03-02T11:00:00Z")
                        ),
                        fixture.organizerEmail()
                );

                // Start publication on another thread
                Future<?> future = executor.submit(() -> {

                    workerStarted.countDown();

                    eventService.publishEvent(
                            fixture.eventId(),
                            fixture.organizerEmail()
                    );
                });

                publicationFuture.set(future);

                awaitWorkerStart(workerStarted);

                // Publication must wait for the event update transaction
                assertFutureIsBlocked(future);
            });

            // Publication should succeed after the update transaction commits
            publicationFuture.get().get(10, TimeUnit.SECONDS);

            Event persistedEvent = eventRepository
                    .findById(fixture.eventId())
                    .orElseThrow();

            // Verify publication succeeded
            assertThat(persistedEvent.getStatus())
                    .isEqualTo(EventStatus.PUBLISHED);

            // Verify the updated event details were preserved
            assertThat(persistedEvent.getTitle())
                    .isEqualTo("Updated Event Title");

            assertThat(persistedEvent.getDescription())
                    .isEqualTo("Updated event details before publication");

            assertThat(persistedEvent.getVenue())
                    .isEqualTo("Cuttack");

            assertThat(persistedEvent.getStartAt())
                    .isEqualTo(Instant.parse("2027-03-02T10:00:00Z"));

            assertThat(persistedEvent.getEndAt())
                    .isEqualTo(Instant.parse("2027-03-02T11:00:00Z"));

        } finally {
            executor.shutdownNow();
        }
    }

    private EventFixture createDraftEvent() {

        String uniqueSuffix = UUID.randomUUID().toString();

        String organizerEmail =
                "event-lock-" + uniqueSuffix + "@example.com";

        User organizer = userRepository.saveAndFlush(
                new User(
                        "Event Lock Test Organizer",
                        organizerEmail,
                        "test-password-hash",
                        UserRole.ORGANIZER
                )
        );

        Event event = eventRepository.saveAndFlush(
                new Event(
                        "Event Publication Lock Test",
                        "Testing event publication concurrency",
                        "Bhubaneswar",
                        Instant.parse("2027-03-01T10:00:00Z"),
                        Instant.parse("2027-03-01T11:00:00Z"),
                        organizer
                )
        );

        return new EventFixture(event.getId(), organizerEmail);
    }

    private void awaitWorkerStart(CountDownLatch latch) {

        try {

            assertThat(latch.await(10, TimeUnit.SECONDS))
                    .as("Concurrent worker should start")
                    .isTrue();

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new AssertionError(
                    "Interrupted while waiting for concurrent worker",
                    exception
            );
        }
    }

    private void assertFutureIsBlocked(Future<?> future) {

        assertThatThrownBy(() ->
                future.get(300, TimeUnit.MILLISECONDS)
        )
                .as("Operation should wait for the event lock")
                .isInstanceOf(TimeoutException.class);
    }

    private record EventFixture(
            Long eventId,
            String organizerEmail
    ) {
    }
}
