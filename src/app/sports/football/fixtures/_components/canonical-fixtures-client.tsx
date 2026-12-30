"use client";

import { useEffect, useState } from "react";
import { fetchWithCache, fixtureCacheKey } from "@/lib/cache";
import {
  isCanonicalFixtureResponseFor,
  mapCanonicalFixturesToMatches,
} from "./canonical-fixtures";
import { FixtureCard } from "./fixture-card";
import { localDateKey } from "./fixture-utils";
import type { Match } from "./types";

type ClientState =
  | { status: "loading" }
  | { status: "ready"; matches: Match[]; warning: string | null }
  | { status: "error"; message: string };

export function CanonicalFixturesClient({
  competition,
  season,
  selectedDate,
}: {
  competition: string;
  season: number;
  selectedDate: string;
}) {
  const [state, setState] = useState<ClientState>({ status: "loading" });

  useEffect(() => {
    let cancelled = false;
    const key = fixtureCacheKey(competition, season);

    fetchWithCache(
      key,
      async () => {
        const params = new URLSearchParams({
          competition,
          season: String(season),
        });
        const response = await fetch(`/api/v1/fixtures?${params.toString()}`, {
          headers: { Accept: "application/json" },
        });
        if (!response.ok) {
          throw new Error(`Fixtures could not be loaded (HTTP ${response.status}).`);
        }
        return response.json();
      },
      isCanonicalFixtureResponseFor(competition, season),
    ).then((result) => {
      if (cancelled) {
        return;
      }
      if (!result.ok) {
        setState({
          status: "error",
          message: "Fixtures could not be loaded. Please try again later.",
        });
        return;
      }
      setState({
        status: "ready",
        matches: mapCanonicalFixturesToMatches(result.data),
        warning: result.warning,
      });
    });

    return () => {
      cancelled = true;
    };
  }, [competition, season]);

  if (state.status === "loading") {
    return (
      <div role="status" aria-label="Loading fixtures" className="mt-6">
        <p className="mb-3 text-sm text-slate-400">Loading fixtures…</p>
        <div className="grid gap-3" aria-hidden="true">
          {[0, 1].map((item) => (
            <div key={item} className="h-24 rounded-xl border border-slate-800 bg-slate-900/70" />
          ))}
        </div>
      </div>
    );
  }

  if (state.status === "error") {
    return (
      <p className="mt-6 rounded-xl border border-slate-800 bg-slate-900 p-5 text-sm text-slate-400">
        {state.message}
      </p>
    );
  }

  const localMatches = state.matches.filter(
    (match) => localDateKey(match.utcDate) === selectedDate,
  );

  return (
    <div className="mt-6 space-y-3">
      {state.warning ? (
        <p
          role="status"
          className="rounded-xl border border-amber-500/30 bg-amber-500/10 px-4 py-3 text-xs text-amber-300"
        >
          {state.warning}
        </p>
      ) : null}
      {localMatches.length ? (
        <div className="grid gap-3">
          {localMatches.map((match) => (
            <FixtureCard key={match.id} match={match} />
          ))}
        </div>
      ) : (
        <p className="rounded-xl border border-slate-800 bg-slate-900 p-5 text-sm text-slate-400">
          No fixtures scheduled.
        </p>
      )}
    </div>
  );
}
