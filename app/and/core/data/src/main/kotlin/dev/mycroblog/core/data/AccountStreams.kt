package dev.mycroblog.core.data

import dev.mycroblog.core.model.HomeTimeline
import dev.mycroblog.core.model.ReaderContext
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * Home and notifications use the same authenticated endpoint. One connection per active reader, closed when the
 * last subscriber leaves. Each subscriber catches up on join and reconnect before consuming its first event.
 */
internal class AccountStreams(private val client: suspend (ReaderContext) -> HttpClient) {
    // Observing cached social rows never opens a socket. The root already follows this account.
    val socialEvents = MutableSharedFlow<Pair<ReaderContext, StreamEvent?>>()
    private val active = mutableMapOf<ReaderContext, Connection>()

    private inner class Connection(context: ReaderContext) {
        var subscribers = 0
        val events = MutableSharedFlow<StreamEvent?>()

        @Volatile
        var connected = false

        val job = CoroutineScope(Dispatchers.IO).launch(start = CoroutineStart.LAZY) {
            reopening(context) {
                readTimelineStream(
                    client = { client(context) },
                    timeline = HomeTimeline,
                    onOpen = {
                        connected = true
                        events.emit(null)
                        socialEvents.emit(context to null)
                    },
                    onNotOffered = {},
                    onEvent = { event ->
                        events.emit(event)
                        if (event.kind in socialEventNames) socialEvents.emit(context to event)
                    },
                )
            }
        }
    }

    /** How often the streams of each reader were to be opened again. */
    private val turns = MutableStateFlow(emptyMap<ReaderContext, Int>())

    /** Opens the streams of [context] again: the server decides what a stream sends when it opens. */
    fun reopen(context: ReaderContext) = turns.update { it + (context to (it[context] ?: 0) + 1) }

    /** Runs [stream], and again from the start each time the streams of [context] are to be opened again. */
    suspend fun reopening(context: ReaderContext, stream: suspend () -> Unit) {
        do {
            val turn = turns.value[context]
            val ended = coroutineScope {
                val running = async { stream() }
                val next = async { turns.first { it[context] != turn } }
                select {
                    running.onAwait { true }
                    next.onAwait { false }
                }.also {
                    running.cancel()
                    next.cancel()
                }
            }
        } while (!ended)
    }

    suspend fun collect(context: ReaderContext, onOpen: suspend () -> Unit, onEvent: suspend (StreamEvent) -> Unit) {
        val connection = synchronized(active) {
            active.getOrPut(context) { Connection(context) }.also { it.subscribers++ }
        }
        try {
            connection.events.onSubscription {
                if (!connection.job.start() && connection.connected) emit(null)
            }.collect { event ->
                if (event == null) {
                    onOpen()
                } else {
                    try {
                        onEvent(event)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A malformed event or failed write leaves a gap for this consumer only.
                        onOpen()
                    }
                }
            }
        } finally {
            synchronized(active) {
                if (--connection.subscribers == 0) {
                    active.remove(context)
                    connection.job.cancel()
                }
            }
        }
    }
}
