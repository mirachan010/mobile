package dev.mycroblog.core.model

import kotlinx.serialization.Serializable

/** The server's stable place names. Persist the entire order, including temporarily unavailable places. */
@Serializable
data class NavigationOrder(
    val bar: List<String>,
    val menu: List<String>,
    /** Local compact boundary: number of stored bar rows preceding it. Null preserves older orders. */
    val phoneBarCount: Int? = null,
)

@Serializable
data class ServerNavigation(
    val order: NavigationOrder,
    val voice: Boolean,
    val plans: Boolean,
    val tips: Boolean,
    val supporters: Boolean,
    val funding: FundingProgress?,
    /** Whether the server is the home of its operator alone. */
    val singleUser: Boolean = false,
)

@Serializable
data class FundingProgress(
    val month: String,
    val percent: Long,
    val covered: Boolean,
    val estimated: Boolean,
    val income: String?,
    val target: String?,
    val targetIsCosts: Boolean,
)

val ShownContext.navigation: ServerNavigation?
    get() = when (this) {
        is ShownContext.SignedIn -> account.navigation
        is ShownContext.Anonymous -> reader.navigation
        ShownContext.None -> null
    }
