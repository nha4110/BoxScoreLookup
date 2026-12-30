import type { Match, Team } from "./types";

export const VERIFIED_SEASON_IDS: Record<string, number> = {
  PL: 2502,
};

export type CanonicalTeam = {
  id: string;
  name: string;
  shortName?: string | null;
  abbreviation?: string | null;
  score?: number | null;
};

export type CanonicalFixture = {
  id: string;
  scheduledAt: string;
  status: string;
  roundName?: string | null;
  matchday?: number | null;
  competitionCode: string;
  competitionName: string;
  seasonName?: string | null;
  homeTeam: CanonicalTeam;
  awayTeam: CanonicalTeam;
};

export type CanonicalFixtureResponse = {
  competition: string;
  season: string;
  count: number;
  fixtures: CanonicalFixture[];
};

const ISO_8601_DATE_TIME_PATTERN =
  /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$/;

const UUID_PATTERN =
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function isNonEmptyString(value: unknown): value is string {
  return typeof value === "string" && value.trim().length > 0;
}

function isUuidString(value: unknown): value is string {
  return typeof value === "string" && UUID_PATTERN.test(value.trim());
}

function isPositiveSafeInteger(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}

function isNonNegativeSafeInteger(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value >= 0;
}

function isOptionalString(value: unknown): boolean {
  return value === undefined || value === null || typeof value === "string";
}

function isOptionalFiniteNumber(value: unknown): boolean {
  return (
    value === undefined ||
    value === null ||
    (typeof value === "number" && Number.isFinite(value))
  );
}

function isOptionalPositiveSafeInteger(value: unknown): boolean {
  return value === undefined || value === null || isPositiveSafeInteger(value);
}

function isValidIsoDate(value: unknown): value is string {
  return (
    isNonEmptyString(value) &&
    ISO_8601_DATE_TIME_PATTERN.test(value.trim()) &&
    !Number.isNaN(Date.parse(value))
  );
}

function isCanonicalTeam(value: unknown): value is CanonicalTeam {
  if (!value || typeof value !== "object") {
    return false;
  }
  const team = value as Record<string, unknown>;
  return (
    isUuidString(team.id) &&
    isNonEmptyString(team.name) &&
    isOptionalString(team.shortName) &&
    isOptionalString(team.abbreviation) &&
    isOptionalFiniteNumber(team.score)
  );
}

function isCanonicalFixture(
  value: unknown,
  expectedCompetition?: string,
): value is CanonicalFixture {
  if (!value || typeof value !== "object") {
    return false;
  }
  const fixture = value as Record<string, unknown>;
  if (
    !isUuidString(fixture.id) ||
    !isValidIsoDate(fixture.scheduledAt) ||
    !isNonEmptyString(fixture.status) ||
    !isOptionalString(fixture.roundName) ||
    !isOptionalPositiveSafeInteger(fixture.matchday) ||
    !isNonEmptyString(fixture.competitionCode) ||
    !isNonEmptyString(fixture.competitionName) ||
    !isOptionalString(fixture.seasonName) ||
    !isCanonicalTeam(fixture.homeTeam) ||
    !isCanonicalTeam(fixture.awayTeam)
  ) {
    return false;
  }
  if (
    expectedCompetition &&
    fixture.competitionCode.trim().toUpperCase() !==
      expectedCompetition.trim().toUpperCase()
  ) {
    return false;
  }
  return true;
}

export function isCanonicalFixtureResponse(
  value: unknown,
  expectedCompetition?: string,
  expectedSeason?: number | string,
): value is CanonicalFixtureResponse {
  if (!value || typeof value !== "object") {
    return false;
  }
  const record = value as Record<string, unknown>;
  if (
    !isNonEmptyString(record.competition) ||
    !isNonEmptyString(record.season) ||
    !isNonNegativeSafeInteger(record.count) ||
    !Array.isArray(record.fixtures) ||
    record.count !== record.fixtures.length
  ) {
    return false;
  }
  if (
    expectedCompetition &&
    record.competition.trim().toUpperCase() !==
      expectedCompetition.trim().toUpperCase()
  ) {
    return false;
  }
  if (
    expectedSeason !== undefined &&
    record.season.trim() !== String(expectedSeason).trim()
  ) {
    return false;
  }
  const targetCompetition = expectedCompetition ?? record.competition;
  return record.fixtures.every((fixture) =>
    isCanonicalFixture(fixture, targetCompetition),
  );
}

export function isCanonicalFixtureResponseFor(
  competition: string,
  season: number,
): (value: unknown) => value is CanonicalFixtureResponse {
  return (value: unknown): value is CanonicalFixtureResponse =>
    isCanonicalFixtureResponse(value, competition, season);
}

function mapTeam(team: CanonicalTeam): Team {
  return {
    id: team.id,
    name: team.name,
    tla: team.abbreviation ?? undefined,
  };
}

export function mapCanonicalFixturesToMatches(
  response: CanonicalFixtureResponse,
): Match[] {
  return response.fixtures.map((fixture) => ({
    id: fixture.id,
    homeTeam: mapTeam(fixture.homeTeam),
    awayTeam: mapTeam(fixture.awayTeam),
    competition: {
      name: fixture.competitionName,
      code: fixture.competitionCode,
    },
    utcDate: fixture.scheduledAt,
    status: fixture.status,
    score:
      fixture.homeTeam.score !== undefined || fixture.awayTeam.score !== undefined
        ? {
            fullTime: {
              home: fixture.homeTeam.score ?? null,
              away: fixture.awayTeam.score ?? null,
            },
          }
        : undefined,
  }));
}
