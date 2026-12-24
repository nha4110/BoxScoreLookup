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
