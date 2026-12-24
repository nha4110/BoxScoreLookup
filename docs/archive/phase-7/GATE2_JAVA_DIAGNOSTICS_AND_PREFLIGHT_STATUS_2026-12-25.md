# Gate 2 Java Diagnostics and Preflight Status

Date: 2026-12-25

## Result

- Focused preflight suite: 25 tests; 0 failures, 0 errors, 0 skipped.
- Gate 2 acceptance suite: 119 tests; 0 failures, 0 errors, 0 skipped.
- Maven compiler goal: BUILD SUCCESS; sources were already up to date.
- `git diff --check`: exit code 0. Git printed only LF/CRLF conversion notices.
- Docker Desktop/Testcontainers: available and used by PostgreSQL integration tests.
- Current process environment: all seven requested variables were MISSING. Datasource verification and online preflight were stopped; no online connection was attempted.

## Diagnostic disposition

Fixed actionable nullability findings by preserving existing semantics: nullable season counts remain classified as conflicting rather than causing auto-unboxing; JDBC/template datasource inputs and grant/body/string boundaries are validated; the error response body expectation is explicit; and URI builder inputs are validated at the request construction boundary.

The resource warnings on static `@Container` fields in `CatalogBootstrapIntegrationTest`, `DatabaseFoundationIntegrationTest`, `DatabasePreflightIntegrationTest`, `FixtureImportIntegrationTest`, `FootballDataRateLimiterIntegrationTest`, `Gate2DockerAcceptanceIT`, and `FixtureTransactionRollbackIntegrationTest` are framework-managed. `@Testcontainers` installs the JUnit extension, which starts and stops each annotated container around the test class lifecycle. Manually closing these containers would conflict with that ownership.

The current Surefire directory also contains an old error report for `com.boxscore.backend.sync.fixture.FixtureImportIntegrationTest`; that source file is absent from the current tree, and the Gate 2 profile excludes it. The latest requested focused and Gate 2 runs both completed with zero errors. The stale report was preserved.

## Complete final contents of code files changed in this continuation


### src/main/java/com/boxscore/backend/database/DatabasePreflightService.java

``java

package com.boxscore.backend.database;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import javax.sql.DataSource;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Explicit, read-only inspection of the configured PostgreSQL target for fixture-import readiness. */
@Service
public class DatabasePreflightService {
    private static final int EXPECTED_SCHEMA_VERSION = 4;
    private static final String PROVIDER_CODE = "FOOTBALL_DATA_ORG";
    private static final Map<String, String> COMPETITIONS = Map.of(
            "PL", "2021", "PD", "2014", "BL1", "2002", "SA", "2019", "FL1", "2015");
    private static final Map<String, Set<String>> TABLE_COLUMNS = tableColumns();
    private static final Map<String, Set<String>> TABLE_PRIVILEGES = tablePrivileges();

    private final JdbcTemplate jdbc;
    private final TransactionTemplate readOnlyTransaction;

    public DatabasePreflightService(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.readOnlyTransaction = readOnlyTransactionTemplate(Objects.requireNonNull(dataSource, "dataSource"));
    }

    static TransactionTemplate readOnlyTransactionTemplate(DataSource dataSource) {
        TransactionTemplate template = new TransactionTemplate(
                new DataSourceTransactionManager(Objects.requireNonNull(dataSource, "dataSource")));
        template.setReadOnly(true);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }

    public PreflightReport inspect(String selectedCompetition, String selectedSeason) {
        if (selectedSeason != null && !selectedSeason.isBlank()
                && (selectedCompetition == null || !COMPETITIONS.containsKey(selectedCompetition))) {
            return PreflightReport.inconclusive("A selected season requires one approved competition code.");
        }
        if (selectedCompetition != null && !selectedCompetition.isBlank()
                && !COMPETITIONS.containsKey(selectedCompetition)) {
            return PreflightReport.inconclusive("Selected competition is outside the approved five-competition scope.");
        }
        try {
            return readOnlyTransaction.execute(status -> {
                jdbc.execute("SET TRANSACTION READ ONLY");
                boolean readOnlyEnforced = "on".equalsIgnoreCase(jdbc.queryForObject("SHOW transaction_read_only", String.class));
                return inspectWithinReadOnlyTransaction(selectedCompetition, selectedSeason, readOnlyEnforced);
            });
        } catch (RuntimeException failure) {
            // JDBC exception text can include target details. Return only a safe category.
            return PreflightReport.inconclusive("Read-only database inspection could not complete ("
                    + failure.getClass().getSimpleName() + ").");
        }
    }

    private PreflightReport inspectWithinReadOnlyTransaction(String selectedCompetition, String selectedSeason,
            boolean readOnlyEnforced) {
        var blockers = new ArrayList<String>();
        var inconclusive = new ArrayList<String>();
        if (!readOnlyEnforced) blockers.add("PostgreSQL did not confirm read-only transaction mode.");
        Identity identity = Objects.requireNonNull(jdbc.queryForObject("SELECT current_database(), current_user, session_user, version()",
                (rs, row) -> new Identity(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4))),
                "PostgreSQL identity query must return a row.");
        RoleAttributes role = Objects.requireNonNull(jdbc.queryForObject("SELECT r.rolsuper, r.rolbypassrls, r.rolcreaterole, "
                + "r.rolcreatedb, r.rolcanlogin, r.rolreplication FROM pg_roles r WHERE r.rolname = current_user",
                (rs, row) -> new RoleAttributes(rs.getBoolean(1), rs.getBoolean(2), rs.getBoolean(3),
                        rs.getBoolean(4), rs.getBoolean(5), rs.getBoolean(6))),
                "Effective PostgreSQL role must exist in pg_roles.");

        List<SchemaCheck> schemaChecks = safely("Schema inspection", () -> checkSchemas(blockers), List.<SchemaCheck>of(), inconclusive);
        List<TableCheck> tableChecks = safely("Table inspection", () -> checkTables(blockers), List.<TableCheck>of(), inconclusive);
        List<StructuralCheck> structuralChecks = safely("Importer structure inspection",
                () -> checkImporterStructure(blockers, inconclusive), List.<StructuralCheck>of(), inconclusive);
        safely("Schema-version inspection", () -> { checkSchemaVersion(blockers, inconclusive); return Boolean.TRUE; }, Boolean.FALSE, inconclusive);
        List<PrivilegeCheck> permissionChecks = safely("Privilege inspection",
                () -> checkPrivileges(blockers, inconclusive), List.<PrivilegeCheck>of(), inconclusive);
        List<RlsCheck> rlsChecks = safely("RLS inspection",
                () -> checkRls(role, identity.effectiveUser(), blockers, inconclusive), List.<RlsCheck>of(), inconclusive);
        List<ReferenceCheck> referenceChecks = safely("Reference inspection",
                () -> checkReferences(selectedCompetition, selectedSeason, blockers, inconclusive),
                List.<ReferenceCheck>of(), inconclusive);

        PreflightStatus result = !blockers.isEmpty() ? PreflightStatus.BLOCKED
                : !inconclusive.isEmpty() ? PreflightStatus.INCONCLUSIVE : PreflightStatus.PASS;
        return new PreflightReport(result, OffsetDateTime.now(), readOnlyEnforced, identity, role, EXPECTED_SCHEMA_VERSION,
                schemaChecks, tableChecks, structuralChecks, permissionChecks, rlsChecks, referenceChecks,
                List.copyOf(blockers), List.copyOf(inconclusive));
    }

    private static <T> T safely(String stage, Supplier<T> check, T fallback, List<String> inconclusive) {
        try {
            return check.get();
        } catch (RuntimeException failure) {
            inconclusive.add(stage + " could not complete (" + failure.getClass().getSimpleName() + ").");
            return fallback;
        }
    }

    private List<SchemaCheck> checkSchemas(List<String> blockers) {
        var checks = new ArrayList<SchemaCheck>();
        for (String schema : List.of("public", "catalog", "events", "integration", "ops")) {
            boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = ?)", Boolean.class, schema));
            boolean usage = exists && Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT has_schema_privilege(current_user, ?, 'USAGE')", Boolean.class, schema));
            checks.add(new SchemaCheck(schema, exists, usage));
            if (!exists) blockers.add("Required schema is missing: " + schema + ".");
            else if (!usage) blockers.add("Effective role lacks USAGE on schema " + schema + ".");
        }
        return List.copyOf(checks);
    }

    private List<TableCheck> checkTables(List<String> blockers) {
        var checks = new ArrayList<TableCheck>();
        for (Map.Entry<String, Set<String>> entry : TABLE_COLUMNS.entrySet()) {
            String table = entry.getKey();
            String[] parts = table.split("\\.");
            List<String> actualColumns = jdbc.query("SELECT a.attname FROM pg_attribute a "
                    + "JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace "
                    + "WHERE n.nspname = ? AND c.relname = ? AND c.relkind IN ('r', 'p') "
                    + "AND a.attnum > 0 AND NOT a.attisdropped ORDER BY a.attname",
                    (rs, row) -> rs.getString(1), parts[0], parts[1]);
            boolean exists = !actualColumns.isEmpty();
            Set<String> missing = new LinkedHashSet<>(entry.getValue());
            missing.removeAll(actualColumns);
            checks.add(new TableCheck(table, exists, List.copyOf(missing)));
            if (!exists) blockers.add("Required table is missing: " + table + ".");
            else if (!missing.isEmpty()) blockers.add("Required columns are missing from " + table + ": " + String.join(", ", missing) + ".");
        }
        return List.copyOf(checks);
    }

    /** Checks the integrity objects on which fixture persistence and its idempotency depend. */
    private List<StructuralCheck> checkImporterStructure(List<String> blockers, List<String> inconclusive) {
        var checks = new ArrayList<StructuralCheck>();
        for (ExpectedConstraint expected : expectedConstraints()) {
            List<String> definitions = jdbc.query("SELECT pg_get_constraintdef(oid, true) "
                    + "FROM pg_constraint WHERE conrelid = to_regclass(?) AND convalidated",
                    (rs, row) -> rs.getString(1), expected.table());
            boolean found = definitions.stream().anyMatch(definition -> matchesConstraint(expected, definition));
            checks.add(new StructuralCheck("constraint", expected.table(), expected.definition(), found));
            if (!found) blockers.add("Required importer constraint is missing or invalid on " + expected.table() + ": "
                    + expected.label() + ".");
        }
        for (ExpectedIndex expected : expectedIndexes()) {
            List<Boolean> matching = jdbc.query("SELECT i.indisvalid AND i.indisready AND i.indislive "
                    + "AND i.indnatts = i.indnkeyatts AND i.indpred IS NULL AND am.amname = 'btree' "
                    + "AND i.indisunique = ? AND (SELECT string_agg(a.attname || ':' "
                    + "|| CASE WHEN (i.indoption[keys.k - 1] & 1) = 1 THEN 'DESC' ELSE 'ASC' END || ':' "
                    + "|| CASE WHEN (i.indoption[keys.k - 1] & 2) = 2 THEN 'FIRST' ELSE 'LAST' END, '|' ORDER BY keys.k) "
                    + "FROM generate_series(1, i.indnkeyatts) AS keys(k) "
                    + "JOIN pg_attribute a ON a.attrelid = i.indrelid AND a.attnum = i.indkey[keys.k - 1]) = ? "
                    + "FROM pg_index i JOIN pg_class idx ON idx.oid = i.indexrelid "
                    + "JOIN pg_namespace idxns ON idxns.oid = idx.relnamespace "
                    + "JOIN pg_am am ON am.oid = idx.relam "
                    + "WHERE i.indrelid = to_regclass(?) AND idx.relname = ? "
                    + "AND idxns.nspname = split_part(?, '.', 1)",
                    (rs, row) -> rs.getBoolean(1), expected.unique(), expected.keySignature(),
                    expected.table(), expected.name(), expected.table());
            boolean found = matching.size() == 1 && matching.get(0);
            checks.add(new StructuralCheck("index", expected.table(), expected.name(), found));
            if (!found) blockers.add("Required importer index is missing, invalid, or has an unexpected definition: "
                    + expected.name() + ".");
        }
        List<Boolean> trigger = jdbc.query("SELECT t.tgenabled IN ('O', 'A') AND (t.tgtype & 1) = 1 "
                + "AND (t.tgtype & 2) = 2 AND (t.tgtype & 16) = 16 "
                + "AND p.proname = 'set_updated_at' AND pn.nspname = 'public' "
                + "AND p.pronargs = 0 AND p.prorettype = 'trigger'::regtype "
                + "AND regexp_replace(lower(p.prosrc), '\\s+', '', 'g') LIKE '%new.updated_at=now();returnnew;%' "
                + "FROM pg_trigger t JOIN pg_proc p ON p.oid = t.tgfoid "
                + "JOIN pg_namespace pn ON pn.oid = p.pronamespace "
                + "WHERE t.tgrelid = to_regclass('events.sport_events') AND t.tgname = 'trg_sport_events_updated_at' "
                + "AND NOT t.tgisinternal", (rs, row) -> rs.getBoolean(1));
        boolean triggerFound = trigger.size() == 1 && trigger.get(0);
        checks.add(new StructuralCheck("trigger", "events.sport_events", "trg_sport_events_updated_at", triggerFound));
        if (!triggerFound) blockers.add("Required V4 updated-at trigger is missing, disabled, or has an unexpected definition.");
        return List.copyOf(checks);
    }

    private static String normalize(String definition) {
        return definition.toLowerCase(java.util.Locale.ROOT).replace("public.", "")
                .replace("catalog.", "").replace("events.", "").replace("integration.", "")
                .replaceAll("[\\s\\\"()]", "");
    }

    private static boolean matchesConstraint(ExpectedConstraint expected, String actual) {
        if ("canonical status check".equals(expected.label())) {
            var matcher = java.util.regex.Pattern.compile("'([^']*)'").matcher(actual);
            var literals = new ArrayList<String>();
            while (matcher.find()) literals.add(matcher.group(1));
            return actual.toLowerCase(java.util.Locale.ROOT).contains("check")
                    && actual.toLowerCase(java.util.Locale.ROOT).contains("status")
                    && literals.equals(List.of("SCHEDULED", "LIVE", "PAUSED", "FINISHED", "POSTPONED",
                            "CANCELLED", "SUSPENDED", "ABANDONED", "UNKNOWN"));
        }
        return normalize(actual).equals(normalize(expected.definition()));
    }

    private static List<ExpectedConstraint> expectedConstraints() {
        return List.of(
                new ExpectedConstraint("integration.event_refs", "FOREIGN KEY (provider_id) REFERENCES integration.providers(id)", "provider foreign key"),
                new ExpectedConstraint("integration.event_refs", "FOREIGN KEY (event_id) REFERENCES events.sport_events(id)", "event foreign key"),
                new ExpectedConstraint("integration.event_refs", "UNIQUE (provider_id, external_id)", "provider/external id uniqueness"),
                new ExpectedConstraint("integration.event_refs", "UNIQUE (provider_id, event_id)", "provider/event uniqueness"),
                new ExpectedConstraint("events.sport_events", "FOREIGN KEY (sport_id) REFERENCES catalog.sports(id)", "sport foreign key"),
                new ExpectedConstraint("events.sport_events", "FOREIGN KEY (competition_id, sport_id) REFERENCES catalog.competitions(id, sport_id)", "competition/sport foreign key"),
                new ExpectedConstraint("events.sport_events", "FOREIGN KEY (season_id, sport_id, competition_id) REFERENCES catalog.seasons(id, sport_id, competition_id)", "season/sport/competition foreign key"),
                new ExpectedConstraint("events.sport_events", "CHECK ((season_id IS NULL) OR (competition_id IS NOT NULL))", "season requires competition check"),
                new ExpectedConstraint("events.sport_events", "CHECK ((stage_id IS NULL) OR (competition_id IS NOT NULL AND season_id IS NOT NULL))", "stage requires competition and season check"),
                new ExpectedConstraint("events.sport_events", "CHECK (status IN ('SCHEDULED', 'LIVE', 'PAUSED', 'FINISHED', 'POSTPONED', 'CANCELLED', 'SUSPENDED', 'ABANDONED', 'UNKNOWN'))", "canonical status check"),
                new ExpectedConstraint("events.sport_events", "CHECK ((matchday IS NULL) OR (matchday >= 0))", "nonnegative matchday check"),
                new ExpectedConstraint("events.event_participants", "FOREIGN KEY (event_id, sport_id) REFERENCES events.sport_events(id, sport_id)", "event/sport foreign key"),
                new ExpectedConstraint("events.event_participants", "FOREIGN KEY (entity_id, sport_id, entity_type) REFERENCES catalog.sport_entities(id, sport_id, entity_type)", "entity/sport/type foreign key"),
                new ExpectedConstraint("events.event_participants", "UNIQUE (event_id, entity_id)", "event/entity uniqueness"),
                new ExpectedConstraint("events.event_participants", "CHECK ((participant_order IS NULL) OR (participant_order >= 0))", "nonnegative participant order check"));
    }

    private static List<ExpectedIndex> expectedIndexes() {
        return List.of(
                new ExpectedIndex("events.event_participants", "idx_event_participants_event", false, "event_id", "sport_id"),
                new ExpectedIndex("integration.event_refs", "idx_event_refs_event", false, "event_id"),
                new ExpectedIndex("integration.entity_refs", "idx_entity_refs_entity", false, "entity_id"),
                new ExpectedIndex("integration.competition_refs", "idx_competition_refs_competition", false, "competition_id"),
                new ExpectedIndex("integration.season_refs", "idx_season_refs_season", false, "season_id"),
                new ExpectedIndex("ops.provider_request_log", "idx_request_log_provider_time", false, "provider_id", "request_started_at DESC"));
    }

    private void checkSchemaVersion(List<String> blockers, List<String> inconclusive) {
        boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT to_regclass('public.database_schema_version') IS NOT NULL", Boolean.class));
        if (!exists) {
            blockers.add("Schema-version table public.database_schema_version is missing.");
            return;
        }
        boolean canSelect = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'public.database_schema_version', 'SELECT')", Boolean.class));
        if (!canSelect) {
            blockers.add("Effective role lacks SELECT on public.database_schema_version; schema version is unverified.");
            return;
        }
        List<Integer> versions = jdbc.query("SELECT version FROM public.database_schema_version ORDER BY version",
                (rs, row) -> rs.getInt(1));
        if (!versions.contains(EXPECTED_SCHEMA_VERSION)) {
            blockers.add("Schema version 4 is not recorded in public.database_schema_version.");
        }
        int highestVersion = -1;
        for (Integer version : versions) {
            if (version != null && version > highestVersion) highestVersion = version;
        }
        if (highestVersion != EXPECTED_SCHEMA_VERSION) {
            blockers.add("The highest recorded schema version is not 4.");
        }
        String versionName = jdbc.query("SELECT version_name FROM public.database_schema_version WHERE version = ?",
                rs -> rs.next() ? rs.getString(1) : null, EXPECTED_SCHEMA_VERSION);
        if (versionName == null || !"BoxScoreLookup V4 - Multi-Sport Sync Foundation".equals(versionName)) {
            blockers.add("Schema version 4 has an unexpected or missing version name.");
        }
        if (versions.isEmpty()) inconclusive.add("The schema-version table is present but contains no version rows.");
    }

    private List<PrivilegeCheck> checkPrivileges(List<String> blockers, List<String> inconclusive) {
        var checks = new ArrayList<PrivilegeCheck>();
        for (String schema : List.of("public", "catalog", "events", "integration", "ops")) {
            boolean exists = Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = ?)", Boolean.class, schema));
            if (!exists) continue;
            checks.add(new PrivilegeCheck(schema, "USAGE", Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT has_schema_privilege(current_user, ?, 'USAGE')", Boolean.class, schema))));
        }
        for (Map.Entry<String, Set<String>> entry : TABLE_PRIVILEGES.entrySet()) {
            boolean exists = tableExists(entry.getKey());
            for (String privilege : entry.getValue()) {
                if (!exists) {
                    checks.add(new PrivilegeCheck(entry.getKey(), privilege, null));
                    inconclusive.add("Privilege check is inconclusive because " + entry.getKey() + " is missing.");
                } else {
                    boolean available = Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT has_table_privilege(current_user, ?, ?)", Boolean.class,
                            entry.getKey(), privilege));
                    checks.add(new PrivilegeCheck(entry.getKey(), privilege, available));
                    if (!available) blockers.add("Effective role lacks " + privilege + " on " + entry.getKey() + ".");
                }
            }
        }
        return List.copyOf(checks);
    }

    private List<RlsCheck> checkRls(RoleAttributes role, String effectiveUser,
            List<String> blockers, List<String> inconclusive) {
        var checks = new ArrayList<RlsCheck>();
        for (String table : TABLE_PRIVILEGES.keySet()) {
            if (!tableExists(table)) continue;
            RlsState state = Objects.requireNonNull(jdbc.queryForObject("SELECT c.relrowsecurity, c.relforcerowsecurity "
                    + "FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace "
                    + "WHERE n.nspname || '.' || c.relname = ?", (rs, row) -> new RlsState(rs.getBoolean(1), rs.getBoolean(2)), table),
                    "Known table must have PostgreSQL catalog state.");
            if (!"public.database_schema_version".equals(table) && !state.enabled()) {
                blockers.add("V4 requires row-level security to be enabled on " + table + ".");
            }
            List<PolicyCheck> policies = jdbc.query("SELECT policyname, cmd, roles, qual, with_check FROM pg_policies "
                    + "WHERE schemaname || '.' || tablename = ? ORDER BY policyname",
                    (rs, row) -> new PolicyCheck(rs.getString(1), rs.getString(2),
                            policyRoles(rs.getArray(3)),
                            rs.getString(4), rs.getString(5)), table);
            boolean bypass = role.superuser() || role.bypassRls();
            var missingCommands = new ArrayList<String>();
            if (state.enabled() && !bypass) {
                for (String command : TABLE_PRIVILEGES.get(table)) {
                    boolean applicable = policies.stream().anyMatch(policy -> policyApplies(policy, command, effectiveUser));
                    if (!applicable) missingCommands.add(command);
                }
                if (!missingCommands.isEmpty()) {
                    blockers.add("RLS on " + table + " has no applicable policy for required operations: "
                            + String.join(", ", missingCommands) + ".");
                } else {
                    inconclusive.add("Applicable RLS policies exist on " + table
                            + "; policy predicates and row-level write checks were not exercised.");
                }
            }
            checks.add(new RlsCheck(table, state.enabled(), state.forced(), bypass, List.copyOf(policies),
                    List.copyOf(missingCommands)));
        }
        return List.copyOf(checks);
    }

    private boolean policyApplies(PolicyCheck policy, String requiredCommand, String effectiveUser) {
        if (!(policy.command().equals("*") || policy.command().equalsIgnoreCase("ALL")
                || policy.command().equalsIgnoreCase(requiredCommand))) return false;
        for (String policyRole : policy.roles()) {
            if ("public".equalsIgnoreCase(policyRole) || effectiveUser.equals(policyRole)) return true;
            Boolean member = jdbc.queryForObject("SELECT pg_has_role(current_user, ?, 'USAGE')", Boolean.class, policyRole);
            if (Boolean.TRUE.equals(member)) return true;
        }
        return false;
    }

    private static List<String> policyRoles(java.sql.Array sqlArray) throws java.sql.SQLException {
        if (sqlArray == null) return List.of();
        Object values = sqlArray.getArray();
        if (!(values instanceof Object[] roles)) return List.of();
        return java.util.Arrays.stream(roles).map(String::valueOf).toList();
    }

    private List<ReferenceCheck> checkReferences(String selectedCompetition, String selectedSeason,
            List<String> blockers, List<String> inconclusive) {
        var checks = new ArrayList<ReferenceCheck>();
        if (!canRead("integration.providers", "catalog.sports")) {
            inconclusive.add("Provider and sport references could not be evaluated because required tables or SELECT privileges are unavailable.");
            return checks;
        }
        Integer providers = jdbc.queryForObject("SELECT COUNT(*) FROM integration.providers WHERE code = ? AND name = ?",
                Integer.class, PROVIDER_CODE, "Football-Data.org");
        boolean providerOk = providers != null && providers == 1;
        checks.add(new ReferenceCheck("provider", providerOk ? "PASS" : "MISSING_OR_CONFLICTING",
                "Expected exactly one Football-Data.org provider with code FOOTBALL_DATA_ORG."));
        if (!providerOk) blockers.add("Approved Football-Data.org provider identity is missing or conflicting.");
        Integer sports = jdbc.queryForObject("SELECT COUNT(*) FROM catalog.sports WHERE slug = ? AND name = ?",
                Integer.class, "football", "Football");
        boolean sportOk = sports != null && sports == 1;
        checks.add(new ReferenceCheck("football-sport", sportOk ? "PASS" : "MISSING_OR_CONFLICTING",
                "Expected exactly one Football sport with slug football."));
        if (!sportOk) blockers.add("Canonical Football sport identity is missing or conflicting.");

        if (canRead("integration.providers", "integration.competition_refs", "catalog.competitions", "catalog.sports")) {
            for (Map.Entry<String, String> approved : COMPETITIONS.entrySet()) {
                List<String> found = jdbc.query("SELECT cr.external_id || ':' || sp.slug FROM integration.providers p "
                        + "JOIN integration.competition_refs cr ON cr.provider_id = p.id "
                        + "JOIN catalog.competitions c ON c.id = cr.competition_id "
                        + "JOIN catalog.sports sp ON sp.id = c.sport_id WHERE p.code = ? AND c.code = ?",
                        (rs, row) -> rs.getString(1), PROVIDER_CODE, approved.getKey());
                boolean ok = found.size() == 1 && (approved.getValue() + ":football").equals(found.get(0));
                String identity = "competition:" + approved.getKey();
                checks.add(new ReferenceCheck(identity, ok ? "PASS" : found.isEmpty() ? "MISSING" : "CONFLICTING",
                        "Expected provider competition ID " + approved.getValue() + " and Football sport."));
                if (!ok) blockers.add("Competition/provider reference is missing or conflicting for " + approved.getKey() + ".");
            }
        } else {
            inconclusive.add("Competition reference checks are incomplete because a required table is missing.");
        }

        if (selectedSeason != null && !selectedSeason.isBlank() && selectedCompetition != null
                && canRead("integration.providers", "integration.season_refs", "catalog.seasons", "catalog.competitions")) {
            Integer seasons = jdbc.queryForObject("SELECT COUNT(*) FROM integration.providers p "
                    + "JOIN integration.season_refs sr ON sr.provider_id = p.id "
                    + "JOIN catalog.seasons s ON s.id = sr.season_id "
                    + "JOIN catalog.competitions c ON c.id = s.competition_id "
                    + "WHERE p.code = ? AND c.code = ? AND s.sport_id = c.sport_id AND sr.external_id = ? "
                    + "AND s.start_date IS NOT NULL AND s.end_date IS NOT NULL AND s.start_date <= s.end_date",
                    Integer.class, PROVIDER_CODE, selectedCompetition, selectedSeason);
            boolean ok = Integer.valueOf(1).equals(seasons);
            checks.add(new ReferenceCheck("season:" + selectedCompetition + ":" + selectedSeason,
                    ok ? "PASS" : Integer.valueOf(0).equals(seasons) ? "MISSING" : "CONFLICTING",
                    "Expected exactly one selected season reference with valid canonical dates."));
            if (!ok) blockers.add("Selected season reference is missing, conflicting, or has invalid dates.");
        }

        if (canRead("integration.providers", "integration.entity_refs", "catalog.sport_entities", "catalog.teams")) {
            Integer inconsistentTeams = jdbc.queryForObject("SELECT COUNT(*) FROM integration.providers p "
                    + "JOIN integration.entity_refs er ON er.provider_id = p.id "
                    + "JOIN catalog.sport_entities se ON se.id = er.entity_id "
                    + "WHERE p.code = ? AND se.entity_type = 'TEAM' AND NOT EXISTS "
                    + "(SELECT 1 FROM catalog.teams t WHERE t.entity_id = se.id AND t.sport_id = se.sport_id AND t.entity_type = 'TEAM')",
                    Integer.class, PROVIDER_CODE);
            int count = inconsistentTeams == null ? 0 : inconsistentTeams;
            checks.add(new ReferenceCheck("team-reference-consistency", count == 0 ? "PASS" : "CONFLICTING",
                    "Provider references identifying TEAM entities must resolve to matching catalog.teams rows; checked=" + count + " conflicts."));
            if (count > 0) blockers.add("One or more provider TEAM references conflict with catalog.teams identity.");
        }
        return List.copyOf(checks);
    }

    private boolean tableExists(String table) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean.class, table));
    }

    private boolean canRead(String... tables) {
        for (String table : tables) {
            if (!tableExists(table) || !Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT has_table_privilege(current_user, ?, 'SELECT')", Boolean.class, table))) return false;
        }
        return true;
    }

    private static Map<String, Set<String>> tableColumns() {
        var map = new LinkedHashMap<String, Set<String>>();
        map.put("catalog.sports", Set.of("id", "name", "slug"));
        map.put("catalog.competitions", Set.of("id", "sport_id", "name", "code"));
        map.put("catalog.seasons", Set.of("id", "sport_id", "competition_id", "name", "start_date", "end_date", "is_current"));
        map.put("catalog.teams", Set.of("entity_id", "sport_id", "entity_type"));
        map.put("catalog.sport_entities", Set.of("id", "sport_id", "entity_type"));
        map.put("integration.providers", Set.of("id", "name", "code"));
        map.put("integration.competition_refs", Set.of("provider_id", "competition_id", "external_id"));
        map.put("integration.season_refs", Set.of("provider_id", "season_id", "external_id"));
        map.put("integration.entity_refs", Set.of("provider_id", "entity_id", "external_id"));
        map.put("integration.event_refs", Set.of("id", "provider_id", "event_id", "external_id", "external_status", "last_synced_at"));
        map.put("events.sport_events", Set.of("id", "sport_id", "competition_id", "season_id", "event_type", "round_name", "matchday", "scheduled_at", "status", "last_updated_at"));
        map.put("events.event_participants", Set.of("event_id", "sport_id", "entity_id", "entity_type", "participant_role", "participant_order", "is_home", "final_score", "is_winner"));
        map.put("ops.provider_request_log", Set.of("provider_id", "request_method", "request_path", "request_started_at", "metadata"));
        map.put("public.database_schema_version", Set.of("version", "version_name", "applied_at"));
        return Map.copyOf(map);
    }

    private static Map<String, Set<String>> tablePrivileges() {
        var map = new LinkedHashMap<String, Set<String>>();
        for (String table : List.of("catalog.sports", "catalog.competitions", "catalog.seasons", "catalog.teams",
                "catalog.sport_entities", "integration.providers", "integration.competition_refs",
                "integration.season_refs", "integration.entity_refs")) map.put(table, Set.of("SELECT"));
        map.put("integration.event_refs", Set.of("SELECT", "INSERT", "UPDATE"));
        map.put("events.sport_events", Set.of("SELECT", "INSERT", "UPDATE"));
        map.put("events.event_participants", Set.of("SELECT", "INSERT", "UPDATE"));
        map.put("ops.provider_request_log", Set.of("SELECT", "INSERT", "DELETE"));
        map.put("public.database_schema_version", Set.of("SELECT"));
        return Map.copyOf(map);
    }

    public enum PreflightStatus { PASS, BLOCKED, INCONCLUSIVE }
    public record Identity(String databaseName, String effectiveUser, String sessionUser, String serverVersion) { }
    public record RoleAttributes(boolean superuser, boolean bypassRls, boolean createRole, boolean createDatabase,
            boolean canLogin, boolean replication) { }
    public record SchemaCheck(String schema, boolean exists, boolean usageAvailable) { }
    public record TableCheck(String table, boolean exists, List<String> missingColumns) { }
    public record PrivilegeCheck(String object, String privilege, Boolean available) { }
    public record PolicyCheck(String name, String command, List<String> roles, String usingExpression, String withCheckExpression) { }
    public record RlsCheck(String table, boolean enabled, boolean forced, boolean effectiveRoleBypasses,
            List<PolicyCheck> policies, List<String> missingApplicableCommands) { }
    public record ReferenceCheck(String identity, String status, String detail) { }
    public record StructuralCheck(String kind, String object, String expectedDefinition, boolean valid) { }
    public record PreflightReport(PreflightStatus status, OffsetDateTime checkedAt, boolean readOnlyEnforced, Identity identity,
            RoleAttributes role, int expectedSchemaVersion, List<SchemaCheck> schemas, List<TableCheck> tables,
            List<StructuralCheck> structuralChecks,
            List<PrivilegeCheck> privileges, List<RlsCheck> rls, List<ReferenceCheck> references,
            List<String> blockers, List<String> inconclusiveReasons) {
        static PreflightReport inconclusive(String reason) {
            return new PreflightReport(PreflightStatus.INCONCLUSIVE, OffsetDateTime.now(), false, null, null,
                    EXPECTED_SCHEMA_VERSION, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(reason));
        }
    }
    private record ExpectedConstraint(String table, String definition, String label) { }
    private record ExpectedIndex(String table, String name, boolean unique, String... columns) {
        String keySignature() {
            return java.util.Arrays.stream(columns).map(column -> {
                boolean descending = column.endsWith(" DESC");
                String name = descending ? column.substring(0, column.length() - 5) : column;
                return name + ":" + (descending ? "DESC:FIRST" : "ASC:LAST");
            }).collect(java.util.stream.Collectors.joining("|"));
        }
    }
    private record RlsState(boolean enabled, boolean forced) { }
}


``


### src/main/java/com/boxscore/backend/provider/footballdata/FootballDataClient.java

``java

package com.boxscore.backend.provider.footballdata;

import java.net.URI;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

/** Provider transport only: path/query/header handling and safe error classification. */
@Component
public class FootballDataClient {
    private static final Logger log = LoggerFactory.getLogger(FootballDataClient.class);
    private final RestClient client;
    private final String apiKey;
    private final FootballDataRateLimiter rateLimiter;

    @Autowired
    public FootballDataClient(RestClient.Builder builder,
            @Value("${football.api-url:https://api.football-data.org/v4}") String baseUrl,
            @Value("${football.connect-timeout:PT3S}") java.time.Duration connectTimeout,
            @Value("${football.response-timeout:PT8S}") java.time.Duration responseTimeout,
            @Value("${FOOTBALL_API_KEY:}") String apiKey,
            FootballDataRateLimiter rateLimiter) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Objects.requireNonNull(connectTimeout, "connectTimeout"));
        requestFactory.setReadTimeout(Objects.requireNonNull(responseTimeout, "responseTimeout"));
        this.client = builder.baseUrl(Objects.requireNonNull(baseUrl, "baseUrl")).requestFactory(requestFactory).build();
        this.apiKey = apiKey;
        this.rateLimiter = rateLimiter;
        log.info("STARTUP_STAGE=football_api_initialized baseUrl={} apiKeyConfigured={}", baseUrl,
                apiKey != null && !apiKey.isBlank());
    }

    FootballDataClient(RestClient client, String apiKey, FootballDataRateLimiter rateLimiter) {
        this.client = client;
        this.apiKey = apiKey;
        this.rateLimiter = rateLimiter;
    }

    public String getCompetitionStandings(String code) { return get("/competitions/{code}/standings", Map.of(), code); }
    public String getCompetitionMatches(String code, String dateFrom, String dateTo) {
        return getCompetitionMatches(code, dateFrom, dateTo, () -> { });
    }
    /** Invokes {@code onUpstreamAttempt} after quota admission and immediately before each transport attempt. */
    public String getCompetitionMatches(String code, String dateFrom, String dateTo, Runnable onUpstreamAttempt) {
        var query = new java.util.LinkedHashMap<String, String>();
        add(query, "dateFrom", dateFrom); add(query, "dateTo", dateTo);
        return get("/competitions/{code}/matches", query, onUpstreamAttempt, code);
    }
    public String getMatch(long id) { return get("/matches/{id}", Map.of(), id); }
    public String getTeam(long id) { return get("/teams/{id}", Map.of(), id); }
    public String getTeamMatches(long id) { return get("/teams/{id}/matches", Map.of(), id); }
    public String getTeams(String name) {
        var query = new java.util.LinkedHashMap<String, String>(); add(query, "name", name);
        return get("/teams", query);
    }

    private String get(String path, Map<String, String> query, Object... variables) {
        return get(path, query, () -> { }, variables);
    }

    private String get(String path, Map<String, String> query, Runnable onUpstreamAttempt, Object... variables) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new FootballDataError(FootballDataError.Kind.AUTHENTICATION, 503,
                    "Football-Data.org credentials are not configured.", null);
        }
        try {
            var requestSpec = client.get()
                    .uri(builder -> buildUri(builder, path, query, variables))
                    .header("X-Auth-Token", apiKey)
                    .accept(MediaType.APPLICATION_JSON);
            rateLimiter.acquire();
            onUpstreamAttempt.run();
            return requestSpec
                    .retrieve()
                    .onStatus(status -> status.isError(), (request, response) -> {
                        int status = response.getStatusCode().value();
                        FootballDataError.Kind kind = classify(status);
                        // Do not read or log upstream body; providers may echo sensitive request context.
                        throw new FootballDataError(kind, status, Objects.requireNonNull(safeMessage(kind)), null,
                                status == 429 ? retryAfterSeconds(response.getHeaders()) : null);
                    })
                    .body(String.class);
        } catch (FootballDataError error) {
            throw error;
        } catch (ResourceAccessException exception) {
            throw new FootballDataError(FootballDataError.Kind.NETWORK, 0,
                    "Football-Data.org could not be reached.", exception);
        } catch (org.springframework.web.client.RestClientException exception) {
            throw new FootballDataError(FootballDataError.Kind.NETWORK, 0,
                    "Football-Data.org request failed.", exception);
        }
    }

    private static URI buildUri(UriBuilder builder, String path, Map<String, String> query, Object... variables) {
        UriBuilder uri = Objects.requireNonNull(builder, "builder")
                .path(Objects.requireNonNull(path, "path"));
        Objects.requireNonNull(query, "query").forEach(uri::queryParam);
        return uri.build(Objects.requireNonNull(variables, "variables"));
    }

    private static void add(Map<String, String> query, String key, String value) {
        if (value != null && !value.isBlank()) query.put(key, value);
    }

    private static FootballDataError.Kind classify(int status) {
        if (status == 401) return FootballDataError.Kind.AUTHENTICATION;
        if (status == 403) return FootballDataError.Kind.ENTITLEMENT;
        if (status == 429) return FootballDataError.Kind.RATE_LIMIT;
        if (status >= 500) return FootballDataError.Kind.UPSTREAM;
        return FootballDataError.Kind.UPSTREAM;
    }

    private static String safeMessage(FootballDataError.Kind kind) {
        return switch (kind) {
            case AUTHENTICATION -> "Football-Data.org rejected authentication.";
            case ENTITLEMENT -> "Football-Data.org denied access to this resource.";
            case RATE_LIMIT -> "Football-Data.org rate limit was reached.";
            default -> "Football-Data.org returned an upstream error.";
        };
    }

    private static Long retryAfterSeconds(HttpHeaders headers) {
        String reset = headers.getFirst("X-RequestCounter-Reset");
        if (reset == null) reset = headers.getFirst("Retry-After");
        if (reset == null) return null;
        try {
            long seconds = Long.parseLong(reset.trim());
            return seconds >= 0 && seconds <= 86_400 ? seconds : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}


``


### src/test/java/com/boxscore/backend/database/DatabasePreflightIntegrationTest.java

``java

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
        JdbcTemplate jdbc = new JdbcTemplate(adminDataSource);
        TransactionTemplate readOnly = DatabasePreflightService.readOnlyTransactionTemplate(adminDataSource);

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


``


### src/test/java/com/boxscore/backend/provider/footballdata/FixtureImportIntegrationTest.java

``java

package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.boxscore.backend.provider.footballdata.normalized.FootballDataNormalized.Match;
import com.boxscore.backend.sync.fixture.FixtureImportService;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository;
import com.boxscore.backend.sync.fixture.FixturePersistenceService;
import com.boxscore.backend.sync.fixture.FixtureImportService.ImportRequest;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ImportScope;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.Outcome;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ResolvedFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
class FixtureImportIntegrationTest {
    private static final String BASE_URL = "http://provider.test/v4";
    private static final String MATCH_PATH = BASE_URL + "/competitions/PL/matches?dateFrom=2025-08-01&dateTo=2026-05-31";

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("fixture_import_test").withUsername("test_owner").withPassword("test_owner_password");

    private JdbcTemplate jdbc;
    private FixtureImportService importer;
    private FixturePersistenceRepository repository;
    private FixturePersistenceService persistence;
    private UUID providerId;
    private UUID sportId;
    private UUID competitionId;
    private UUID seasonId;
    private UUID homeEntityId;
    private UUID awayEntityId;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(java.util.Objects.requireNonNull(POSTGRES.getJdbcUrl()),
                java.util.Objects.requireNonNull(POSTGRES.getUsername()), java.util.Objects.requireNonNull(POSTGRES.getPassword()));
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP FUNCTION IF EXISTS fail_fixture_ref() CASCADE");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM pg_trigger WHERE tgname = 'fail_fixture_ref_before_insert' "
                + "AND NOT tgisinternal", Integer.class)).isZero();
        jdbc.execute("TRUNCATE ops.provider_request_log, integration.event_refs, events.event_participants, "
                + "events.sport_events, integration.entity_refs, catalog.teams, catalog.sport_entities, "
                + "integration.season_refs, integration.competition_refs, catalog.seasons, catalog.competitions, "
                + "catalog.sports, integration.providers CASCADE");
        providerId = jdbc.queryForObject("INSERT INTO integration.providers (name, code, base_url) "
                + "VALUES ('Football-Data.org', 'FOOTBALL_DATA_ORG', 'https://api.football-data.org/v4') RETURNING id", UUID.class);
        sportId = jdbc.queryForObject("INSERT INTO catalog.sports (name, slug) VALUES ('Football', 'football') RETURNING id", UUID.class);
        competitionId = jdbc.queryForObject("INSERT INTO catalog.competitions (sport_id, name, code) "
                + "VALUES (?, 'Premier League', 'PL') RETURNING id", UUID.class, sportId);
        seasonId = jdbc.queryForObject("INSERT INTO catalog.seasons (sport_id, competition_id, name, start_date, end_date, is_current) "
                + "VALUES (?, ?, '2025/26', DATE '2025-08-01', DATE '2026-05-31', TRUE) RETURNING id",
                UUID.class, sportId, competitionId);
        jdbc.update("INSERT INTO integration.competition_refs (provider_id, competition_id, external_id, external_code) "
                + "VALUES (?, ?, '2021', 'PL')", providerId, competitionId);
        jdbc.update("INSERT INTO integration.season_refs (provider_id, season_id, external_id) VALUES (?, ?, '777001')",
                providerId, seasonId);
        homeEntityId = createTeam("Arsenal", "57");
        awayEntityId = createTeam("Manchester City", "65");

        repository = new FixturePersistenceRepository(jdbc);
        var transactionManager = new DataSourceTransactionManager(dataSource);
        persistence = new FixturePersistenceService(repository, transactionManager);
        var limiter = new FootballDataRateLimiter(jdbc, transactionManager);
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl(BASE_URL).build(), "test-only-key", limiter);
        importer = new FixtureImportService(client, new FootballDataParser(testMapper()),
                repository, persistence);
    }

    @Test
    void dryRunUsesSharedLimiterAndDoesNotWriteFixtureData() {
        MockRestServiceServer server = serverForCurrentClient();
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(true, 1, 100));

        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(summary.databaseTransactions()).isZero();
        assertThat(count("events.sport_events")).isZero();
        assertThat(count("events.event_participants")).isZero();
        assertThat(count("integration.event_refs")).isZero();
        assertThat(count("ops.provider_request_log")).isEqualTo(1);
    }

    @Test
    void actualImportPersistsCanonicalEventBothParticipantsAndProviderReference() {
        MockRestServiceServer server = serverForCurrentClient();
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(false, 1, 100));

        assertThat(summary.failures()).as("safe import diagnostics").isEmpty();
        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(summary.databaseTransactions()).isEqualTo(1);
        assertThat(count("events.sport_events")).isEqualTo(1);
        assertThat(count("events.event_participants")).isEqualTo(2);
        assertThat(count("integration.event_refs")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT competition_id FROM events.sport_events", UUID.class)).isEqualTo(competitionId);
        assertThat(jdbc.queryForObject("SELECT season_id FROM events.sport_events", UUID.class)).isEqualTo(seasonId);
        assertThat(jdbc.queryForList("SELECT entity_id FROM events.event_participants ORDER BY participant_order", UUID.class))
                .containsExactly(homeEntityId, awayEntityId);
        assertThat(jdbc.queryForObject("SELECT external_id FROM integration.event_refs", String.class)).isEqualTo("12345");
    }

    @Test
    void repeatDeliveryIsUnchangedAndLaterProviderValuesUpdateExistingRows() {
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));
        expectFixture(server, fixtureJson("FINISHED", "2025-08-16T15:00:00Z", 2, 0, "2025-08-16T16:00:00Z"));
        var first = importer.execute(request(false, 1, 100));
        var repeated = importer.execute(request(false, 1, 100));
        assertThat(repeated.fixturesUnchanged()).isEqualTo(1);
        assertThat(first.fixturesInserted()).isEqualTo(1);
        assertThat(count("events.sport_events")).isEqualTo(1);
        assertThat(count("events.event_participants")).isEqualTo(2);
        assertThat(count("integration.event_refs")).isEqualTo(1);

        var updated = importer.execute(request(false, 1, 100));
        server.verify();
        assertThat(updated.fixturesUpdated()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM events.sport_events", String.class)).isEqualTo("FINISHED");
        assertThat(jdbc.queryForList("SELECT final_score FROM events.event_participants ORDER BY participant_order", Integer.class))
                .containsExactly(2, 0);
        assertThat(jdbc.queryForObject("SELECT is_winner FROM events.event_participants WHERE is_home", Boolean.class)).isTrue();
    }

    @Test
    void missingTeamReferenceIsReportedAndDoesNotCreatePartialFixture() {
        jdbc.update("DELETE FROM integration.entity_refs WHERE external_id = '57'");
        var summary = importBody(fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"), true);

        assertThat(summary.fixturesSkipped()).isEqualTo(1);
        assertThat(summary.failureCount()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
        assertThat(count("events.event_participants")).isZero();
    }

    @Test
    void missingAwayTeamReferenceIsReportedWithoutCreatingAnEvent() {
        jdbc.update("DELETE FROM integration.entity_refs WHERE external_id = '65'");

        var summary = importBody(fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z"), false);

        assertThat(summary.fixturesSkipped()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
        assertThat(count("events.event_participants")).isZero();
    }

    @Test
    void providerCompetitionOrSeasonMismatchIsSkipped() {
        String wrongCompetition = fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z").replace("\"competition\":{\"id\":2021}", "\"competition\":{\"id\":2014}");
        String wrongSeason = fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z").replace("\"season\":{\"id\":777001}", "\"season\":{\"id\":777002}");
        expectFixture(server, wrongCompetition);
        expectFixture(server, wrongSeason);
        var competitionSummary = importer.execute(request(true, 1, 100));
        assertThat(competitionSummary.fixturesSkipped()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();

        var seasonSummary = importer.execute(request(false, 1, 100));
        assertThat(seasonSummary.fixturesSkipped()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
        server.verify();
    }

    @Test
    void changedCanonicalParticipantIsRejectedWithoutOverwritingExistingIdentity() {
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z"));
        expectFixture(server, fixtureJson("FINISHED", "2025-08-16T15:00:00Z", 2, 0,
                "2025-08-16T16:00:00Z"));
        var inserted = importer.execute(request(false, 1, 100));
        assertThat(inserted.fixturesInserted()).isEqualTo(1);
        UUID alternate = createTeam("Chelsea", "61");
        jdbc.update("UPDATE events.event_participants SET entity_id = ? WHERE event_id = "
                + "(SELECT event_id FROM integration.event_refs WHERE external_id = '12345') AND is_home", alternate);

        var summary = importer.execute(request(false, 1, 100));

        assertThat(summary.fixturesSkipped()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT entity_id FROM events.event_participants WHERE is_home", UUID.class))
                .isEqualTo(alternate);
        assertThat(jdbc.queryForObject("SELECT status FROM events.sport_events", String.class)).isEqualTo("SCHEDULED");
        server.verify();
    }

    @Test
    void concurrentDuplicateDeliveryCreatesOneEventAndTwoParticipants() throws Exception {
        ImportScope scope = repository.resolveScope("PL", null, null, null);
        // Resolve through the same parser path used by the importer.
        var normalized = new FootballDataParser(testMapper())
                .parseCompetitionMatches(fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                        "2025-08-01T10:00:00Z")).normalized();
        @SuppressWarnings("unchecked")
        List<Match> matches = (List<Match>) normalized;
        ResolvedFixture fixture = repository.resolveFixture(scope, matches.get(0));
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> persistAfterBarrier(fixture, ready, start));
            var second = pool.submit(() -> persistAfterBarrier(fixture, ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<Outcome> outcomes = List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            assertThat(outcomes).containsExactlyInAnyOrder(Outcome.INSERTED, Outcome.UNCHANGED);
        }
        assertThat(count("events.sport_events")).isEqualTo(1);
        assertThat(count("events.event_participants")).isEqualTo(2);
        assertThat(count("integration.event_refs")).isEqualTo(1);
    }

    @Test
    void fixtureMaximumIsEnforcedBeforeAnyPersistence() {
        String body = fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z")
                .replace("\"matches\":[{", "\"matches\":[{\"id\":12346,\"utcDate\":\"2025-08-17T14:00:00Z\","
                        + "\"status\":\"SCHEDULED\",\"competition\":{\"id\":2021},\"season\":{\"id\":777001},"
                        + "\"homeTeam\":{\"id\":57,\"name\":\"Arsenal\"},\"awayTeam\":{\"id\":65,\"name\":\"Manchester City\"}},{");
        var summary = importBody(body, false, 1);

        assertThat(summary.fixturesSkipped()).isEqualTo(2);
        assertThat(summary.failureCount()).isEqualTo(1);
        assertThat(count("events.sport_events")).isZero();
    }

    @Test
    void retryIsBoundedAndEveryUpstreamAttemptUsesTheSharedLimiter() {
        MockRestServiceServer server = serverForCurrentClient();
        server.expect(requestTo(MATCH_PATH)).andExpect(method(java.util.Objects.requireNonNull(org.springframework.http.HttpMethod.GET)))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withServerError());
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null, "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isEqualTo(2);
        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(count("ops.provider_request_log")).isEqualTo(2);
        server.verify();
    }

    @Test
    void transientConnectionFailureGetsOnlyOneExplicitlyBudgetedRetry() {
        server.expect(requestTo(MATCH_PATH)).andRespond(
                org.springframework.test.web.client.response.MockRestResponseCreators.withException(
                        new java.io.IOException("simulated test connection reset")));
        expectFixture(server, fixtureJson("SCHEDULED", "2025-08-16T14:00:00Z", null, null,
                "2025-08-01T10:00:00Z"));

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isEqualTo(2);
        assertThat(summary.fixturesInserted()).isEqualTo(1);
        assertThat(count("ops.provider_request_log")).isEqualTo(2);
        server.verify();
    }

    @Test
    void applicationRateLimitStopsBeforeAnotherUpstreamAttempt() {
        jdbc.update("INSERT INTO ops.provider_request_log (provider_id, request_method, request_path, request_started_at) "
                + "SELECT ?, 'GET', '/test', clock_timestamp() FROM generate_series(1, 8)", providerId);
        MockRestServiceServer server = serverForCurrentClient();

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isZero();
        assertThat(summary.failureCount()).isEqualTo(1);
        server.verify();
    }

    @Test
    void provider429IsNotRetriedAndRetryInformationIsReportedSafely() {
        server.expect(requestTo(MATCH_PATH)).andRespond(
                org.springframework.test.web.client.response.MockRestResponseCreators.withStatus(
                        org.springframework.http.HttpStatus.TOO_MANY_REQUESTS)
                        .header("Retry-After", "17"));

        var summary = importer.execute(request(true, 2, 100));

        assertThat(summary.providerRequestsMade()).isEqualTo(1);
        assertThat(summary.failures()).containsExactly("Provider request failed: RATE_LIMIT; status=429; retry-after-seconds=17");
        assertThat(count("ops.provider_request_log")).isEqualTo(1);
        server.verify();
    }

    @Test
    void onlyExplicitApprovedCompetitionAndValidBoundsAreAccepted() {
        assertThatThrownBy(() -> importer.execute(new FixtureImportService.ImportRequest("INTERNATIONAL_FRIENDLIES",
                null, null, null, true, 1, 100))).isInstanceOf(FixturePersistenceRepository.ImportValidationException.class);
        assertThatThrownBy(() -> importer.execute(new FixtureImportService.ImportRequest("PL", null,
                LocalDate.of(2026, 1, 2), LocalDate.of(2026, 1, 1), true, 1, 100)))
                .isInstanceOf(FixturePersistenceRepository.ImportValidationException.class);
        assertThatThrownBy(() -> importer.execute(new ImportRequest("PL", null, null, null, true, 9, 100)))
                .isInstanceOf(FixturePersistenceRepository.ImportValidationException.class);
    }

    private Outcome persistAfterBarrier(ResolvedFixture fixture, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test barrier timed out.");
        return persistence.persist(fixture).outcome();
    }

    private UUID createTeam(String name, String externalId) {
        UUID entityId = jdbc.queryForObject("INSERT INTO catalog.sport_entities (sport_id, entity_type, display_name) "
                + "VALUES (?, 'TEAM', ?) RETURNING id", UUID.class, sportId, name);
        jdbc.update("INSERT INTO catalog.teams (entity_id, sport_id) VALUES (?, ?)", entityId, sportId);
        jdbc.update("INSERT INTO integration.entity_refs (provider_id, entity_id, external_id, external_name) "
                + "VALUES (?, ?, ?, ?)", providerId, entityId, externalId, name);
        return entityId;
    }

    private FixtureImportService.ImportSummary importBody(String body, boolean dryRun) {
        return importBody(body, dryRun, 100);
    }

    private FixtureImportService.ImportSummary importBody(String body, boolean dryRun, int maxFixtures) {
        MockRestServiceServer server = serverForCurrentClient();
        expectFixture(server, body);
        var summary = importer.execute(request(dryRun, 1, maxFixtures));
        server.verify();
        return summary;
    }

    private void expectFixture(MockRestServiceServer server, String body) {
        server.expect(requestTo(MATCH_PATH)).andExpect(method(java.util.Objects.requireNonNull(org.springframework.http.HttpMethod.GET)))
                .andRespond(withSuccess(java.util.Objects.requireNonNull(body, "body"),
                        org.springframework.http.MediaType.APPLICATION_JSON));
    }

    private MockRestServiceServer serverForCurrentClient() {
        // The test server created in setUp is held by the RestClient builder's mock request factory.
        // MockRestServiceServer has no public accessor, so this helper is replaced by the shared field below.
        return server;
    }

    private MockRestServiceServer server;

    private FixtureImportService.ImportRequest request(boolean dryRun, int maxRequests, int maxFixtures) {
        return new ImportRequest("PL", null, null, null, dryRun, maxRequests, maxFixtures);
    }

    private int count(String qualifiedTable) {
        return java.util.Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM " + qualifiedTable, Integer.class),
                "COUNT(*) must return a row.");
    }

    private static com.fasterxml.jackson.databind.ObjectMapper testMapper() {
        return new com.fasterxml.jackson.databind.ObjectMapper()
                .registerModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule());
    }

    private static String fixtureJson(String status, String utcDate, Integer homeScore, Integer awayScore, String lastUpdated) {
        String home = homeScore == null ? "null" : homeScore.toString();
        String away = awayScore == null ? "null" : awayScore.toString();
        return "{\"matches\":[{\"id\":12345,\"utcDate\":\"" + utcDate + "\",\"status\":\"" + status
                + "\",\"stage\":\"REGULAR_SEASON\",\"matchday\":1,\"competition\":{\"id\":2021},"
                + "\"season\":{\"id\":777001},\"homeTeam\":{\"id\":57,\"name\":\"Arsenal\"},"
                + "\"awayTeam\":{\"id\":65,\"name\":\"Manchester City\"},\"score\":{\"fullTime\":{\"home\":"
                + home + ",\"away\":" + away + "}},\"lastUpdated\":\"" + lastUpdated + "\"}]}";
    }
}


``


### src/test/java/com/boxscore/backend/provider/footballdata/FootballDataRateLimiterIntegrationTest.java

``java

package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.Objects;
import java.time.OffsetDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.test.web.client.MockRestServiceServer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
class FootballDataRateLimiterIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("football_rate_test").withUsername("test_owner").withPassword("test_owner_password");

    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private PlatformTransactionManager transactionManager;
    private UUID footballProviderId;

    @BeforeEach
    void setUp() {
        var dataSource = new DriverManagerDataSource(Objects.requireNonNull(POSTGRES.getJdbcUrl()),
                Objects.requireNonNull(POSTGRES.getUsername()), Objects.requireNonNull(POSTGRES.getPassword()));
        jdbc = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        transactions = new TransactionTemplate(transactionManager);
        jdbc.update("DELETE FROM ops.provider_request_log");
        jdbc.update("DELETE FROM integration.providers");
        footballProviderId = jdbc.queryForObject("INSERT INTO integration.providers (name, code) VALUES (?, ?) RETURNING id",
                UUID.class, "Football-Data.org", "FOOTBALL_DATA_ORG");
    }

    @Test
    void admitsEightRequestsAndReturnsRetryAfterWhenExhausted() {
        var limiter = limiter();
        for (int i = 0; i < 8; i++) limiter.acquire();

        assertThatThrownBy(limiter::acquire)
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> {
                    var rejected = (FootballDataError) error;
                    assertThat(rejected.kind()).isEqualTo(FootballDataError.Kind.APPLICATION_RATE_LIMIT);
                    assertThat(rejected.statusCode()).isEqualTo(429);
                    assertThat(rejected.retryAfterSeconds()).isBetween(1L, 60L);
                });
        assertThat(requestCount(footballProviderId)).isEqualTo(8);
    }

    @Test
    void sharesQuotaAcrossIndependentLimiterInstancesAndApplicationRestarts() {
        var firstInstance = limiter();
        var restartedInstance = limiter();
        for (int i = 0; i < 5; i++) firstInstance.acquire();
        for (int i = 0; i < 3; i++) restartedInstance.acquire();

        assertThatThrownBy(limiter()::acquire)
                .isInstanceOf(FootballDataError.class)
                .satisfies(error -> assertThat(((FootballDataError) error).kind())
                        .isEqualTo(FootballDataError.Kind.APPLICATION_RATE_LIMIT));
        assertThat(requestCount(footballProviderId)).isEqualTo(8);
    }

    @Test
    void concurrentInstancesCannotExceedGlobalAllowance() throws Exception {
        var first = limiter();
        var second = limiter();
        var ready = new CountDownLatch(16);
        var start = new CountDownLatch(1);
        var admitted = new AtomicInteger();
        var futures = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        try (var pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 16; i++) {
                var candidate = i % 2 == 0 ? first : second;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Test start timed out.");
                    try {
                        candidate.acquire();
                        admitted.incrementAndGet();
                    } catch (FootballDataError expected) {
                        if (expected.kind() != FootballDataError.Kind.APPLICATION_RATE_LIMIT) throw expected;
                    }
                    return null;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
            for (var future : futures) future.get(1, TimeUnit.SECONDS);
        }
        assertThat(admitted.get()).isEqualTo(8);
        assertThat(requestCount(footballProviderId)).isEqualTo(8);
    }

    @Test
    void reservationJustInsideWindowIsCounted() {
        assertBoundary(59_999, true);
    }

    @Test
    void reservationExactlyAtWindowBoundaryIsExcluded() {
        assertBoundary(60_000, false);
    }

    @Test
    void reservationJustOutsideWindowIsExcluded() {
        assertBoundary(60_001, false);
    }

    @Test
    void independentReservationCommitsAndReleasesAdvisoryLockBeforeHttpAndSurvivesOuterRollback() {
        var probeDataSource = new DriverManagerDataSource(
                Objects.requireNonNull(POSTGRES.getJdbcUrl()), Objects.requireNonNull(POSTGRES.getUsername()),
                Objects.requireNonNull(POSTGRES.getPassword()));
        var probeJdbc = new JdbcTemplate(probeDataSource);
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "test-token",
                limiter());
        server.expect(request -> {
            assertThat(probeJdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log "
                    + "WHERE provider_id = ? AND metadata @> '{\"rate_limit_reservation\":true}'::jsonb",
                    Integer.class, footballProviderId)).isEqualTo(1);
            assertThat(probeJdbc.queryForObject("SELECT pg_try_advisory_xact_lock(" + FootballDataRateLimiter.LOCK_KEY + ")",
                    Boolean.class)).isTrue();
        }).andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess("{}",
                org.springframework.http.MediaType.APPLICATION_JSON));

        transactions.execute(status -> {
            assertThat(client.getTeam(77)).isEqualTo("{}");
            status.setRollbackOnly();
            return null;
        });

        server.verify();
        assertThat(probeJdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log "
                + "WHERE provider_id = ? AND metadata @> '{\"rate_limit_reservation\":true}'::jsonb",
                Integer.class, footballProviderId)).isEqualTo(1);
    }

    @Test
    void reservationSqlFailureReturnsSanitized503WithoutHttpDispatch() {
        String role = "gate2_limiter_no_insert";
        cleanupRestrictedRole();
        try {
            jdbc.execute("CREATE ROLE " + role + " LOGIN PASSWORD 'test-only-password' BYPASSRLS");
            jdbc.execute("GRANT CONNECT ON DATABASE " + POSTGRES.getDatabaseName() + " TO " + role);
            jdbc.execute("GRANT USAGE ON SCHEMA integration, ops TO " + role);
            jdbc.execute("GRANT SELECT ON integration.providers TO " + role);
            jdbc.execute("GRANT SELECT, DELETE ON ops.provider_request_log TO " + role);
            var restrictedDataSource = new DriverManagerDataSource(
                    Objects.requireNonNull(POSTGRES.getJdbcUrl()), role, "test-only-password");
            var restrictedManager = new DataSourceTransactionManager(restrictedDataSource);
            var restrictedLimiter = new FootballDataRateLimiter(new JdbcTemplate(restrictedDataSource), restrictedManager);
            var builder = RestClient.builder();
            var server = MockRestServiceServer.bindTo(builder).build();
            var client = new FootballDataClient(builder.baseUrl("http://localhost/v4").build(), "test-token", restrictedLimiter);

            assertThatThrownBy(() -> client.getTeam(77))
                    .isInstanceOf(FootballDataError.class)
                    .satisfies(error -> {
                        var response = new FootballDataErrorHandler().handle((FootballDataError) error);
                        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                        var body = Objects.requireNonNull(response.getBody());
                        assertThat(body.get("error")).isEqualTo("LIMITER_UNAVAILABLE");
                        assertThat(body.get("message")).doesNotContain("permission", role, "test-only-password");
                    });
            server.verify();
        } finally {
            cleanupRestrictedRole();
        }
    }

    private void cleanupRestrictedRole() {
        Integer roleCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM pg_roles WHERE rolname = ?", Integer.class, "gate2_limiter_no_insert");
        if (roleCount != null && roleCount > 0) {
            jdbc.execute("DROP OWNED BY gate2_limiter_no_insert");
        }
        jdbc.execute("DROP ROLE IF EXISTS gate2_limiter_no_insert");
    }

    @Test
    void otherProviderReservationsDoNotConsumeFootballQuota() {
        UUID otherProvider = jdbc.queryForObject("INSERT INTO integration.providers (name, code) VALUES (?, ?) RETURNING id",
                UUID.class, "Unrelated", "UNRELATED");
        jdbc.update("INSERT INTO ops.provider_request_log (provider_id, request_path) "
                + "SELECT ?, '/unrelated' FROM generate_series(1, 20)", otherProvider);

        limiter().acquire();

        assertThat(requestCount(footballProviderId)).isEqualTo(1);
    }

    private FootballDataRateLimiter limiter() {
        return new FootballDataRateLimiter(jdbc, transactionManager);
    }

    private void assertBoundary(long ageMillis, boolean expectedRejected) {
        OffsetDateTime anchor = Objects.requireNonNull(
                jdbc.queryForObject("SELECT clock_timestamp()", OffsetDateTime.class));
        OffsetDateTime activeTime = anchor.minusSeconds(1);
        OffsetDateTime candidateTime = anchor.minusNanos(ageMillis * 1_000_000L);
        jdbc.update("INSERT INTO ops.provider_request_log "
                        + "(provider_id, request_path, request_started_at, metadata) "
                        + "SELECT ?, '/active-boundary-test', ?, '{\"rate_limit_reservation\":true}'::jsonb "
                        + "FROM generate_series(1, 7)",
                footballProviderId, activeTime);
        jdbc.update("INSERT INTO ops.provider_request_log "
                        + "(provider_id, request_path, request_started_at, metadata) "
                        + "VALUES (?, '/boundary-test', ?, '{\"rate_limit_reservation\":true}'::jsonb)",
                footballProviderId, candidateTime);

        Long retryAfter = transactions.execute(status -> {
            jdbc.execute("SELECT pg_advisory_xact_lock(" + FootballDataRateLimiter.LOCK_KEY + ")");
            return limiter().reserveAt(anchor);
        });

        if (expectedRejected) {
            assertThat(retryAfter).isBetween(1L, 60L);
        } else {
            assertThat(retryAfter).isNull();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log WHERE provider_id = ? "
                        + "AND request_started_at > ?::timestamptz - INTERVAL '60 seconds'", Integer.class,
                footballProviderId, anchor)).isEqualTo(8);
    }

    private int requestCount(UUID providerId) {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT COUNT(*) FROM ops.provider_request_log WHERE provider_id = ? "
                + "AND request_started_at > clock_timestamp() - INTERVAL '60 seconds'", Integer.class, providerId));
    }
}


``


### src/test/java/com/boxscore/backend/provider/footballdata/FootballDataErrorHandlerTest.java

``java

package com.boxscore.backend.provider.footballdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Objects;

import org.junit.jupiter.api.Test;

class FootballDataErrorHandlerTest {
    private final FootballDataErrorHandler handler = new FootballDataErrorHandler();

    @Test
    void applicationQuotaExhaustionMapsTo429WithRetryAfter() {
        var response = handler.handle(new FootballDataError(FootballDataError.Kind.APPLICATION_RATE_LIMIT,
                429, "quota exhausted", null, 17L));

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("17");
        assertThat(response.getBody()).containsEntry("error", "APPLICATION_RATE_LIMIT");
    }

    @Test
    void providerRateLimitRemainsDistinctAndMapsTo429() {
        var response = handler.handle(new FootballDataError(FootballDataError.Kind.RATE_LIMIT,
                429, "provider quota exhausted", null, 23L));

        assertThat(response.getStatusCode().value()).isEqualTo(429);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("23");
        assertThat(response.getBody()).containsEntry("error", "RATE_LIMIT");
    }

    @Test
    void sharedInfrastructureFailureMapsToSanitized503() {
        var response = handler.handle(new FootballDataError(FootballDataError.Kind.LIMITER_UNAVAILABLE,
                503, "capacity unavailable", new IllegalStateException("database internals")));

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        var body = Objects.requireNonNull(response.getBody(), "error response body");
        assertThat(body).containsEntry("error", "LIMITER_UNAVAILABLE");
        assertThat(body.get("message")).doesNotContain("database internals");
    }
}


``

