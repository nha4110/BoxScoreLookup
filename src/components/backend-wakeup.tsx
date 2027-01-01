"use client";

import { useEffect } from "react";

let wakeUpSucceeded = false;
let inFlightWakeUp: Promise<void> | null = null;

export function resetWakeUpForTests(): void {
  wakeUpSucceeded = false;
  inFlightWakeUp = null;
}

export function triggerBackendWakeUp(
  fetcher: typeof fetch = fetch,
): Promise<void> {
  if (wakeUpSucceeded) {
    return Promise.resolve();
  }
  if (inFlightWakeUp) {
    return inFlightWakeUp;
  }

  inFlightWakeUp = (async () => {
    try {
      const response = await fetcher("/api/v1/health", {
        method: "GET",
        cache: "no-store",
        headers: { Accept: "application/json" },
      });
      if (response.ok) {
        wakeUpSucceeded = true;
      }
    } catch {
      // Wake-up is best-effort and must never disrupt homepage rendering.
    } finally {
      inFlightWakeUp = null;
    }
  })();

  return inFlightWakeUp;
}

export function BackendWakeup() {
  useEffect(() => {
    void triggerBackendWakeUp();
  }, []);

  return null;
}
