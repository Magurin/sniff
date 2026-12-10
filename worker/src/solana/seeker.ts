import type { Services } from "../services";
import { rpcCall, rpcUrlsOf } from "./rpc";

/** Seeker's SKR token (SPL). */
export const SKR_MINT = "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3";

export interface SkrBalance {
  raw: bigint;
  decimals: number;
}

interface ParsedAccount {
  account?: { data?: { parsed?: { info?: { mint?: string; tokenAmount?: { amount?: string; decimals?: number } } } } };
}

/**
 * SKR held by `owner`, summed over its token accounts, or null when it holds none. One RPC call: the `mint`
 * filter matches accounts of whichever token program owns the mint, so Token-2022 needs no second query.
 * Throws RpcError on RPC failure.
 */
export async function skrBalanceOf(s: Services, owner: string): Promise<SkrBalance | null> {
  const r = await rpcCall<{ value?: ParsedAccount[] }>(s.fetch, rpcUrlsOf(s.env), "getTokenAccountsByOwner", [
    owner,
    { mint: SKR_MINT },
    { encoding: "jsonParsed", commitment: "confirmed" },
  ]);
  let raw = 0n;
  let decimals: number | null = null;
  for (const acc of r?.value ?? []) {
    const info = acc.account?.data?.parsed?.info;
    const amount = info?.tokenAmount?.amount;
    const d = info?.tokenAmount?.decimals;
    if (info?.mint !== SKR_MINT || typeof amount !== "string" || !/^\d+$/.test(amount) || typeof d !== "number") continue;
    raw += BigInt(amount);
    decimals = d;
  }
  return raw > 0n && decimals !== null ? { raw, decimals } : null;
}
