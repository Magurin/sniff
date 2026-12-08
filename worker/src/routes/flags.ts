import { Hono } from "hono";
import type { AppVars } from "../app";
import type { Env } from "../env";
import { NONCE_TTL_MS } from "../flags/store";
import { parseVoteMessage, randomNonce, verifyEd25519 } from "../flags/verify";
import { isAddress } from "../lib/base58";
import { ApiError } from "../lib/errors";
import { isoNow } from "../lib/num";
import { redactRpc } from "../services";

export const flagRoutes = new Hono<{ Bindings: Env; Variables: AppVars }>();

async function jsonBody(req: { json: () => Promise<unknown> }): Promise<Record<string, unknown>> {
  try {
    const b = await req.json();
    if (b && typeof b === "object" && !Array.isArray(b)) return b as Record<string, unknown>;
  } catch {
    /* fallthrough */
  }
  throw new ApiError("BAD_REQUEST", "Body must be a JSON object.");
}

function requireDb(available: boolean): void {
  if (!available) throw new ApiError("UPSTREAM", "Vote storage is not configured.");
}

flagRoutes.post("/auth/nonce", async (c) => {
  const s = c.var.services;
  const body = await jsonBody(c.req);
  if (!isAddress(body.wallet)) throw new ApiError("BAD_REQUEST", "wallet must be a base58 Solana address.");
  requireDb(s.votes.available);
  const now = s.now();
  const nonce = randomNonce();
  const issuedAt = isoNow(now);
  const expiresAtMs = now + NONCE_TTL_MS;
  await s.votes.putNonce(nonce, body.wallet, issuedAt, expiresAtMs);
  return c.json({ nonce, issuedAt, expiresAt: isoNow(expiresAtMs) });
});

flagRoutes.post("/flags", async (c) => {
  const s = c.var.services;
  const b = await jsonBody(c.req);
  const { mint, vote, wallet, message, signature } = b;
  if (!isAddress(mint)) throw new ApiError("BAD_REQUEST", "mint must be a base58 Solana address.");
  if (!isAddress(wallet)) throw new ApiError("BAD_REQUEST", "wallet must be a base58 Solana address.");
  if (vote !== "scam" && vote !== "legit") throw new ApiError("BAD_REQUEST", "vote must be scam or legit.");
  if (typeof message !== "string" || typeof signature !== "string") throw new ApiError("BAD_REQUEST", "message and signature are required strings.");
  requireDb(s.votes.available);

  const parsed = parseVoteMessage(message);
  if (!parsed) throw new ApiError("INVALID_SIGNATURE", "Message does not match the Sniff vote format.");
  if (parsed.mint !== mint || parsed.vote !== vote) throw new ApiError("INVALID_SIGNATURE", "Message fields do not match the request.");
  if (!(await verifyEd25519(wallet, message, signature))) throw new ApiError("INVALID_SIGNATURE", "Signature is not valid for this wallet.");

  const issued = await s.votes.consumeNonce(parsed.nonce, wallet, s.now());
  if (issued === null) throw new ApiError("INVALID_SIGNATURE", "Nonce is unknown, expired or already used.");
  if (issued !== parsed.issued) throw new ApiError("INVALID_SIGNATURE", "Message issued time does not match the nonce.");

  let sgtMint: string | null = null;
  if (s.sgt) {
    try {
      sgtMint = await s.sgt(wallet);
    } catch (e) {
      // RPC trouble must not block the vote; it is stored as unverified.
      console.warn("genesis token check failed", redactRpc(String(e), s.env.SOLANA_RPC_URL));
    }
  }
  const verified = sgtMint !== null;
  await s.votes.putVote({
    tokenMint: mint,
    voterKey: verified ? `sgt:${sgtMint}` : `wallet:${wallet}`,
    wallet,
    verified,
    vote,
    createdAt: isoNow(s.now()),
  });
  // A new vote changes the community block of cached verdicts; they read it fresh, so no purge is needed.
  return c.json({ community: await s.votes.community(mint), verified });
});
