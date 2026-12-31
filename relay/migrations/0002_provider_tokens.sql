-- The token that the relay names itself to APNs with. Every isolate of the Worker uses the same one: APNs refuses
-- tokens that are renewed more often than every 20 minutes. It is a signed statement that ends after an hour, not a key.
CREATE TABLE provider_tokens (
  -- The team and the ID of the key that signed it.
  signer TEXT PRIMARY KEY,
  value TEXT NOT NULL,
  -- Unix seconds, the "iat" claim.
  issued_at INTEGER NOT NULL
);
