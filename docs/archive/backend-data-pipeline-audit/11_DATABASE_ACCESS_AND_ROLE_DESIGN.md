# 11 — Database Access and Role Design

## Status and evidence boundary

This is a proposed target design, not a description of a live Supabase connection. The active `Backend` branch contains a Spring Boot web application with no PostgreSQL driver, JDBC starter, JPA dependency, datasource, Supabase client, or database repository. `BoxScoreApplication` excludes JDBC and JPA auto-configuration. No database role, credential, grant, or RLS policy is defined in tracked source. The V4 SQL/schema is not present, so grants below are principles only; exact object-level grants must wait for verified schema metadata.

The local untracked `package.json` and `package-lock.json` list `@supabase/ssr` and `@supabase/supabase-js`; `origin/main`'s tracked `package.json` does not. There are no Supabase imports or client initialization in source. Git history contains no commit for these local files, so their author, intent, and intended app are unknown. They are not evidence that the current Spring service has database connectivity.

## Recommended runtime access

Use PostgreSQL over JDBC from the Spring service, not Supabase's JavaScript client. For this service's explicit SQL, provider-key upserts, bounded transactions, and batch ingestion, start with Spring JDBC (`JdbcClient`/`NamedParameterJdbcTemplate`) plus the PostgreSQL JDBC driver. This avoids inventing ORM entity/aggregate boundaries before the schema and avoids placing privileged database access in the browser. `pom.xml` currently includes neither dependency, so this is future implementation work, not enabled configuration.

The backend is a long-lived Docker web service. Select the Supabase connection mode only after confirming Render's outbound IP family and Supabase plan/project settings: direct connection is suitable for persistent backends where the network supports it; the IPv4 shared session pooler is the documented alternative for IPv4-only backends. Do not assume Render can reach an IPv6-only direct endpoint. Use TLS and a bounded application connection pool, sized against Supabase connection limits and both web and worker instances. If using transaction pooling, verify JDBC prepared-statement and session-state behavior, disable server-side prepared statements where needed, and do not depend on session locks/state. The exact host, port, mode, SSL verification choice, pool size, and username must come from the Supabase Connect panel and Render network facts.

Spring JDBC is preferable to Supabase JS here because the backend is Java and PostgreSQL transaction/upsert behavior is central. Supabase JS has no current source use; do not add `NEXT_PUBLIC_SUPABASE_*` variables unless browser access is intentionally designed with RLS and separately approved.

## Suggested least-privilege role boundaries

After verifying table ownership, schemas, RLS, and intended API behavior:

1. **Migration owner/operator**: a tightly controlled human/CI migration identity, used only for schema changes. Never place a database-owner password in the public frontend or routine web runtime.
2. **Spring read role**: non-owner, no `BYPASSRLS`; `CONNECT` and schema `USAGE`; `SELECT` only on the verified catalog/event/analytics views or tables needed by API reads. Prefer read views where that provides a stable contract.
3. **Sync worker role**: separate non-owner role, no `BYPASSRLS`; narrowly granted `SELECT`/`INSERT`/`UPDATE` on the verified canonical and ops objects needed for synchronization, with sequence privileges only where required. No `DELETE`, `TRUNCATE`, DDL, or access to unrelated schemas by default.
4. **Avoid `postgres`/`service_role` for routine app access**. Supabase documents that `service_role` bypasses RLS. If operational requirements force a bypass identity, isolate it to a worker, protect it as a high-impact server-side secret, scope its use, and document why RLS is not the control for that path.

The separation between web reader and sync writer is a target recommendation. If one Render service/process must temporarily perform both, use separate DB credentials/pools or explicitly document the larger blast radius; never silently grant write privileges to the public read path.

## RLS and grants

For each actual table/view, inspect both SQL privileges and RLS state/policies. Grants decide which operations are possible; RLS policies decide which rows those operations may affect. A non-owner custom JDBC role normally needs explicit grants. A policy alone does not grant SQL privileges. Conversely, broad grants without suitable RLS can expose rows through Supabase APIs. Confirm whether the table owner/runtime role bypasses RLS and whether `FORCE ROW LEVEL SECURITY` is needed for owner behavior; do not assume RLS protects a `BYPASSRLS` role.

If Next.js communicates only with Spring and Spring connects over JDBC, browser requests do not need a Supabase key or direct database role. If a future browser path uses Supabase Data API, enable RLS on exposed tables and write policies for the end-user identity; never put a secret/service-role key in browser code. Audit views and `SECURITY DEFINER` functions separately because their execution behavior can differ from base-table RLS.

## Facts still required before approving credentials/grants

- Actual V4 DDL, tables, views, triggers, constraints and ownership.
- Current enabled RLS flags, policies, table/schema grants, default privileges and role attributes.
- Whether runtime access uses PostgreSQL JDBC or Supabase Data API, and which Vercel routes if any.
- Render outbound IPv4/IPv6 reachability and selected Supabase connection mode.
- Whether web and sync worker are separate services/processes and how many replicas/pools run.
- Exact read/write table sets and user/public data-access policy.

## References

- [Supabase: Connect to your database](https://supabase.com/docs/guides/database/connecting-to-postgres)
- [Supabase: Row Level Security](https://supabase.com/docs/guides/database/postgres/row-level-security)
- [Supabase: Postgres roles](https://supabase.com/docs/guides/database/postgres/roles)
- [Spring Framework: JDBC core classes](https://docs.spring.io/spring-framework/reference/data-access/jdbc/core.html)
