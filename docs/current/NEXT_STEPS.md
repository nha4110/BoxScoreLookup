# Next Steps

## Completed

- Schema v4 implementation (`schema_v4.sql`).
- Online schema reconciliation on Supabase (`hjtpukoshoykqcjrsvgz`).
- Canonical provider (`FOOTBALL_DATA_ORG`), sport (`Football`), and 5 competition/reference records (`BL1`, `FL1`, `PD`, `PL`, `SA`) reconciled in a single transaction.
- Read-only production preflight (`PASS`, `readOnlyEnforced=true`, `blockers=[]`, `inconclusive=[]`).
- Gate 2 acceptance test suite (`119` run, `0` failed, `0` errors, `0` skipped) and `DatabasePreflightIntegrationTest` (`23` run, `0` failed).
- Read-only online database content audit.
- Documentation consolidation into `docs/current/`, `docs/guides/`, and `docs/archive/`.

## Outstanding (Requires Explicit Approval)

1. **Verify recoverable Supabase backup/snapshot** before the first business-data write.
2. **Design and approve canonical season seeding** (`catalog.seasons` + `integration.season_refs`) for the target competition (e.g., `PL`).
3. **Design and approve canonical team/entity reference seeding** (`catalog.sport_entities` + `catalog.teams` + `integration.entity_refs`).
4. **Verify seeded season/team records** with read-only preflight.
5. **Obtain approval for a bounded provider dry-run** (commits 1 `ops.provider_request_log` reservation; consumes Football-Data.org quota).
6. **Review dry-run results** (expected inserts/updates/unchanged/skips).
7. **Obtain separate approval for the first actual fixture import.**
8. **Verify the first imported batch** and expand scope carefully afterward.
