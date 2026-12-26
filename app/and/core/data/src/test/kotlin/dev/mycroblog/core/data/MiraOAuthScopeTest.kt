package dev.mycroblog.core.data

import dev.mycroblog.core.data.auth.OAuthClient
import dev.mycroblog.core.data.auth.OAuthConfig
import dev.mycroblog.core.data.auth.Pkce
import io.ktor.client.engine.mock.MockEngine
import java.net.URI
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Test

class MiraOAuthScopeTest {
    @Test
    fun miraAuthorizationRequestsPushWithoutOtherNewScopes() {
        val engine = MockEngine { error("Authorization URL construction must not use the network") }
        try {
            val client = OAuthClient(engine, OAuthConfig.Default)
            val url = URI(client.authorizeUrl("https://example.org", Pkce.generate(), "test-state"))
            val query = url.rawQuery.split('&').associate {
                URLDecoder.decode(it.substringBefore('='), "UTF-8") to
                    URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            assertEquals(setOf("read", "write", "push"), requireNotNull(query["scope"]).split(' ').toSet())
            assertEquals(OAuthConfig.Default.clientId, query["client_id"])
            assertEquals(OAuthConfig.Default.redirectUri, query["redirect_uri"])
        } finally {
            engine.close()
        }
    }
}
