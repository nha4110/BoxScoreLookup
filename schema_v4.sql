
-- ============================================================
-- BOXSCORELOOKUP DATABASE
-- VERSION 4
--
-- MULTI-SPORT + ANALYTICS + PROVIDER INTEGRATION
-- + DATA INTEGRITY + BACKGROUND SYNC + COVERAGE
--
-- INSTALLATION: FRESH DATABASE
--
-- REQUIREMENTS:
-- 1. Run the V3 database wiper first.
-- 2. Confirm catalog, events, analytics, integration and ops
--    do not exist.
-- 3. Run this entire script in Supabase SQL Editor.
--
-- IMPORTANT:
-- - Creates database structure only.
-- - Does not insert sports, competitions or providers.
-- - Does not insert sample matches or teams.
-- - Enables RLS on every application table.
-- - Creates no public/client-facing RLS policies.
-- - Does not configure API credentials.
-- - Does not start a synchronization worker.
-- ============================================================


BEGIN;


-- ============================================================
-- 1. SCHEMAS
-- ============================================================

CREATE SCHEMA catalog;
CREATE SCHEMA events;
CREATE SCHEMA analytics;
CREATE SCHEMA integration;
CREATE SCHEMA ops;


-- ============================================================
-- 2. CATALOG: SPORTS
-- ============================================================

CREATE TABLE catalog.sports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    name TEXT NOT NULL UNIQUE,
    slug TEXT NOT NULL UNIQUE,
    description TEXT,

    is_active BOOLEAN NOT NULL DEFAULT TRUE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);


-- ============================================================
-- 3. CATALOG: COMPETITIONS
-- ============================================================

CREATE TABLE catalog.competitions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL
        REFERENCES catalog.sports(id),

    name TEXT NOT NULL,
    short_name TEXT,
    code TEXT,

    competition_type TEXT,

    country_code CHAR(2),
    country_name TEXT,

    logo_url TEXT,

    is_active BOOLEAN NOT NULL DEFAULT TRUE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    UNIQUE (id, sport_id),
    UNIQUE (sport_id, name)
);


-- ============================================================
-- 4. CATALOG: SEASONS
-- ============================================================

CREATE TABLE catalog.seasons (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL,
    competition_id UUID NOT NULL,

    name TEXT NOT NULL,

    start_date DATE,
    end_date DATE,

    is_current BOOLEAN NOT NULL DEFAULT FALSE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (competition_id, sport_id)
        REFERENCES catalog.competitions(id, sport_id),

    UNIQUE (id, sport_id, competition_id),
    UNIQUE (competition_id, name),

    CHECK (
        start_date IS NULL
        OR end_date IS NULL
        OR start_date <= end_date
    )
);


-- ============================================================
-- 5. CATALOG: COMPETITION STAGES
-- ============================================================

CREATE TABLE catalog.competition_stages (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL,
    competition_id UUID NOT NULL,
    season_id UUID NOT NULL,

    name TEXT NOT NULL,
    stage_type TEXT,

    sequence_number INTEGER,
    group_name TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        season_id,
        sport_id,
        competition_id
    )
    REFERENCES catalog.seasons(
        id,
        sport_id,
        competition_id
    ),

    UNIQUE (id, sport_id),
    UNIQUE (
        id,
        sport_id,
        competition_id,
        season_id
    ),

    UNIQUE (season_id, name),

    CHECK (
        sequence_number IS NULL
        OR sequence_number >= 0
    )
);


-- ============================================================
-- 6. CATALOG: COMMON SPORT ENTITIES
-- ============================================================

CREATE TABLE catalog.sport_entities (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL
        REFERENCES catalog.sports(id),

    entity_type TEXT NOT NULL,

    display_name TEXT NOT NULL,
    short_name TEXT,

    country_code CHAR(2),
    country_name TEXT,

    image_url TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    UNIQUE (id, sport_id),
    UNIQUE (id, sport_id, entity_type),

    CHECK (
        entity_type IN (
            'TEAM',
            'ATHLETE',
            'PAIR',
            'OTHER'
        )
    )
);


-- ============================================================
-- 7. CATALOG: TEAMS
-- ============================================================

CREATE TABLE catalog.teams (
    entity_id UUID PRIMARY KEY,

    sport_id UUID NOT NULL,

    entity_type TEXT NOT NULL DEFAULT 'TEAM',

    founded_year INTEGER,

    venue_id UUID,

    website TEXT,
    club_colors TEXT,
    abbreviation TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (entity_type = 'TEAM'),

    FOREIGN KEY (
        entity_id,
        sport_id,
        entity_type
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id,
        entity_type
    ),

    UNIQUE (entity_id, sport_id)
);


-- ============================================================
-- 8. CATALOG: ATHLETES
-- ============================================================

CREATE TABLE catalog.athletes (
    entity_id UUID PRIMARY KEY,

    sport_id UUID NOT NULL,

    entity_type TEXT NOT NULL DEFAULT 'ATHLETE',

    date_of_birth DATE,

    height_cm NUMERIC(6,2),
    weight_kg NUMERIC(6,2),

    position TEXT,
    dominant_side TEXT,

    nationality_code CHAR(2),
    nationality_name TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (entity_type = 'ATHLETE'),

    CHECK (
        height_cm IS NULL OR height_cm > 0
    ),

    CHECK (
        weight_kg IS NULL OR weight_kg > 0
    ),

    FOREIGN KEY (
        entity_id,
        sport_id,
        entity_type
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id,
        entity_type
    ),

    UNIQUE (entity_id, sport_id)
);


-- ============================================================
-- 9. CATALOG: VENUES
-- ============================================================

CREATE TABLE catalog.venues (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    name TEXT NOT NULL,

    city TEXT,

    country_code CHAR(2),
    country_name TEXT,

    address TEXT,

    latitude NUMERIC(10,7),
    longitude NUMERIC(10,7),

    capacity INTEGER,

    surface_type TEXT,
    timezone TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (
        capacity IS NULL OR capacity >= 0
    ),

    CHECK (
        latitude IS NULL
        OR latitude BETWEEN -90 AND 90
    ),

    CHECK (
        longitude IS NULL
        OR longitude BETWEEN -180 AND 180
    )
);


ALTER TABLE catalog.teams
ADD CONSTRAINT fk_teams_venue
FOREIGN KEY (venue_id)
REFERENCES catalog.venues(id);


-- ============================================================
-- 10. CATALOG: TEAM MEMBERSHIPS
-- ============================================================

CREATE TABLE catalog.team_memberships (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL,

    athlete_id UUID NOT NULL,
    athlete_type TEXT NOT NULL DEFAULT 'ATHLETE',

    team_id UUID NOT NULL,
    team_type TEXT NOT NULL DEFAULT 'TEAM',

    start_date DATE,
    end_date DATE,

    shirt_number TEXT,
    role TEXT,

    membership_status TEXT NOT NULL DEFAULT 'UNKNOWN',

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (athlete_type = 'ATHLETE'),
    CHECK (team_type = 'TEAM'),

    FOREIGN KEY (
        athlete_id,
        sport_id,
        athlete_type
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id,
        entity_type
    ),

    FOREIGN KEY (
        team_id,
        sport_id,
        team_type
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id,
        entity_type
    ),

    CHECK (
        start_date IS NULL
        OR end_date IS NULL
        OR start_date <= end_date
    )
);


-- ============================================================
-- 11. CATALOG: ENTITY ALIASES
-- ============================================================

CREATE TABLE catalog.entity_aliases (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    entity_id UUID NOT NULL
        REFERENCES catalog.sport_entities(id),

    alias TEXT NOT NULL,

    language_code TEXT,
    alias_type TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    UNIQUE (entity_id, alias)
);


-- ============================================================
-- 12. EVENTS: SPORT EVENTS
-- ============================================================

CREATE TABLE events.sport_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL
        REFERENCES catalog.sports(id),

    competition_id UUID,
    season_id UUID,
    stage_id UUID,

    venue_id UUID
        REFERENCES catalog.venues(id),

    name TEXT,

    event_type TEXT NOT NULL DEFAULT 'MATCH',

    round_name TEXT,
    matchday INTEGER,

    scheduled_at TIMESTAMPTZ,
    started_at TIMESTAMPTZ,
    ended_at TIMESTAMPTZ,

    status TEXT NOT NULL DEFAULT 'SCHEDULED',
    status_detail TEXT,

    attendance INTEGER,
    neutral_venue BOOLEAN,

    last_updated_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        competition_id,
        sport_id
    )
    REFERENCES catalog.competitions(
        id,
        sport_id
    ),

    FOREIGN KEY (
        season_id,
        sport_id,
        competition_id
    )
    REFERENCES catalog.seasons(
        id,
        sport_id,
        competition_id
    ),

    FOREIGN KEY (
        stage_id,
        sport_id,
        competition_id,
        season_id
    )
    REFERENCES catalog.competition_stages(
        id,
        sport_id,
        competition_id,
        season_id
    ),

    UNIQUE (id, sport_id),

    CHECK (
        season_id IS NULL
        OR competition_id IS NOT NULL
    ),

    CHECK (
        stage_id IS NULL
        OR (
            competition_id IS NOT NULL
            AND season_id IS NOT NULL
        )
    ),

    CHECK (
        status IN (
            'SCHEDULED',
            'LIVE',
            'PAUSED',
            'FINISHED',
            'POSTPONED',
            'CANCELLED',
            'SUSPENDED',
            'ABANDONED',
            'UNKNOWN'
        )
    ),

    CHECK (
        attendance IS NULL OR attendance >= 0
    ),

    CHECK (
        matchday IS NULL OR matchday >= 0
    ),

    CHECK (
        started_at IS NULL
        OR scheduled_at IS NULL
        OR started_at >= scheduled_at - INTERVAL '1 day'
    ),

    CHECK (
        ended_at IS NULL
        OR started_at IS NULL
        OR ended_at >= started_at
    )
);


-- ============================================================
-- 13. EVENTS: PARTICIPANTS
-- ============================================================

CREATE TABLE events.event_participants (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    event_id UUID NOT NULL,
    sport_id UUID NOT NULL,

    entity_id UUID NOT NULL,
    entity_type TEXT NOT NULL,

    participant_role TEXT NOT NULL DEFAULT 'COMPETITOR',

    participant_order INTEGER,

    is_home BOOLEAN,

    result TEXT,

    final_score NUMERIC(12,3),

    is_winner BOOLEAN,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        event_id,
        sport_id
    )
    REFERENCES events.sport_events(
        id,
        sport_id
    ),

    FOREIGN KEY (
        entity_id,
        sport_id,
        entity_type
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id,
        entity_type
    ),

    UNIQUE (event_id, entity_id),

    UNIQUE (
        id,
        event_id,
        sport_id
    ),

    UNIQUE (
        id,
        event_id,
        sport_id,
        entity_type
    ),

    CHECK (
        participant_order IS NULL
        OR participant_order >= 0
    )
);


-- ============================================================
-- 14. EVENTS: PERIOD SCORES
-- ============================================================

CREATE TABLE events.event_period_scores (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    event_id UUID NOT NULL,
    sport_id UUID NOT NULL,

    participant_id UUID NOT NULL,

    period_number INTEGER NOT NULL,
    period_type TEXT NOT NULL,

    period_name TEXT,

    score NUMERIC(12,3),

    is_final BOOLEAN NOT NULL DEFAULT FALSE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        event_id,
        sport_id
    )
    REFERENCES events.sport_events(
        id,
        sport_id
    ),

    FOREIGN KEY (
        participant_id,
        event_id,
        sport_id
    )
    REFERENCES events.event_participants(
        id,
        event_id,
        sport_id
    ),

    UNIQUE (
        participant_id,
        period_number,
        period_type
    ),

    CHECK (period_number >= 0)
);


-- ============================================================
-- 15. EVENTS: OFFICIALS
-- ============================================================

CREATE TABLE events.event_officials (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    event_id UUID NOT NULL
        REFERENCES events.sport_events(id),

    official_name TEXT NOT NULL,
    official_role TEXT,

    country_code CHAR(2),

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);


-- ============================================================
-- 16. EVENTS: LINEUPS
-- ============================================================

CREATE TABLE events.event_lineups (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    event_id UUID NOT NULL,
    sport_id UUID NOT NULL,

    team_participant_id UUID NOT NULL,

    team_participant_type TEXT NOT NULL DEFAULT 'TEAM',

    formation TEXT,

    lineup_type TEXT NOT NULL DEFAULT 'STARTING',

    coach_name TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (
        team_participant_type = 'TEAM'
    ),

    FOREIGN KEY (
        team_participant_id,
        event_id,
        sport_id,
        team_participant_type
    )
    REFERENCES events.event_participants(
        id,
        event_id,
        sport_id,
        entity_type
    ),

    UNIQUE (
        event_id,
        team_participant_id,
        lineup_type
    ),

    UNIQUE (
        id,
        sport_id
    )
);


-- ============================================================
-- 17. EVENTS: LINEUP MEMBERS
-- ============================================================

CREATE TABLE events.event_lineup_members (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    lineup_id UUID NOT NULL,

    sport_id UUID NOT NULL,

    athlete_id UUID NOT NULL,

    shirt_number TEXT,
    position TEXT,

    lineup_status TEXT NOT NULL DEFAULT 'STARTER',

    entered_at_period INTEGER,
    left_at_period INTEGER,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        lineup_id,
        sport_id
    )
    REFERENCES events.event_lineups(
        id,
        sport_id
    ),

    FOREIGN KEY (
        athlete_id,
        sport_id
    )
    REFERENCES catalog.athletes(
        entity_id,
        sport_id
    ),

    UNIQUE (
        lineup_id,
        athlete_id
    ),

    CHECK (
        entered_at_period IS NULL
        OR entered_at_period >= 0
    ),

    CHECK (
        left_at_period IS NULL
        OR left_at_period >= 0
    )
);


-- ============================================================
-- 18. EVENTS: INCIDENTS
-- ============================================================

CREATE TABLE events.event_incidents (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    event_id UUID NOT NULL,
    sport_id UUID NOT NULL,

    incident_type TEXT NOT NULL,
    incident_subtype TEXT,

    period_number INTEGER,

    elapsed_seconds INTEGER,
    elapsed_display TEXT,

    team_entity_id UUID,
    actor_entity_id UUID,
    related_entity_id UUID,

    description TEXT,

    detail JSONB,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        event_id,
        sport_id
    )
    REFERENCES events.sport_events(
        id,
        sport_id
    ),

    FOREIGN KEY (
        team_entity_id,
        sport_id
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id
    ),

    FOREIGN KEY (
        actor_entity_id,
        sport_id
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id
    ),

    FOREIGN KEY (
        related_entity_id,
        sport_id
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id
    ),

    CHECK (
        period_number IS NULL
        OR period_number >= 0
    ),

    CHECK (
        elapsed_seconds IS NULL
        OR elapsed_seconds >= 0
    )
);


-- ============================================================
-- 19. EVENTS: EVENT METRIC DEFINITIONS
-- ============================================================

CREATE TABLE events.event_metric_definitions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL
        REFERENCES catalog.sports(id),

    metric_code TEXT NOT NULL,
    metric_name TEXT NOT NULL,

    description TEXT,

    value_type TEXT NOT NULL DEFAULT 'NUMBER',

    unit TEXT,
    category TEXT,

    higher_is_better BOOLEAN,

    is_active BOOLEAN NOT NULL DEFAULT TRUE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    UNIQUE (sport_id, metric_code),

    UNIQUE (id, sport_id),

    CHECK (
        value_type IN (
            'NUMBER',
            'TEXT',
            'BOOLEAN'
        )
    )
);


-- ============================================================
-- 20. EVENTS: EVENT METRICS
-- ============================================================

CREATE TABLE events.event_metrics (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    event_id UUID NOT NULL,
    sport_id UUID NOT NULL,

    participant_id UUID,

    metric_definition_id UUID NOT NULL,

    period_number INTEGER,

    numeric_value NUMERIC(18,4),
    text_value TEXT,
    boolean_value BOOLEAN,

    recorded_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        event_id,
        sport_id
    )
    REFERENCES events.sport_events(
        id,
        sport_id
    ),

    FOREIGN KEY (
        participant_id,
        event_id,
        sport_id
    )
    REFERENCES events.event_participants(
        id,
        event_id,
        sport_id
    ),

    FOREIGN KEY (
        metric_definition_id,
        sport_id
    )
    REFERENCES events.event_metric_definitions(
        id,
        sport_id
    ),

    CHECK (
        num_nonnulls(
            numeric_value,
            text_value,
            boolean_value
        ) = 1
    ),

    CHECK (
        period_number IS NULL
        OR period_number >= 0
    )
);


-- ============================================================
-- 21. EVENTS: EVENT STATUS HISTORY
-- ============================================================

CREATE TABLE events.event_status_history (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    event_id UUID NOT NULL
        REFERENCES events.sport_events(id),

    previous_status TEXT,
    new_status TEXT NOT NULL,

    changed_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    source TEXT,

    detail JSONB
);


-- ============================================================
-- 22. EVENTS: STANDINGS SNAPSHOTS
-- ============================================================

CREATE TABLE events.standings_snapshots (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL,

    competition_id UUID NOT NULL,
    season_id UUID NOT NULL,

    provider_id UUID,

    snapshot_date TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    stage_name TEXT,
    group_name TEXT,
    table_type TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        competition_id,
        sport_id
    )
    REFERENCES catalog.competitions(
        id,
        sport_id
    ),

    FOREIGN KEY (
        season_id,
        sport_id,
        competition_id
    )
    REFERENCES catalog.seasons(
        id,
        sport_id,
        competition_id
    ),

    UNIQUE (
        id,
        sport_id
    )
);


-- ============================================================
-- 23. EVENTS: STANDING ENTRIES
-- ============================================================

CREATE TABLE events.standing_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    snapshot_id UUID NOT NULL,
    sport_id UUID NOT NULL,

    entity_id UUID NOT NULL,

    position INTEGER,

    played INTEGER,
    won INTEGER,
    drawn INTEGER,
    lost INTEGER,

    points NUMERIC(12,3),

    score_for NUMERIC(12,3),
    score_against NUMERIC(12,3),
    score_difference NUMERIC(12,3),

    form TEXT,
    status TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        snapshot_id,
        sport_id
    )
    REFERENCES events.standings_snapshots(
        id,
        sport_id
    ),

    FOREIGN KEY (
        entity_id,
        sport_id
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id
    ),

    UNIQUE (
        snapshot_id,
        entity_id
    ),

    CHECK (position IS NULL OR position > 0),

    CHECK (played IS NULL OR played >= 0),
    CHECK (won IS NULL OR won >= 0),
    CHECK (drawn IS NULL OR drawn >= 0),
    CHECK (lost IS NULL OR lost >= 0)
);


-- ============================================================
-- 24. EVENTS: STANDING METRICS
-- ============================================================

CREATE TABLE events.standing_metrics (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    standing_entry_id UUID NOT NULL
        REFERENCES events.standing_entries(id),

    metric_code TEXT NOT NULL,

    numeric_value NUMERIC(18,4),
    text_value TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (
        num_nonnulls(
            numeric_value,
            text_value
        ) = 1
    ),

    UNIQUE (
        standing_entry_id,
        metric_code
    )
);


-- ============================================================
-- 25. ANALYTICS: METRIC DEFINITIONS
-- ============================================================

CREATE TABLE analytics.metric_definitions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL
        REFERENCES catalog.sports(id),

    metric_code TEXT NOT NULL,
    metric_name TEXT NOT NULL,

    description TEXT,

    entity_scope TEXT NOT NULL,

    value_type TEXT NOT NULL DEFAULT 'NUMBER',

    unit TEXT,
    category TEXT,

    higher_is_better BOOLEAN,

    is_active BOOLEAN NOT NULL DEFAULT TRUE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    UNIQUE (sport_id, metric_code),

    UNIQUE (id, sport_id),

    CHECK (
        entity_scope IN (
            'TEAM',
            'ATHLETE',
            'PAIR',
            'OTHER'
        )
    ),

    CHECK (
        value_type IN (
            'NUMBER',
            'TEXT',
            'BOOLEAN'
        )
    )
);


-- ============================================================
-- 26. ANALYTICS: SEASON STAT SNAPSHOTS
-- ============================================================

CREATE TABLE analytics.season_stat_snapshots (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sport_id UUID NOT NULL,

    competition_id UUID,
    season_id UUID,

    snapshot_date TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    snapshot_type TEXT NOT NULL DEFAULT 'SEASON',

    source_description TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        competition_id,
        sport_id
    )
    REFERENCES catalog.competitions(
        id,
        sport_id
    ),

    FOREIGN KEY (
        season_id,
        sport_id,
        competition_id
    )
    REFERENCES catalog.seasons(
        id,
        sport_id,
        competition_id
    ),

    UNIQUE (
        id,
        sport_id
    ),

    CHECK (
        season_id IS NULL
        OR competition_id IS NOT NULL
    )
);


-- ============================================================
-- 27. ANALYTICS: SEASON STAT ENTRIES
-- ============================================================

CREATE TABLE analytics.season_stat_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    snapshot_id UUID NOT NULL,
    sport_id UUID NOT NULL,

    entity_id UUID NOT NULL,

    rank_position INTEGER,

    appearances INTEGER,

    minutes_played NUMERIC(12,2),

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (
        snapshot_id,
        sport_id
    )
    REFERENCES analytics.season_stat_snapshots(
        id,
        sport_id
    ),

    FOREIGN KEY (
        entity_id,
        sport_id
    )
    REFERENCES catalog.sport_entities(
        id,
        sport_id
    ),

    UNIQUE (
        snapshot_id,
        entity_id
    ),

    UNIQUE (
        id,
        sport_id
    ),

    CHECK (
        rank_position IS NULL
        OR rank_position > 0
    ),

    CHECK (
        appearances IS NULL
        OR appearances >= 0
    ),

    CHECK (
        minutes_played IS NULL
        OR minutes_played >= 0
    )
);


-- ============================================================
-- 28. ANALYTICS: SEASON STAT VALUES
-- ============================================================

CREATE TABLE analytics.season_stat_values (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    entry_id UUID NOT NULL,

    metric_definition_id UUID NOT NULL,

    numeric_value NUMERIC(18,4),
    text_value TEXT,
    boolean_value BOOLEAN,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    FOREIGN KEY (entry_id)
        REFERENCES analytics.season_stat_entries(id),

    FOREIGN KEY (metric_definition_id)
        REFERENCES analytics.metric_definitions(id),

    CHECK (
        num_nonnulls(
            numeric_value,
            text_value,
            boolean_value
        ) = 1
    ),

    UNIQUE (
        entry_id,
        metric_definition_id
    )
);


-- ============================================================
-- 29. INTEGRATION: PROVIDERS
-- ============================================================

CREATE TABLE integration.providers (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    name TEXT NOT NULL UNIQUE,
    code TEXT NOT NULL UNIQUE,

    base_url TEXT,
    description TEXT,

    is_active BOOLEAN NOT NULL DEFAULT TRUE,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);


-- ============================================================
-- 30. INTEGRATION: COMPETITION REFERENCES
-- ============================================================

CREATE TABLE integration.competition_refs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    competition_id UUID NOT NULL
        REFERENCES catalog.competitions(id),

    external_id TEXT NOT NULL,
    external_code TEXT,

    raw_data JSONB,

    last_synced_at TIMESTAMPTZ,

    UNIQUE (
        provider_id,
        external_id
    ),

    UNIQUE (
        provider_id,
        competition_id
    )
);


-- ============================================================
-- 31. INTEGRATION: SEASON REFERENCES
-- ============================================================

CREATE TABLE integration.season_refs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    season_id UUID NOT NULL
        REFERENCES catalog.seasons(id),

    external_id TEXT NOT NULL,

    raw_data JSONB,

    last_synced_at TIMESTAMPTZ,

    UNIQUE (
        provider_id,
        external_id
    ),

    UNIQUE (
        provider_id,
        season_id
    )
);


-- ============================================================
-- 32. INTEGRATION: ENTITY REFERENCES
-- ============================================================

CREATE TABLE integration.entity_refs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    entity_id UUID NOT NULL
        REFERENCES catalog.sport_entities(id),

    external_id TEXT NOT NULL,

    external_name TEXT,

    raw_data JSONB,

    last_synced_at TIMESTAMPTZ,

    UNIQUE (
        provider_id,
        external_id
    ),

    UNIQUE (
        provider_id,
        entity_id
    )
);


-- ============================================================
-- 33. INTEGRATION: EVENT REFERENCES
-- ============================================================

CREATE TABLE integration.event_refs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    event_id UUID NOT NULL
        REFERENCES events.sport_events(id),

    external_id TEXT NOT NULL,

    external_status TEXT,

    raw_data JSONB,

    last_synced_at TIMESTAMPTZ,

    UNIQUE (
        provider_id,
        external_id
    ),

    UNIQUE (
        provider_id,
        event_id
    )
);


-- ============================================================
-- 34. INTEGRATION: VENUE REFERENCES
-- ============================================================

CREATE TABLE integration.venue_refs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    venue_id UUID NOT NULL
        REFERENCES catalog.venues(id),

    external_id TEXT NOT NULL,

    raw_data JSONB,

    last_synced_at TIMESTAMPTZ,

    UNIQUE (
        provider_id,
        external_id
    ),

    UNIQUE (
        provider_id,
        venue_id
    )
);


-- ============================================================
-- 35. INTEGRATION: METRIC REFERENCES
-- ============================================================

-- Maps an external metric to either:
-- 1. An event metric definition.
-- 2. An analytics metric definition.
--
-- Exactly one target must be populated.

CREATE TABLE integration.metric_refs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    event_metric_definition_id UUID
        REFERENCES events.event_metric_definitions(id),

    analytics_metric_definition_id UUID
        REFERENCES analytics.metric_definitions(id),

    external_code TEXT NOT NULL,

    external_name TEXT,

    raw_data JSONB,

    last_synced_at TIMESTAMPTZ,

    CHECK (
        num_nonnulls(
            event_metric_definition_id,
            analytics_metric_definition_id
        ) = 1
    ),

    UNIQUE (
        provider_id,
        external_code
    )
);

CREATE UNIQUE INDEX uq_metric_ref_event_provider_v4
ON integration.metric_refs(
    provider_id,
    event_metric_definition_id
)
WHERE event_metric_definition_id IS NOT NULL;

CREATE UNIQUE INDEX uq_metric_ref_analytics_provider_v4
ON integration.metric_refs(
    provider_id,
    analytics_metric_definition_id
)
WHERE analytics_metric_definition_id IS NOT NULL;


-- ============================================================
-- 36. OPS: SYNC RUNS
-- ============================================================

CREATE TABLE ops.sync_runs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID
        REFERENCES integration.providers(id),

    job_type TEXT NOT NULL,

    resource_type TEXT,

    sport_id UUID
        REFERENCES catalog.sports(id),

    status TEXT NOT NULL DEFAULT 'PENDING',

    scope JSONB NOT NULL DEFAULT '{}'::JSONB,

    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,

    records_fetched INTEGER NOT NULL DEFAULT 0,
    records_inserted INTEGER NOT NULL DEFAULT 0,
    records_updated INTEGER NOT NULL DEFAULT 0,
    records_skipped INTEGER NOT NULL DEFAULT 0,
    records_failed INTEGER NOT NULL DEFAULT 0,

    records_validated INTEGER NOT NULL DEFAULT 0,
    records_rejected INTEGER NOT NULL DEFAULT 0,

    pages_completed INTEGER NOT NULL DEFAULT 0,

    request_count INTEGER NOT NULL DEFAULT 0,

    quota_remaining INTEGER,
    quota_reset_at TIMESTAMPTZ,

    worker_id TEXT,

    error_message TEXT,

    metadata JSONB,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (
        status IN (
            'PENDING',
            'RUNNING',
            'COMPLETED',
            'PARTIAL',
            'FAILED',
            'CANCELLED'
        )
    ),

    CHECK (
        records_fetched >= 0
        AND records_inserted >= 0
        AND records_updated >= 0
        AND records_skipped >= 0
        AND records_failed >= 0
        AND records_validated >= 0
        AND records_rejected >= 0
        AND pages_completed >= 0
        AND request_count >= 0
    )
);


-- ============================================================
-- 37. OPS: SYNC RUN ITEMS
-- ============================================================

CREATE TABLE ops.sync_run_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    sync_run_id UUID NOT NULL
        REFERENCES ops.sync_runs(id)
        ON DELETE CASCADE,

    resource_type TEXT NOT NULL,

    resource_external_id TEXT,

    scope JSONB NOT NULL DEFAULT '{}'::JSONB,

    status TEXT NOT NULL DEFAULT 'PENDING',

    attempt_count INTEGER NOT NULL DEFAULT 0,

    cursor_value JSONB,

    pages_completed INTEGER NOT NULL DEFAULT 0,

    records_expected INTEGER,

    records_fetched INTEGER NOT NULL DEFAULT 0,
    records_validated INTEGER NOT NULL DEFAULT 0,
    records_persisted INTEGER NOT NULL DEFAULT 0,
    records_rejected INTEGER NOT NULL DEFAULT 0,

    next_attempt_at TIMESTAMPTZ,

    error_code TEXT,
    error_message TEXT,

    started_at TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,

    metadata JSONB,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (
        status IN (
            'PENDING',
            'RUNNING',
            'COMPLETED',
            'FAILED',
            'SKIPPED'
        )
    ),

    CHECK (
        attempt_count >= 0
        AND pages_completed >= 0
        AND records_fetched >= 0
        AND records_validated >= 0
        AND records_persisted >= 0
        AND records_rejected >= 0
        AND (
            records_expected IS NULL
            OR records_expected >= 0
        )
    )
);


-- ============================================================
-- 38. OPS: SYNC JOBS
-- ============================================================

CREATE TABLE ops.sync_jobs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID
        REFERENCES integration.providers(id),

    sport_id UUID
        REFERENCES catalog.sports(id),

    job_name TEXT NOT NULL,

    job_type TEXT NOT NULL,
    resource_type TEXT NOT NULL,

    schedule_expression TEXT,

    is_enabled BOOLEAN NOT NULL DEFAULT TRUE,

    priority INTEGER NOT NULL DEFAULT 5,

    max_attempts INTEGER NOT NULL DEFAULT 3,

    next_run_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ,

    last_run_at TIMESTAMPTZ,
    last_success_at TIMESTAMPTZ,

    consecutive_failures INTEGER NOT NULL DEFAULT 0,

    locked_by TEXT,
    locked_until TIMESTAMPTZ,
    heartbeat_at TIMESTAMPTZ,

    last_error_code TEXT,
    last_error_message TEXT,

    configuration JSONB NOT NULL DEFAULT '{}'::JSONB,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (priority >= 0),

    CHECK (max_attempts > 0),

    CHECK (consecutive_failures >= 0),

    CHECK (
        (locked_by IS NULL AND locked_until IS NULL)
        OR
        (locked_by IS NOT NULL AND locked_until IS NOT NULL)
    )
);


-- ============================================================
-- 39. OPS: SYNC CHECKPOINTS
-- ============================================================

CREATE TABLE ops.sync_checkpoints (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    job_id UUID NOT NULL
        REFERENCES ops.sync_jobs(id)
        ON DELETE CASCADE,

    scope_key TEXT NOT NULL DEFAULT 'global',

    checkpoint_key TEXT NOT NULL,

    checkpoint_value JSONB,

    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    UNIQUE (
        job_id,
        scope_key,
        checkpoint_key
    )
);


-- ============================================================
-- 40. OPS: SYNC COVERAGE
-- ============================================================

-- Tracks completeness of synchronized resources and scopes.
-- A successful run does not automatically mean full coverage.

CREATE TABLE ops.sync_coverage (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    sport_id UUID
        REFERENCES catalog.sports(id),

    competition_id UUID
        REFERENCES catalog.competitions(id),

    season_id UUID
        REFERENCES catalog.seasons(id),

    resource_type TEXT NOT NULL,

    scope_key TEXT NOT NULL,

    date_from DATE,
    date_to DATE,

    coverage_status TEXT NOT NULL DEFAULT 'UNKNOWN',

    expected_count INTEGER,

    fetched_count INTEGER NOT NULL DEFAULT 0,
    persisted_count INTEGER NOT NULL DEFAULT 0,
    rejected_count INTEGER NOT NULL DEFAULT 0,

    last_attempted_at TIMESTAMPTZ,
    last_complete_at TIMESTAMPTZ,

    last_sync_run_id UUID
        REFERENCES ops.sync_runs(id),

    metadata JSONB NOT NULL DEFAULT '{}'::JSONB,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    UNIQUE (
        provider_id,
        resource_type,
        scope_key
    ),

    CHECK (
        coverage_status IN (
            'UNKNOWN',
            'PENDING',
            'IN_PROGRESS',
            'COMPLETE',
            'PARTIAL',
            'FAILED',
            'STALE'
        )
    ),

    CHECK (
        date_from IS NULL
        OR date_to IS NULL
        OR date_from <= date_to
    ),

    CHECK (
        expected_count IS NULL
        OR expected_count >= 0
    ),

    CHECK (
        fetched_count >= 0
        AND persisted_count >= 0
        AND rejected_count >= 0
    ),

    CHECK (
        season_id IS NULL
        OR competition_id IS NOT NULL
    )
);


-- ============================================================
-- 41. OPS: DATA QUALITY ISSUES
-- ============================================================

CREATE TABLE ops.data_quality_issues (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID
        REFERENCES integration.providers(id),

    sync_run_id UUID
        REFERENCES ops.sync_runs(id),

    resource_type TEXT NOT NULL,

    resource_external_id TEXT,

    canonical_table TEXT,
    canonical_record_id UUID,

    issue_type TEXT NOT NULL,

    severity TEXT NOT NULL DEFAULT 'WARNING',

    field_name TEXT,

    observed_value JSONB,

    expected_condition TEXT,

    status TEXT NOT NULL DEFAULT 'OPEN',

    first_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    last_seen_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    resolved_at TIMESTAMPTZ,

    occurrence_count INTEGER NOT NULL DEFAULT 1,

    metadata JSONB NOT NULL DEFAULT '{}'::JSONB,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (
        severity IN (
            'INFO',
            'WARNING',
            'ERROR',
            'CRITICAL'
        )
    ),

    CHECK (
        status IN (
            'OPEN',
            'INVESTIGATING',
            'RESOLVED',
            'IGNORED'
        )
    ),

    CHECK (occurrence_count > 0)
);


-- ============================================================
-- 42. OPS: PROVIDER REQUEST LOG
-- ============================================================

-- Records provider request metadata and quota information.
-- NEVER store API keys, authorization headers or secrets.

CREATE TABLE ops.provider_request_log (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    provider_id UUID NOT NULL
        REFERENCES integration.providers(id),

    sync_run_id UUID
        REFERENCES ops.sync_runs(id),

    sync_run_item_id UUID
        REFERENCES ops.sync_run_items(id),

    worker_id TEXT,

    resource_type TEXT,

    request_method TEXT NOT NULL DEFAULT 'GET',

    request_path TEXT NOT NULL,

    request_started_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    response_received_at TIMESTAMPTZ,

    response_status INTEGER,

    response_time_ms INTEGER,

    requests_available INTEGER,

    request_counter_reset_at TIMESTAMPTZ,

    retry_after_seconds INTEGER,

    was_successful BOOLEAN,

    error_code TEXT,
    error_message TEXT,

    metadata JSONB NOT NULL DEFAULT '{}'::JSONB,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CHECK (
        response_time_ms IS NULL
        OR response_time_ms >= 0
    ),

    CHECK (
        requests_available IS NULL
        OR requests_available >= 0
    ),

    CHECK (
        retry_after_seconds IS NULL
        OR retry_after_seconds >= 0
    )
);


-- ============================================================
-- 43. METRIC VALUE VALIDATION FUNCTIONS
-- ============================================================

CREATE OR REPLACE FUNCTION events.validate_event_metric_value()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    expected_type TEXT;
BEGIN

    SELECT value_type
    INTO expected_type
    FROM events.event_metric_definitions
    WHERE id = NEW.metric_definition_id
      AND sport_id = NEW.sport_id;

    IF expected_type IS NULL THEN
        RAISE EXCEPTION
            'Event metric definition not found for this sport';
    END IF;

    IF expected_type = 'NUMBER'
       AND NEW.numeric_value IS NULL THEN
        RAISE EXCEPTION
            'NUMBER metric requires numeric_value';
    END IF;

    IF expected_type = 'TEXT'
       AND NEW.text_value IS NULL THEN
        RAISE EXCEPTION
            'TEXT metric requires text_value';
    END IF;

    IF expected_type = 'BOOLEAN'
       AND NEW.boolean_value IS NULL THEN
        RAISE EXCEPTION
            'BOOLEAN metric requires boolean_value';
    END IF;

    RETURN NEW;
END;
$$;


CREATE TRIGGER trg_validate_event_metric_value
BEFORE INSERT OR UPDATE
ON events.event_metrics
FOR EACH ROW
EXECUTE FUNCTION events.validate_event_metric_value();


CREATE OR REPLACE FUNCTION analytics.validate_season_stat_value()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    entry_sport_id UUID;
    entry_entity_type TEXT;

    metric_sport_id UUID;
    expected_scope TEXT;
    expected_type TEXT;
BEGIN

    SELECT
        e.sport_id,
        se.entity_type
    INTO
        entry_sport_id,
        entry_entity_type
    FROM analytics.season_stat_entries e
    JOIN catalog.sport_entities se
      ON se.id = e.entity_id
     AND se.sport_id = e.sport_id
    WHERE e.id = NEW.entry_id;

    IF entry_sport_id IS NULL THEN
        RAISE EXCEPTION
            'Analytics entry or entity not found';
    END IF;

    SELECT
        sport_id,
        entity_scope,
        value_type
    INTO
        metric_sport_id,
        expected_scope,
        expected_type
    FROM analytics.metric_definitions
    WHERE id = NEW.metric_definition_id;

    IF metric_sport_id IS NULL THEN
        RAISE EXCEPTION
            'Analytics metric definition not found';
    END IF;

    IF metric_sport_id <> entry_sport_id THEN
        RAISE EXCEPTION
            'Analytics metric belongs to a different sport';
    END IF;

    IF expected_scope <> entry_entity_type THEN
        RAISE EXCEPTION
            'Analytics metric entity scope mismatch';
    END IF;

    IF expected_type = 'NUMBER'
       AND NEW.numeric_value IS NULL THEN
        RAISE EXCEPTION
            'NUMBER metric requires numeric_value';
    END IF;

    IF expected_type = 'TEXT'
       AND NEW.text_value IS NULL THEN
        RAISE EXCEPTION
            'TEXT metric requires text_value';
    END IF;

    IF expected_type = 'BOOLEAN'
       AND NEW.boolean_value IS NULL THEN
        RAISE EXCEPTION
            'BOOLEAN metric requires boolean_value';
    END IF;

    RETURN NEW;
END;
$$;


CREATE TRIGGER trg_validate_season_stat_value
BEFORE INSERT OR UPDATE
ON analytics.season_stat_values
FOR EACH ROW
EXECUTE FUNCTION analytics.validate_season_stat_value();


-- ============================================================
-- 44. AUTOMATIC UPDATED_AT FUNCTION
-- ============================================================

CREATE OR REPLACE FUNCTION public.set_updated_at()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN

    NEW.updated_at = NOW();

    RETURN NEW;

END;
$$;


CREATE TRIGGER trg_sport_entities_updated_at
BEFORE UPDATE ON catalog.sport_entities
FOR EACH ROW
EXECUTE FUNCTION public.set_updated_at();


CREATE TRIGGER trg_sport_events_updated_at
BEFORE UPDATE ON events.sport_events
FOR EACH ROW
EXECUTE FUNCTION public.set_updated_at();


CREATE TRIGGER trg_sync_jobs_updated_at
BEFORE UPDATE ON ops.sync_jobs
FOR EACH ROW
EXECUTE FUNCTION public.set_updated_at();


CREATE TRIGGER trg_sync_coverage_updated_at
BEFORE UPDATE ON ops.sync_coverage
FOR EACH ROW
EXECUTE FUNCTION public.set_updated_at();


CREATE TRIGGER trg_quality_issues_updated_at
BEFORE UPDATE ON ops.data_quality_issues
FOR EACH ROW
EXECUTE FUNCTION public.set_updated_at();


-- ============================================================
-- 45. INDEXES: CATALOG
-- ============================================================

CREATE INDEX idx_competitions_sport
ON catalog.competitions(sport_id);

CREATE INDEX idx_seasons_competition
ON catalog.seasons(competition_id);

CREATE INDEX idx_stages_season
ON catalog.competition_stages(season_id);

CREATE INDEX idx_entities_sport_type
ON catalog.sport_entities(sport_id, entity_type);

CREATE INDEX idx_teams_sport
ON catalog.teams(sport_id);

CREATE INDEX idx_athletes_sport
ON catalog.athletes(sport_id);

CREATE INDEX idx_memberships_athlete
ON catalog.team_memberships(athlete_id);

CREATE INDEX idx_memberships_team
ON catalog.team_memberships(team_id);

CREATE INDEX idx_aliases_alias
ON catalog.entity_aliases(alias);


-- ============================================================
-- 46. INDEXES: EVENTS
-- ============================================================

CREATE INDEX idx_events_sport_date
ON events.sport_events(sport_id, scheduled_at);

CREATE INDEX idx_events_competition_date
ON events.sport_events(competition_id, scheduled_at);

CREATE INDEX idx_events_competition_season_date
ON events.sport_events(competition_id, season_id, scheduled_at, id);

CREATE INDEX idx_events_season
ON events.sport_events(season_id);

CREATE INDEX idx_events_status
ON events.sport_events(status);

CREATE INDEX idx_event_participants_entity
ON events.event_participants(entity_id);

CREATE INDEX idx_event_participants_event
ON events.event_participants(event_id, sport_id);

CREATE INDEX idx_event_participants_team_event
ON events.event_participants(entity_id, event_id)
WHERE entity_type = 'TEAM';

CREATE INDEX idx_event_period_scores_event
ON events.event_period_scores(event_id);

CREATE INDEX idx_event_lineups_event
ON events.event_lineups(event_id);

CREATE INDEX idx_lineup_members_athlete
ON events.event_lineup_members(athlete_id);

CREATE INDEX idx_event_incidents_timeline
ON events.event_incidents(
    event_id,
    period_number,
    elapsed_seconds
);

CREATE INDEX idx_event_metrics_event
ON events.event_metrics(event_id);

CREATE INDEX idx_event_metrics_definition
ON events.event_metrics(metric_definition_id);

CREATE INDEX idx_event_status_history
ON events.event_status_history(
    event_id,
    changed_at
);

CREATE INDEX idx_standings_competition_date
ON events.standings_snapshots(
    competition_id,
    snapshot_date
);

CREATE INDEX idx_standing_entries_entity
ON events.standing_entries(entity_id);


-- ============================================================
-- 47. INDEXES: ANALYTICS
-- ============================================================

CREATE INDEX idx_stat_snapshots_date
ON analytics.season_stat_snapshots(snapshot_date);

CREATE INDEX idx_stat_entries_entity
ON analytics.season_stat_entries(entity_id);

CREATE INDEX idx_stat_entries_snapshot
ON analytics.season_stat_entries(snapshot_id);

CREATE INDEX idx_stat_values_metric
ON analytics.season_stat_values(metric_definition_id);

CREATE INDEX idx_stat_values_entry
ON analytics.season_stat_values(entry_id);


-- ============================================================
-- 48. INDEXES: INTEGRATION
-- ============================================================

CREATE INDEX idx_event_refs_event
ON integration.event_refs(event_id);

CREATE INDEX idx_entity_refs_entity
ON integration.entity_refs(entity_id);

CREATE INDEX idx_competition_refs_competition
ON integration.competition_refs(competition_id);

CREATE INDEX idx_season_refs_season
ON integration.season_refs(season_id);

CREATE INDEX idx_venue_refs_venue
ON integration.venue_refs(venue_id);


-- ============================================================
-- 49A. CANONICAL FIXTURE READ MODEL
-- ============================================================

CREATE VIEW events.v_fixtures AS
SELECT
    e.id AS fixture_id,
    e.sport_id,
    e.competition_id,
    c.code AS competition_code,
    c.name AS competition_name,
    e.season_id,
    s.name AS season_name,
    e.scheduled_at,
    e.status,
    e.round_name,
    e.matchday,
    hp.entity_id AS home_team_id,
    he.display_name AS home_team_name,
    he.short_name AS home_team_short_name,
    ht.abbreviation AS home_team_abbreviation,
    hv.name AS home_venue_name,
    hp.final_score AS home_score,
    ap.entity_id AS away_team_id,
    ae.display_name AS away_team_name,
    ae.short_name AS away_team_short_name,
    at.abbreviation AS away_team_abbreviation,
    av.name AS away_venue_name,
    ap.final_score AS away_score
FROM events.sport_events e
LEFT JOIN catalog.competitions c ON c.id = e.competition_id
LEFT JOIN catalog.seasons s ON s.id = e.season_id
LEFT JOIN events.event_participants hp
    ON hp.event_id = e.id AND hp.sport_id = e.sport_id
   AND hp.entity_type = 'TEAM' AND hp.is_home IS TRUE
LEFT JOIN catalog.sport_entities he
    ON he.id = hp.entity_id AND he.sport_id = hp.sport_id
   AND he.entity_type = 'TEAM'
LEFT JOIN catalog.teams ht
    ON ht.entity_id = he.id AND ht.sport_id = he.sport_id
LEFT JOIN catalog.venues hv ON hv.id = ht.venue_id
LEFT JOIN events.event_participants ap
    ON ap.event_id = e.id AND ap.sport_id = e.sport_id
   AND ap.entity_type = 'TEAM' AND ap.is_home IS FALSE
LEFT JOIN catalog.sport_entities ae
    ON ae.id = ap.entity_id AND ae.sport_id = ap.sport_id
   AND ae.entity_type = 'TEAM'
LEFT JOIN catalog.teams at
    ON at.entity_id = ae.id AND at.sport_id = ae.sport_id
LEFT JOIN catalog.venues av ON av.id = at.venue_id;


-- ============================================================
-- 49. INDEXES: WORKER AND OPERATIONS
-- ============================================================

CREATE INDEX idx_sync_runs_status
ON ops.sync_runs(status, created_at);

CREATE INDEX idx_sync_runs_provider_time
ON ops.sync_runs(provider_id, created_at DESC);

CREATE INDEX idx_sync_items_run_status
ON ops.sync_run_items(sync_run_id, status);

CREATE INDEX idx_sync_items_retry
ON ops.sync_run_items(status, next_attempt_at);

CREATE INDEX idx_sync_jobs_next_run
ON ops.sync_jobs(
    is_enabled,
    next_run_at,
    next_attempt_at,
    priority
);

CREATE INDEX idx_sync_jobs_lease
ON ops.sync_jobs(locked_until)
WHERE locked_until IS NOT NULL;

CREATE INDEX idx_sync_checkpoints_job
ON ops.sync_checkpoints(job_id);

CREATE INDEX idx_sync_checkpoints_scope
ON ops.sync_checkpoints(
    job_id,
    scope_key
);

CREATE INDEX idx_sync_coverage_provider_resource
ON ops.sync_coverage(
    provider_id,
    resource_type
);

CREATE INDEX idx_sync_coverage_competition
ON ops.sync_coverage(
    competition_id,
    season_id
);

CREATE INDEX idx_sync_coverage_status
ON ops.sync_coverage(coverage_status);

CREATE INDEX idx_quality_issues_status
ON ops.data_quality_issues(
    status,
    severity
);

CREATE INDEX idx_quality_issues_resource
ON ops.data_quality_issues(
    provider_id,
    resource_type,
    resource_external_id
);

CREATE INDEX idx_quality_issues_record
ON ops.data_quality_issues(canonical_record_id);

CREATE INDEX idx_request_log_provider_time
ON ops.provider_request_log(
    provider_id,
    request_started_at DESC
);

CREATE INDEX idx_request_log_run
ON ops.provider_request_log(sync_run_id);

CREATE INDEX idx_request_log_status
ON ops.provider_request_log(response_status);


-- ============================================================
-- 50. RLS: ENABLE ON ALL APPLICATION TABLES
-- ============================================================

DO $$
DECLARE
    table_record RECORD;
BEGIN

    FOR table_record IN
        SELECT
            schemaname,
            tablename
        FROM pg_tables
        WHERE schemaname IN (
            'catalog',
            'events',
            'analytics',
            'integration',
            'ops'
        )
    LOOP

        EXECUTE format(
            'ALTER TABLE %I.%I ENABLE ROW LEVEL SECURITY',
            table_record.schemaname,
            table_record.tablename
        );

    END LOOP;

END;
$$;


-- ============================================================
-- 51. DATABASE VERSION TRACKING
-- ============================================================

CREATE TABLE public.database_schema_version (
    version INTEGER PRIMARY KEY,

    version_name TEXT NOT NULL,

    applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO public.database_schema_version (
    version,
    version_name
)
VALUES (
    4,
    'BoxScoreLookup V4 - Multi-Sport Sync Foundation'
);


-- ============================================================
-- 52. SCHEMA DOCUMENTATION
-- ============================================================

COMMENT ON SCHEMA catalog IS
'Canonical sports identities, competitions, seasons, teams, athletes and venues.';

COMMENT ON SCHEMA events IS
'Sporting events, participants, scores, incidents, metrics and historical standings.';

COMMENT ON SCHEMA analytics IS
'Historical statistical snapshots and metric values for charts and comparisons.';

COMMENT ON SCHEMA integration IS
'External provider identities and mappings to canonical internal records.';

COMMENT ON SCHEMA ops IS
'Background synchronization jobs, execution history, checkpoints, coverage, data quality and provider request monitoring.';


-- ============================================================
-- 53. TABLE DOCUMENTATION
-- ============================================================

COMMENT ON TABLE catalog.sport_entities IS
'Canonical identity shared by teams, athletes, pairs and other sport-specific entities.';

COMMENT ON TABLE events.sport_events IS
'Generic sporting event supporting football matches, basketball games, tennis matches and other sports.';

COMMENT ON TABLE events.event_period_scores IS
'Scores separated into halves, quarters, sets, overtime or other sport-specific periods.';

COMMENT ON TABLE events.event_metrics IS
'Event-level or participant-level statistics with typed metric definitions.';

COMMENT ON TABLE events.standings_snapshots IS
'Historical competition standings captured at a specific point in time.';

COMMENT ON TABLE analytics.season_stat_snapshots IS
'Historical statistical collections used for season comparisons and analytics.';

COMMENT ON TABLE integration.entity_refs IS
'Maps canonical sport entities to external provider IDs.';

COMMENT ON TABLE integration.event_refs IS
'Maps canonical sporting events to external provider event IDs.';

COMMENT ON TABLE ops.sync_runs IS
'Records synchronization executions and their overall results.';

COMMENT ON TABLE ops.sync_run_items IS
'Tracks individual resource scopes, progress, pagination and retry information within a synchronization run.';

COMMENT ON TABLE ops.sync_jobs IS
'Defines scheduled or manually triggered synchronization jobs and their worker leases.';

COMMENT ON TABLE ops.sync_checkpoints IS
'Stores resumable worker progress using job, scope and checkpoint keys.';

COMMENT ON TABLE ops.sync_coverage IS
'Tracks synchronization completeness for provider resources and scopes.';

COMMENT ON TABLE ops.data_quality_issues IS
'Tracks data validation and consistency issues independently from worker execution errors.';

COMMENT ON TABLE ops.provider_request_log IS
'Records provider request metadata, response status, quota headers and retry information. Must never contain API keys or authorization secrets.';


-- ============================================================
-- 54. IMPORTANT COLUMN DOCUMENTATION
-- ============================================================

COMMENT ON COLUMN events.event_participants.entity_type IS
'Canonical type of the participant, such as TEAM, ATHLETE, PAIR or OTHER.';

COMMENT ON COLUMN events.event_lineup_members.sport_id IS
'Sport identifier used to enforce that the athlete and lineup belong to the same sport.';

COMMENT ON COLUMN ops.sync_jobs.locked_until IS
'Expiry timestamp for the worker lease. An expired lease can be reclaimed by another worker.';

COMMENT ON COLUMN ops.sync_jobs.locked_by IS
'Identifier of the worker currently holding the job lease.';

COMMENT ON COLUMN ops.sync_checkpoints.scope_key IS
'Identifies the competition, season, date range or other synchronization scope.';

COMMENT ON COLUMN ops.sync_coverage.scope_key IS
'Stable worker-defined identifier for the resource scope being tracked.';

COMMENT ON COLUMN ops.provider_request_log.request_path IS
'Provider API path only. Do not store query strings containing credentials or sensitive tokens.';


-- ============================================================
-- 55. COMMIT
-- ============================================================

COMMIT;


-- ============================================================
-- END OF BOXSCORELOOKUP DATABASE V4
-- ============================================================
