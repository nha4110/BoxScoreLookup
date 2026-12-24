# 12 â€” Verified V4 Schema Contract

## Verification result: blocked, schema unavailable

The repository contains no V4 SQL, Supabase migration, schema dump, generated database types, `supabase/` project directory, or database metadata snapshot. This audit did not connect to a database or run any query. Therefore the claim in the supplied Phase 2 brief that V4 has 41 tables in five schemas remains user-supplied context, not independently verified evidence.

No exact V4 table/column names, data types, nullability, defaults, primary/foreign/unique/check constraints, indexes, triggers, RLS policies, grants, role memberships, or gaps can be reported yet. Earlier docs 05â€“10 label the model and sync objects as proposals/conditional; they must not be treated as a verified schema contract.

## Read-only metadata collection

Run the following queries in Supabase SQL Editor or a read-only PostgreSQL session. They contain only `SELECT` statements against catalog views. They do not mutate schema or data. Use a role that can see the metadata. Do not paste credentials, connection strings, tokens, or real row data into the audit; share the metadata results with sensitive role names redacted if necessary. An object/table count from these results can verify or refute the stated 41-table count.

### 1. Schemas and base tables/views

```sql
SELECT table_schema, table_name, table_type
FROM information_schema.tables
WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
ORDER BY table_schema, table_name;
```

### 2. Columns, types, nullability, defaults and identity

```sql
SELECT table_schema, table_name, ordinal_position, column_name,
       data_type, udt_schema, udt_name, is_nullable,
       column_default, is_identity, identity_generation
FROM information_schema.columns
WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
ORDER BY table_schema, table_name, ordinal_position;
```

### 3. Primary, foreign, unique, check and exclusion constraints

```sql
SELECT ns.nspname AS schema_name,
       cls.relname AS table_name,
       con.conname AS constraint_name,
       CASE con.contype
         WHEN 'p' THEN 'PRIMARY KEY'
         WHEN 'f' THEN 'FOREIGN KEY'
         WHEN 'u' THEN 'UNIQUE'
         WHEN 'c' THEN 'CHECK'
         WHEN 'x' THEN 'EXCLUSION'
         ELSE con.contype::text
       END AS constraint_type,
       pg_get_constraintdef(con.oid, true) AS definition
FROM pg_constraint con
JOIN pg_class cls ON cls.oid = con.conrelid
JOIN pg_namespace ns ON ns.oid = cls.relnamespace
WHERE ns.nspname NOT IN ('pg_catalog', 'information_schema')
ORDER BY ns.nspname, cls.relname, con.conname;
```

### 4. Indexes

```sql
SELECT schemaname, tablename, indexname, indexdef
FROM pg_indexes
WHERE schemaname NOT IN ('pg_catalog', 'information_schema')
ORDER BY schemaname, tablename, indexname;
```

### 5. RLS enabled/forced state

```sql
SELECT n.nspname AS schema_name, c.relname AS table_name,
       c.relrowsecurity AS rls_enabled,
       c.relforcerowsecurity AS rls_forced,
       pg_get_userbyid(c.relowner) AS table_owner
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE c.relkind IN ('r', 'p')
  AND n.nspname NOT IN ('pg_catalog', 'information_schema')
ORDER BY n.nspname, c.relname;
```

### 6. RLS policies

```sql
SELECT schemaname, tablename, policyname, permissive,
       roles, cmd, qual, with_check
FROM pg_policies
WHERE schemaname NOT IN ('pg_catalog', 'information_schema')
ORDER BY schemaname, tablename, policyname;
```

### 7. Schema and table grants visible to the current metadata role

```sql
SELECT schema_name, grantee, privilege_type
FROM information_schema.schema_privileges
WHERE schema_name NOT IN ('pg_catalog', 'information_schema')
ORDER BY schema_name, grantee, privilege_type;
```

```sql
SELECT grantee, table_schema, table_name, privilege_type, is_grantable
FROM information_schema.role_table_grants
WHERE table_schema NOT IN ('pg_catalog', 'information_schema')
ORDER BY table_schema, table_name, grantee, privilege_type;
```

### 8. Sequences and sequence grants

```sql
SELECT sequence_schema, sequence_name, data_type,
       start_value, minimum_value, maximum_value, increment
FROM information_schema.sequences
WHERE sequence_schema NOT IN ('pg_catalog', 'information_schema')
ORDER BY sequence_schema, sequence_name;
```

```sql
SELECT grantee, object_schema, object_name, privilege_type, is_grantable
FROM information_schema.role_usage_grants
WHERE object_type = 'SEQUENCE'
  AND object_schema NOT IN ('pg_catalog', 'information_schema')
ORDER BY object_schema, object_name, grantee, privilege_type;
```

### 9. Non-internal triggers

```sql
SELECT n.nspname AS schema_name, c.relname AS table_name,
       t.tgname AS trigger_name,
       pg_get_triggerdef(t.oid, true) AS definition
FROM pg_trigger t
JOIN pg_class c ON c.oid = t.tgrelid
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE NOT t.tgisinternal
  AND n.nspname NOT IN ('pg_catalog', 'information_schema')
ORDER BY n.nspname, c.relname, t.tgname;
```

### 10. Functions/procedures in application schemas

```sql
SELECT n.nspname AS schema_name, p.proname AS routine_name,
       pg_get_function_identity_arguments(p.oid) AS arguments,
       pg_get_userbyid(p.proowner) AS owner,
       p.prosecdef AS security_definer,
       pg_get_functiondef(p.oid) AS definition
FROM pg_proc p
JOIN pg_namespace n ON n.oid = p.pronamespace
WHERE n.nspname NOT IN ('pg_catalog', 'information_schema')
ORDER BY n.nspname, p.proname;
```

Review function definitions before sharing; redact embedded operational identifiers if needed. Do not run a function to test it.

### 11. Role attributes (run only if authorized to view role metadata)

```sql
SELECT rolname, rolsuper, rolcreatedb, rolcreaterole,
       rolreplication, rolbypassrls, rolcanlogin
FROM pg_roles
WHERE rolname !~ '^pg_'
ORDER BY rolname;
```

Do not collect or disclose password hashes. This query does not select them.

## Contract review checklist after results arrive

Reconcile actual object count and schemas; map each requested frontend field to exact columns; confirm canonical provider ID uniqueness and upsert keys; inspect nullable/live-score semantics; confirm season/competition relationships; verify history/snapshot semantics; check foreign-key delete/update actions; validate indexes for UI filters and sync idempotency; inspect RLS, owners, grants, default privileges and bypass attributes together; inspect triggers/functions for hidden writes; and record schema version/migration source. Any unsupported requirement must remain a gap, not be silently added to the mapping.

## Required evidence before this document can be marked verified

Provide V4 migration/DDL files or the read-only query results above, plus the intended runtime role and data access path. Until then, the exact schema contract and readiness for schema-dependent implementation remain blocked.

