# 15 — Security and Deployment Design

## Observed source versus proposed target

The active branch contains a Dockerized Spring Boot backend, `fly.toml`, and no Render Blueprint, Render Cron definition, database connection, or migration. The user identifies Render and Vercel as deployment targets, but live dashboard settings and deployed commits are not available here. `origin/main` is used as frontend source evidence; its deployed Vercel revision is unknown.

Current backend request flow has a shared `BACKEND_SECRET` filter on `/api/football/**`, and `FOOTBALL_API_KEY` goes from Spring to Football-Data.org as `X-Auth-Token`. For the proposed database target, use a separate least-privileged DB connection for the server/worker. Never expose provider tokens, PostgreSQL connection strings, or Supabase secret/service-role keys to browser JavaScript or `NEXT_PUBLIC_*` variables.

The earlier frontend audit found server-side request loaders in `origin/main` that attach `X-Backend-Secret`, but use a hard-coded non-empty fallback if `BACKEND_SECRET` is absent. This is a fail-open configuration hazard and makes safe rotation/configuration ambiguous. It is server module code by source inspection, not evidence that the secret is currently bundled into browser code. Confirm the deployed Vercel revision and correct configuration in a separately authorized code change before relying on this trust boundary. The source also uses a legacy Fly hostname fallback when `BACKEND_URL` is absent; that can misroute calls if Vercel omits the intended Render URL.

## Environment ownership

### Render Spring web service

Configure in Render's Environment settings (exact deployment dashboard state remains unverified):

- `FOOTBALL_API_KEY`: current source expects this for the upstream `X-Auth-Token` header. Use the value for the actual provider implemented by source; user context and code disagree on API-Football vs Football-Data.org.
- `BACKEND_SECRET`: required by the current backend filter for `/api/football/**`; coordinate the same credential with Vercel server-side callers while the shared-secret design remains.
- `PORT`: platform assigned port. Spring uses `${PORT:8080}`. Let Render supply `PORT`; do not set a conflicting fixed port without verifying service networking.
- Future DB URL/credentials: not currently referenced by source; introduce only with approved code and role design. Keep a restricted web reader credential separate from a sync writer credential when services are separated.

Do not treat `football.api-url` as an environment variable: the property is a fixed value in `application.properties` and the service currently hard-codes the same URL. `Dockerfile` declares `EXPOSE 10000`, but Spring listens on Render `PORT` or 8080. `EXPOSE` does not set Spring's listening port; verify that Render's configured internal port follows the assigned port. `fly.toml` uses internal port 8080 and pertains to Fly, not proof of Render configuration.

### Vercel Next.js service

The `origin/main` server loaders use:

- `BACKEND_URL`: server-side destination for Spring; set to the Render service base URL in each applicable Vercel environment (Production/Preview/Development as appropriate). Current source has a legacy Fly fallback, so omission may target the wrong host.
- `BACKEND_SECRET`: server-side only, to send `X-Backend-Secret` to Spring. It must match Render, but source currently includes a literal fallback; resolve in source before claiming fail-closed behavior.

No `NEXT_PUBLIC_*` variable or frontend `FOOTBALL_API_KEY` use was found in `origin/main`. The provider key belongs only in Render backend. Do not set it in Vercel. Environment values in Render are not automatically available to Vercel and vice versa; configure each product independently. No Supabase JS source consumer exists, so no Supabase URL/key should be added based only on the untracked packages.

## Database transport and authorization

Use backend-to-PostgreSQL JDBC over TLS; keep the connection string/password in the relevant Render service only. Select direct versus shared session pooler according to Supabase plan and Render network IP support, using Supabase's actual Connect details. Cap Hikari pool sizes across all service replicas/worker instances. Transaction pool mode has session-state and prepared-statement constraints and should not be selected without driver configuration review. A DB connection is not protected by browser-facing `BACKEND_SECRET`; database role grants/RLS and network/credential controls are separate defenses.

Use distinct non-owner DB roles for read API and ingestion, least privilege, no `BYPASSRLS` by default, and reviewed RLS/grants. Reserve schema-owner credentials for controlled migrations. Do not put privileged credentials in frontend build variables or logs. Rotate credentials via deployment secret management with coordinated rollout, avoiding secret values in source/docs/issues.

## Logging and network behavior

Log safe request IDs, provider route templates, status, duration, retries and job scope; never log authorization headers, API key values, database URLs/passwords, raw secret-bearing URLs or complete config dumps. Restrict database role network access where the platform supports it. Define timeouts, connection validation, pool exhaustion behavior and graceful shutdown before adding persistence; none is currently evidenced for a database.

## Deployment facts still requiring dashboard confirmation

- Render web service Dockerfile/branch/commit, assigned `PORT`, health check, environment names, secret values present (presence only), instance count and deployment mode.
- Vercel Production/Preview commit and separate environment-variable names/scope; do not expose values during verification.
- Supabase plan, connection endpoint/mode, TLS settings, allowed network access, roles, RLS and connection limits.
- Provider in actual account and relevant entitlement/usage limit.
- Whether any existing frontend build/deployment consumes the new untracked package files.

## References

- [Supabase: Connect to your database](https://supabase.com/docs/guides/database/connecting-to-postgres)
- [Supabase: Row Level Security](https://supabase.com/docs/guides/database/postgres/row-level-security)
- [Render Cron Jobs](https://render.com/docs/cronjobs)
