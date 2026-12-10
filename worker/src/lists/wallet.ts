import { MULTI_MAX } from "../coingecko/client";
import { idToAddress, isPool, type PoolResource, type TokenAttributes } from "../coingecko/types";
import { ApiError } from "../lib/errors";
import { fixed, toUi } from "../lib/num";
import type { Services } from "../services";
import { rpcCall, rpcUrlsOf, RpcError, TOKEN_2022_PROGRAM, TOKEN_PROGRAM } from "../solana/rpc";
import { withBudget } from "./budget";
import { addLevels, itemFromToken, mapLimit, type TokenListItem } from "./items";

export interface WalletItem extends TokenListItem {
  amountUi: string;
  amountRaw: string;
  decimals: number;
  valueUsd: string | null;
}

export const WALLET_MAX_ITEMS = 50;
/** Fast verdicts per wallet: the 15 most valuable priced tokens (2 CoinGecko calls each). */
export const WALLET_LEVELS = 15;
/** tokens/multi calls per wallet (30 mints each); mints past that are left out and `truncated` is set. */
export const WALLET_PRICE_CHUNKS = 3;
/** Priced balances worth less than this are dust. */
export const DUST_USD = 0.01;

interface ParsedTokenAccount {
  account: {
    data: {
      parsed?: {
        info?: {
          mint?: string;
          tokenAmount?: { amount?: string; decimals?: number };
        };
      };
    };
  };
}

export interface Balance {
  mint: string;
  raw: bigint;
  decimals: number;
}

/** All non-zero SPL Token and Token-2022 balances of `owner`, summed per mint. */
export async function walletBalances(s: Services, owner: string): Promise<Balance[]> {
  const urls = rpcUrlsOf(s.env);
  const fetchProgram = (programId: string) =>
    rpcCall<{ value: ParsedTokenAccount[] }>(s.fetch, urls, "getTokenAccountsByOwner", [owner, { programId }, { encoding: "jsonParsed", commitment: "confirmed" }]);
  let results: Array<{ value: ParsedTokenAccount[] }>;
  try {
    results = await Promise.all([fetchProgram(TOKEN_PROGRAM), fetchProgram(TOKEN_2022_PROGRAM)]);
  } catch (e) {
    // A wallet view missing one program's tokens would mislead; fail and let the client retry.
    throw new ApiError("UPSTREAM", e instanceof RpcError ? e.message : "Solana RPC failed.");
  }
  const byMint = new Map<string, Balance>();
  for (const acc of results.flatMap((r) => r?.value ?? [])) {
    const info = acc.account?.data?.parsed?.info;
    const amount = info?.tokenAmount?.amount;
    const decimals = info?.tokenAmount?.decimals;
    if (!info?.mint || typeof amount !== "string" || !/^\d+$/.test(amount) || typeof decimals !== "number") continue;
    const raw = BigInt(amount);
    if (raw === 0n) continue;
    const b = byMint.get(info.mint);
    if (b) b.raw += raw;
    else byMint.set(info.mint, { mint: info.mint, raw, decimals });
  }
  return [...byMint.values()];
}

/** Token attributes and top pools for each address CoinGecko knows, 30 per call. A failed chunk leaves its tokens unpriced. */
async function priceTokens(s: Services, mints: string[]): Promise<Map<string, { token: TokenAttributes; pools: PoolResource[] }>> {
  const chunks: string[][] = [];
  for (let i = 0; i < mints.length; i += MULTI_MAX) chunks.push(mints.slice(i, i + MULTI_MAX));
  const out = new Map<string, { token: TokenAttributes; pools: PoolResource[] }>();
  await mapLimit(chunks, 3, async (chunk) => {
    const r = await s.cg.tokensMulti(chunk);
    if (!r.ok) {
      console.warn("tokens/multi failed", r.status, r.message);
      return;
    }
    const pools = new Map<string, PoolResource>();
    for (const inc of r.data.included ?? []) if (isPool(inc)) pools.set(inc.id, inc);
    for (const t of r.data.data ?? []) {
      const addr = t.attributes?.address ?? idToAddress(t.id);
      if (!addr) continue;
      const refs = t.relationships?.top_pools?.data ?? [];
      out.set(addr, { token: { ...t.attributes, address: addr }, pools: refs.map((ref) => pools.get(ref.id)).filter((p): p is PoolResource => !!p) });
    }
  });
  return out;
}

/** Exact raw/10^decimals as a float, for USD value only. */
function uiNumber(raw: bigint, decimals: number): number {
  return Number(toUi(raw.toString(), decimals));
}

/**
 * Subrequests stay under the Free plan's 50 per request (see `withBudget`): 2 RPC calls (4 with the
 * public fallback), ≤ 3 tokens/multi calls and ≤ 15 fast verdicts × 2 calls.
 */
export async function walletTokens(parent: Services, owner: string): Promise<{ items: WalletItem[]; truncated: boolean }> {
  const { s } = withBudget(parent);
  const all = await walletBalances(s, owner);
  // Fungible balances first: unpriced 0-decimal tokens (NFTs) are dropped anyway.
  const ordered = [...all].sort((a, b) => Number(b.decimals > 0) - Number(a.decimals > 0));
  const balances = ordered.slice(0, WALLET_PRICE_CHUNKS * MULTI_MAX);
  const skipped = all.length > balances.length;
  const priced = balances.length ? await priceTokens(s, balances.map((b) => b.mint)) : new Map();

  const items: WalletItem[] = [];
  for (const b of balances) {
    const p = priced.get(b.mint);
    const amountUi = toUi(b.raw.toString(), b.decimals);
    if (!p) {
      // Unknown to CoinGecko: keep fungible balances unpriced; 0-decimal tokens are NFTs.
      if (b.decimals === 0) continue;
      items.push({
        mint: b.mint, name: "Unknown token", symbol: "?", imageUrl: null, poolAddress: null, dex: null, poolCreatedAt: null,
        priceUsd: null, priceChangeH24: null, liquidityUsd: null, volume24hUsd: null, level: null, headline: null,
        amountUi, amountRaw: b.raw.toString(), decimals: b.decimals, valueUsd: null,
      });
      continue;
    }
    const base = itemFromToken(p.token, p.pools);
    const price = base.priceUsd !== null ? Number(base.priceUsd) : null;
    const value = price !== null ? uiNumber(b.raw, b.decimals) * price : null;
    if (value !== null && value < DUST_USD) continue;
    items.push({ ...base, amountUi, amountRaw: b.raw.toString(), decimals: b.decimals, valueUsd: fixed(value, 2) });
  }

  // USD value desc; unpriced balances after priced ones, then by mint for a stable order.
  items.sort((a, b) => {
    const va = a.valueUsd === null ? -1 : Number(a.valueUsd);
    const vb = b.valueUsd === null ? -1 : Number(b.valueUsd);
    return vb - va || (a.mint < b.mint ? -1 : a.mint > b.mint ? 1 : 0);
  });
  const truncated = skipped || items.length > WALLET_MAX_ITEMS;
  const shown = items.slice(0, WALLET_MAX_ITEMS);
  // Verdicts only for tokens CoinGecko knows (others would 404).
  await addLevels(s, shown, WALLET_LEVELS, (i) => i.priceUsd !== null || i.poolAddress !== null);
  return { items: shown, truncated };
}
