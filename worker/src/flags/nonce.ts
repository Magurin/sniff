import { isoNow } from "../lib/num";
import { hmac, safeEqual, toHex } from "../lib/secret";

export const NONCE_TTL_MS = 5 * 60 * 1000;
/** Allowed clock skew between isolates for a nonce "issued in the future". */
const SKEW_MS = 60 * 1000;
const LABEL = "vote-nonce";

/**
 * Stateless vote nonce, 32 hex chars as in the contract: 8 random bytes, then the first 8 bytes of
 * HMAC(secret, random|wallet|issuedAt). /auth/nonce writes nothing; /flags recomputes the MAC from
 * the signed message and records the nonce as used only after the signature verifies
 * (VoteStore.markNonceUsed), which keeps it single use. A 64-bit MAC valid for 5 minutes is far
 * beyond online guessing at our rate limits.
 */
export async function issueNonce(secret: string, wallet: string, nowMs: number): Promise<{ nonce: string; issuedAt: string; expiresAt: string }> {
  const issuedAt = isoNow(nowMs);
  const salt = new Uint8Array(8);
  crypto.getRandomValues(salt);
  const r = toHex(salt);
  const nonce = r + (await macFor(secret, r, wallet, issuedAt));
  return { nonce, issuedAt, expiresAt: isoNow(Date.parse(issuedAt) + NONCE_TTL_MS) };
}

async function macFor(secret: string, salt: string, wallet: string, issuedAt: string): Promise<string> {
  return toHex((await hmac(secret, LABEL, `${salt}|${wallet}|${issuedAt}`)).slice(0, 8));
}

/** Expiry (epoch ms) of a nonce we issued to `wallet` at `issuedAt` that is still valid, else null. */
export async function checkNonce(secret: string, nonce: string, wallet: string, issuedAt: string, nowMs: number): Promise<number | null> {
  if (!/^[0-9a-f]{32}$/.test(nonce)) return null;
  const t = Date.parse(issuedAt);
  if (!Number.isFinite(t) || isoNow(t) !== issuedAt) return null;
  if (t > nowMs + SKEW_MS || nowMs - t > NONCE_TTL_MS) return null;
  const mac = await macFor(secret, nonce.slice(0, 16), wallet, issuedAt);
  return safeEqual(nonce.slice(16), mac) ? t + NONCE_TTL_MS : null;
}
