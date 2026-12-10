import { WRITE_RESERVE } from "../lib/cache";
import type { Services } from "../services";

/**
 * Outbound requests one list request may make. Workers Free allows 50 subrequests per invocation;
 * 45 leaves headroom for the bindings and retries we do not count here.
 */
export const SUBREQUEST_BUDGET = 45;

export class BudgetExhausted extends Error {
  constructor() {
    super("subrequest budget exhausted");
    this.name = "BudgetExhausted";
  }
}

export interface Budgeted {
  /** Services whose CoinGecko client and fetch draw from this budget. Cache and votes are shared. */
  s: Services;
  used: () => number;
  /** Fetches refused so far (over `max`, or into the room left for cache writes): the request's answer is incomplete. */
  refused: () => number;
}

/**
 * Per-request view of `s` whose outbound fetches are counted and refused past `max`. A refused fetch
 * looks like a network failure, so callers degrade the way they already do (CoinGecko: `ok: false`,
 * RPC: RpcError) and the request can never go over the platform limit, retries included.
 * With `cacheWrites`, a fetch is also refused once the request's subrequests (fetches and Cache API calls, see
 * `RequestScope`) reach the point where `Cache.put` stops writing, so fetches never take the room of the writes the
 * request still has to make (see `holdBack`).
 */
export function withBudget(s: Services, max = SUBREQUEST_BUDGET, opts: { cacheWrites?: boolean } = {}): Budgeted {
  let used = 0;
  let refused = 0;
  const refuse = () => {
    refused++;
    return Promise.reject(new BudgetExhausted());
  };
  const f = ((input: RequestInfo | URL, init?: RequestInit) => {
    if (used >= max) return refuse();
    const scope = s.scope;
    if (opts.cacheWrites && scope && scope.used >= scope.limit - WRITE_RESERVE) return refuse();
    used++;
    return s.fetch(input, init);
  }) as typeof fetch;
  return { s: { ...s, cg: s.cg.withFetch(f), fetch: f }, used: () => used, refused: () => refused };
}

/**
 * Holds `n` of the request's subrequests back for writes it makes once its work is done: until the returned release is
 * called, Cache API reads and writes (and fetches through `withBudget(..., { cacheWrites: true })`) stop `n` earlier.
 * Without a request scope (tests, scripts) it does nothing.
 */
export function holdBack(s: Services, n: number): () => void {
  const scope = s.scope;
  if (!scope || n <= 0) return () => {};
  scope.limit -= n;
  let held = true;
  return () => {
    if (held) scope.limit += n;
    held = false;
  };
}
