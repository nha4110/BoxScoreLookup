# Phase 7 — Gate 4 Readiness Assessment

## Gate status

- **Gate 2:** Incomplete. Controlled catalog bootstrap and 3 passing unit tests are implemented, but authorized current-season catalogue input and PostgreSQL/Testcontainers verification are outstanding (4 integration cases skipped in the final run).
- **Gate 3:** Passed local provider mock/parser/proxy contract verification. Authenticated provider behavior and entitlements remain unverified.

## Readiness for a first persistence slice

The current structures are sufficient to propose a narrow first vertical slice after Gate 2 receives its missing verification: provider/sport/competition/current-season registration and provider reference resolution already map to V4. Gate 3 provides typed provider transport/parsing and normalized match/team/standings records without changing the proxy response contract.

Remaining prerequisites include running the disposable V4 catalog integration tests, receiving verified current-season IDs/dates and account entitlement data, and confirming the runtime database role can access the needed V4 objects in a non-production environment. The Phase 6 ADR also identifies a separate standings snapshot grouping uniqueness DDL requirement; that is not part of the initial catalog slice and must remain separately reviewed.

## Recommended first Gate 4 slice

After explicit review, start with one competition's provider-backed current-season fixture list: resolve the approved competition, season, and two team IDs through existing references; persist the canonical event, participants, and `integration.event_refs` in one bounded transaction; test repeat delivery, conflict rejection, and provider-shaped read compatibility in disposable PostgreSQL. Do not add scheduling, leases, checkpoints, standings persistence, or broad historical import in that first slice.

**STOP: Gate 4 has not started. Await explicit review.**
