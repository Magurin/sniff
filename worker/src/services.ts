import { CoinGeckoClient } from "./coingecko/client";
import { analystEnabled, type Env } from "./env";
import { VoteStore } from "./flags/store";
import { Cache } from "./lib/cache";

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
}

export interface ServiceOverrides {
  fetch?: typeof fetch;
  now?: () => number;
  sgt?: SgtChecker | null;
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

function isHttpUrl(v: string): boolean {
  try {
    const u = new URL(v);
    return u.protocol === "https:" || u.protocol === "http:";
  } catch {
    return false;
  }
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

  return {
    env,
    cg: new CoinGeckoClient(env, { fetch: fetchFn }),
    cache: new Cache(env.CACHE, now),
    votes: new VoteStore(env.DB),
    analyst: analystEnabled(env),
    fetch: fetchFn,
    now,
    sgt,
  };
}
