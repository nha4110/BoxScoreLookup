# 09 — Frontend Migration Plan

## Current state

The origin/main frontend is already partially migrated to Spring: homepage, standings, fixtures, match details and team pages use /api/football/** routes. Data loaders are server-side; interactive fixture cards/calendar components receive results as props. No current FOOTBALL_API_KEY frontend reference or direct Football-Data.org URL was found in main. The deployed Vercel revision is unknown.

## Required corrections before DB migration

1. Remove the legacy Fly hostname fallback from URL configuration and fail clearly when the intended Render BACKEND_URL is absent. The current fallback can route requests to the wrong backend.
2. Remove the hard-coded non-empty fallback for BACKEND_SECRET; require a Vercel server-side environment value and fail closed. The literal is not repeated here.
3. Confirm all affected code remains server-only. Keep secret-bearing fetch functions out of "use client" modules and pass only data/DTOs to client components.
4. Verify Vercel and Render deployment environment values separately; neither service automatically inherits the other’s values.
5. Confirm production’s actual branch/commit before relying on runtime behavior from this source snapshot.

## Database-backed transition

1. Implement read DTOs in Spring that match current shapes for standings, fixtures, teams and match details.
2. Add contract tests using fixtures and compare old provider-proxy output to DB-backed output for representative entities.
3. Add freshness metadata to DTO/UI only where stale data changes user decisions; preserve loading, empty and error states but distinguish no results from stale/unavailable data.
4. Switch route implementation inside Spring to Supabase reads behind the same URLs. Keep frontend URLs unchanged initially.
5. Validate query semantics: date range/exclusive bound, competition selection, local calendar day grouping, match status and optional score.
6. Verify team analytics input completeness before showing historical charts; do not label partial match history as full-season totals.
7. After parity and production monitoring, remove any remaining direct-provider path (none found in origin/main), then remove unnecessary Vercel provider credentials if configured.

## Caching and time

Current Next fetch cache settings remain in effect and may hide newly written database values until revalidation. Coordinate those TTLs with sync cadence and freshness metadata. The daily fixture selector uses browser-local date grouping while provider queries are date-scoped; preserve and test boundary cases around UTC midnight. Match detail explicitly renders UTC.

## Rollout and rollback

Use a feature flag or backend configuration switch only after DB-backed reads are tested. Compare counts/IDs and representative payloads in staging. Keep provider-proxy implementation available for temporary rollback during a controlled rollout, but do not let production silently mix stale DB results with live-provider fallback without explicit policy and provenance.
