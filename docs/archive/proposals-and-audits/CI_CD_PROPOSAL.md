# BoxScoreLookup CI/CD Proposal

## Current state

- Maven project with Spring Boot parent `3.5.7` and Java `21` in `pom.xml`.
- Test dependency `spring-boot-starter-test` exists, but no tracked tests exist.
- No tracked GitHub Actions workflow and no Maven wrapper.
- Dockerfile builds with Maven and `-DskipTests`.
- Fly.io configuration exists in `fly.toml`; no deployment automation is present.
- Tests should use mocked HTTP/provider responses; ordinary CI must not need `FOOTBALL_API_KEY`, `BACKEND_SECRET`, or Fly credentials.

## Minimum CI pipeline

Create a pull-request and default-branch workflow with these jobs/steps:

1. Trigger on pull requests and pushes to the protected default branch.
2. Check out the repository.
3. Set up Temurin Java 21 and cache Maven dependencies.
4. Use Maven Wrapper if added; otherwise install a pinned/controlled Maven version.
5. Run `mvn -B verify` (which compiles and runs unit/integration tests).
6. Publish the Spring Boot jar as a build artifact on successful default-branch builds.
7. Optionally build the Docker image as a non-publishing validation step after the port discrepancy is resolved.

The CI gate is useful only after tests are added. It should fail when tests fail and should not contain provider credentials. Merge protection is configured in GitHub branch protection/rulesets, outside workflow YAML.

## Quality and dependency checks

Start with the deterministic Maven build and tests. A lightweight dependency vulnerability scan is a reasonable next addition after the pipeline is stable. Treat automated findings as input to dependency updates rather than automatically failing on every low-confidence warning. Static analysis can follow if the team chooses a tool and ruleset; no quality tool currently appears in `pom.xml`.

Container scanning and signed image provenance are optional for this small service and should be selected only if the deployment threat model or operational requirements call for them.

## CD design

Do not combine PR CI with automatic production deployment. If CD is added later:

- Deploy only from a protected release/default-branch event, never arbitrary pull requests.
- Use a separate staging/production environment and scoped credentials stored in GitHub Environments or Fly secrets.
- Require environment approval for production if the owner wants a human release gate.
- Verify deployment health after release and retain a documented rollback/redeploy path.
- Do not print secrets in workflow output; avoid passing credentials as command-line arguments where they can be logged.
- Decide whether Fly deploy builds remotely from source or deploys an already-built image, then keep artifact provenance consistent.

## Recommended order

1. Add offline tests and verify `mvn verify` locally.
2. Add the PR CI workflow with Java 21 and Maven cache.
3. Enable branch protection requiring that workflow.
4. Add optional dependency scanning and container build validation.
5. Establish staging, environment secrets, health verification, and rollback procedure.
6. Add separately gated CD only after the above are proven.

No workflow file is created as part of this audit.
