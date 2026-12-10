-- Vote nonces are stateless HMAC tokens now (src/flags/nonce.ts): /auth/nonce writes nothing.
-- A nonce is recorded here only once a vote with a valid signature uses it (replay protection),
-- and dropped after it expires.
CREATE TABLE IF NOT EXISTS used_nonces (
  nonce      TEXT PRIMARY KEY,
  expires_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS used_nonces_expires ON used_nonces (expires_at);

DROP TABLE IF EXISTS nonces;
