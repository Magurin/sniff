import { kitTransport } from "./rpc";

/**
 * `.skr` name of a wallet via @solana-mobile/skr-domain: the wallet's primary name (a choice the wallet
 * made, checked forward so a transferred or expired name is not returned), else the first of its names.
 * Returns null when the wallet has none. RPC failures of the primary lookup propagate; the fallback
 * listing (getProgramAccounts, disabled on some providers) is best effort.
 */
export async function skrNameOf(fetchFn: typeof fetch, rpcUrls: string[], wallet: string): Promise<string | null> {
  const [{ createSolanaRpcFromTransport, address }, skr] = await Promise.all([import("@solana/kit"), import("@solana-mobile/skr-domain")]);
  const rpc = createSolanaRpcFromTransport(kitTransport(fetchFn, rpcUrls));
  const owner = address(wallet);
  const primary = await skr.getPrimarySkrDomain(rpc, owner);
  if (primary) return primary;
  try {
    return (await skr.getSkrDomains(rpc, owner))[0] ?? null;
  } catch (e) {
    console.warn("skr name listing failed", (e as Error)?.message ?? String(e));
    return null;
  }
}
