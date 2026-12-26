package com.nexus.infinity

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val NEXUS_BRIDGE_URL =
    "https://nexus-ai-bridge.gebaeude-service-mueller.workers.dev/analyze"
private const val NEXUS_PREFS = "nexus_living_memory"
private const val NEXUS_ENTRIES = "entries"
private const val NEXUS_MEMORY_LIMIT = 300

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NexusIntegratedApp(applicationContext) }
    }
}

private data class NexusMemoryEntry(
    val id: String,
    val timestamp: Long,
    val type: String,
    val title: String,
    val content: String,
    val concepts: List<String>,
    val version: Int
)

private class NexusLivingMemory(context: Context) {
    private val prefs = context.getSharedPreferences(NEXUS_PREFS, Context.MODE_PRIVATE)

    fun load(): List<NexusMemoryEntry> {
        val raw = prefs.getString(NEXUS_ENTRIES, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val conceptArray = obj.optJSONArray("concepts") ?: JSONArray()
                    val concepts = buildList {
                        for (j in 0 until conceptArray.length()) {
                            val value = conceptArray.optString(j)
                            if (value.isNotBlank()) add(value)
                        }
                    }
                    add(
                        NexusMemoryEntry(
                            id = obj.optString("id"),
                            timestamp = obj.optLong("timestamp"),
                            type = obj.optString("type", "ERFAHRUNG"),
                            title = obj.optString("title"),
                            content = obj.optString("content"),
                            concepts = concepts,
                            version = obj.optInt("version", 1)
                        )
                    )
                }
            }.sortedByDescending { it.timestamp }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(entry: NexusMemoryEntry) {
        val all = load().toMutableList()
        all.add(0, entry)
        val array = JSONArray()
        all.take(NEXUS_MEMORY_LIMIT).reversed().forEach { item ->
            val concepts = JSONArray()
            item.concepts.forEach { concepts.put(it) }
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("timestamp", item.timestamp)
                    .put("type", item.type)
                    .put("title", item.title)
                    .put("content", item.content)
                    .put("concepts", concepts)
                    .put("version", item.version)
            )
        }
        prefs.edit().putString(NEXUS_ENTRIES, array.toString()).apply()
    }

    fun clear() {
        prefs.edit().remove(NEXUS_ENTRIES).apply()
    }

    fun nextVersion(title: String): Int =
        (load().filter { it.title.equals(title, true) }.maxOfOrNull { it.version } ?: 0) + 1

    fun relevant(query: String, limit: Int = 10): List<NexusMemoryEntry> {
        val queryConcepts = nexusExtractConcepts(query).toSet()
        if (queryConcepts.isEmpty()) return emptyList()
        return load().map { entry ->
            val overlap = entry.concepts.toSet().intersect(queryConcepts).size
            val ageDays = ((System.currentTimeMillis() - entry.timestamp).coerceAtLeast(0L) /
                86_400_000L).toDouble()
            val recency = 1.0 / (1.0 + ageDays / 30.0)
            entry to (overlap * 10.0 + recency)
        }.filter { it.second > 1.0 }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }
}


private data class NexusCoreCandidate(
    val id: String, val statement: String, val parentId: String?, val generation: Int,
    val novelty: Double, val coherence: Double, val utility: Double, val robustness: Double,
    val score: Double, val left: String, val relation: String, val right: String,
    val conflict: Boolean, val validationNote: String
)

private data class NexusCoreReport(
    val candidates: List<NexusCoreCandidate>, val accepted: List<NexusCoreCandidate>,
    val decision: String, val explanation: String, val memoryUsed: Int, val depthReached: Int,
    val conflictCount: Int, val memoryLinks: List<String>
)

private class NexusIntegratedCore(
    private val maxCandidates: Int = 24,
    private val maxDepth: Int = 3,
    private val minimumScore: Double = 60.0
) {
    fun run(input: String, memories: List<NexusMemoryEntry>, requestedDepth: Int): NexusCoreReport {
        val text = input.trim()
        if (text.isEmpty()) return NexusCoreReport(emptyList(), emptyList(), "STOP", "Keine Eingabe vorhanden.", 0, 0, 0, emptyList())
        val concepts = nexusExtractConcepts(text).take(12)
        if (concepts.size < 2) return NexusCoreReport(
            emptyList(), emptyList(), "STOP",
            "Zu wenige unterscheidbare Konzepte. Bitte eine konkretere Aufgabe eingeben.",
            memories.size, 0, 0, buildMemoryLinks(memories)
        )

        val memoryConcepts = memories.flatMap { it.concepts }.map { it.lowercase(Locale.ROOT) }.toSet()
        val depthLimit = requestedDepth.coerceIn(1, maxDepth)
        val candidates = mutableListOf<NexusCoreCandidate>()
        val seen = mutableSetOf<String>()
        var sequence = 1
        val relations = listOf("beeinflusst", "ermöglicht", "verändert", "begrenzt")
        val bridges = listOf("Rückkopplung", "Kontext", "Struktur", "Dynamik", "Anpassung", "Potential")

        fun addCandidate(left: String, relation: String, right: String, generation: Int, parent: NexusCoreCandidate?): NexusCoreCandidate? {
            if (candidates.size >= maxCandidates || left.equals(right, true)) return null
            val statement = "$left $relation $right"
            val key = statement.lowercase(Locale.ROOT)
            if (!seen.add(key)) return null

            val relatedMemories = memories.filter { entry ->
                val stored = entry.concepts.map { it.lowercase(Locale.ROOT) }.toSet()
                stored.intersect(setOf(left.lowercase(Locale.ROOT), right.lowercase(Locale.ROOT))).size >= 2
            }
            val exactEvidence = relatedMemories.any { it.content.lowercase(Locale.ROOT).contains(key) }
            val explicitNegation = relatedMemories.any { entry ->
                val content = entry.content.lowercase(Locale.ROOT)
                val position = content.indexOf(key)
                if (position < 0) false else {
                    val before = content.substring((position - 32).coerceAtLeast(0), position)
                    before.contains("nicht") || before.contains("kein") ||
                        before.contains("keine") || before.contains("never") || before.contains("not ")
                }
            }

            val leftKnown = left.lowercase(Locale.ROOT) in memoryConcepts
            val rightKnown = right.lowercase(Locale.ROOT) in memoryConcepts
            val baseNovelty = when {
                leftKnown && rightKnown -> 58.0
                leftKnown || rightKnown -> 72.0
                else -> 86.0
            }
            val novelty = if (exactEvidence) (baseNovelty - 12.0).coerceAtLeast(35.0) else baseNovelty
            val coherence = if (relation in relations) 84.0 else 68.0
            val utility = when { right.length >= 7 -> 76.0; right.length >= 4 -> 70.0; else -> 55.0 }
            val robustness = (92.0 - generation * 6.0).coerceAtLeast(62.0)
            val rawScore = novelty * 0.30 + coherence * 0.30 + utility * 0.25 + robustness * 0.15
            val score = if (explicitNegation) (rawScore - 30.0).coerceAtLeast(0.0) else rawScore
            val note = when {
                explicitNegation -> "Möglicher Widerspruch im gespeicherten Text – Prüfung erforderlich"
                exactEvidence -> "Ähnliche Aussage in der Erinnerung gefunden"
                relatedMemories.isNotEmpty() -> "Mit ${relatedMemories.size} Erinnerung(en) thematisch verknüpft"
                else -> "Kein direkter Textwiderspruch in den geprüften Erinnerungen gefunden"
            }
            val created = NexusCoreCandidate(
                id = "core_candidate_$sequence", statement = statement, parentId = parent?.id,
                generation = generation, novelty = novelty, coherence = coherence, utility = utility,
                robustness = robustness, score = score, left = left, relation = relation, right = right,
                conflict = explicitNegation, validationNote = note
            )
            sequence++
            candidates.add(created)
            return created
        }

        // Generation 1: candidate relations from task concepts.
        val seedParents = mutableListOf<NexusCoreCandidate>()
        outer@ for (i in concepts.indices) {
            for (j in concepts.indices) {
                if (i == j) continue
                val relation = relations[(i + j) % relations.size]
                val created = addCandidate(concepts[i], relation, concepts[j], 1, null)
                if (created != null && !created.conflict && created.score >= minimumScore) seedParents.add(created)
                if (seedParents.size >= 6 || candidates.size >= maxCandidates) break@outer
            }
        }

        // Every later generation derives only from accepted parents of the previous generation.
        var currentParents = seedParents
        var generation = 2
        while (generation <= depthLimit && currentParents.isNotEmpty() && candidates.size < maxCandidates) {
            val nextParents = mutableListOf<NexusCoreCandidate>()
            for (parent in currentParents) {
                val bridge = bridges[(generation + candidates.size + parent.id.length) % bridges.size]
                val relationIndex = (generation + parent.id.last().code) % relations.size
                val first = addCandidate(parent.left, relations[relationIndex], bridge, generation, parent)
                if (first != null && !first.conflict && first.score >= minimumScore) nextParents.add(first)
                val second = addCandidate(bridge, parent.relation, parent.right, generation, parent)
                if (second != null && !second.conflict && second.score >= minimumScore) nextParents.add(second)
                val reverseRelation = relations[(relationIndex + 2) % relations.size]
                val third = addCandidate(parent.right, reverseRelation, parent.left, generation, parent)
                if (third != null && !third.conflict && third.score >= minimumScore) nextParents.add(third)
                if (candidates.size >= maxCandidates) break
            }
            currentParents = nextParents
            generation++
        }

        val accepted = candidates.filter { !it.conflict && it.score >= minimumScore }
        val conflicts = candidates.count { it.conflict }
        val reached = candidates.maxOfOrNull { it.generation } ?: 0
        val hasLineage = accepted.any { it.parentId != null }
        val decision = when {
            accepted.isEmpty() -> "REJECT"
            conflicts > 0 -> "REVIEW_REQUIRED"
            reached >= depthLimit && hasLineage -> "RECURSION_COMPLETE"
            hasLineage -> "EXPLORE_FURTHER"
            else -> "ACCEPT"
        }
        val explanation = when (decision) {
            "REJECT" -> "Kein widerspruchsfreier Kandidat erreicht den heuristischen Mindestwert von $minimumScore."
            "REVIEW_REQUIRED" -> "$conflicts Kandidat(en) zeigen mögliche Widersprüche im gespeicherten Text. Bitte manuell prüfen."
            "RECURSION_COMPLETE" -> "Die begrenzte Rekursion hat Generation $reached erreicht. Folge-Kandidaten stammen aus geprüften Eltern."
            "EXPLORE_FURTHER" -> "Es wurden geprüfte Folge-Kandidaten erzeugt. Eine weitere Generation wäre innerhalb des Limits möglich."
            else -> "Die Ausgangsgeneration enthält geeignete Kandidaten; es entstand noch keine akzeptierte Folgegeneration."
        }
        return NexusCoreReport(candidates, accepted, decision, explanation, memories.size, reached, conflicts, buildMemoryLinks(memories))
    }

    private fun buildMemoryLinks(memories: List<NexusMemoryEntry>): List<String> {
        val links = mutableListOf<String>()
        for (i in memories.indices) {
            for (j in i + 1 until memories.size) {
                val first = memories[i].concepts.map { it.lowercase(Locale.ROOT) }.toSet()
                val second = memories[j].concepts.map { it.lowercase(Locale.ROOT) }.toSet()
                val shared = first.intersect(second)
                if (shared.size >= 2) {
                    links.add("${memories[i].title} ↔ ${memories[j].title} (${shared.take(4).joinToString(", ")})")
                }
                if (links.size >= 8) return links
            }
        }
        return links
    }
}

private fun nexusExtractConcepts(text: String): List<String> {
    val ignored = setOf(
        "aber", "auch", "oder", "und", "der", "die", "das", "ein", "eine",
        "einer", "eines", "mit", "von", "für", "auf", "ist", "sind", "wird",
        "werden", "kann", "können", "soll", "sollen", "nicht", "dass", "den",
        "dem", "des", "im", "in", "am", "an", "zu", "als", "wie", "sich",
        "über", "unter", "dann", "damit", "the", "and", "for", "with", "that"
    )
    return Regex("[\\p{L}\\p{N}]{4,}")
        .findAll(text.lowercase(Locale.ROOT))
        .map { it.value }
        .filter { it !in ignored }
        .distinct()
        .take(20)
        .toList()
}

@Composable
private fun NexusIntegratedApp(appContext: Context) {
    val memory = remember { NexusLivingMemory(appContext) }
    val entries = remember { mutableStateListOf<NexusMemoryEntry>().apply { addAll(memory.load()) } }
    val core = remember { NexusIntegratedCore() }

    var prompt by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("LOKALER SPEICHER UND CORE BEREIT") }
    var busy by remember { mutableStateOf(false) }
    var autoSave by remember { mutableStateOf(true) }
    var latestAnswer by remember { mutableStateOf("Noch kein CORE-Bericht vorhanden.") }
    var coreReport by remember { mutableStateOf<NexusCoreReport?>(null) }
    var depth by remember { mutableStateOf(2f) }

    val cyan = Color(0xFF55E6F2)
    val background = Color(0xFF080D17)
    val panel = Color(0xFF142033)

    fun refreshEntries() {
        entries.clear()
        entries.addAll(memory.load())
    }

    fun saveMemory(type: String, title: String, content: String) {
        memory.save(
            NexusMemoryEntry(
                id = UUID.randomUUID().toString(),
                timestamp = System.currentTimeMillis(),
                type = type,
                title = title,
                content = content,
                concepts = nexusExtractConcepts(content),
                version = memory.nextVersion(title)
            )
        )
        refreshEntries()
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = cyan,
            secondary = Color(0xFF9B83FF),
            background = background,
            surface = panel,
            onPrimary = Color.Black,
            onBackground = Color(0xFFEAF7FF),
            onSurface = Color(0xFFEAF7FF)
        )
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = background) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("NEXUS ∞", color = cyan, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("TECHNISCHE BASIS • CORE + LIVING MEMORY", color = Color(0xFFB7A7FF), style = MaterialTheme.typography.labelLarge)

                NexusPanel("SYSTEMSTATUS") {
                    Text(status, color = cyan, fontWeight = FontWeight.SemiBold)
                    Text("Gespeicherte Erinnerungen: ${entries.size} / $NEXUS_MEMORY_LIMIT", color = Color.LightGray)
                    Text("CORE: lokal • Living Memory: lokal • KI: Cloudflare-Bridge", color = Color.LightGray)
                }

                NexusPanel("AUFGABE FÜR NEXUS") {
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Aufgabe / Hypothese") },
                        placeholder = { Text("Beschreibe, was NEXUS untersuchen soll …") },
                        minLines = 3
                    )
                    Text("CORE-Generationen: ${depth.toInt()}", color = Color.LightGray)
                    androidx.compose.material3.Slider(
                        value = depth,
                        onValueChange = { depth = it },
                        valueRange = 1f..3f,
                        steps = 1
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = autoSave, onCheckedChange = { autoSave = it })
                        Text("CORE- und KI-Berichte automatisch speichern")
                    }
                    Button(
                        onClick = {
                            if (prompt.isBlank()) {
                                status = "BITTE ZUERST EINE AUFGABE EINGEBEN"
                            } else {
                                val query = prompt.trim()
                                val relevant = memory.relevant(query, 10)
                                val report = core.run(query, relevant, depth.toInt())
                                coreReport = report
                                latestAnswer = buildString {
                                    appendLine("CORE-ENTSCHEIDUNG: ${report.decision}")
                                    appendLine("ERKLÄRUNG: ${report.explanation}")
                                    appendLine("VERWENDETE ERINNERUNGEN: ${report.memoryUsed}")
                                    appendLine("GENERATIONSTIEFE: ${report.depthReached}")
                                    appendLine("MÖGLICHE WIDERSPRÜCHE: ${report.conflictCount}")
                                    report.memoryLinks.forEach { appendLine("GEDÄCHTNISBEZIEHUNG: $it") }
                                    appendLine()
                                    report.accepted.forEachIndexed { index, candidate ->
                                        appendLine("${index + 1}. ${candidate.statement}")
                                        appendLine("Bewertung: ${"%.1f".format(Locale.ROOT, candidate.score)}")
                                    }
                                }
                                status = "CORE-ZYKLUS ABGESCHLOSSEN"
                                if (autoSave) saveMemory("CORE_REPORT", "CORE-Bericht", query + "\n\n" + latestAnswer)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy
                    ) { Text("LOKALEN CORE-ZYKLUS STARTEN") }
                }

                NexusPanel("CORE-ERGEBNIS") {
                    val report = coreReport
                    if (report == null) {
                        Text("Noch kein CORE-Zyklus ausgeführt.", color = Color.LightGray)
                    } else {
                        Text("ENTSCHEIDUNG: ${report.decision}", color = cyan, fontWeight = FontWeight.Bold)
                        Text(report.explanation, color = Color.LightGray)
                        Text("Kandidaten: ${report.candidates.size} • Akzeptiert: ${report.accepted.size} • Erinnerungen genutzt: ${report.memoryUsed}", color = Color.LightGray)
                        Text("Mögliche Widersprüche: ${report.conflictCount}", color = if (report.conflictCount > 0) Color(0xFFFFC875) else Color.LightGray)
                        if (report.memoryLinks.isNotEmpty()) {
                            Text("GEDÄCHTNISBEZIEHUNGEN", color = Color(0xFFB7A7FF), fontWeight = FontWeight.Bold)
                            report.memoryLinks.forEach { link -> Text("• $link", color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
                        }
                        report.candidates.forEach { candidate ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2A40))) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(candidate.statement, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Gen. ${candidate.generation} • Eltern-ID ${candidate.parentId ?: "START"} • Score ${"%.1f".format(Locale.ROOT, candidate.score)} • ${candidate.validationNote}",
                                        color = Color.LightGray,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }

                NexusPanel("KI-KOLLABORATION") {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("NEXUS Bridge Token") },
                        placeholder = { Text("Token aus Cloudflare eingeben") },
                        singleLine = true
                    )
                    Button(
                        onClick = {
                            if (prompt.isBlank()) {
                                status = "BITTE ZUERST EINE AUFGABE EINGEBEN"
                            } else if (token.isBlank()) {
                                status = "BITTE DEN BRIDGE TOKEN EINGEBEN"
                            } else if (!busy) {
                                busy = true
                                status = "KI-ANFRAGE LÄUFT …"
                                val task = prompt.trim()
                                val relevant = memory.relevant(task, 8)
                                val contextText = relevant.joinToString("\n") { "- ${it.title}: ${it.content.take(700)}" }
                                val request = buildString {
                                    appendLine("Du arbeitest als Analysepartner mit dem NEXUS-Prototyp.")
                                    appendLine("Trenne Beobachtungen, Hypothesen, Unsicherheiten und nächste Tests.")
                                    appendLine("Behaupte keine Bewusstheit und erfinde keine Messwerte.")
                                    appendLine()
                                    appendLine("AUFGABE:")
                                    appendLine(task)
                                    appendLine()
                                    appendLine("RELEVANTE LOKALE ERINNERUNGEN:")
                                    appendLine(contextText.ifBlank { "Keine passenden Erinnerungen gefunden." })
                                }
                                val tokenCopy = token.trim()
                                Thread {
                                    val result = callNexusBridge(request, tokenCopy)
                                    Handler(Looper.getMainLooper()).post {
                                        busy = false
                                        if (result.first) {
                                            latestAnswer = result.second
                                            status = "KI-ANTWORT EMPFANGEN"
                                            if (autoSave) saveMemory("KI_BERICHT", "KI-Bericht", "AUFGABE:\n$task\n\nKI-ANTWORT:\n${result.second}")
                                        } else {
                                            status = "FEHLER: ${result.second}"
                                        }
                                    }
                                }.start()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !busy
                    ) { Text(if (busy) "KI-ANFRAGE LÄUFT …" else "KI-ANALYSE MIT MEMORY-KONTEXT STARTEN") }
                    Text("Der Bridge-Token wird nicht dauerhaft gespeichert. Die API-Anfrage läuft über deinen Cloudflare-Worker.", color = Color(0xFFFFC875), style = MaterialTheme.typography.bodySmall)
                }

                NexusPanel("LETZTER BERICHT") {
                    Text(latestAnswer, color = Color(0xFFEAF7FF))
                    OutlinedButton(
                        onClick = {
                            if (latestAnswer != "Noch kein CORE-Bericht vorhanden.") {
                                saveMemory("MANUELL", "Manuell gespeicherter Bericht", latestAnswer)
                                status = "BERICHT GESPEICHERT"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("BERICHT IM GEDÄCHTNIS SPEICHERN") }
                }

                NexusPanel("LIVING MEMORY") {
                    Text("Das Gedächtnis verwendet weiterhin denselben SharedPreferences-Speicher wie Version 0.7. Vorhandene Einträge bleiben dadurch im bisherigen Speicherformat lesbar.", color = Color.LightGray)
                    Text("Einträge: ${entries.size}", color = cyan, fontWeight = FontWeight.Bold)
                    entries.take(8).forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("${entry.type} • ${entry.title}", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(entry.content.take(220), color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            Text("Konzepte: ${entry.concepts.take(8).joinToString(", ")}", color = Color(0xFFB7A7FF), style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    OutlinedButton(
                        onClick = {
                            memory.clear()
                            refreshEntries()
                            status = "LOKALES GEDÄCHTNIS GELEERT"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("LOKALES GEDÄCHTNIS LÖSCHEN") }
                }

                Text("NEXUS ∞ • TECHNISCHE BASIS • EXPERIMENTELLER PROTOTYP", color = Color.Gray, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }
}

@Composable
private fun NexusPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF142033))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(title, color = Color(0xFF55E6F2), fontWeight = FontWeight.Bold)
            content()
        }
    }
}

private fun callNexusBridge(input: String, token: String): Pair<Boolean, String> {
    var connection: HttpURLConnection? = null
    return try {
        connection = (URL(NEXUS_BRIDGE_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer $token")
        }
        val body = JSONObject().put("input", input).toString()
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        val response = try { JSONObject(responseText) } catch (_: Exception) { JSONObject() }

        if (code in 200..299 && response.optBoolean("ok", true)) {
            val answer = response.optString("answer")
            if (answer.isNotBlank()) Pair(true, answer)
            else Pair(false, "Die API hat keine lesbare Antwort zurückgegeben.")
        } else {
            val message = response.optString("error").ifBlank {
                response.optString("message").ifBlank { responseText.ifBlank { "HTTP $code" } }
            }
            Pair(false, "HTTP $code – $message")
        }
    } catch (e: Exception) {
        Pair(false, e.message ?: "Unbekannter Verbindungsfehler")
    } finally {
        connection?.disconnect()
    }
}
