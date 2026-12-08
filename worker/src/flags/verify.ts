import { decodeBase58 } from "../lib/base58";

export type Vote = "scam" | "legit";

export interface VoteMessage {
  mint: string;
  vote: Vote;
  nonce: string;
  issued: string;
}

/** Exact text the wallet signs (LF line endings, no trailing newline). See contracts/api.md. */
export function voteMessage(m: VoteMessage): string {
  return `Sniff vote\nmint: ${m.mint}\nvote: ${m.vote}\nnonce: ${m.nonce}\nissued: ${m.issued}`;
}

const MESSAGE_RE = /^Sniff vote\nmint: ([^\n]+)\nvote: (scam|legit)\nnonce: ([0-9a-f]{32})\nissued: ([^\n]+)$/;

/** Parses a signed vote message; null unless it matches the exact format. */
export function parseVoteMessage(text: string): VoteMessage | null {
  const m = MESSAGE_RE.exec(text);
  if (!m) return null;
  const parsed: VoteMessage = { mint: m[1]!, vote: m[2] as Vote, nonce: m[3]!, issued: m[4]! };
  return voteMessage(parsed) === text ? parsed : null;
}

/** ed25519 verification via WebCrypto (supported by Workers and Node). */
export async function verifyEd25519(walletBase58: string, message: string, signatureBase58: string): Promise<boolean> {
  const pub = decodeBase58(walletBase58);
  const sig = decodeBase58(signatureBase58);
  if (!pub || pub.length !== 32 || !sig || sig.length !== 64) return false;
  try {
    const key = await crypto.subtle.importKey("raw", pub, { name: "Ed25519" }, false, ["verify"]);
    return await crypto.subtle.verify({ name: "Ed25519" }, key, sig, new TextEncoder().encode(message));
  } catch {
    return false;
  }
}

export function randomNonce(): string {
  const b = new Uint8Array(16);
  crypto.getRandomValues(b);
  return [...b].map((x) => x.toString(16).padStart(2, "0")).join("");
}
