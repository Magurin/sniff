import { ApiError } from "../lib/errors";

export const JUP_BASE = "https://api.jup.ag/swap/v2";
export const WSOL_MINT = "So11111111111111111111111111111111111111112";

/** GET /swap/v2/order response (fields Sniff reads). */
export interface JupOrder {
  requestId?: string;
  transaction?: string | null;
  inputMint?: string;
  outputMint?: string;
  /** minimum output after slippage, raw units */
  otherAmountThreshold?: string;
  slippageBps?: number;
  lastValidBlockHeight?: string | number;
  inAmount?: string;
  outAmount?: string;
  /** percentage points, negative = worse (e.g. -0.1 = -0.1%) */
  priceImpact?: number;
  /** deprecated decimal ratio */
  priceImpactPct?: string;
  feeBps?: number;
  router?: string;
  swapType?: string;
  errorCode?: number;
  errorMessage?: string;
  error?: string;
}

/** POST /swap/v2/execute response. */
export interface JupExecute {
  status?: "Success" | "Failed";
  signature?: string;
  error?: string;
  code?: number;
  totalOutputAmount?: string;
  outputAmountResult?: string;
}

export interface JupiterOptions {
  apiKey?: string;
  fetch: typeof fetch;
  /** /order timeout (default 15 s). */
  timeoutMs?: number;
  /** /execute timeout (default EXECUTE_TIMEOUT_MS). */
  executeTimeoutMs?: number;
}

/** Jupiter's /execute waits for the transaction to land (or expire, ~60-90 s of blockhash life). */
export const EXECUTE_TIMEOUT_MS = 55_000;

export class JupiterClient {
  constructor(private readonly o: JupiterOptions) {}

  private headers(json = false): Record<string, string> {
    const h: Record<string, string> = { accept: "application/json" };
    if (json) h["content-type"] = "application/json";
    if (this.o.apiKey) h["x-api-key"] = this.o.apiKey;
    return h;
  }

  private async call<T>(url: string, init: RequestInit, timeoutMs: number): Promise<{ status: number; body: T | null }> {
    let res: Response;
    try {
      res = await this.o.fetch(url, { ...init, signal: AbortSignal.timeout(timeoutMs) });
    } catch (e) {
      throw new ApiError("UPSTREAM", `Jupiter unreachable: ${(e as Error)?.name ?? String(e)}`);
    }
    let body: T | null = null;
    try {
      body = (await res.json()) as T;
    } catch {
      /* non-JSON */
    }
    return { status: res.status, body };
  }

  /** `amount` is in raw units of `inputMint`. */
  async order(p: { inputMint: string; outputMint: string; amount: string; taker: string }): Promise<JupOrder> {
    const qs = new URLSearchParams({ inputMint: p.inputMint, outputMint: p.outputMint, amount: p.amount, taker: p.taker });
    const { status, body } = await this.call<JupOrder>(`${JUP_BASE}/order?${qs}`, { headers: this.headers() }, this.o.timeoutMs ?? 15_000);
    if (status >= 400 || !body) {
      const msg = body?.errorMessage ?? body?.error ?? `HTTP ${status}`;
      if (status === 400) throw new ApiError("BAD_REQUEST", `Jupiter rejected the order: ${msg}`);
      throw new ApiError("UPSTREAM", `Jupiter order failed: ${msg}`);
    }
    return body;
  }

  async execute(p: { requestId: string; signedTransaction: string }): Promise<JupExecute> {
    const { status, body } = await this.call<JupExecute>(`${JUP_BASE}/execute`, {
      method: "POST",
      headers: this.headers(true),
      body: JSON.stringify({ signedTransaction: p.signedTransaction, requestId: p.requestId }),
    }, this.o.executeTimeoutMs ?? EXECUTE_TIMEOUT_MS);
    if (!body) throw new ApiError("UPSTREAM", `Jupiter execute failed: HTTP ${status}`);
    if (status >= 500 && !body.status) throw new ApiError("UPSTREAM", `Jupiter execute failed: ${body.error ?? `HTTP ${status}`}`);
    return body;
  }
}

/** What an order spends: SOL (a buy), SKR (a v1.3 buy paid with SKR), or the token being sold. */
export type Spend = "SOL" | "SKR" | "token";

/**
 * Maps an /order response without a transaction to a contract error.
 * Aggregator routers (metis/dflow/okx): 1 = insufficient funds, 2 = insufficient SOL for gas, 3 = below gasless minimum.
 * JupiterZ: 1 = insufficient balance, 2 = missing token account, 3 = quote could not be built.
 * Code 1 means not enough of what the order spends; when that is not SOL (a sale, or a buy paid with SKR),
 * code 2 means not enough SOL for fees. All map to INSUFFICIENT_SOL (the contract's single balance error)
 * with a message naming the asset.
 */
export function orderError(o: JupOrder, spend: Spend = "SOL"): ApiError {
  const msg = o.errorMessage ?? o.error ?? "Jupiter could not build a transaction.";
  const rfq = (o.router ?? o.swapType ?? "").toLowerCase() === "jupiterz" || o.swapType === "rfq";
  const short =
    spend === "SOL"
      ? "Not enough SOL for this amount plus fees."
      : spend === "SKR"
        ? "Not enough SKR in the wallet for this amount."
        : "Not enough of the token in the wallet for this amount.";
  if (o.errorCode === 1) return new ApiError("INSUFFICIENT_SOL", `${short} (${msg})`);
  if (o.errorCode === 2 && !rfq) {
    return new ApiError("INSUFFICIENT_SOL", spend === "SOL" ? `${short} (${msg})` : `Not enough SOL to pay network fees. (${msg})`);
  }
  return new ApiError("UPSTREAM", `Jupiter could not build the swap: ${msg}${o.errorCode !== undefined ? ` (code ${o.errorCode})` : ""}`);
}
