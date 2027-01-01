import { NextResponse } from "next/server";
import { backendGet } from "@/lib/backend-client";

const COLD_START_TIMEOUT_MS = 60_000;

export async function GET() {
  const result = await backendGet<unknown>("/health", {
    timeoutMs: COLD_START_TIMEOUT_MS,
    revalidate: false,
  });

  if (!result.ok) {
    return NextResponse.json(
      { ok: false, error: result.message },
      { status: result.status, headers: { "Cache-Control": "no-store" } },
    );
  }

  return NextResponse.json(
    { ok: true },
    { status: 200, headers: { "Cache-Control": "no-store" } },
  );
}
