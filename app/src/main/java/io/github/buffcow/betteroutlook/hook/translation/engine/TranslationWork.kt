package io.github.buffcow.betteroutlook.hook.translation.engine

import android.os.SystemClock
import io.github.buffcow.betteroutlook.hook.translation.cache.TranslationCache
import io.github.buffcow.betteroutlook.hook.translation.engine.TranslationBatches.Event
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

    // A stream can still fail after delivering valid entries. Preview them without mutating
    // parts, triggering marker fallback or publishing anything to the encrypted cache.
    private fun preview(drafts: Map<TranslationPart, String>): List<List<String>?>? {
        if (drafts.isEmpty()) return snapshot()
        val provisional = mutableMapOf<List<String>, List<String>>()
        var size = outputSize
        for ((source, paragraph) in paragraphs) {
            if (source in completed) continue
            val values = paragraph.preview(drafts) ?: continue
            repeat(occurrences.getValue(source)) {
                size = values.fold(size, TranslationEngine::checkedOutputSize)
            }
            provisional[source] = values
        }
        if (completed.isEmpty() && provisional.isEmpty()) return null
        return sources.map { completed[it] ?: provisional[it] }
    }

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
        rollback: (List<List<String>?>) -> Unit = {},
        progress: (Int, Int, List<List<String>?>?) -> Unit,
    ): List<List<String>?> {
        task.ensureActive()
        cache?.read(paragraphs.keys - completed.keys)?.forEach { (source, values) -> accept(source, values) }
        val fresh = mutableMapOf<List<String>, List<String>>()
        val queue = initialBatches(buildList {
            for ((source, paragraph) in paragraphs) if (source !in completed) paragraph.pending(this)
        })
        var done = 0
        val drafts = mutableMapOf<TranslationPart, String>()
        var lastDraft = 0L
        var failure: TranslationFailure? = null
        var subdivisions = 0
        if (queue.isNotEmpty()) progress(0, queue.size, if (completed.isEmpty()) null else snapshot())
        val requests = TranslationBatches(engine, task, target)
        try {
            while (queue.isNotEmpty() || requests.active > 0) {
                val event = requests.next(queue)
                task.ensureActive()
                if (event is Event.Preview) {
                    drafts[event.part] = event.value
                    val now = SystemClock.uptimeMillis()
                    if (now - lastDraft >= 250L) {
                        preview(drafts)?.let {
                            progress(done, done + queue.size + requests.active, it)
                            lastDraft = now
                        }
                    }
                    continue
                }
                check(event is Event.Finished)
                val batch = event.batch
                val before = completed.size
                try {
                    val values = event.result.getOrThrow()
                    // Bound unfinished fragments too, including a single very long paragraph.
                    retainedSize = values.fold(retainedSize, TranslationEngine::checkedOutputSize)
                    batch.forEachIndexed { index, part -> part.translation = values[index] }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    task.ensureActive()
                    val reason = TranslationClient.failure(error)
                    val split = reason.oversized && subdivisions++ < MAX_SUBDIVISIONS && shrink(batch, queue)
                    // A malformed batch need not block unrelated paragraphs. Stop on repeated
                    // failures or any provider-wide problem, especially authentication and quota.
                    if (!split && (failure != null || (!reason.invalidResponse && !reason.oversized))) throw reason
                    // Revoke failed drafts before scheduling replacements, even if no other
                    // paragraph has finished. Keep previews from the other active batch.
                    if (drafts.isNotEmpty() && drafts.keys.removeAll(batch.toSet())) {
                        rollback(preview(drafts) ?: snapshot())
                    }
                    if (split) continue
                    failure = reason
                }
                val fallback = mutableListOf<TranslationPart>()
                for ((source, paragraph) in paragraphs) {
                    if (source in completed) continue
                    val result = paragraph.resolve(fallback) { retainedSize -= it } ?: continue
                    accept(source, result)
                    fresh[source] = result
                }
                enqueue(queue, fallback)
                batch.forEach { drafts.remove(it) }
                done++
                progress(done, done + queue.size + requests.active, if (completed.size != before) preview(drafts) else null)
            }
            failure?.let { throw it }
            if (completed.size != paragraphs.size) throw TranslationFailure.invalid()
            return snapshot()
        } catch (error: Exception) {
            // Retract all remaining streams before waiting for sibling I/O and cache writes.
            if (!task.cancelled && drafts.isNotEmpty()) rollback(snapshot())
            throw error
        } finally {
            requests.close()
            // Save complete paragraphs even when a later batch failed. Never persist source text.
            if (!task.cancelled && fresh.isNotEmpty()) cache?.write(task, fresh)
        }
    }

    private fun initialBatches(parts: List<TranslationPart>): ArrayDeque<List<TranslationPart>> {
        val batches = ArrayDeque<List<TranslationPart>>()
        enqueue(batches, parts)
        if (engine.concurrency == 1 || batches.size < 2) return batches

        // Give the opening paragraphs a head start, including on JSON-only endpoints.
        // Keep the original packing if a smaller first batch would cost an extra request.
        val first = batches.first()
        var end = 0
        var size = 0
        while (end < first.size && end < engine.maxSegments / 3 && size < engine.maxCharacters / 3) {
            size += first[end++].text.length
        }
        if (end == 0 || end == first.size) return batches
        val faster = ArrayDeque<List<TranslationPart>>()
        faster.addLast(parts.subList(0, end))
        enqueue(faster, parts.subList(end, parts.size))
        return if (faster.size <= batches.size) faster else batches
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

        fun preview(drafts: Map<TranslationPart, String>): List<String>? {
            marked?.let { return drafts[it]?.let(::split) }
            return individual.map { part ->
                if (part.ready()) part.result() else drafts[part] ?: return null
            }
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
