-- Single-use nonces for vote signatures (5 min TTL, consumed atomically).
CREATE TABLE IF NOT EXISTS nonces (
  nonce      TEXT PRIMARY KEY,
  wallet     TEXT NOT NULL,
  issued_at  TEXT NOT NULL,
  expires_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS nonces_expires ON nonces (expires_at);

-- One row per (token, voter). voter_key is "sgt:<genesis mint>" for verified votes, "wallet:<address>" otherwise.
CREATE TABLE IF NOT EXISTS votes (
  token_mint TEXT NOT NULL,
  voter_key  TEXT NOT NULL,
  wallet     TEXT NOT NULL,
  verified   INTEGER NOT NULL,
  vote       TEXT NOT NULL CHECK (vote IN ('scam', 'legit')),
  created_at TEXT NOT NULL,
  PRIMARY KEY (token_mint, voter_key)
);
CREATE INDEX IF NOT EXISTS votes_wallet ON votes (token_mint, wallet);
