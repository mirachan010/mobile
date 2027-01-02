package dev.mycroblog.core.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.mycroblog.core.data.auth.OAuthClient
import dev.mycroblog.core.data.auth.OAuthConfig
import dev.mycroblog.core.data.auth.Tokens
import dev.mycroblog.core.data.store.StoreDatabase
import dev.mycroblog.core.model.SignedInAccount
import io.ktor.client.engine.HttpClientEngine

/** The accounts of an app in which only [account] is signed in, with tokens that do not expire. */
internal suspend fun signedIn(
    account: SignedInAccount,
    engine: HttpClientEngine,
    database: StoreDatabase,
    preferences: ReaderPreferences,
): AccountRepository {
    preferences.store.edit { it[stringPreferencesKey("accounts")] = storeJson().encodeToString(listOf(account)) }
    val vault = MemoryVault()
    vault.write(account.context.key, Tokens("access", "refresh", Long.MAX_VALUE))
    return AccountRepository(
        engine,
        preferences.store,
        vault,
        OAuthClient(engine, OAuthConfig.Default),
        database,
        ReaderRepository(engine, preferences.store),
        CountingRevocations(),
    )
}
