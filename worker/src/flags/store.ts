import type { Community } from "../verdict/types";
import { EMPTY_COMMUNITY } from "../verdict/types";

export const NONCE_TTL_MS = 5 * 60 * 1000;

export interface VoteRow {
  tokenMint: string;
  voterKey: string;
  wallet: string;
  verified: boolean;
  vote: "scam" | "legit";
  createdAt: string;
}

/** D1-backed storage for nonces and votes. Every method degrades to a no-op without a database. */
export class VoteStore {
  constructor(private readonly db: D1Database | undefined) {}

  get available(): boolean {
    return !!this.db;
  }

  async putNonce(nonce: string, wallet: string, issuedAt: string, expiresAtMs: number): Promise<void> {
    if (!this.db) throw new Error("D1 binding DB is not configured");
    await this.db
      .prepare("INSERT INTO nonces (nonce, wallet, issued_at, expires_at) VALUES (?1, ?2, ?3, ?4)")
      .bind(nonce, wallet, issuedAt, expiresAtMs)
      .run();
    // Opportunistic cleanup of expired nonces.
    await this.db.prepare("DELETE FROM nonces WHERE expires_at < ?1").bind(expiresAtMs - 2 * NONCE_TTL_MS).run();
  }

  /** Atomically deletes the nonce if it belongs to `wallet` and is unexpired; returns its issued_at. */
  async consumeNonce(nonce: string, wallet: string, nowMs: number): Promise<string | null> {
    if (!this.db) return null;
    const row = await this.db
      .prepare("DELETE FROM nonces WHERE nonce = ?1 AND wallet = ?2 AND expires_at > ?3 RETURNING issued_at")
      .bind(nonce, wallet, nowMs)
      .first<{ issued_at: string }>();
    return row?.issued_at ?? null;
  }

  /** Upserts the vote and drops any other vote this wallet cast on the token under a different key. */
  async putVote(v: VoteRow): Promise<void> {
    if (!this.db) throw new Error("D1 binding DB is not configured");
    await this.db.batch([
      this.db
        .prepare("DELETE FROM votes WHERE token_mint = ?1 AND wallet = ?2 AND voter_key <> ?3")
        .bind(v.tokenMint, v.wallet, v.voterKey),
      this.db
        .prepare(
          `INSERT INTO votes (token_mint, voter_key, wallet, verified, vote, created_at)
           VALUES (?1, ?2, ?3, ?4, ?5, ?6)
           ON CONFLICT (token_mint, voter_key)
           DO UPDATE SET wallet = excluded.wallet, verified = excluded.verified, vote = excluded.vote, created_at = excluded.created_at`,
        )
        .bind(v.tokenMint, v.voterKey, v.wallet, v.verified ? 1 : 0, v.vote, v.createdAt),
    ]);
  }

  /** Totals include verified votes; verified* is the Seeker Genesis Token subset. */
  async community(tokenMint: string): Promise<Community> {
    if (!this.db) return { ...EMPTY_COMMUNITY };
    try {
      const { results } = await this.db
        .prepare("SELECT vote, verified, COUNT(*) AS n FROM votes WHERE token_mint = ?1 GROUP BY vote, verified")
        .bind(tokenMint)
        .all<{ vote: string; verified: number; n: number }>();
      const c = { ...EMPTY_COMMUNITY };
      for (const r of results ?? []) {
        const n = Number(r.n);
        if (r.vote === "scam") {
          c.scam += n;
          if (r.verified) c.verifiedScam += n;
        } else if (r.vote === "legit") {
          c.legit += n;
          if (r.verified) c.verifiedLegit += n;
        }
      }
      return c;
    } catch (e) {
      console.warn("community query failed", String(e));
      return { ...EMPTY_COMMUNITY };
    }
  }
}
