package com.rfiportal.response;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

/** V4 on a database that already holds responses written by the old single-save flow (V3 schema). */
class ResponseMigrationTest {

    @Test
    void existingSubmittedRows_keepVisibility_answersBecomeDraftAndSubmitted() throws Exception {
        try (PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16")) {
            pg.start();
            Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                    .locations("classpath:db/migration").target("3").load().migrate();

            UUID submitted = UUID.randomUUID();
            UUID draft = UUID.randomUUID();
            try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                    Statement st = c.createStatement()) {
                // only the response table matters here, so the parent rows (rfi, vendor, version) are not created
                st.execute("alter table rfi_responses drop constraint rfi_responses_rfi_id_fkey, "
                        + "drop constraint rfi_responses_vendor_id_fkey");
                st.execute("insert into rfi_responses (id, rfi_id, vendor_id, answers, status, submitted_at, updated_at) "
                        + "values ('" + submitted + "', gen_random_uuid(), gen_random_uuid(), '{\"q1\":\"kept\"}', "
                        + "'SUBMITTED', '2026-01-02T03:04:05Z', '2026-01-03T00:00:00Z')");
                st.execute("insert into rfi_responses (id, rfi_id, vendor_id, answers, status, submitted_at, updated_at) "
                        + "values ('" + draft + "', gen_random_uuid(), gen_random_uuid(), '{\"q1\":\"d\"}', "
                        + "'DRAFT', null, '2026-01-03T00:00:00Z')");
            }

            Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                    .locations("classpath:db/migration").load().migrate();

            try (Connection c = DriverManager.getConnection(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword());
                    Statement st = c.createStatement()) {
                ResultSet rs = st.executeQuery("select status, draft_json::text, submitted_json::text, submitted_at "
                        + "from rfi_responses where id = '" + submitted + "'");
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("SUBMITTED");
                assertThat(rs.getString(2)).contains("kept");
                assertThat(rs.getString(3)).contains("kept");
                assertThat(rs.getTimestamp(4).toInstant()).isEqualTo(Instant.parse("2026-01-02T03:04:05Z"));

                rs = st.executeQuery("select status, draft_json::text, submitted_json, submitted_at "
                        + "from rfi_responses where id = '" + draft + "'");
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("DRAFT");
                assertThat(rs.getString(2)).contains("\"d\"");
                assertThat(rs.getString(3)).isNull();
                assertThat(rs.getTimestamp(4)).isNull();

                rs = st.executeQuery("select count(*) from information_schema.columns "
                        + "where table_name = 'rfi_responses' and column_name = 'answers'");
                rs.next();
                assertThat(rs.getInt(1)).as("old answers column dropped").isZero();
            }
        }
    }
}
