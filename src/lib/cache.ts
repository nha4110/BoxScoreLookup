export const DEFAULT_CACHE_TTL_MS = 45 * 60 * 1000;
const CACHE_KEY_PREFIX = "bsl:v1";

export type CacheEnvelope<T> = {
  data: T;
  fetchedAt: number;
  expiresAt: number;
};

export type CacheReadResult<T> = {
  status: "miss" | "fresh" | "stale";
  entry: CacheEnvelope<T> | null;
};

export type CachedFetchResult<T> = {
  ok: true;
  data: T;
  source: "cache" | "network" | "stale-cache";
  fetchedAt: number;
  warning: string | null;
} | {
  ok: false;
  error: string;
};

const inFlightRequests = new Map<string, Promise<CachedFetchResult<unknown>>>();

export function fixtureCacheKey(competition: string, season: number | string): string {
  return `${CACHE_KEY_PREFIX}:fixtures:${competition.trim().toUpperCase()}:${String(season).trim()}`;
}

function getStorage(): Storage | null {
  if (typeof window === "undefined") {
    return null;
  }
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

function isValidEnvelope<T>(
  value: unknown,
  validate: (data: unknown) => data is T,
): value is CacheEnvelope<T> {
  if (!value || typeof value !== "object") {
    return false;
  }
  const record = value as Record<string, unknown>;
  return (
    typeof record.fetchedAt === "number" &&
    Number.isFinite(record.fetchedAt) &&
    record.fetchedAt > 0 &&
    typeof record.expiresAt === "number" &&
    Number.isFinite(record.expiresAt) &&
    record.expiresAt >= record.fetchedAt &&
    validate(record.data)
  );
}

export function readCacheEntry<T>(
  key: string,
  validate: (data: unknown) => data is T,
  now: number = Date.now(),
): CacheReadResult<T> {
  const storage = getStorage();
  if (!storage) {
    return { status: "miss", entry: null };
  }

  let raw: string | null;
  try {
    raw = storage.getItem(key);
  } catch {
    return { status: "miss", entry: null };
  }

  if (!raw) {
    return { status: "miss", entry: null };
  }

  try {
    const parsed: unknown = JSON.parse(raw);
    if (!isValidEnvelope(parsed, validate)) {
      return { status: "miss", entry: null };
    }
    return {
      status: parsed.expiresAt > now ? "fresh" : "stale",
      entry: parsed,
    };
  } catch {
    return { status: "miss", entry: null };
  }
}

export function writeCacheEntry<T>(
  key: string,
  data: T,
  ttlMs: number = DEFAULT_CACHE_TTL_MS,
  now: number = Date.now(),
): boolean {
  const storage = getStorage();
  if (!storage) {
    return false;
  }

  const envelope: CacheEnvelope<T> = {
    data,
    fetchedAt: now,
    expiresAt: now + Math.max(0, ttlMs),
  };

  try {
    const serialized = JSON.stringify(envelope);
    if (storage.getItem(key) === serialized) {
      return true;
    }
    storage.setItem(key, serialized);
    return true;
  } catch {
    return false;
  }
}

export async function fetchWithCache<T>(
  key: string,
  fetcher: () => Promise<T>,
  validate: (data: unknown) => data is T,
  options: { ttlMs?: number; now?: number } = {},
): Promise<CachedFetchResult<T>> {
  const now = options.now ?? Date.now();
  const ttlMs = options.ttlMs ?? DEFAULT_CACHE_TTL_MS;
  const cached = readCacheEntry(key, validate, now);

  if (cached.status === "fresh" && cached.entry) {
    return {
      ok: true,
      data: cached.entry.data,
      source: "cache",
      fetchedAt: cached.entry.fetchedAt,
      warning: null,
    };
  }

  const existing = inFlightRequests.get(key) as
    | Promise<CachedFetchResult<T>>
    | undefined;
  if (existing) {
    return existing;
  }

  const requestPromise = Promise.resolve().then(
    async (): Promise<CachedFetchResult<T>> => {
    try {
      const freshData = await fetcher();
      if (!validate(freshData)) {
        throw new Error("Received invalid response data.");
      }
      const writeTime = Date.now();
      writeCacheEntry(key, freshData, ttlMs, writeTime);
      return {
        ok: true,
        data: freshData,
        source: "network",
        fetchedAt: writeTime,
        warning: null,
      };
    } catch (error) {
      if (cached.status === "stale" && cached.entry) {
        return {
          ok: true,
          data: cached.entry.data,
          source: "stale-cache",
          fetchedAt: cached.entry.fetchedAt,
          warning: "Showing cached fixtures; live refresh is temporarily unavailable.",
        };
      }
      return {
        ok: false,
        error:
          error instanceof Error && error.message
            ? error.message
            : "Unable to load data.",
      };
    } finally {
      inFlightRequests.delete(key);
    }
  });

  inFlightRequests.set(key, requestPromise as Promise<CachedFetchResult<unknown>>);
  return requestPromise;
}
