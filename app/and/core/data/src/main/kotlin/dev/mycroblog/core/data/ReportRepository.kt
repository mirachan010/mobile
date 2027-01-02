package dev.mycroblog.core.data

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.mycroblog.core.api.RetryAfterRecorder
import dev.mycroblog.core.api.client.InstanceClient
import dev.mycroblog.core.api.client.NetworkResult
import dev.mycroblog.core.api.client.ReportsClient
import dev.mycroblog.core.api.client.TimelinesClient
import dev.mycroblog.core.api.models.CreateReportRequest
import dev.mycroblog.core.api.models.ReportCategory
import dev.mycroblog.core.api.queryValue
import dev.mycroblog.core.model.ReaderContext
import dev.mycroblog.core.model.ReportDraft
import dev.mycroblog.core.model.ReportFailure
import dev.mycroblog.core.model.ReportPosts
import dev.mycroblog.core.model.ReportRule
import dev.mycroblog.core.model.ReportTarget
import dev.mycroblog.core.model.Reports
import dev.mycroblog.core.model.TimelineFailure
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.map

@Module
@InstallIn(SingletonComponent::class)
interface ReportModule {
    @Binds
    fun reports(repository: ReportRepository): Reports
}

class ReportRepository @Inject constructor(
    private val engine: HttpClientEngine,
    private val accounts: AccountRepository,
) : Reports {
    override suspend fun rules(context: ReaderContext) = load(context) { InstanceClient(it).getInstance() }
        .rules.map { ReportRule(it.id.toString(), it.text, it.hint) }

    override suspend fun posts(context: ReaderContext, account: String, cursor: String?): ReportPosts {
        val page = load(context) {
            TimelinesClient(
                it,
            ).listAccountStatuses(UUID.fromString(account), excludeBoosts = true, cursor = cursor?.let(::queryValue))
        }
        return ReportPosts(
            page.items.filter {
                it.boost == null && it.account.id.toString() == account
            }.map { it.toTimelinePost() },
            page.nextCursor,
        )
    }

    override suspend fun submit(context: ReaderContext, report: ReportDraft, key: String) {
        require(context.accountId != report.target.accountId)
        load(context) { ReportsClient(it).createReport(report.request(), key) }
    }

    private suspend fun <T> load(context: ReaderContext, operation: suspend (HttpClient) -> NetworkResult<T>): T {
        val session = accounts.session(context) ?: throw ReportFailure(TimelineFailure.Unexpected)
        val retry = RetryAfterRecorder()
        return when (val response = authorizedClient(engine, session, retry).use { operation(it) }) {
            is NetworkResult.Success -> response.data
            is NetworkResult.Failure -> throw ReportFailure(response.error.toFailure(retry.value))
        }
    }
}

internal fun ReportDraft.request(): CreateReportRequest {
    require(valid())
    return CreateReportRequest(
        accountId = target.accountId,
        category = ReportCategory.valueOf(reason.name),
        statusIds = posts.takeIf { it.isNotEmpty() }?.sorted()?.map(UUID::fromString),
        ruleIds = rules.takeIf { it.isNotEmpty() }?.sorted()?.map(UUID::fromString),
        comment = comment.trim().ifEmpty { null },
        eventId = (target as? ReportTarget.Event)?.id,
        voiceRoomId = (target as? ReportTarget.Voice)?.id,
        forward = forward,
    )
}
