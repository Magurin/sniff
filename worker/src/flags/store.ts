import type { Community } from "../verdict/types";
import { EMPTY_COMMUNITY } from "../verdict/types";

export { NONCE_TTL_MS } from "./nonce";

export interface VoteRow {
  tokenMint: string;
  voterKey: string;
  wallet: string;
  verified: boolean;
  vote: "scam" | "legit";
  createdAt: string;
}

/** D1-backed storage for used nonces and votes. Reads degrade to empty results without a database. */
export class VoteStore {
  constructor(private readonly db: D1Database | undefined) {}

  get available(): boolean {
    return !!this.db;
  }

  /**
   * Records a verified vote's nonce as used. True the first time, false on a replay (atomic: the
   * primary key decides). Called only after the signature checks out, so junk never reaches D1.
   */
  async markNonceUsed(nonce: string, expiresAtMs: number): Promise<boolean> {
    if (!this.db) return false;
    const row = await this.db
      .prepare("INSERT INTO used_nonces (nonce, expires_at) VALUES (?1, ?2) ON CONFLICT (nonce) DO NOTHING RETURNING nonce")
      .bind(nonce, expiresAtMs)
      .first<{ nonce: string }>();
    return row !== null;
  }

  /** Drops used nonces that have expired anyway (run off the request path, via waitUntil). */
  async cleanupNonces(nowMs: number): Promise<void> {
    if (!this.db) return;
    await this.db.prepare("DELETE FROM used_nonces WHERE expires_at < ?1").bind(nowMs).run();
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
