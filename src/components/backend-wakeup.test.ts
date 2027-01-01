import assert from "node:assert/strict";
import test from "node:test";
import { resetWakeUpForTests, triggerBackendWakeUp } from "./backend-wakeup";

test("successful wake-up is not repeated on subsequent calls", async () => {
  resetWakeUpForTests();
  let calls = 0;
  const mockFetch = (async () => {
    calls += 1;
    return new Response(JSON.stringify({ ok: true }), { status: 200 });
  }) as unknown as typeof fetch;

  await triggerBackendWakeUp(mockFetch);
  await triggerBackendWakeUp(mockFetch);

  assert.equal(calls, 1);
});

test("HTTP error response allows a subsequent retry", async () => {
  resetWakeUpForTests();
  let calls = 0;
  const mockFetch = (async () => {
    calls += 1;
    return new Response(JSON.stringify({ ok: false }), {
      status: calls === 1 ? 503 : 200,
    });
  }) as unknown as typeof fetch;

  await triggerBackendWakeUp(mockFetch);
  await triggerBackendWakeUp(mockFetch);
  await triggerBackendWakeUp(mockFetch);

  assert.equal(calls, 2);
});

test("network failure does not throw and allows a subsequent retry", async () => {
  resetWakeUpForTests();
  let calls = 0;
  const mockFetch = (async () => {
    calls += 1;
    if (calls === 1) {
      throw new Error("Network error");
    }
    return new Response(JSON.stringify({ ok: true }), { status: 200 });
  }) as unknown as typeof fetch;

  await triggerBackendWakeUp(mockFetch);
  await triggerBackendWakeUp(mockFetch);

  assert.equal(calls, 2);
});

test("concurrent wake-up calls share one in-flight request", async () => {
  resetWakeUpForTests();
  let calls = 0;
  const mockFetch = (async () => {
    calls += 1;
    await new Promise((resolve) => setTimeout(resolve, 20));
    return new Response(JSON.stringify({ ok: true }), { status: 200 });
  }) as unknown as typeof fetch;

  await Promise.all([
    triggerBackendWakeUp(mockFetch),
    triggerBackendWakeUp(mockFetch),
  ]);

  assert.equal(calls, 1);
});
