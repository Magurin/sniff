import { CoinGeckoClient } from "../coingecko/client";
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
}

/**
 * Per-request view of `s` whose outbound fetches are counted and refused past `max`. A refused fetch
 * looks like a network failure, so callers degrade the way they already do (CoinGecko: `ok: false`,
 * RPC: RpcError) and the request can never go over the platform limit, retries included.
 */
export function withBudget(s: Services, max = SUBREQUEST_BUDGET): Budgeted {
  let used = 0;
  const f = ((input: RequestInfo | URL, init?: RequestInit) => {
    if (used >= max) return Promise.reject(new BudgetExhausted());
    used++;
    return s.fetch(input, init);
  }) as typeof fetch;
  return { s: { ...s, cg: new CoinGeckoClient(s.env, { fetch: f }), fetch: f }, used: () => used };
}
