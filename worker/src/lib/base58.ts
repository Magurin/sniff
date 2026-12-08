import { getBase58Encoder, getBase58Decoder } from "@solana/kit";

const BASE58_RE = /^[1-9A-HJ-NP-Za-km-z]+$/;

/** base58 string -> bytes, or null if not valid base58. */
export function decodeBase58(s: string): Uint8Array | null {
  if (!BASE58_RE.test(s)) return null;
  try {
    return new Uint8Array(getBase58Encoder().encode(s));
  } catch {
    return null;
  }
}

export function encodeBase58(bytes: Uint8Array): string {
  return getBase58Decoder().decode(bytes);
}

/** A Solana address: 32–44 base58 chars that decode to exactly 32 bytes. */
export function isAddress(s: unknown): s is string {
  if (typeof s !== "string" || s.length < 32 || s.length > 44) return false;
  const b = decodeBase58(s);
  return b !== null && b.length === 32;
}
