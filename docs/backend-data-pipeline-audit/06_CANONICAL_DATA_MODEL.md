# 06 — Canonical Data Model Proposal

This is a logical model proposal, not a verified description of V4. Exact V4 compatibility is unknown until its SQL is reviewed. Keep the first implementation limited to data actually needed and accessible.

## Canonical identity principles

1. Internal canonical IDs are stable application IDs. Provider numeric IDs/codes belong in provider-resource mappings, unique by provider + resource type + external ID.
2. Multiple provider references may map to one canonical entity. Never match by name alone; names are candidate evidence, not an automatic merge rule.
3. Competition-season identity is scoped: season belongs to a competition; provider season ID and starting-year key are not universally interchangeable.
4. Match identity is provider-mapped; canonical match relates season/competition and home/away teams. Event IDs are scoped to match/provider where required.
5. Preserve source provenance (provider, external ID, provider lastUpdated, local observed_at) so corrections can be explained.

## Normalization rules

- Competition/season: upsert by trusted provider mapping; canonicalize area/type and season start/end. Unmatched competition remains unresolved and blocks dependent FK writes rather than creating guessed identities.
- Team/person/venue: resolve exact provider mapping first. Candidate matching may use normalized name plus area/known IDs, but ambiguous matches go to review/quality issue. Do not overwrite canonical names blindly; retain source-specific names or versioned metadata.
- Match: key by provider mapping; update mutable kickoff, status, scores and metadata only when response parses and mapping is stable. Keep change history for corrected completed results if audit/history is a requirement.
- Participants: resolve both sides to canonical team records; require distinct home/away roles. Unresolved sides leave match import partial rather than creating fake teams.
- Scores: nullable by match status; keep half-time/full-time/regular-time/penalty shootout distinct. Zero is a valid score, never treat as absent.
- Events/metrics: only normalize fields confirmed available under plan. Map provider enum to canonical enum while preserving original provider value for unknown/new values. Metric definition should include unit, period and home/away/team/person subject.
- Times: parse offset-bearing provider timestamps to UTC instants; keep source timestamp and local observation time separately. Date filters must respect provider's exclusive dateTo semantics.
- Missing/null/empty: preserve distinction between absent field, explicit null, empty collection and failed fetch. A legitimate upcoming match null score is not a quality error.

## Deterministic persistence outcomes

| Outcome | Rule |
|---|---|
| Insert | No provider mapping exists; required parent identities resolved; payload validates. |
| Update | Provider mapping resolves to same canonical row; provider version/timestamp or controlled comparison indicates changed fields. Record provenance and changed-field evidence. |
| Skip | No relevant change, unsupported optional fields, or already-processed identical page. Record run counts. |
| Duplicate | Unique conflict on provider/resource/external ID; resolve to existing mapping, never create second canonical row automatically. |
| Unmatched | Unknown/ambiguous external ID; persist a quality issue and defer dependent records. |
| Invalid | Reject invalid mandatory values or relationships, log issue with safe resource identifiers, continue only if item-level isolation is safe. |
| Delete/unavailable | Do not hard-delete on absence from a filtered/paginated response. Mark source-unavailable only with explicit provider semantics or reconciliation proof. |

## Multi-provider and multi-sport boundary

Provider adapters should translate external response variants into canonical command objects. Canonical sport/competition/team/match concepts can be shared; sport-specific periods, scoring, participants and statistics need typed extensions or sport-specific tables. Do not add a generic JSON-only model that makes core queries untyped. A second provider requires explicit identity linking and provenance, not separate duplicate canonical tables.

## V4 compatibility remains unknown

The stated schemas suggest catalog/events/analytics/integration/ops responsibilities, but table/column definitions and constraints are absent. This proposal must be checked against the actual V4 SQL before selecting migrations or deciding which parts already exist.
