import { NextRequest, NextResponse } from "next/server";
import { backendGet } from "@/lib/backend-client";

const APPROVED_COMPETITIONS = new Set(["PL", "PD", "BL1", "SA", "FL1"]);
const ALLOWED_PARAMS = new Set(["competition", "season"]);

function isValidSeason(value: string | null): value is string {
  if (!value || !/^\d+$/.test(value)) {
    return false;
  }
  const parsed = Number.parseInt(value, 10);
  return Number.isSafeInteger(parsed) && parsed > 0;
}

export async function GET(request: NextRequest) {
  const { searchParams } = request.nextUrl;

  for (const key of searchParams.keys()) {
    if (!ALLOWED_PARAMS.has(key)) {
      return NextResponse.json(
        { error: `Unexpected query parameter: ${key}.` },
        { status: 400, headers: { "Cache-Control": "no-store" } },
      );
    }
  }

  const competition = searchParams.get("competition")?.trim().toUpperCase();
  const season = searchParams.get("season")?.trim() ?? null;

  if (!competition || !APPROVED_COMPETITIONS.has(competition)) {
    return NextResponse.json(
      {
        error:
          "Invalid or missing competition parameter. Allowed values: PL, PD, BL1, SA, FL1.",
      },
      { status: 400, headers: { "Cache-Control": "no-store" } },
    );
  }

  if (!isValidSeason(season)) {
    return NextResponse.json(
      { error: "Invalid or missing season parameter. Must be a positive integer." },
      { status: 400, headers: { "Cache-Control": "no-store" } },
    );
  }

  const result = await backendGet<unknown>("/api/v1/fixtures", {
    params: { competition, season },
    revalidate: false,
  });

  if (!result.ok) {
    return NextResponse.json(
      { error: result.message },
      { status: result.status, headers: { "Cache-Control": "no-store" } },
    );
  }

  return NextResponse.json(result.data, {
    status: 200,
    headers: { "Cache-Control": "no-store" },
  });
}
