package io.github.buffcow.betteroutlook.hook.translation.engine

import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.language.TranslationLanguage
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationClient
import io.github.buffcow.betteroutlook.hook.translation.network.TranslationFailure
import java.util.concurrent.CancellationException

/**
 * Translates one immutable extraction. Only the active worker mutates the plan. The UI receives
 * ordered snapshots with null slots for unfinished paragraphs, never partially translated links.
 * Reusing this plan after a failed request skips successful fragments even with disk caching off.
 *
 * @author qingyu
 * Email: 42611305+buffcow@users.noreply.github.com
 * <p>Create on 2026/12/25 14:44</p>
 */
internal class TranslationWork(
    private val engine: TranslationEngine,
    private val target: TranslationLanguage,
    val sources: List<List<String>>,
) {
    private val occurrences = sources.groupingBy { it }.eachCount()
    private val paragraphs = occurrences.keys.associateWith { Paragraph(it, engine.maxCharacters) }
    private val completed = mutableMapOf<List<String>, List<String>>()
    private var outputSize = 0
    private var retainedSize = 0

    fun snapshot(): List<List<String>?> = sources.map { completed[it] }

    /** A changed DOM can still reuse exact paragraphs from this session without disk access. */
    fun resume(previous: TranslationWork) {
        require(previous.engine === engine && previous.target == target)
        for (source in paragraphs.keys) previous.completed[source]?.let { accept(source, it) }
    }

    private fun accept(source: List<String>, result: List<String>) {
        if (source.size != result.size) throw TranslationFailure.invalid()
        var size = outputSize
        repeat(occurrences.getValue(source)) {
            size = result.fold(size, TranslationEngine::checkedOutputSize)
        }
        outputSize = size
        completed[source] = result
    }

    fun run(
        task: TranslationClient.Task,
        cache: TranslationCache?,
        progress: (Int, Int, List<List<String>?>?) -> Unit,
    ): List<List<String>?> {
        task.ensureActive()
        cache?.read(paragraphs.keys - completed.keys)?.forEach { (source, values) -> accept(source, values) }
        val fresh = mutableMapOf<List<String>, List<String>>()
        val sender = engine.BatchSender(task, target)
        val queue = ArrayDeque<List<TranslationPart>>()
        enqueue(queue, buildList {
            for ((source, paragraph) in paragraphs) if (source !in completed) paragraph.pending(this)
        })
        var done = 0
        var offset = 0
        var failure: TranslationFailure? = null
        var subdivisions = 0
        if (queue.isNotEmpty()) progress(0, queue.size, if (completed.isEmpty()) null else snapshot())
        try {
            while (queue.isNotEmpty()) {
                task.ensureActive()
                val batch = queue.removeFirst()
                val before = completed.size
                try {
                    val values = sender.send(batch.map { it.text }, offset)
                    // Bound unfinished fragments too, including a single very long paragraph.
                    retainedSize = values.fold(retainedSize, TranslationEngine::checkedOutputSize)
                    batch.forEachIndexed { index, part -> part.translation = values[index] }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    task.ensureActive()
                    val reason = TranslationClient.failure(error)
                    if (reason.oversized && subdivisions++ < MAX_SUBDIVISIONS && shrink(batch, queue)) continue
                    // A malformed batch need not block unrelated paragraphs. Stop on repeated
                    // failures or any provider-wide problem, especially authentication and quota.
                    if (failure != null || (!reason.invalidResponse && !reason.oversized)) throw reason
                    failure = reason
                }
                offset += batch.size
                val fallback = mutableListOf<TranslationPart>()
                for ((source, paragraph) in paragraphs) {
                    if (source in completed) continue
                    val result = paragraph.resolve(fallback) { retainedSize -= it } ?: continue
                    accept(source, result)
                    fresh[source] = result
                }
                enqueue(queue, fallback)
                done++
                progress(done, done + queue.size, if (completed.size != before) snapshot() else null)
            }
            failure?.let { throw it }
            if (completed.size != paragraphs.size) throw TranslationFailure.invalid()
            return snapshot()
        } finally {
            // Save complete paragraphs even when a later batch failed. Never persist source text.
            if (!task.cancelled && fresh.isNotEmpty()) cache?.write(task, fresh)
        }
    }

    private fun enqueue(queue: ArrayDeque<List<TranslationPart>>, parts: List<TranslationPart>) {
        var start = 0
        while (start < parts.size) {
            var end = start
            var size = 0
            while (end < parts.size && end - start < engine.maxSegments) {
                size += parts[end].text.length
                if (size > engine.maxCharacters) break
                end++
            }
            check(end > start)
            queue.addLast(parts.subList(start, end))
            start = end
        }
    }

    private fun shrink(batch: List<TranslationPart>, queue: ArrayDeque<List<TranslationPart>>): Boolean {
        if (batch.size > 1) {
            val middle = batch.size / 2
            queue.addFirst(batch.subList(middle, batch.size))
            queue.addFirst(batch.subList(0, middle))
            return true
        }
        val part = batch.single()
        val paragraph = paragraphs.values.firstOrNull { it.marked === part }
        val smaller = mutableListOf<TranslationPart>()
        if (paragraph != null) {
            paragraph.fallback(smaller)
            // Dropping markers can leave hundreds of tiny inline nodes. Batch them again.
            enqueue(queue, smaller)
        } else {
            if (part.text.length < 4 || !part.subdivide(part.text.length / 2)) return false
            part.pending(smaller)
            smaller.asReversed().forEach { queue.addFirst(listOf(it)) }
        }
        return true
    }

    private class Paragraph(private val nodes: List<String>, private val limit: Int) {
        // A marker represents a DOM boundary, never HTML. Do not interpret literal markers in mail.
        var marked: TranslationPart? = if (nodes.size > 1 && nodes.none { '⟦' in it || '⟧' in it }) {
            buildString {
                nodes.forEachIndexed { index, text ->
                    if (index > 0) append(" ⟦$index⟧ ")
                    append(text)
                }
            }.takeIf { it.length <= limit }?.let { TranslationPart(it) }
        } else null
            private set

        private val individual by lazy(LazyThreadSafetyMode.NONE) {
            nodes.map { TranslationPart(it).apply { subdivide(limit) } }
        }

        fun pending(parts: MutableList<TranslationPart>) {
            marked?.let { parts.add(it) } ?: individual.forEach { it.pending(parts) }
        }

        fun fallback(parts: MutableList<TranslationPart>) {
            marked = null
            pending(parts)
        }

        fun resolve(retry: MutableList<TranslationPart>, discard: (Int) -> Unit): List<String>? {
            val combined = marked ?: run {
                if (!individual.all { it.ready() }) return null
                return individual.map { it.result() }
            }
            val value = combined.translation ?: return null
            val result = split(value)
            if (result == null) {
                discard(value.length)
                fallback(retry)
            }
            return result
        }

        private fun split(value: String): List<String>? {
            val parts = mutableListOf<String>()
            var start = 0
            for (index in 1 until nodes.size) {
                val marker = "⟦$index⟧"
                val end = value.indexOf(marker, start)
                if (end < 0) return null
                parts.add(value.substring(start, end).trim())
                start = end + marker.length
            }
            parts.add(value.substring(start).trim())
            return parts.takeIf { it.none { text -> text.isBlank() || '⟦' in text || '⟧' in text } }
        }
    }

    private companion object {
        const val MAX_SUBDIVISIONS = 16
    }
}
