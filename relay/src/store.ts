// The store of the relay, over the SQL of migrations/. SqlDatabase is the part of
// Cloudflare D1's API the store uses, so D1 binds to it directly on Workers and bun:sqlite through an adapter locally.

export type Platform = "apns" | "fcm";

export interface Registration {
  id: string;
  secretHash: string;
  platform: Platform;
  token: string;
  vapidKey: string | null;
  /** Unix seconds, like every time of the store. */
  createdAt: number;
  endedAt: number | null;
  lastPushAt: number | null;
  lastSender: string | null;
}

/** A signed token that names the relay to APNs. */
export interface ProviderToken {
  value: string;
  issuedAt: number;
}

export interface ProviderTokens {
  current(signer: string): Promise<ProviderToken | null>;
  /**
   * Puts `next` in the place of the token issued at `replaced`, or of none, and answers the one that is current then:
   * that of another isolate, when it was faster.
   */
  renew(signer: string, next: ProviderToken, replaced: number | null): Promise<ProviderToken>;
}

export interface Store extends ProviderTokens {
  create(
    registration: Pick<Registration, "id" | "secretHash" | "platform" | "token" | "vapidKey" | "createdAt">,
  ): Promise<void>;
  get(id: string): Promise<Registration | null>;
  /** Changes the token or the VAPID key; a new token also revives a registration whose token was gone. */
  update(id: string, change: { token?: string; vapidKey?: string }): Promise<void>;
  delete(id: string): Promise<void>;
  recordPush(id: string, at: number, sender: string | null): Promise<void>;
  /**
   * Marks `token` as reported gone by APNs or FCM, and answers whether the registration still has it: the device can
   * have set a new one while the push was under way.
   */
  end(id: string, token: string, at: number): Promise<boolean>;
  /**
   * Removes what ended before endedBefore, and what was created before keylessBefore and still has no VAPID key. A
   * registration that merely gets no pushes stays: its device would not notice that it is gone.
   */
  prune(limits: { endedBefore: number; keylessBefore: number }): Promise<void>;
}

export type SqlValue = string | number | null;

export interface SqlStatement {
  bind(...values: SqlValue[]): SqlStatement;
  first<T = Record<string, unknown>>(): Promise<T | null>;
  run(): Promise<unknown>;
}

export interface SqlDatabase {
  prepare(query: string): SqlStatement;
}

interface Row {
  id: string;
  secret_hash: string;
  platform: Platform;
  token: string;
  vapid_key: string | null;
  created_at: number;
  ended_at: number | null;
  last_push_at: number | null;
  last_sender: string | null;
}

export function createSqlStore(db: SqlDatabase): Store {
  const current = (signer: string) =>
    db
      .prepare("SELECT value, issued_at AS issuedAt FROM provider_tokens WHERE signer = ?")
      .bind(signer)
      .first<ProviderToken>();

  return {
    current,
    async renew(signer, next, replaced) {
      await db
        .prepare(
          "INSERT INTO provider_tokens (signer, value, issued_at) VALUES (?, ?, ?) ON CONFLICT (signer) DO UPDATE SET value = excluded.value, issued_at = excluded.issued_at WHERE issued_at = ?",
        )
        .bind(signer, next.value, next.issuedAt, replaced)
        .run();
      return (await current(signer)) ?? next;
    },
    async create(r) {
      await db
        .prepare(
          "INSERT INTO registrations (id, secret_hash, platform, token, vapid_key, created_at) VALUES (?, ?, ?, ?, ?, ?)",
        )
        .bind(r.id, r.secretHash, r.platform, r.token, r.vapidKey, r.createdAt)
        .run();
    },
    async get(id) {
      const row = await db.prepare("SELECT * FROM registrations WHERE id = ?").bind(id).first<Row>();
      if (!row) return null;
      return {
        id: row.id,
        secretHash: row.secret_hash,
        platform: row.platform,
        token: row.token,
        vapidKey: row.vapid_key,
        createdAt: row.created_at,
        endedAt: row.ended_at,
        lastPushAt: row.last_push_at,
        lastSender: row.last_sender,
      };
    },
    async update(id, change) {
      if (change.token !== undefined) {
        await db
          .prepare("UPDATE registrations SET token = ?, ended_at = NULL WHERE id = ?")
          .bind(change.token, id)
          .run();
      }
      if (change.vapidKey !== undefined) {
        await db.prepare("UPDATE registrations SET vapid_key = ? WHERE id = ?").bind(change.vapidKey, id).run();
      }
    },
    async delete(id) {
      await db.prepare("DELETE FROM registrations WHERE id = ?").bind(id).run();
    },
    async recordPush(id, at, sender) {
      await db
        .prepare("UPDATE registrations SET last_push_at = ?, last_sender = ? WHERE id = ?")
        .bind(at, sender, id)
        .run();
    },
    async end(id, token, at) {
      const ended = await db
        .prepare("UPDATE registrations SET ended_at = ? WHERE id = ? AND token = ? RETURNING id")
        .bind(at, id, token)
        .first();
      return ended !== null;
    },
    async prune({ endedBefore, keylessBefore }) {
      await db
        .prepare("DELETE FROM registrations WHERE ended_at < ? OR (vapid_key IS NULL AND created_at < ?)")
        .bind(endedBefore, keylessBefore)
        .run();
    },
  };
}
