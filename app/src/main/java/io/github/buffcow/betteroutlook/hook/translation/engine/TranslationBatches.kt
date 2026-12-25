package io.github.buffcow.betteroutlook.hook.translation.engine

import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import java.io.Closeable
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Issues bounded requests in source order. Only the coordinator consumes events and edits the
 * translation plan. Serial providers run directly on the original worker without an executor.
 * Closing waits for all child workers so a hot reload cannot strand the old module loader.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 16:44</p>
 */
internal class TranslationBatches(
    private val engine: TranslationEngine,
    private val task: TranslationClient.Task,
    target: TranslationLanguage,
) : Closeable {
    sealed class Event {
        class Preview(val part: TranslationPart, val value: String) : Event()
        class Finished(val batch: List<TranslationPart>, val result: Result<List<String>>) : Event()
    }

    private val sender = engine.BatchSender(task, target)
    private val events = LinkedBlockingQueue<Event>()
    private val workers = if (engine.concurrency == 1) null else {
        Executors.newFixedThreadPool(engine.concurrency) { Thread(it, "BetterOutlook-AI") }
    }
    private var offset = 0
    var active = 0
        private set

    fun next(queue: ArrayDeque<List<TranslationPart>>): Event {
        task.ensureActive()
        while (queue.isNotEmpty() && active < (if (sender.throttled) 1 else engine.concurrency)) {
            val batch = queue.removeFirst()
            val start = offset
            offset += batch.size
            val texts = batch.map { it.text }
            if (workers == null) {
                return Event.Finished(batch, runCatching { sender.send(texts, start) { _, _ -> } })
            }
            active++
            workers.execute {
                val result = runCatching {
                    // Bound simultaneous AI calls even when several messages are open.
                    while (!slots.tryAcquire(100, TimeUnit.MILLISECONDS)) task.ensureActive()
                    try {
                        sender.send(texts, start) { index, value ->
                            events.add(Event.Preview(batch[index], value))
                        }
                    } finally {
                        slots.release()
                    }
                }
                events.add(Event.Finished(batch, result))
            }
        }
        val event = events.take()
        if (event is Event.Finished) active--
        return event
    }

    override fun close() {
        val executor = workers ?: return
        if (active > 0) task.stopRequests()
        executor.shutdownNow()
        while (!executor.awaitTermination(1, TimeUnit.SECONDS)) task.stopRequests()
    }

    companion object {
        const val MAX_PARALLEL = 2
        private val slots = Semaphore(MAX_PARALLEL, true)
    }
}
