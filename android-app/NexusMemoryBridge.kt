package com.nexus.infinity

import android.content.Context
import java.util.Locale
import java.util.UUID

/**
 * Verbindet den lokalen NexusCoreCoordinator mit dem vorhandenen LivingMemory.
 * Diese Klasse ruft keine externe API auf; apiBudgetAvailable bleibt deshalb false.
 */
data class NexusBridgeResult(
    val report: CoreCycleReport,
    val memoriesUsed: Int,
    val memorySaved: Boolean
)

class NexusMemoryBridge(
    context: Context,
    private val limits: CoreLimits = CoreLimits()
) {
    private val memory = LivingMemory(context.applicationContext)
    private val coordinator = NexusCoreCoordinator(limits)

    fun execute(
        text: String,
        requestedDepth: Int = 1
    ): NexusBridgeResult {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) {
            val stopped = coordinator.runCycle(CoreInput(text = ""))
            return NexusBridgeResult(
                report = stopped,
                memoriesUsed = 0,
                memorySaved = false
            )
        }

        val queryConcepts = extractBridgeConcepts(cleanText).toSet()
        val relevantEntries = memory.load()
            .map { entry ->
                val entryConcepts = entry.concepts
                    .map { it.lowercase(Locale.ROOT) }
                    .toSet()
                entry to queryConcepts.intersect(entryConcepts).size
            }
            .filter { (_, overlap) -> overlap > 0 }
            .sortedWith(
                compareByDescending<Pair<MemoryEntry, Int>> { it.second }
                    .thenByDescending { it.first.timestamp }
            )
            .take(MAX_CONTEXT_MEMORIES)
            .map { it.first }

        val safeMaxDepth = limits.maxDepth.coerceAtLeast(1)
        val safeDepth = requestedDepth.coerceIn(1, safeMaxDepth)
        val coreMemories = relevantEntries.map { entry ->
            CoreMemory(
                id = entry.id,
                content = "${entry.title}\n${entry.content}",
                concepts = entry.concepts
            )
        }

        val report = coordinator.runCycle(
            CoreInput(
                text = cleanText,
                memories = coreMemories,
                generationDepth = safeDepth,
                apiBudgetAvailable = false
            )
        )

        val saved = saveReport(cleanText, queryConcepts.toList(), report)
        return NexusBridgeResult(
            report = report,
            memoriesUsed = relevantEntries.size,
            memorySaved = saved
        )
    }

    private fun saveReport(
        input: String,
        inputConcepts: List<String>,
        report: CoreCycleReport
    ): Boolean {
        return try {
            val title = "CORE-Zyklus"
            val details = buildString {
                appendLine("EINGABE:")
                appendLine(input)
                appendLine()
                appendLine("ENTSCHEIDUNG: ${report.decision}")
                appendLine("NÄCHSTE TIEFE: ${report.nextDepth}")
                appendLine("ERKLÄRUNG: ${report.explanation}")
                appendLine("VERWENDETE STUFEN: ${report.stages.joinToString(" → ")}")
                appendLine()
                appendLine("KANDIDATEN:")
                if (report.candidates.isEmpty()) {
                    appendLine("Keine Kandidaten erzeugt.")
                } else {
                    report.candidates.forEach { candidate ->
                        appendLine(
                            "- ${candidate.statement} | Score ${"%.1f".format(Locale.ROOT, candidate.score)} | Generation ${candidate.generation}"
                        )
                    }
                }
                appendLine()
                appendLine("HINWEIS: Scores sind heuristische Prototypwerte, keine empirisch validierten Messungen.")
            }

            memory.save(
                MemoryEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = System.currentTimeMillis(),
                    type = "CORE_REPORT",
                    title = title,
                    content = details,
                    concepts = (inputConcepts + report.candidates.flatMap {
                        extractBridgeConcepts(it.statement)
                    }).distinct().take(20),
                    version = memory.nextVersion(title)
                )
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun extractBridgeConcepts(text: String): List<String> {
        val ignored = setOf(
            "aber", "oder", "und", "eine", "einer", "eines",
            "diese", "dieser", "dieses", "soll", "kann", "können",
            "wird", "werden", "sein", "nicht", "auch", "dass",
            "wenn", "durch", "über", "unter", "dann", "damit",
            "beeinflusst"
        )
        return Regex("[\\p{L}\\p{N}]{4,}")
            .findAll(text.lowercase(Locale.ROOT))
            .map { it.value }
            .filter { it !in ignored }
            .distinct()
            .take(20)
            .toList()
    }

    private companion object {
        const val MAX_CONTEXT_MEMORIES = 10
    }
}