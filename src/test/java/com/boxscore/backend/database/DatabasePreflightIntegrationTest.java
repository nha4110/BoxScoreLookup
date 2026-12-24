package com.boxscore.backend.database;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
class DatabasePreflightIntegrationTest {
    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("database_preflight_test").withUsername("test_owner").withPassword("test_owner_password");

    private JdbcTemplate admin;
    private DataSource adminDataSource;

    @BeforeEach
    void setUp() {
        adminDataSource = new DriverManagerDataSource(java.util.Objects.requireNonNull(POSTGRES.getJdbcUrl()),
                java.util.Objects.requireNonNull(POSTGRES.getUsername()), java.util.Objects.requireNonNull(POSTGRES.getPassword()));
        admin = new JdbcTemplate(adminDataSource);
        dropProbeRole();
        admin.update("DELETE FROM integration.season_refs");
        admin.update("DELETE FROM integration.competition_refs");
        admin.update("DELETE FROM integration.providers");
        admin.update("DELETE FROM catalog.seasons");
        admin.update("DELETE FROM catalog.competitions");
        admin.update("DELETE FROM catalog.sports");
        admin.update("UPDATE public.database_schema_version SET version = 4, version_name = 'BoxScoreLookup V4 - Multi-Sport Sync Foundation'");

        UUID provider = admin.queryForObject("INSERT INTO integration.providers (name, code) VALUES (?, ?) RETURNING id",
                UUID.class, "Football-Data.org", "FOOTBALL_DATA_ORG");
        UUID sport = admin.queryForObject("INSERT INTO catalog.sports (name, slug) VALUES (?, ?) RETURNING id",
                UUID.class, "Football", "football");
        for (String[] competition : new String[][] {{"PL", "2021"}, {"PD", "2014"}, {"BL1", "2002"}, {"SA", "2019"}, {"FL1", "2015"}}) {
            UUID competitionId = admin.queryForObject("INSERT INTO catalog.competitions (sport_id, name, code) "
                    + "VALUES (?, ?, ?) RETURNING id", UUID.class, sport, competition[0], competition[0]);
            UUID seasonId = admin.queryForObject("INSERT INTO catalog.seasons (sport_id, competition_id, name, start_date, end_date, is_current) "
                    + "VALUES (?, ?, '2026/27', DATE '2026-08-01', DATE '2027-06-01', TRUE) RETURNING id",
                    UUID.class, sport, competitionId);
            admin.update("INSERT INTO integration.competition_refs (provider_id, competition_id, external_id) VALUES (?, ?, ?)",
                    provider, competitionId, competition[1]);
            admin.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id) VALUES (?, ?, ?)",
                    provider, seasonId, "season-" + competition[0]);
        }
    }

    @AfterEach
    void tearDown() {
        if (admin != null) {
            Boolean originalExists = admin.queryForObject("SELECT to_regclass('events.event_participants') IS NOT NULL", Boolean.class);
            Boolean renamedExists = admin.queryForObject("SELECT to_regclass('events.event_participants_missing') IS NOT NULL", Boolean.class);
            if (Boolean.FALSE.equals(originalExists) && Boolean.TRUE.equals(renamedExists)) {
                admin.execute("ALTER TABLE events.event_participants_missing RENAME TO event_participants");
            }
            dropProbeRole();
            admin.execute("DROP ROLE IF EXISTS preflight_policy_group");
        }
    }

    @Test
    void correctV4SchemaPassesWithoutChangingRowsOrWritingLimiterReservations() {
        DatabasePreflightService service = service(adminDataSource);
        int providersBefore = count("integration.providers");
        int reservationsBefore = count("ops.provider_request_log");

        var report = service.inspect("PL", "season-PL");

        assertThat(report.status()).as("blockers=%s inconclusive=%s structures=%s privileges=%s rls=%s",
                report.blockers(), report.inconclusiveReasons(), report.structuralChecks(), report.privileges(), report.rls())
                .isEqualTo(DatabasePreflightService.PreflightStatus.PASS);
        assertThat(report.readOnlyEnforced()).isTrue();
        assertThat(report.expectedSchemaVersion()).isEqualTo(4);
        assertThat(report.identity().databaseName()).isEqualTo("database_preflight_test");
        assertThat(report.references()).anySatisfy(reference -> assertThat(reference.identity()).isEqualTo("season:PL:season-PL"));
        assertThat(count("integration.providers")).isEqualTo(providersBefore);
        assertThat(count("ops.provider_request_log")).isEqualTo(reservationsBefore);
    }

    @Test
    void postgresRejectsWritesInsideTheSameReadOnlyTransactionAndLeavesRowsUnchanged() {
        int providersBefore = count("integration.providers");
        int reservationsBefore = count("ops.provider_request_log");
        JdbcTemplate jdbc = new JdbcTemplate(
                java.util.Objects.requireNonNull(adminDataSource, "adminDataSource"));
        TransactionTemplate readOnly = DatabasePreflightService.readOnlyTransactionTemplate(
                java.util.Objects.requireNonNull(adminDataSource, "adminDataSource"));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> readOnly.execute(status -> {
            jdbc.execute("SET TRANSACTION READ ONLY");
            return jdbc.update("UPDATE integration.providers SET name = 'Changed by test' WHERE code = 'FOOTBALL_DATA_ORG'");
        })).isInstanceOf(DataAccessException.class);

        assertThat(count("integration.providers")).isEqualTo(providersBefore);
        assertThat(count("ops.provider_request_log")).isEqualTo(reservationsBefore);
    }

    @Test
    void missingRequiredTableBlocks() {
        admin.execute("ALTER TABLE events.event_participants RENAME TO event_participants_missing");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("events.event_participants"));
        } finally {
            admin.execute("ALTER TABLE events.event_participants_missing RENAME TO event_participants");
        }
    }

    @Test
    void missingImporterColumnsBlock() {
        admin.execute("ALTER TABLE integration.event_refs DROP CONSTRAINT event_refs_pkey");
        admin.execute("ALTER TABLE integration.event_refs DROP COLUMN id");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.tables()).anySatisfy(table -> {
                assertThat(table.table()).isEqualTo("integration.event_refs");
                assertThat(table.missingColumns()).contains("id");
            });
        } finally {
            admin.execute("ALTER TABLE integration.event_refs ADD COLUMN id UUID DEFAULT gen_random_uuid()");
            admin.execute("ALTER TABLE integration.event_refs ADD CONSTRAINT event_refs_pkey PRIMARY KEY (id)");
        }

        admin.execute("ALTER TABLE integration.event_refs DROP COLUMN last_synced_at");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.tables()).anySatisfy(table -> {
                assertThat(table.table()).isEqualTo("integration.event_refs");
                assertThat(table.missingColumns()).contains("last_synced_at");
            });
        } finally {
            admin.execute("ALTER TABLE integration.event_refs ADD COLUMN last_synced_at TIMESTAMPTZ");
        }

        admin.execute("ALTER TABLE events.event_participants DROP COLUMN participant_role");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.tables()).anySatisfy(table -> {
                assertThat(table.table()).isEqualTo("events.event_participants");
                assertThat(table.missingColumns()).contains("participant_role");
            });
        } finally {
            admin.execute("ALTER TABLE events.event_participants ADD COLUMN participant_role TEXT NOT NULL DEFAULT 'COMPETITOR'");
        }
    }

    @Test
    void missingEventReferenceUniqueConstraintBlocks() {
        admin.execute("ALTER TABLE integration.event_refs DROP CONSTRAINT event_refs_provider_id_external_id_key");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("provider/external id uniqueness"));
        } finally {
            admin.execute("ALTER TABLE integration.event_refs ADD CONSTRAINT event_refs_provider_id_external_id_key UNIQUE (provider_id, external_id)");
        }
    }

    @Test
    void missingProviderEventUniqueConstraintBlocks() {
        admin.execute("ALTER TABLE integration.event_refs DROP CONSTRAINT event_refs_provider_id_event_id_key");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("provider/event uniqueness"));
        } finally {
            admin.execute("ALTER TABLE integration.event_refs ADD CONSTRAINT event_refs_provider_id_event_id_key UNIQUE (provider_id, event_id)");
        }
    }

    @Test
    void missingImporterForeignKeyBlocks() {
        admin.execute("ALTER TABLE events.event_participants DROP CONSTRAINT event_participants_event_id_sport_id_fkey");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("event/sport foreign key"));
        } finally {
            admin.execute("ALTER TABLE events.event_participants ADD CONSTRAINT event_participants_event_id_sport_id_fkey "
                    + "FOREIGN KEY (event_id, sport_id) REFERENCES events.sport_events(id, sport_id)");
        }
    }

    @Test
    void missingCanonicalStatusCheckBlocks() {
        admin.execute("ALTER TABLE events.sport_events DROP CONSTRAINT sport_events_status_check");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("canonical status check"));
        } finally {
            admin.execute("ALTER TABLE events.sport_events ADD CONSTRAINT sport_events_status_check CHECK "
                    + "(status IN ('SCHEDULED', 'LIVE', 'PAUSED', 'FINISHED', 'POSTPONED', 'CANCELLED', 'SUSPENDED', 'ABANDONED', 'UNKNOWN'))");
        }
    }

    @Test
    void missingStageRelationshipCheckBlocks() {
        String constraint = admin.queryForObject("SELECT conname FROM pg_constraint WHERE conrelid = 'events.sport_events'::regclass "
                + "AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%stage_id IS NULL%'", String.class);
        admin.execute("ALTER TABLE events.sport_events DROP CONSTRAINT " + constraint);
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("stage requires competition and season"));
        } finally {
            admin.execute("ALTER TABLE events.sport_events ADD CONSTRAINT " + constraint + " CHECK "
                    + "(stage_id IS NULL OR (competition_id IS NOT NULL AND season_id IS NOT NULL))");
        }
    }

    @Test
    void missingOrInvalidSupportingIndexBlocks() {
        admin.execute("DROP INDEX integration.idx_event_refs_event");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("idx_event_refs_event"));
        } finally {
            admin.execute("CREATE INDEX idx_event_refs_event ON integration.event_refs(event_id)");
        }
    }

    @Test
    void wrongSupportingIndexColumnsBlock() {
        admin.execute("DROP INDEX integration.idx_event_refs_event");
        admin.execute("CREATE INDEX idx_event_refs_event ON integration.event_refs(provider_id)");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("idx_event_refs_event"));
        } finally {
            admin.execute("DROP INDEX integration.idx_event_refs_event");
            admin.execute("CREATE INDEX idx_event_refs_event ON integration.event_refs(event_id)");
        }
    }

    @Test
    void disabledUpdatedAtTriggerBlocks() {
        admin.execute("ALTER TABLE events.sport_events DISABLE TRIGGER trg_sport_events_updated_at");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("updated-at trigger"));
        } finally {
            admin.execute("ALTER TABLE events.sport_events ENABLE TRIGGER trg_sport_events_updated_at");
        }
    }

    @Test
    void triggerWithIncorrectFunctionBlocks() {
        admin.execute("DROP TRIGGER trg_sport_events_updated_at ON events.sport_events");
        admin.execute("CREATE OR REPLACE FUNCTION public.set_updated_at() RETURNS trigger LANGUAGE plpgsql AS $$ "
                + "BEGIN RETURN NEW; END; $$");
        try {
            var report = service(adminDataSource).inspect(null, null);
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
            assertThat(report.blockers()).anyMatch(message -> message.contains("updated-at trigger"));
        } finally {
            admin.execute("CREATE OR REPLACE FUNCTION public.set_updated_at() RETURNS trigger LANGUAGE plpgsql AS $$ "
                    + "BEGIN NEW.updated_at = NOW(); RETURN NEW; END; $$");
            admin.execute("CREATE TRIGGER trg_sport_events_updated_at BEFORE UPDATE ON events.sport_events "
                    + "FOR EACH ROW EXECUTE FUNCTION public.set_updated_at()");
        }
    }

    @Test
    void missingSchemaPrivilegeIsReportedAsUnavailable() {
        createRestrictedRole("GRANT CONNECT ON DATABASE database_preflight_test TO preflight_probe");
        DataSource restricted = restrictedDataSource();

        var report = service(restricted).inspect(null, null);

        assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
        assertThat(report.schemas()).anySatisfy(schema -> {
            assertThat(schema.schema()).isEqualTo("catalog");
            assertThat(schema.usageAvailable()).isFalse();
        });
    }

    @Test
    void enabledRlsWithoutApplicablePolicyBlocksNonBypassRole() {
        createRestrictedRole("GRANT CONNECT ON DATABASE database_preflight_test TO preflight_probe; "
                + "GRANT USAGE ON SCHEMA public, catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT ON public.database_schema_version TO preflight_probe");

        var report = service(restrictedDataSource()).inspect(null, null);

        assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
        assertThat(report.rls()).anySatisfy(rls -> {
            assertThat(rls.table()).isEqualTo("events.sport_events");
            assertThat(rls.enabled()).isTrue();
            assertThat(rls.effectiveRoleBypasses()).isFalse();
            assertThat(rls.missingApplicableCommands()).contains("SELECT", "INSERT", "UPDATE");
        });
    }

    @Test
    void applicableRlsPolicyIsReportedAsInconclusiveNotSafe() {
        createRestrictedRole("GRANT CONNECT ON DATABASE database_preflight_test TO preflight_probe; "
                + "GRANT USAGE ON SCHEMA public, catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT ON public.database_schema_version TO preflight_probe; "
                + "CREATE POLICY preflight_probe_read ON events.sport_events FOR SELECT TO preflight_probe USING (true); "
                + "CREATE POLICY preflight_probe_insert ON events.sport_events FOR INSERT TO preflight_probe WITH CHECK (true); "
                + "CREATE POLICY preflight_probe_update ON events.sport_events FOR UPDATE TO preflight_probe USING (true) WITH CHECK (true)");
        try {
            var report = service(restrictedDataSource()).inspect(null, null);
            assertThat(report.rls()).as("inconclusive=%s blockers=%s", report.inconclusiveReasons(), report.blockers())
                    .anySatisfy(rls -> {
                assertThat(rls.table()).isEqualTo("events.sport_events");
                assertThat(rls.policies()).anySatisfy(policy -> assertThat(policy.name()).isEqualTo("preflight_probe_read"));
            });
            assertThat(report.status()).isNotEqualTo(DatabasePreflightService.PreflightStatus.PASS);
            assertThat(report.inconclusiveReasons()).anyMatch(message -> message.contains("policy predicates"));
        } finally {
            admin.execute("DROP POLICY IF EXISTS preflight_probe_read ON events.sport_events");
            admin.execute("DROP POLICY IF EXISTS preflight_probe_insert ON events.sport_events");
            admin.execute("DROP POLICY IF EXISTS preflight_probe_update ON events.sport_events");
        }
    }

    @Test
    void publicPolicyIsRecognizedButDoesNotProveAllRequiredCommands() {
        createRestrictedRole("GRANT CONNECT ON DATABASE database_preflight_test TO preflight_probe; "
                + "GRANT USAGE ON SCHEMA public, catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT ON public.database_schema_version TO preflight_probe; "
                + "CREATE POLICY preflight_public_read ON events.sport_events FOR SELECT TO PUBLIC USING (true)");
        try {
            var report = service(restrictedDataSource()).inspect(null, null);
            assertThat(report.rls()).anySatisfy(rls -> {
                assertThat(rls.table()).isEqualTo("events.sport_events");
                assertThat(rls.policies()).anySatisfy(policy -> assertThat(policy.roles()).contains("public"));
                assertThat(rls.missingApplicableCommands()).contains("INSERT", "UPDATE");
            });
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
        } finally {
            admin.execute("DROP POLICY IF EXISTS preflight_public_read ON events.sport_events");
        }
    }

    @Test
    void policyGrantedThroughRoleMembershipIsRecognized() {
        createRestrictedRole("CREATE ROLE preflight_policy_group NOLOGIN; "
                + "GRANT preflight_policy_group TO preflight_probe; "
                + "GRANT CONNECT ON DATABASE database_preflight_test TO preflight_probe; "
                + "GRANT USAGE ON SCHEMA public, catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT ON public.database_schema_version TO preflight_probe; "
                + "CREATE POLICY preflight_group_read ON events.sport_events FOR SELECT TO preflight_policy_group USING (true)");
        try {
            var report = service(restrictedDataSource()).inspect(null, null);
            assertThat(report.rls()).anySatisfy(rls -> {
                assertThat(rls.table()).isEqualTo("events.sport_events");
                assertThat(rls.policies()).anySatisfy(policy -> assertThat(policy.roles()).contains("preflight_policy_group"));
                assertThat(rls.missingApplicableCommands()).doesNotContain("SELECT");
            });
            assertThat(report.status()).isNotEqualTo(DatabasePreflightService.PreflightStatus.PASS);
        } finally {
            admin.execute("DROP POLICY IF EXISTS preflight_group_read ON events.sport_events");
            admin.execute("DROP ROLE IF EXISTS preflight_policy_group");
        }
    }

    @Test
    void policyForUnrelatedCommandDoesNotSatisfySelectInsertOrUpdate() {
        createRestrictedRole("GRANT CONNECT ON DATABASE database_preflight_test TO preflight_probe; "
                + "GRANT USAGE ON SCHEMA public, catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA catalog, events, integration, ops TO preflight_probe; "
                + "GRANT SELECT ON public.database_schema_version TO preflight_probe; "
                + "CREATE POLICY preflight_delete_only ON events.sport_events FOR DELETE TO preflight_probe USING (true)");
        try {
            var report = service(restrictedDataSource()).inspect(null, null);
            assertThat(report.rls()).anySatisfy(rls -> {
                assertThat(rls.table()).isEqualTo("events.sport_events");
                assertThat(rls.missingApplicableCommands()).contains("SELECT", "INSERT", "UPDATE");
            });
            assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
        } finally {
            admin.execute("DROP POLICY IF EXISTS preflight_delete_only ON events.sport_events");
        }
    }

    @Test
    void missingProviderIdentityBlocks() {
        admin.update("UPDATE integration.providers SET code = 'OTHER_PROVIDER' WHERE code = 'FOOTBALL_DATA_ORG'");

        var report = service(adminDataSource).inspect(null, null);

        assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
        assertThat(report.blockers()).anyMatch(message -> message.contains("provider identity"));
    }

    @Test
    void missingCompetitionReferenceBlocks() {
        admin.update("DELETE FROM integration.competition_refs WHERE external_id = '2021'");

        var report = service(adminDataSource).inspect(null, null);

        assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
        assertThat(report.blockers()).anyMatch(message -> message.contains("PL"));
    }

    @Test
    void wrongSchemaVersionBlocks() {
        admin.update("UPDATE public.database_schema_version SET version = 3");

        var report = service(adminDataSource).inspect(null, null);

        assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
        assertThat(report.blockers()).anyMatch(message -> message.contains("version 4"));
    }

    @Test
    void successfulConnectionAloneDoesNotPass() {
        admin.update("DELETE FROM integration.competition_refs");

        var report = service(adminDataSource).inspect(null, null);

        assertThat(report.identity().databaseName()).isEqualTo("database_preflight_test");
        assertThat(report.status()).isEqualTo(DatabasePreflightService.PreflightStatus.BLOCKED);
    }

    private DatabasePreflightService service(DataSource dataSource) {
        DataSource requiredDataSource = java.util.Objects.requireNonNull(dataSource, "dataSource");
        return new DatabasePreflightService(new JdbcTemplate(requiredDataSource), requiredDataSource);
    }

    private void createRestrictedRole(String grants) {
        admin.execute("CREATE ROLE preflight_probe LOGIN PASSWORD 'test-only-password'");
        admin.execute(java.util.Objects.requireNonNull(grants, "grants"));
    }

    private void dropProbeRole() {
        Boolean exists = admin.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'preflight_probe')", Boolean.class);
        if (Boolean.TRUE.equals(exists)) {
            admin.execute("DROP OWNED BY preflight_probe");
            admin.execute("DROP ROLE preflight_probe");
        }
    }

    private DataSource restrictedDataSource() {
        return new DriverManagerDataSource(java.util.Objects.requireNonNull(POSTGRES.getJdbcUrl()),
                "preflight_probe", "test-only-password");
    }

    private int count(String table) {
        return java.util.Objects.requireNonNull(admin.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class),
                "COUNT(*) must return a row.");
    }
}
