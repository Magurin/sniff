import type { Env } from "../env";

/**
 * Public mainnet endpoints, tried in order when SOLANA_RPC_URL is not set.
 * api.mainnet-beta.solana.com refuses requests from Cloudflare Workers (it blocks the `CF-Worker` header,
 * locally under `wrangler dev` too), so PublicNode follows it. PublicNode serves light reads such as
 * getAccountInfo (.skr names) but blocks getTokenAccountsByOwner: wallet balances need SOLANA_RPC_URL.
 */
export const PUBLIC_RPC_URL = "https://api.mainnet-beta.solana.com";
export const PUBLICNODE_RPC_URL = "https://solana-rpc.publicnode.com";

export const TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA";
export const TOKEN_2022_PROGRAM = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb";

export function isHttpUrl(v: string): boolean {
  try {
    const u = new URL(v);
    return u.protocol === "https:" || u.protocol === "http:";
  } catch {
    return false;
  }
}

/** [SOLANA_RPC_URL] when it is an http(s) URL, else the public endpoints in fallback order. */
export function rpcUrlsOf(env: Env): string[] {
  const v = env.SOLANA_RPC_URL?.trim();
  return v && isHttpUrl(v) ? [v] : [PUBLIC_RPC_URL, PUBLICNODE_RPC_URL];
}

export class RpcError extends Error {
  constructor(
    message: string,
    /** The endpoint refused this caller or method (403, 429, "blocked"): worth trying the next one. */
    readonly refused = false,
  ) {
    super(message);
  }
}

/** JSON.stringify that writes bigints as plain numbers (kit builds payloads with bigints). */
function stringify(v: unknown): string {
  return JSON.stringify(v, (_k, x) => (typeof x === "bigint" ? `__big:${x}` : x)).replace(/"__big:(-?\d+)"/g, "$1");
}

interface JsonRpcBody {
  result?: unknown;
  error?: { code?: number; message?: string };
}

function isRefusal(body: JsonRpcBody | null): boolean {
  const e = body?.error;
  return !!e && (e.code === 403 || e.code === 429 || /blocked|not allowed|forbidden|too many/i.test(e.message ?? ""));
}

/** POSTs one JSON-RPC payload to one endpoint. Error messages never contain the URL. */
async function postOnce(fetchFn: typeof fetch, url: string, payload: string, signal: AbortSignal | undefined, timeoutMs: number): Promise<JsonRpcBody> {
  const timeout = AbortSignal.timeout(timeoutMs);
  let res: Response;
  try {
    res = await fetchFn(url, {
      method: "POST",
      headers: { "content-type": "application/json", accept: "application/json" },
      body: payload,
      signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
    });
  } catch (e) {
    const name = (e as { name?: string })?.name;
    throw new RpcError(name === "TimeoutError" || name === "AbortError" ? "Solana RPC timed out" : "Solana RPC unreachable");
  }
  let body: JsonRpcBody | null = null;
  try {
    body = (await res.json()) as JsonRpcBody;
  } catch {
    /* non-JSON */
  }
  if (res.status === 403 || res.status === 429 || isRefusal(body)) throw new RpcError(`Solana RPC refused the request (HTTP ${res.status})`, true);
  if (!res.ok) throw new RpcError(`Solana RPC HTTP ${res.status}`);
  if (!body) throw new RpcError("Solana RPC returned invalid JSON");
  return body;
}

/** Tries each endpoint in turn while they refuse; any other failure is final. */
async function post(fetchFn: typeof fetch, urls: string[], payload: unknown, signal: AbortSignal | undefined, timeoutMs: number): Promise<JsonRpcBody> {
  const text = stringify(payload);
  let last: RpcError = new RpcError("No Solana RPC endpoint configured");
  for (const url of urls) {
    try {
      return await postOnce(fetchFn, url, text, signal, timeoutMs);
    } catch (e) {
      if (!(e instanceof RpcError) || !e.refused) throw e;
      last = e;
    }
  }
  throw new RpcError(`${last.message}; public endpoints limit this call, set SOLANA_RPC_URL`, true);
}

let nextId = 1;

/** One JSON-RPC call; throws RpcError on transport or RPC errors. */
export async function rpcCall<T>(fetchFn: typeof fetch, urls: string[], method: string, params: unknown[], timeoutMs = 8000): Promise<T> {
  const body = await post(fetchFn, urls, { jsonrpc: "2.0", id: nextId++, method, params }, undefined, timeoutMs);
  if (body.error) throw new RpcError(`Solana RPC ${method} failed: ${body.error.message ?? body.error.code ?? "error"}`);
  if (!("result" in body)) throw new RpcError(`Solana RPC ${method} returned no result`);
  return body.result as T;
}

/**
 * A `@solana/kit` RpcTransport over `fetchFn` and the endpoint chain, so kit-based libraries (the .skr
 * resolver) use the same injectable fetch as the rest of the worker. JSON-RPC errors other than refusals
 * are returned as-is for kit to raise.
 */
export function kitTransport(fetchFn: typeof fetch, urls: string[], timeoutMs = 8000) {
  return <T>({ payload, signal }: { payload: unknown; signal?: AbortSignal }): Promise<T> =>
    post(fetchFn, urls, payload, signal, timeoutMs) as Promise<T>;
}
