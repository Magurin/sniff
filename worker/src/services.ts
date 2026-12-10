import { cgDailyBudget, CoinGeckoClient } from "./coingecko/client";
import { analystEnabled, envInt, type Env } from "./env";
import { VoteStore } from "./flags/store";
import { Cache, DEFAULT_SUBREQUEST_LIMIT, defaultEdgeStore, newScope, type EdgeStore, type RequestScope } from "./lib/cache";
import { isHttpUrl } from "./solana/rpc";

export interface SgtChecker {
  /** Seeker Genesis Token mint held by `wallet`, or null. Throws on RPC failure. */
  (wallet: string): Promise<string | null>;
}

export interface Services {
  env: Env;
  cg: CoinGeckoClient;
  cache: Cache;
  votes: VoteStore;
  analyst: boolean;
  fetch: typeof fetch;
  now: () => number;
  /** null when SOLANA_RPC_URL is not configured. */
  sgt: SgtChecker | null;
  /** Workers Cache API (null in Node/tests unless injected). */
  edge: EdgeStore | null;
  /** Set on the per-request view (see `forRequest`). */
  scope?: RequestScope;
}

export interface ServiceOverrides {
  fetch?: typeof fetch;
  now?: () => number;
  sgt?: SgtChecker | null;
  /** Cache API stand-in (tests); default: `caches.default` when the runtime has it. */
  edge?: EdgeStore | null;
}

async function defaultSgtChecker(rpcUrl: string): Promise<SgtChecker> {
  const [{ createSolanaRpc, address }, { getSeekerGenesisTokens }] = await Promise.all([
    import("@solana/kit"),
    import("@solana-mobile/skr-genesis-token"),
  ]);
  const rpc = createSolanaRpc(rpcUrl);
  return async (wallet) => {
    const tokens = await getSeekerGenesisTokens(rpc, address(wallet), { abortSignal: AbortSignal.timeout(5000) });
    return tokens[0]?.mint ?? null;
  };
}

/** Strip the RPC URL and any api-key style query values from a log line. */
export function redactRpc(text: string, rpcUrl: string | undefined): string {
  let out = text;
  if (rpcUrl) out = out.split(rpcUrl).join("[rpc]");
  return out.replace(/((?:api[-_]?key|token|key)=)[^&\s"']+/gi, "$1[redacted]");
}

export function makeServices(env: Env, o: ServiceOverrides = {}): Services {
  const fetchFn = o.fetch ?? ((input: RequestInfo | URL, init?: RequestInit) => fetch(input, init));
  const now = o.now ?? Date.now;
  let sgt: SgtChecker | null;
  if (o.sgt !== undefined) sgt = o.sgt;
  else if (env.SOLANA_RPC_URL && isHttpUrl(env.SOLANA_RPC_URL)) {
    const url = env.SOLANA_RPC_URL;
    let checker: Promise<SgtChecker> | null = null;
    sgt = async (wallet) => (await (checker ??= defaultSgtChecker(url)))(wallet);
  } else {
    // Never echo the value: it usually carries the provider's API key.
    if (env.SOLANA_RPC_URL) console.warn("SOLANA_RPC_URL is not an http(s) URL; Genesis Token check is off");
    sgt = null;
  }

  const edge = o.edge !== undefined ? o.edge : defaultEdgeStore();
  return {
    env,
    cg: new CoinGeckoClient(env, { fetch: fetchFn, budget: cgDailyBudget(env, now) }),
    cache: new Cache(env.CACHE, now, edge),
    edge,
    votes: new VoteStore(env.DB),
    analyst: analystEnabled(env),
    fetch: fetchFn,
    now,
    sgt,
  };
}

/**
 * Per-request view of the per-isolate services: fetch, CoinGecko and Cache API calls count toward
 * this request's subrequest limit, and cache writes go to `waitUntil` when the runtime gives one.
 */
export function forRequest(base: Services, waitUntil?: (p: Promise<unknown>) => void): Services {
  const scope = newScope(envInt(base.env.SUBREQUEST_LIMIT, DEFAULT_SUBREQUEST_LIMIT), waitUntil);
  const counted = ((input: RequestInfo | URL, init?: RequestInit) => {
    scope.used++;
    return base.fetch(input, init);
  }) as typeof fetch;
  return { ...base, fetch: counted, cg: base.cg.withFetch(counted), cache: base.cache.scoped(scope), scope };
}
