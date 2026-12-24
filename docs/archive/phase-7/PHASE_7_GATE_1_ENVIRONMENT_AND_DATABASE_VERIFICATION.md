# Phase 7 — Gate 1: Environment and Database Access Verification

## Scope and result

This is a repository and local-toolchain inspection. No application or deployment files were changed. No database connection, SQL execution, provider request, or deployment was performed. Existing modified and untracked work was preserved.

**Gate result: `GATE 1 COMPLETE — LOCAL VERIFICATION PASSED`**

The supplied local command results confirm the Java 21/Maven toolchain, Docker connectivity, compilation, verification, disposable PostgreSQL integration test, and API/worker profile startup tests. Java and Maven were made available in the current PowerShell session by setting session-level `JAVA_HOME` and `PATH`; this does not establish or claim that permanent Windows environment settings were repaired. Production Supabase and Football-Data.org were not contacted. Actual Supabase permissions and connection settings, Render service configuration, and production environment variables remain unverified external deployment prerequisites; they do not prevent recording completion of this local Gate 1 verification.

Status terms below apply to the evidence in this checkout and this local session. `VERIFIED` does not imply production access or deployment was tested.

## 1. Environment verification

| Check | Status | Evidence |
|---|---|---|
| Java | **VERIFIED** | Eclipse Temurin 21.0.13.1 was used. Java was made available in the current PowerShell session by setting session-level `JAVA_HOME` and `PATH`; permanent Windows environment settings were not verified or repaired. |
| Maven | **VERIFIED** | Maven 3.9.16 was used. It was made available in the current PowerShell session by setting session-level `PATH`; no claim is made about permanent Windows environment settings. |
| Spring Boot | **VERIFIED** | `pom.xml` inherits Spring Boot `3.5.7`. |
| PostgreSQL JDBC | **VERIFIED** | `spring-boot-starter-jdbc` and runtime `org.postgresql:postgresql` are declared. No JPA/Hibernate, Flyway, or Liquibase dependency is present. |
| Testcontainers | **VERIFIED** | Test dependencies include Testcontainers JUnit Jupiter and PostgreSQL. `DatabaseFoundationIntegrationTest` uses PostgreSQL `17-alpine`, and loads the root `schema_v4.sql` into the disposable container via `/docker-entrypoint-initdb.d/01-boxscore-v4.sql`. The integration class is annotated `@Testcontainers(disabledWithoutDocker = true)`. |
| Docker | **VERIFIED** | Docker Engine 28.2.2 and Docker Desktop 4.42.1 were available using context `desktop-linux`. Testcontainers connected to Docker successfully and started the disposable PostgreSQL 17 test container. |
| Environment file handling | **VERIFIED** | `.env` exists and is ignored by Git; its values were not displayed, copied, or recorded. `.env.example` contains placeholders. `.gitignore` ignores `.env` and `.env.*` while allowing `.env.example`. |
| Environment names | **VERIFIED** | Backend source/config references `PORT`, `BACKEND_SECRET`, `FOOTBALL_API_KEY`, `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD`. The local `.env` also contains `NEXT_PUBLIC_SUPABASE_URL` and `NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY`; no backend Java code reads those. Only names were inspected, not values. No `process.env` frontend source is available to verify their use. |
| Example configuration | **VERIFIED** | `.env.example` documents the backend secret, provider key, datasource settings, optional port and Hikari examples, and separate API/worker credential intent. Its datasource values are placeholders, not verified connection details. The `FOOTBALL_API_KEY` is optional for application startup but needed for current provider-backed API calls. |

## 2. Existing API and worker configuration

Both runtimes use the existing `BoxScoreApplication` entry point. `spring.profiles.default=api` makes API the default runtime. The API controllers, health controller, and `BackendSecretFilter` use the `api`/`default` profiles. The worker is selected explicitly with `SPRING_PROFILES_ACTIVE=worker`.

| Behavior | Status | Finding |
|---|---|---|
| API profile starts HTTP runtime | **VERIFIED** | `application.properties` leaves Spring’s web application type enabled; `server.port=${PORT:8080}`. API controllers and the secret filter are active in `api`/`default`. |
| Worker profile has no HTTP server | **VERIFIED** | `application-worker.properties` sets `spring.main.web-application-type=none`. Tests started the worker profile successfully and exercised the worker context assertion. |
| Worker scheduling | **VERIFIED** | `WorkerSchedulingConfiguration` enables scheduling only under `worker`, with a one-thread scheduler configured. There is currently no `@Scheduled` synchronization job or worker implementation, so enabling the infrastructure does not start synchronization. |
| API startup without provider key | **VERIFIED** | `FootballDataService` accepts an empty `FOOTBALL_API_KEY` at construction. Calls to its provider-backed methods fail with an `IllegalStateException` when the key is blank. Thus the process can start, but football API functionality and `/api/health`’s upstream checks cannot work without the key. |
| Worker startup without provider key | **VERIFIED** | No worker job currently invokes the provider, and the service does not reject a blank key at startup. A future provider-synchronizing worker will need the key before it can make provider requests. |
| Backend secret | **VERIFIED** | API `BackendSecretFilter` requires nonblank `BACKEND_SECRET` at startup and checks `X-Backend-Secret` for `/api/football/**`. The worker profile does not load this filter. |
| Database credentials per runtime | **VERIFIED** | Both profiles bind the same `SPRING_DATASOURCE_*` names. Each independent process can receive different URL, username, and password values from its own environment. The code does not select separate API/worker credential variable names. |
| Database required at startup | **VERIFIED** | `DatabaseStartupCheck` requires datasource URL, username, and password and opens a JDBC connection before startup completes for either profile. Missing/invalid settings prevent successful startup. |
| Shutdown behavior | **NOT VERIFIED** | No worker-specific shutdown hook, in-flight job cancellation, or lease release exists because no worker jobs exist yet. Spring closes the context normally; future worker shutdown/lease behavior remains implementation work. |

Health endpoints in current source:

- `GET /health` returns `UP` without checking the database or provider.
- `GET /ready` runs `SELECT 1` and reports database connectivity; it does not call the provider.
- `GET /api/health` calls multiple Football-Data.org-backed paths and is not a dependency-free liveness/readiness check. It is also not a suitable frequent provider-free health probe.

## 3. Database connection requirements and access assessment

### Connection configuration

The application requires these environment variables for **each** API or worker process:

- `SPRING_DATASOURCE_URL`: a JDBC PostgreSQL URL in the form `jdbc:postgresql://<host>:<port>/<database>?sslmode=require` with the TLS options required by the approved architecture and Supabase endpoint. The exact host, port, database, connection mode, and certificate-verification option must come from the authorized Supabase Connect settings; none are inferred here. The URL in `.env.example` is illustrative only.
- `SPRING_DATASOURCE_USERNAME`: that runtime’s PostgreSQL login.
- `SPRING_DATASOURCE_PASSWORD`: that runtime login’s password.

TLS is a target requirement, but the code does not independently enforce `sslmode=require`; SSL behavior comes from the configured JDBC URL/driver options. Confirm the Supabase-recommended TLS mode, certificate verification requirements, direct versus pooler endpoint, and Render network compatibility before configuring either service. Do not use an owner credential for routine API/worker access.

Current Hikari settings in `application.properties` are maximum pool size `4`, minimum idle `0`, connection timeout `5000 ms`, validation timeout `3000 ms`, idle timeout `600000 ms`, max lifetime `1800000 ms`, pool name `boxscore-db-pool`, and initialization fail timeout `-1`. The explicit startup runner then requires a working JDBC connection. The default maximum is per process: plan aggregate connections as `4 × API instances + 4 × worker instances`, then set lower per-service overrides if required by the actual database connection limit. Current `.env.example` comments show optional maximum/minimum Hikari overrides.

### Schema and operation assumptions

The root `schema_v4.sql` creates `catalog`, `events`, `analytics`, `integration`, and `ops` plus `public.database_schema_version`. `SportRepository` uses a schema-qualified read from `catalog.sports`. Startup and `/ready` only prove connection/`SELECT 1`; they do not prove schema `USAGE`, table grants, or RLS access.

The fixture enables RLS on application tables and defines no policies or grants. The intended target from the approved Phase 6 ADR is:

- **API:** separate, non-owner, non-`BYPASSRLS` reader; `CONNECT`, schema `USAGE`, and only required `SELECT` access on verified catalog/event/analytics tables or read views.
- **Worker:** separate, non-owner, non-`BYPASSRLS` writer; narrowly scoped `SELECT`/`INSERT`/`UPDATE` access to verified catalog/integration/event/operations objects, with sequence privileges only where required. No routine DDL, `DELETE`, or `TRUNCATE` grants by default.
- **Schema administrator:** separate provisioning identity used only for separately reviewed schema operations; never the application runtime identity.

Those are approved target boundaries, not current Supabase facts. The API and worker can be given different credentials through their separate service environments, but the repository does not prove which credentials either deployed process currently uses. No production connection or permission change was made.

**Current application use is narrower than the target:** both runtimes presently perform the startup JDBC connection check. The `/ready` endpoint and `DatabaseReadinessService` use `SELECT 1`. `SportRepository` contains one schema-qualified read of `catalog.sports`, but it is not yet wired to a football API endpoint. There is no current application worker write path. Do not grant hypothetical full worker permissions merely because the schema has `ops` tables; derive exact object grants when the approved sync repositories are implemented.

### Proposed read-only metadata verification SQL

The following is **proposed SQL only and was not executed**. Replace the two role-name placeholders with authorized role names after they are established; do not paste passwords. Run as an authorized metadata reader in the intended project. These queries inspect catalogs/views and do not change objects or application data.

```sql
-- 1. Role existence and security-relevant attributes
SELECT rolname, rolsuper, rolcreatedb, rolcreaterole, rolinherit,
       rolreplication, rolbypassrls, rolcanlogin
FROM pg_roles
WHERE rolname IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
ORDER BY rolname;

-- Role membership can contribute inherited/effective privileges
SELECT parent.rolname AS granted_role, member.rolname AS member_role,
       am.admin_option
FROM pg_auth_members am
JOIN pg_roles parent ON parent.oid = am.roleid
JOIN pg_roles member ON member.oid = am.member
WHERE parent.rolname IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
   OR member.rolname IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
ORDER BY member_role, granted_role;

-- Database CONNECT privilege
SELECT r.rolname, current_database() AS database_name,
       has_database_privilege(r.rolname, current_database(), 'CONNECT') AS can_connect
FROM pg_roles r
WHERE r.rolname IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
ORDER BY r.rolname;

-- 2. Schema privileges for each target role
SELECT r.rolname, n.nspname,
       has_schema_privilege(r.rolname, n.oid, 'USAGE') AS can_use_schema,
       has_schema_privilege(r.rolname, n.oid, 'CREATE') AS can_create_objects
FROM pg_roles r
CROSS JOIN pg_namespace n
WHERE r.rolname IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
  AND n.nspname IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY r.rolname, n.nspname;

-- 3. Effective table privileges on V4 application tables
SELECT r.rolname, n.nspname AS schema_name, c.relname AS table_name,
       has_table_privilege(r.rolname, c.oid, 'SELECT') AS can_select,
       has_table_privilege(r.rolname, c.oid, 'INSERT') AS can_insert,
       has_table_privilege(r.rolname, c.oid, 'UPDATE') AS can_update,
       has_table_privilege(r.rolname, c.oid, 'DELETE') AS can_delete,
       has_table_privilege(r.rolname, c.oid, 'TRUNCATE') AS can_truncate
FROM pg_roles r
CROSS JOIN pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE r.rolname IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
  AND c.relkind IN ('r', 'p', 'v', 'm', 'f')
  AND n.nspname IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY r.rolname, n.nspname, c.relname;

-- 4. Existing explicit table grants and sequence grants
SELECT grantee, table_schema, table_name, privilege_type, is_grantable
FROM information_schema.role_table_grants
WHERE grantee IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
  AND table_schema IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY grantee, table_schema, table_name, privilege_type;

SELECT grantee, object_schema, object_name, privilege_type, is_grantable
FROM information_schema.role_usage_grants
WHERE grantee IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
  AND object_schema IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY grantee, object_schema, object_name, privilege_type;

-- Effective sequence privileges (covers USAGE, SELECT, and UPDATE separately)
SELECT r.rolname, n.nspname AS schema_name, c.relname AS sequence_name,
       has_sequence_privilege(r.rolname, c.oid, 'USAGE') AS can_use,
       has_sequence_privilege(r.rolname, c.oid, 'SELECT') AS can_select,
       has_sequence_privilege(r.rolname, c.oid, 'UPDATE') AS can_update
FROM pg_roles r
CROSS JOIN pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE r.rolname IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
  AND c.relkind = 'S'
  AND n.nspname IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY r.rolname, n.nspname, c.relname;

-- Function/procedure EXECUTE grants
SELECT grantee, routine_schema, routine_name, privilege_type, is_grantable
FROM information_schema.routine_privileges
WHERE grantee IN ('APP_API_ROLE', 'APP_WORKER_ROLE')
  AND routine_schema IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY grantee, routine_schema, routine_name, privilege_type;

-- 5. RLS state and policies (policy predicates are metadata, not application rows)
SELECT n.nspname AS schema_name, c.relname AS table_name,
       pg_get_userbyid(c.relowner) AS object_owner,
       c.relrowsecurity AS rls_enabled, c.relforcerowsecurity AS rls_forced
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE c.relkind IN ('r', 'p')
  AND n.nspname IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY n.nspname, c.relname;

SELECT schemaname, tablename, policyname, permissive, roles, cmd, qual, with_check
FROM pg_policies
WHERE schemaname IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY schemaname, tablename, policyname;

-- 6. Default privileges that could affect future objects
SELECT d.defaclrole::regrole AS object_creator,
       n.nspname AS schema_name, d.defaclobjtype,
       d.defaclacl
FROM pg_default_acl d
LEFT JOIN pg_namespace n ON n.oid = d.defaclnamespace
WHERE n.oid IS NULL
   OR n.nspname IN ('public', 'catalog', 'events', 'analytics', 'integration', 'ops')
ORDER BY n.nspname, object_creator, d.defaclobjtype;
```

Then, without exposing values, connect to the approved **staging** environment separately as each actual runtime login and check `SELECT current_user, session_user;`, schema usage, and the intended application read. A successful connection or `SELECT 1` is insufficient. Verify required worker write operations in a disposable/staging V4 database with rollback and reviewed side effects; do not probe write permissions by attempting DML against production. Catalog grants and policies alone do not prove all RLS policy outcomes for representative rows.

## 4. Deployment assumptions and unknowns

| Item | Status | Finding |
|---|---|---|
| Docker image | **VERIFIED** | Multi-stage build uses `maven:3.9-eclipse-temurin-21-alpine`, packages the jar, and runs it as an unprivileged `spring` user on Temurin 21 JRE. |
| Container port | **VERIFIED** | Dockerfile declares `EXPOSE 10000`; Spring binds `${PORT:8080}`. `EXPOSE` does not set the listening port. If `PORT` is absent, Spring listens on 8080, so the image metadata and default listener differ. |
| Render API service | **NOT VERIFIED** | No Render service manifest/dashboard evidence is in the repository. Verify service command, assigned `PORT`, health path (`/health` or `/ready` according to required semantics), instance count, environment variables, and aggregate DB pool size in Render. Do not treat `fly.toml` as Render configuration. |
| Render worker service | **NOT VERIFIED** | No Render worker service configuration is present. Target assumption from Phase 6 is a separate persistent worker service using the same image, `SPRING_PROFILES_ACTIVE=worker`, separate least-privilege datasource credentials, and provider key when synchronization is implemented. The worker has no HTTP server; supervise process health and future job heartbeat/freshness externally. |
| Fly configuration | **VERIFIED** | `fly.toml` describes a Fly service with internal port 8080 and auto-stop settings. It is not evidence of current Render settings. |
| API environment | **VERIFIED** | Required now: `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD`, `BACKEND_SECRET`. `PORT` is normally platform-supplied/optional locally. `FOOTBALL_API_KEY` is needed for existing provider routes and `/api/health`, but not startup. |
| Worker environment | **VERIFIED** | Required now: the three `SPRING_DATASOURCE_*` settings. Set `SPRING_PROFILES_ACTIVE=worker`. `BACKEND_SECRET` is not used by worker. `FOOTBALL_API_KEY` is not required for today’s empty worker runtime, but will be required for provider synchronization. Worker port is irrelevant with web type `none`. |
| Vercel/database values | **NOT VERIFIED** | No Vercel deployment configuration is in this checkout. Vercel credentials are independent of Render settings. Never place datasource credentials or provider key in browser-visible `NEXT_PUBLIC_*` variables. |
| Runtime DB identities and limits | **NOT VERIFIED** | Actual service credentials, selected Supabase direct/pooler endpoint, Render egress family, database connection limit, and configured service/instance counts are not available here. |

## 5. Local test readiness and results

| Command/check | Result |
|---|---|
| `mvn compile` | **PASSED.** Actual result: `BUILD SUCCESS`. |
| `mvn verify` | **PASSED.** Actual result: `BUILD SUCCESS`; 15 tests run, 0 failures, 0 errors, 0 skipped. |
| Testcontainers availability | **PASSED.** Testcontainers connected to Docker and started the disposable PostgreSQL 17 test container successfully. |
| API and worker profile startup | **PASSED.** Tests started both profiles successfully. |
| Production/provider isolation in this verification | **VERIFIED.** Production Supabase and Football-Data.org were not contacted. Do not infer production credentials or configuration from test logs. |

The requested local verification is complete. The Java and Maven availability changes applied to the current PowerShell session only. Do not use production credentials for local test execution.

## 6. Existing documentation and contradictions

The Phase 6 ADR is the approved architecture authority and reflects JDBC, V4, separate API/worker credentials, and the future worker. The Phase 1–6 audit folder contains earlier documents written before the Phase 1 database foundation was implemented. In particular, early database/access/schema documents state that JDBC, the PostgreSQL driver, datasource configuration, and V4 SQL are absent. Those statements are historical and conflict with the current `pom.xml`, application configuration, test fixture, and root `schema_v4.sql`; do not use them as current environment evidence. Later Phase 1 verification material and Phase 6 ADR should take precedence for settled design. The older docs remain useful as design history, not as proof of current runtime configuration.

## 7. External verification outstanding for deployment readiness

These checks establish that the deployed services can connect safely and operate with their intended privileges. They are external deployment prerequisites and remain outstanding, but they are not required to record the successful local Gate 1 verification above. Complete them before relying on or approving a production deployment/runtime configuration.

1. Obtain the actual Supabase connection settings from the authorized Connect panel: endpoint/mode, port/database, TLS options, and network compatibility with Render. Do not put credentials in this report.
2. Verify actual API and worker roles, ownership, role attributes (especially superuser/`BYPASSRLS`), schema/table/sequence grants, default privileges, RLS enabled/forced state, policies, and connection configuration using authorized metadata access.
3. Verify effective least-privilege reads using the API login and required writes using the worker login in staging/disposable V4. Check that neither runtime can perform DDL or unintended destructive operations.
4. Confirm Render’s actual API/worker service configuration: commands, profile settings, assigned API `PORT`, health checks, instance count, and aggregate pool allocation.
5. Verify production environment variable names and presence/configuration in the authorized deployment console without recording or inferring secret values in this report or from test logs. Keep API and worker database credentials separate.

## 8. Risks and blockers

- **PASSED:** Local compilation, verification, Docker/Testcontainers connectivity, disposable PostgreSQL 17 startup, and API/worker profile startup tests all succeeded with the supplied results.
- **NOT VERIFIED:** No evidence establishes which credentials are configured in Render, which database roles the deployed API/worker use, or whether grants/RLS permit the intended queries and writes.
- **NOT VERIFIED:** The illustrative JDBC URL in `.env.example` does not establish the actual Supabase endpoint or TLS mode. The application accepts its URL from the environment and does not enforce SSL independently.
- **NOT VERIFIED:** Render port/service/health-check/instance settings are absent. Docker `EXPOSE 10000` and Spring’s default port `8080` differ unless the platform-provided `PORT` aligns them.
- **NOT VERIFIED:** There is no custom worker shutdown/lease logic, but there are also no synchronization jobs yet; worker lifecycle implementation is future approved scope.
- The V4 fixture’s RLS configuration is not a substitute for actual policies/grants or verification under actual runtime roles.
- Older Phase 1–6 audit notes contain stale pre-implementation claims. Use the current source and approved ADR for present configuration.

## 9. Gate 1 completion assessment

Local Gate 1 verification is complete. External Supabase roles, grants, RLS policies and connection configuration; actual Render API/worker service configuration; and production environment variable verification remain outstanding deployment prerequisites. Local test success does not establish production connectivity, permissions, credentials, or service configuration. No architecture decision is reopened, and no Gate 2 work has started.

**`GATE 1 COMPLETE — LOCAL VERIFICATION PASSED; EXTERNAL DEPLOYMENT PREREQUISITES OUTSTANDING`**
