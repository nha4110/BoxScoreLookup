import assert from "node:assert/strict";
import test from "node:test";
import {
  DEFAULT_CACHE_TTL_MS,
  fetchWithCache,
  fixtureCacheKey,
  readCacheEntry,
  writeCacheEntry,
} from "./cache";

class MemoryStorage implements Storage {
  private readonly store = new Map<string, string>();
  public throwOnGet = false;
  public throwOnSet = false;

  get length(): number {
    return this.store.size;
  }

  clear(): void {
    this.store.clear();
  }

  getItem(key: string): string | null {
    if (this.throwOnGet) {
      throw new Error("Storage read error");
    }
    return this.store.get(key) ?? null;
  }

  key(index: number): string | null {
    return Array.from(this.store.keys())[index] ?? null;
  }

  removeItem(key: string): void {
    this.store.delete(key);
  }

  setItem(key: string, value: string): void {
    if (this.throwOnSet) {
      throw new Error("QuotaExceededError");
    }
    this.store.set(key, value);
  }
}

function isStringArray(value: unknown): value is string[] {
  return Array.isArray(value) && value.every((item) => typeof item === "string");
}

function withMockWindow(storage: Storage | undefined, fn: () => Promise<void> | void) {
  const originalWindow = globalThis.window;
  Object.defineProperty(globalThis, "window", {
    configurable: true,
    value: storage ? { localStorage: storage } : {},
  });
  return Promise.resolve()
    .then(fn)
    .finally(() => {
      if (originalWindow === undefined) {
        delete (globalThis as { window?: unknown }).window;
      } else {
        Object.defineProperty(globalThis, "window", {
          configurable: true,
          value: originalWindow,
        });
      }
    });
}

test("fixtureCacheKey separates competitions and seasons", () => {
  const pl2502 = fixtureCacheKey("pl", 2502);
  const pd2502 = fixtureCacheKey("PD", 2502);
  const pl2503 = fixtureCacheKey("PL", 2503);

  assert.equal(pl2502, "bsl:v1:fixtures:PL:2502");
  assert.notEqual(pl2502, pd2502);
  assert.notEqual(pl2502, pl2503);
});

test("fresh cache hit returns cached data without calling fetcher", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    writeCacheEntry(key, ["Arsenal vs Chelsea"], DEFAULT_CACHE_TTL_MS, 1_000);

    let called = false;
    const result = await fetchWithCache(
      key,
      async () => {
        called = true;
        return ["New"];
      },
      isStringArray,
      { now: 2_000 },
    );

    assert.equal(called, false);
    assert.equal(result.ok, true);
    if (result.ok) {
      assert.equal(result.source, "cache");
      assert.deepEqual(result.data, ["Arsenal vs Chelsea"]);
    }
  });
});

test("cache miss and expired cache trigger fetcher and write fresh entry", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    writeCacheEntry(key, ["Old"], 1_000, 1_000);

    const expiredRead = readCacheEntry(key, isStringArray, 2_500);
    assert.equal(expiredRead.status, "stale");

    const result = await fetchWithCache(
      key,
      async () => ["Fresh"],
      isStringArray,
      { now: 2_500 },
    );

    assert.equal(result.ok, true);
    if (result.ok) {
      assert.equal(result.source, "network");
      assert.deepEqual(result.data, ["Fresh"]);
    }
  });
});

test("malformed JSON in storage is treated as cache miss", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    storage.setItem(key, "{not-valid-json");

    const read = readCacheEntry(key, isStringArray, 1_000);
    assert.equal(read.status, "miss");
    assert.equal(read.entry, null);
  });
});

test("storage unavailable and write failure do not crash fetchWithCache", async () => {
  await withMockWindow(undefined, async () => {
    const key = fixtureCacheKey("PL", 2502);
    const result = await fetchWithCache(key, async () => ["OK"], isStringArray);
    assert.equal(result.ok, true);
    if (result.ok) {
      assert.deepEqual(result.data, ["OK"]);
    }
  });

  const storage = new MemoryStorage();
  storage.throwOnSet = true;
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    assert.equal(writeCacheEntry(key, ["OK"]), false);
    const result = await fetchWithCache(key, async () => ["OK"], isStringArray);
    assert.equal(result.ok, true);
  });
});

test("stale fallback preserves stale data on refresh failure", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    writeCacheEntry(key, ["Stale"], 1_000, 1_000);

    const result = await fetchWithCache(
      key,
      async () => {
        throw new Error("HTTP 503");
      },
      isStringArray,
      { now: 5_000 },
    );

    assert.equal(result.ok, true);
    if (result.ok) {
      assert.equal(result.source, "stale-cache");
      assert.deepEqual(result.data, ["Stale"]);
      assert.ok(result.warning);
    }
    assert.equal(readCacheEntry(key, isStringArray, 5_000).status, "stale");
  });
});

test("failed refresh without stale data returns error", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    const result = await fetchWithCache(
      key,
      async () => {
        throw new Error("Network down");
      },
      isStringArray,
    );
    assert.equal(result.ok, false);
  });
});

test("malformed cache envelopes are rejected", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);

    storage.setItem(key, JSON.stringify({ data: ["A"], fetchedAt: 0, expiresAt: 1000 }));
    assert.equal(readCacheEntry(key, isStringArray, 500).status, "miss");

    storage.setItem(key, JSON.stringify({ data: ["A"], fetchedAt: 2000, expiresAt: 1000 }));
    assert.equal(readCacheEntry(key, isStringArray, 500).status, "miss");

    storage.setItem(key, JSON.stringify({ data: [123], fetchedAt: 1000, expiresAt: 2000 }));
    assert.equal(readCacheEntry(key, isStringArray, 1500).status, "miss");
  });
});

test("storage read failure is treated as cache miss without crashing", async () => {
  const storage = new MemoryStorage();
  storage.throwOnGet = true;
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    assert.equal(readCacheEntry(key, isStringArray, 1_000).status, "miss");
    const result = await fetchWithCache(key, async () => ["Recovered"], isStringArray);
    assert.equal(result.ok, true);
  });
});

test("failed request and synchronous fetcher exception do not poison in-flight map", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);

    const syncFail = await fetchWithCache(
      key,
      (() => {
        throw new Error("Sync boom");
      }) as () => Promise<string[]>,
      isStringArray,
    );
    assert.equal(syncFail.ok, false);

    const retry = await fetchWithCache(key, async () => ["Retried"], isStringArray);
    assert.equal(retry.ok, true);
    if (retry.ok) {
      assert.deepEqual(retry.data, ["Retried"]);
    }
  });
});

test("concurrent requests for identical key are deduplicated", async () => {
  const storage = new MemoryStorage();
  await withMockWindow(storage, async () => {
    const key = fixtureCacheKey("PL", 2502);
    let calls = 0;
    const fetcher = async () => {
      calls += 1;
      await new Promise((resolve) => setTimeout(resolve, 20));
      return ["Deduped"];
    };

    const [a, b] = await Promise.all([
      fetchWithCache(key, fetcher, isStringArray),
      fetchWithCache(key, fetcher, isStringArray),
    ]);

    assert.equal(calls, 1);
    assert.equal(a.ok, true);
    assert.equal(b.ok, true);
  });
});
