package com.tapan.eventticketingengine.event.repository;

import com.tapan.eventticketingengine.event.entity.Event;
import com.tapan.eventticketingengine.event.enums.EventStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface EventRepository extends JpaRepository<Event, Long> {

    List<Event> findAllByStatusOrderByStartAtAsc(EventStatus status);

    Optional<Event> findByIdAndStatus(Long id, EventStatus status);

    Optional<Event> findByIdAndOrganizer_Id(Long id, Long organizerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
    SELECT e
    FROM Event e
    WHERE e.id = :eventId
      AND e.organizer.id = :organizerId
    """)
    Optional<Event> findByIdAndOrganizer_IdForUpdate(
            @Param("eventId") Long eventId,
            @Param("organizerId") Long organizerId
    );
}
