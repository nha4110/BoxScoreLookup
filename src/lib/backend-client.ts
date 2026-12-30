export type BackendErrorCode =
  | "CONFIGURATION_ERROR"
  | "TIMEOUT"
  | "UNAVAILABLE"
  | "INVALID_RESPONSE"
  | "UPSTREAM_ERROR";

export type BackendSuccess<T> = {
  ok: true;
  status: number;
  data: T;
};

export type BackendFailure = {
  ok: false;
  status: number;
  code: BackendErrorCode;
  message: string;
};

export type BackendResult<T> = BackendSuccess<T> | BackendFailure;

export type BackendGetOptions = {
  params?: Record<string, string | number | boolean | undefined | null>;
  timeoutMs?: number;
  revalidate?: number | false;
};

const DEFAULT_TIMEOUT_MS = 10_000;

function resolveBackendConfig():
  | { ok: true; baseUrl: URL; secret: string }
  | { ok: false; message: string } {
  const rawUrl = process.env.BACKEND_URL?.trim();
  const secret = process.env.BACKEND_SECRET?.trim();

  if (!rawUrl || !secret) {
    return {
      ok: false,
      message: "Backend service configuration is incomplete.",
    };
  }

  let parsedUrl: URL;
  try {
    parsedUrl = new URL(rawUrl);
  } catch {
    return {
      ok: false,
      message: "Backend service URL configuration is invalid.",
    };
  }

  const isLocalHost =
    parsedUrl.hostname === "localhost" || parsedUrl.hostname === "127.0.0.1";
  const isHttps = parsedUrl.protocol === "https:";
  const isPermittedHttp =
    parsedUrl.protocol === "http:" &&
    isLocalHost &&
    process.env.NODE_ENV !== "production";

  if (!isHttps && !isPermittedHttp) {
    return {
      ok: false,
      message: "Backend service URL must use HTTPS.",
    };
  }

  return { ok: true, baseUrl: parsedUrl, secret };
}

function buildTargetUrl(
  baseUrl: URL,
  path: string,
  params?: Record<string, string | number | boolean | undefined | null>,
): URL {
  const normalizedBase = baseUrl.toString().endsWith("/")
    ? baseUrl.toString()
    : `${baseUrl.toString()}/`;
  const normalizedPath = path.startsWith("/") ? path.slice(1) : path;
  const target = new URL(normalizedPath, normalizedBase);

  if (params) {
    for (const [key, value] of Object.entries(params)) {
      if (value !== undefined && value !== null && value !== "") {
        target.searchParams.set(key, String(value));
      }
    }
  }

  return target;
}

function mapUpstreamFailure(status: number): BackendFailure {
  if (status === 400) {
    return {
      ok: false,
      status: 400,
      code: "UPSTREAM_ERROR",
      message: "The backend rejected the request parameters.",
    };
  }
  if (status === 401 || status === 403) {
    return {
      ok: false,
      status: 502,
      code: "UPSTREAM_ERROR",
      message: "Backend authentication failed.",
    };
  }
  if (status === 404) {
    return {
      ok: false,
      status: 404,
      code: "UPSTREAM_ERROR",
      message: "Requested resource was not found.",
    };
  }
  if (status === 429) {
    return {
      ok: false,
      status: 429,
      code: "UPSTREAM_ERROR",
      message: "Backend rate limit reached. Please try again shortly.",
    };
  }
  if (status === 503) {
    return {
      ok: false,
      status: 503,
      code: "UNAVAILABLE",
      message: "Backend service is temporarily unavailable.",
    };
  }
  return {
    ok: false,
    status: status >= 500 ? 502 : status,
    code: "UPSTREAM_ERROR",
    message: `Backend request failed (HTTP ${status}).`,
  };
}

export async function backendGet<T>(
  path: string,
  options: BackendGetOptions = {},
): Promise<BackendResult<T>> {
  const config = resolveBackendConfig();
  if (!config.ok) {
    return {
      ok: false,
      status: 500,
      code: "CONFIGURATION_ERROR",
      message: config.message,
    };
  }

  const targetUrl = buildTargetUrl(config.baseUrl, path, options.params);
  const timeoutMs = options.timeoutMs ?? DEFAULT_TIMEOUT_MS;

  const fetchInit: RequestInit & { next?: { revalidate?: number } } = {
    method: "GET",
    headers: {
      Accept: "application/json",
      "X-Backend-Secret": config.secret,
    },
    signal: AbortSignal.timeout(timeoutMs),
  };

  if (options.revalidate === false || options.revalidate === undefined) {
    fetchInit.cache = "no-store";
  } else {
    fetchInit.next = { revalidate: options.revalidate };
  }

  let response: Response;
  try {
    response = await fetch(targetUrl, fetchInit);
  } catch (error) {
    if (error instanceof DOMException && error.name === "TimeoutError") {
      return {
        ok: false,
        status: 504,
        code: "TIMEOUT",
        message: "Backend request timed out.",
      };
    }
    return {
      ok: false,
      status: 503,
      code: "UNAVAILABLE",
      message: "Backend service is unreachable.",
    };
  }

  if (!response.ok) {
    return mapUpstreamFailure(response.status);
  }

  try {
    const data = (await response.json()) as T;
    return {
      ok: true,
      status: response.status,
      data,
    };
  } catch {
    return {
      ok: false,
      status: 502,
      code: "INVALID_RESPONSE",
      message: "Backend returned an invalid JSON response.",
    };
  }
}
