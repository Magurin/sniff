import type { Env } from "../env";

const DEV_SECRET = "sniff-dev-only-secret-do-not-use-in-production";
let warned = false;

/**
 * Key material for stateless server tokens (vote nonces, swap order ids).
 * NONCE_SECRET when set; else derived from COINGECKO_API_KEY, which every production deployment has
 * and which never leaves the Worker; else a fixed dev value (local runs and tests only).
 */
export function serverSecret(env: Env): string {
  if (env.NONCE_SECRET) return env.NONCE_SECRET;
  if (env.COINGECKO_API_KEY) return `derived:${env.COINGECKO_API_KEY}`;
  if (!warned) {
    warned = true;
    console.warn("NONCE_SECRET is not set; using the development secret");
  }
  return DEV_SECRET;
}

const keys = new Map<string, Promise<CryptoKey>>();

function hmacKey(secret: string): Promise<CryptoKey> {
  let k = keys.get(secret);
  if (!k) {
    k = crypto.subtle.importKey("raw", new TextEncoder().encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
    if (keys.size > 8) keys.clear();
    keys.set(secret, k);
  }
  return k;
}

/** HMAC-SHA256(secret, `label|data`), raw bytes. The label separates token kinds. */
export async function hmac(secret: string, label: string, data: string): Promise<Uint8Array> {
  const sig = await crypto.subtle.sign("HMAC", await hmacKey(secret), new TextEncoder().encode(`${label}|${data}`));
  return new Uint8Array(sig);
}

export function toHex(b: Uint8Array): string {
  return [...b].map((x) => x.toString(16).padStart(2, "0")).join("");
}

export function toBase64Url(b: Uint8Array): string {
  let s = "";
  for (const x of b) s += String.fromCharCode(x);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** Constant-time string comparison. */
export function safeEqual(a: string, b: string): boolean {
  if (a.length !== b.length) return false;
  let d = 0;
  for (let i = 0; i < a.length; i++) d |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return d === 0;
}
