import { Hono } from "hono";
import type { AppVars } from "../app";
import { CgBudgetExceeded } from "../coingecko/client";
import type { Env } from "../env";
import { isAddress } from "../lib/base58";
import { TTL } from "../lib/cache";
import { ApiError } from "../lib/errors";
import { fixed, num, toUi } from "../lib/num";
import { redactRpc, type Services } from "../services";
import { cachedSkrName } from "../solana/names";
import { RpcError } from "../solana/rpc";
import { SKR_MINT, skrBalanceOf } from "../solana/seeker";
import { ATTRIBUTION } from "../verdict/types";

export const seekerRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

export interface SeekerBody {
  wallet: string;
  genesis: { holder: boolean; mint: string | null };
  skr: { amountUi: string; amountRaw: string; valueUsd: string | null } | null;
  skrName: string | null;
  attribution: typeof ATTRIBUTION;
}

/** SKR's USD price from CoinGecko, cached for all wallets; null when CoinGecko has none or is unavailable. */
async function skrPriceUsd(s: Services): Promise<number | null> {
  const key = `skrprice:${SKR_MINT}`;
  const cached = await s.cache.get<{ usd: number | null }>(key);
  if (cached) return cached.usd;
  try {
    const r = await s.cg.token(SKR_MINT);
    if (!r.ok) {
      console.warn("SKR price lookup failed", r.status, r.message);
      return null;
    }
    const usd = num(r.data?.data?.attributes?.price_usd);
    await s.cache.put(key, { usd }, TTL.skrPrice);
    return usd;
  } catch (e) {
    if (e instanceof CgBudgetExceeded) return null;
    throw e;
  }
}

/** `.skr` name, or null; a failed lookup costs the name, not the whole status. */
async function skrNameOrNull(s: Services, wallet: string): Promise<{ name: string | null; ok: boolean }> {
  try {
    return { name: (await cachedSkrName(s, wallet)).skr, ok: true };
  } catch (e) {
    console.warn("skr name lookup failed", e instanceof RpcError ? e.message : "error");
    return { name: null, ok: false };
  }
}

/**
 * v1.3 Seeker status: Genesis Token (the same check as verified votes), SKR balance priced with CoinGecko,
 * and the wallet's `.skr` name. Genesis Token and balance failures are errors (a wrong badge would mislead);
 * the price and the name degrade to null and the answer is then cached briefly.
 */
seekerRoutes.get("/:wallet", async (c) => {
  const s = c.var.services;
  const wallet = (c.req.param("wallet") ?? "").trim();
  if (!isAddress(wallet)) throw new ApiError("BAD_REQUEST", "wallet must be a base58 Solana address (32 bytes).");
  const key = `seeker:${wallet}`;
  const cached = await s.cache.get<SeekerBody>(key);
  if (cached) return c.json(cached);

  const [genesisMint, balance, name] = await Promise.all([
    s.sgt
      ? s.sgt(wallet).catch((e: unknown) => {
          console.warn("genesis token check failed", redactRpc(String(e), s.env.SOLANA_RPC_URL));
          throw new ApiError("UPSTREAM", "Genesis Token check failed.");
        })
      : Promise.resolve(null),
    skrBalanceOf(s, wallet).catch((e: unknown) => {
      // Never echo RPC error text verbatim: it can carry the provider URL.
      throw new ApiError("UPSTREAM", e instanceof RpcError ? e.message : "SKR balance lookup failed.");
    }),
    skrNameOrNull(s, wallet),
  ]);

  let skr: SeekerBody["skr"] = null;
  let priced = true;
  if (balance) {
    const amountUi = toUi(balance.raw.toString(), balance.decimals);
    const price = await skrPriceUsd(s);
    priced = price !== null;
    skr = { amountUi, amountRaw: balance.raw.toString(), valueUsd: price !== null ? fixed(Number(amountUi) * price, 2) : null };
  }
  const body: SeekerBody = {
    wallet,
    genesis: { holder: genesisMint !== null, mint: genesisMint },
    skr,
    skrName: name.name,
    attribution: { ...ATTRIBUTION },
  };
  await s.cache.put(key, body, priced && name.ok ? TTL.seeker : TTL.partial);
  return c.json(body);
});
