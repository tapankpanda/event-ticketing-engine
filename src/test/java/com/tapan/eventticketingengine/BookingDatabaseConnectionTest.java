package com.tapan.eventticketingengine;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class BookingDatabaseConnectionTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void shouldConnectToDedicatedTestDatabase() {

        String currentDatabase = jdbcTemplate.queryForObject(
                "SELECT DATABASE()",
                String.class
        );

        assertThat(currentDatabase)
                .isEqualTo("event_ticketing_test_db");

        List<String> actualTables = jdbcTemplate.queryForList(
                """
                SELECT table_name
                FROM information_schema.tables
                WHERE table_schema = DATABASE()
                  AND table_type = 'BASE TABLE'
                """,
                String.class
        );

        assertThat(actualTables).containsExactlyInAnyOrder(
                "users",
                "events",
                "ticket_types",
                "bookings",
                "idempotency_records"
        );
    }
}
