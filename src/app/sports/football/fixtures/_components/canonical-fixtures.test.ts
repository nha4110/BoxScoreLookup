import assert from "node:assert/strict";
import test from "node:test";
import {
  isCanonicalFixtureResponseFor,
  mapCanonicalFixturesToMatches,
  type CanonicalFixtureResponse,
} from "./canonical-fixtures";
import type { Match } from "./types";

const FIXTURE_UUID = "11111111-1111-4111-8111-111111111111";
const HOME_UUID = "22222222-2222-4222-8222-222222222222";
const AWAY_UUID = "33333333-3333-4333-8333-333333333333";

function sampleResponse(): CanonicalFixtureResponse {
  return {
    competition: "PL",
    season: "2502",
    count: 1,
    fixtures: [
      {
        id: FIXTURE_UUID,
        scheduledAt: "2026-08-22T14:00:00Z",
        status: "SCHEDULED",
        roundName: "Matchday 1",
        matchday: 1,
        competitionCode: "PL",
        competitionName: "Premier League",
        seasonName: "2026/27",
        homeTeam: {
          id: HOME_UUID,
          name: "Arsenal FC",
          shortName: "Arsenal",
          abbreviation: "ARS",
          score: null,
        },
        awayTeam: {
          id: AWAY_UUID,
          name: "Chelsea FC",
          shortName: "Chelsea",
          abbreviation: "CHE",
          score: null,
        },
      },
    ],
  };
}

test("validates matching canonical DTO with string season, UUIDs, and zero/null scores", () => {
  const validator = isCanonicalFixtureResponseFor("PL", 2502);
  assert.equal(validator(sampleResponse()), true);

  const zeroScore = sampleResponse();
  zeroScore.fixtures[0].homeTeam.score = 0;
  zeroScore.fixtures[0].awayTeam.score = 0;
  assert.equal(validator(zeroScore), true);
});

test("rejects competition mismatch, season mismatch, and invalid counts or dates", () => {
  const validator = isCanonicalFixtureResponseFor("PL", 2502);

  const wrongComp = { ...sampleResponse(), competition: "PD" };
  assert.equal(validator(wrongComp), false);

  const wrongSeason = { ...sampleResponse(), season: "2503" };
  assert.equal(validator(wrongSeason), false);

  const wrongCount = { ...sampleResponse(), count: 2 };
  assert.equal(validator(wrongCount), false);

  const invalidDate = sampleResponse();
  invalidDate.fixtures[0].scheduledAt = "not-a-date";
  assert.equal(validator(invalidDate), false);

  const nonIsoDate = sampleResponse();
  nonIsoDate.fixtures[0].scheduledAt = "2026-08-22";
  assert.equal(validator(nonIsoDate), false);

  const wrongFixtureComp = sampleResponse();
  wrongFixtureComp.fixtures[0].competitionCode = "PD";
  assert.equal(validator(wrongFixtureComp), false);
});

test("rejects invalid UUIDs, empty strings, invalid matchday, and invalid scores", () => {
  const validator = isCanonicalFixtureResponseFor("PL", 2502);

  const badFixtureId = sampleResponse();
  badFixtureId.fixtures[0].id = "101";
  assert.equal(validator(badFixtureId), false);

  const badHomeId = sampleResponse();
  badHomeId.fixtures[0].homeTeam.id = "not-a-uuid";
  assert.equal(validator(badHomeId), false);

  const badAwayId = sampleResponse();
  badAwayId.fixtures[0].awayTeam.id = "";
  assert.equal(validator(badAwayId), false);

  const emptyName = sampleResponse();
  emptyName.fixtures[0].awayTeam.name = "   ";
  assert.equal(validator(emptyName), false);

  const badOptionalString = sampleResponse();
  (badOptionalString.fixtures[0] as Record<string, unknown>).roundName = 123;
  assert.equal(validator(badOptionalString), false);

  const badMatchday = sampleResponse();
  badMatchday.fixtures[0].matchday = 0;
  assert.equal(validator(badMatchday), false);

  const badScore = sampleResponse();
  (badScore.fixtures[0].homeTeam as Record<string, unknown>).score = "2";
  assert.equal(validator(badScore), false);
});

test("maps canonical DTO to Match without inventing competition.id or crests", () => {
  const matches = mapCanonicalFixturesToMatches(sampleResponse());
  assert.equal(matches.length, 1);
  assert.equal(matches[0].id, FIXTURE_UUID);
  assert.equal(matches[0].competition.id, undefined);
  assert.equal(matches[0].competition.code, "PL");
  assert.equal(matches[0].homeTeam.id, HOME_UUID);
  assert.equal(matches[0].awayTeam.id, AWAY_UUID);
  assert.equal(matches[0].homeTeam.crest, undefined);
  assert.equal(matches[0].homeTeam.tla, "ARS");
  assert.equal(matches[0].utcDate, "2026-08-22T14:00:00Z");

  const legacyMatch: Match = {
    id: 12345,
    homeTeam: { id: 57, name: "Arsenal FC" },
    awayTeam: { id: 61, name: "Chelsea FC" },
    competition: { id: 2021, name: "Premier League", code: "PL" },
    utcDate: "2026-08-22T14:00:00Z",
    status: "SCHEDULED",
  };
  assert.equal(legacyMatch.id, 12345);
});
