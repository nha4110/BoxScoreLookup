# Deployment and Environment

## Architecture

- **Frontend:** Next.js deployed on Vercel (`PROPOSED` / existing frontend setup; backend ingestion does not run on Vercel).
- **Backend:** Spring Boot 3.5.7 on Render (`api` default profile; `worker` and `preflight` profiles are isolated).
- **Database:** Supabase PostgreSQL 17.12 (`hjtpukoshoykqcjrsvgz`, schema v4).

## Environment Variable Names

Never commit or print values. Supply via process environment / secret manager.

| Variable | Scope | Purpose |
| :--- | :--- | :--- |
| `SPRING_DATASOURCE_URL` | Backend secret | PostgreSQL JDBC connection URL |
| `SPRING_DATASOURCE_USERNAME` | Backend secret | PostgreSQL username |
| `SPRING_DATASOURCE_PASSWORD` | Backend secret | PostgreSQL password |
| `FOOTBALL_API_KEY` | Backend secret | Football-Data.org `X-Auth-Token` |
| `BACKEND_SECRET` | Backend secret | Shared secret for backend API protection |
| `NEXT_PUBLIC_SUPABASE_URL` | Frontend public | Supabase project URL |
| `NEXT_PUBLIC_SUPABASE_PUBLISHABLE_KEY` | Frontend public | Supabase publishable key |

## Local Development & Docker

- Spring Boot / Maven do **not** auto-load `.env`; export variables into the process environment before launching Maven.
- `application.properties` uses `spring.sql.init.mode=never` and `spring.datasource.hikari.initialization-fail-timeout=-1`.
- Integration tests use disposable local `postgres:17-alpine` containers via Testcontainers (Docker Desktop `28.2.2` verified outside restricted sandboxes).
- Never point tests at production Supabase.
