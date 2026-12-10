import { encodeBase58 } from "../lib/base58";
import { hmac, safeEqual, toBase64Url } from "../lib/secret";

/** How long an order issued by /swap/order or /swap/sell may be executed through us. */
export const ORDER_TTL_SEC = 180;

const LABEL = "swap-order";

/**
 * Wraps Jupiter's requestId into a token the Worker can check statelessly on /execute:
 * `<jupiter requestId>.<expiry unix sec>.<HMAC(requestId|taker|expiry)>`. Clients treat requestId as
 * opaque (contract), so nothing changes for them; no storage means any isolate or data center can
 * verify it. The taker is not in the token: /execute reads the transaction's required signers and accepts
 * the order when one of them is the taker it was built for. On gasless and Jupiter Z (RFQ) routes the fee
 * payer (first key) is Jupiter or the market maker, so the taker is a required signer but not key 0.
 */
export async function wrapRequestId(secret: string, requestId: string, taker: string, nowMs: number): Promise<string> {
  const exp = Math.floor(nowMs / 1000) + ORDER_TTL_SEC;
  const mac = toBase64Url((await hmac(secret, LABEL, `${requestId}|${taker}|${exp}`)).slice(0, 16));
  return `${requestId}.${exp}.${mac}`;
}

/** Jupiter's requestId if `token` was issued by us for `taker` and has not expired, else null. */
export async function unwrapRequestId(secret: string, token: string, taker: string, nowMs: number): Promise<string | null> {
  const j = token.lastIndexOf(".");
  const i = j > 0 ? token.lastIndexOf(".", j - 1) : -1;
  if (i <= 0) return null;
  const requestId = token.slice(0, i);
  const expRaw = token.slice(i + 1, j);
  const mac = token.slice(j + 1);
  if (!/^\d{1,12}$/.test(expRaw)) return null;
  const exp = Number(expRaw);
  if (exp * 1000 < nowMs || exp * 1000 > nowMs + (ORDER_TTL_SEC + 60) * 1000) return null;
  const want = toBase64Url((await hmac(secret, LABEL, `${requestId}|${taker}|${exp}`)).slice(0, 16));
  return safeEqual(mac, want) ? requestId : null;
}

function base64ToBytes(b64: string): Uint8Array | null {
  try {
    const bin = atob(b64);
    const out = new Uint8Array(bin.length);
    for (let k = 0; k < bin.length; k++) out[k] = bin.charCodeAt(k);
    return out;
  } catch {
    return null;
  }
}

/** Solana compact-u16 at `off`: [value, next offset], or null. */
function shortVec(b: Uint8Array, off: number): [number, number] | null {
  let v = 0;
  for (let k = 0; k < 3; k++) {
    const x = b[off + k];
    if (x === undefined) return null;
    v |= (x & 0x7f) << (7 * k);
    if ((x & 0x80) === 0) return [v, off + k + 1];
  }
  return null;
}

/** Most required signers read from a transaction; real swaps have 1–3. */
export const MAX_SIGNERS = 8;

/**
 * Required signers (the first `numRequiredSignatures` static account keys, fee payer first) of a serialized
 * legacy or v0 transaction, base58; null if malformed.
 */
export function requiredSignersOf(signedTxBase64: string): string[] | null {
  const b = base64ToBytes(signedTxBase64);
  if (!b) return null;
  const sigs = shortVec(b, 0);
  if (!sigs || sigs[0] < 1) return null;
  let off = sigs[1] + 64 * sigs[0];
  const first = b[off];
  if (first === undefined) return null;
  if (first & 0x80) {
    if ((first & 0x7f) !== 0) return null; // only v0 exists
    off++;
  }
  const required = b[off];
  if (required === undefined || required < 1) return null;
  off += 3; // header: required signatures, readonly signed, readonly unsigned
  const keys = shortVec(b, off);
  if (!keys || keys[0] < required) return null;
  const out: string[] = [];
  for (let k = 0; k < Math.min(required, MAX_SIGNERS); k++) {
    const key = b.slice(keys[1] + 32 * k, keys[1] + 32 * (k + 1));
    if (key.length !== 32) return null;
    out.push(encodeBase58(key));
  }
  return out;
}

/** Fee payer (first account key) of a serialized legacy or v0 transaction, base58; null if malformed. */
export function feePayerOf(signedTxBase64: string): string | null {
  return requiredSignersOf(signedTxBase64)?.[0] ?? null;
}
