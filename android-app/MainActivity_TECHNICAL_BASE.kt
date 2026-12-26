package com.nexus.infinity

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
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
import androidx.compose.foundation.clickable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import java.util.Random
import java.util.UUID
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import androidx.activity.result.contract.ActivityResultContracts

private const val NEXUS_BRIDGE_URL =
    "https://nexus-ai-bridge.gebaeude-service-mueller.workers.dev/analyze"
private const val NEXUS_PREFS = "nexus_living_memory"
private const val NEXUS_ENTRIES = "entries"
private const val NEXUS_MEMORY_LIMIT = 300
// Safety cap: keep recursion at three generations until dedicated regression tests justify a change.
private const val NEXUS_CORE_MAX_DEPTH = 3

private fun nexusInferEvidenceType(source: String, type: String): String = when (source) {
    "OPENAI_API" -> "KI_AUSGABE"
    "USER_NOTE" -> "MANUELLE_EINSCHAETZUNG"
    "EXTERNAL_OBSERVATION" -> "BEOBACHTUNG"
    "EXPERIMENT_RESULT" -> "EXPERIMENTSDATEN"
    "NEXUS_EVOLUTION_ENGINE" -> "HEURISTIK"
    "CORE_OR_USER" -> if (type.contains("CORE", true) || type.contains("EVOLUTION", true)) "HEURISTIK" else "UNKLAR"
    "LEGACY_MIGRATION" -> "ALTBESTAND"
    else -> "UNKLAR"
}

class MainActivity : ComponentActivity() {
    private var pendingNexusZip: ByteArray? = null
    private val createNexusZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val bytes = pendingNexusZip
        pendingNexusZip = null
        if (uri != null && bytes != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalStateException("Datei konnte nicht geöffnet werden")
                Toast.makeText(this, "NEXUS-Speicherexport als ZIP gespeichert.", Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(this, "ZIP-Export fehlgeschlagen: ${e.message ?: "unbekannter Fehler"}", Toast.LENGTH_LONG).show()
            }
        } else Toast.makeText(this, "ZIP-Speicherung abgebrochen.", Toast.LENGTH_SHORT).show()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NexusIntegratedApp(applicationContext) { zipBytes ->
                pendingNexusZip = zipBytes
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())
                createNexusZip.launch("NEXUS_Speicherexport_${stamp}.zip")
            }
        }
    }
}

private fun nexusCreateMemoryZip(jsonText: String): ByteArray {
    val root = JSONObject(jsonText)
    val files = linkedMapOf<String, String>()
    fun addArrayFile(fileName: String, key: String) {
        files[fileName] = JSONObject().put("exportFormat", "NEXUS_COMPLETE_MEMORY_EXPORT_V1")
            .put("createdAt", root.optLong("createdAt"))
            .put("data", root.optJSONArray(key) ?: JSONArray()).toString(2)
    }
    val memory = JSONObject().put("exportFormat", "NEXUS_COMPLETE_MEMORY_EXPORT_V1")
        .put("createdAt", root.optLong("createdAt"))
        .put("counts", root.optJSONObject("counts") ?: JSONObject())
        .put("experienceArchive", root.optJSONArray("experienceArchive") ?: JSONArray())
        .put("activeEntries", root.optJSONArray("activeEntries") ?: JSONArray())
    files["nexus_memory.json"] = memory.toString(2)
    addArrayFile("relations.json", "relations")
    addArrayFile("events.json", "events")
    addArrayFile("reviews.json", "evidenceReviewHistory")
    addArrayFile("experiments.json", "experiments")
    addArrayFile("simulations.json", "experimentSimulations")
    addArrayFile("hypotheses.json", "hypotheses")
    addArrayFile("rule_proposals.json", "ruleProposals")
    val manifest = JSONObject().put("format", "NEXUS_COMPLETE_MEMORY_ZIP_V1")
        .put("createdAt", root.optLong("createdAt"))
        .put("counts", root.optJSONObject("counts") ?: JSONObject())
        .put("files", JSONArray(files.keys.toList()))
        .put("security", "API-Schlüssel und Bridge-Token sind nicht enthalten.")
    files["manifest.json"] = manifest.toString(2)
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        files.forEach { (name, content) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(content.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }
    return output.toByteArray()
}
private data class NexusMemoryEntry(
    val id: String, val timestamp: Long, val type: String, val title: String,
    val content: String, val concepts: List<String>, val version: Int,
    val layer: String = "EXPERIENCE", val status: String = "ACTIVE",
    val confidence: Double = 0.5, val source: String = "LEGACY_MIGRATION",
    val parentIds: List<String> = emptyList(), val updatedAt: Long = timestamp,
    val evidenceType: String = "UNKLAR",
    val evidenceMethod: String = "NICHT_DOKUMENTIERT",
    val evidenceReference: String = "",
    val reviewStatus: String = "UNGEPRUEFT"
)

private data class NexusExperimentRecord(
    val id: String, val timestamp: Long, val hypothesis: String, val metric: String,
    val baseline: String, val testObservation: String, val comparisonObservation: String,
    val method: String, val dataSource: String, val outcome: String, val limitations: String
)

private data class NexusExperimentSimulation(
    val id: String, val protocolId: String, val timestamp: Long, val scenario: String,
    val sampleSize: Int, val controlErrors: Int, val testErrors: Int, val seed: Long,
    val pairedData: Boolean = false, val controlOnlyErrors: Int = 0, val testOnlyErrors: Int = 0
)

private data class NexusHypothesisRecord(
    val id: String, val statement: String, val version: Int, val parentId: String?,
    val generation: Int, val score: Double, val status: String,
    val recurrenceCount: Int, val firstSeenAt: Long, val lastSeenAt: Long
)

private data class NexusRuleProposal(
    val id: String, val hypothesisId: String, val proposedChange: String,
    val rationale: String, val testPlan: String, val rollbackCondition: String,
    val status: String, val createdAt: Long
)

private data class NexusHypothesisSimilarity(
    val first: NexusHypothesisRecord,
    val second: NexusHypothesisRecord,
    val score: Double
)

private fun nexusHypothesisTokens(statement: String): Set<String> {
    val stopWords = setOf(
        "aber", "alle", "als", "also", "am", "an", "and", "auf", "aus", "bei",
        "beim", "bis", "das", "dass", "dem", "den", "der", "des", "die", "dies",
        "durch", "ein", "eine", "einem", "einen", "einer", "eines", "er", "es",
        "für", "hat", "haben", "im", "in", "ist", "kann", "mit", "nicht", "oder",
        "sich", "sie", "sind", "the", "über", "und", "von", "vor", "was", "werden",
        "wie", "wird", "zu", "zum", "zur"
    )
    return statement.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .split(Regex("\\s+"))
        .filter { it.length >= 3 && it !in stopWords }
        .toSet()
}

private fun nexusHypothesisTextSimilarity(first: String, second: String): Double {
    val a = nexusHypothesisTokens(first)
    val b = nexusHypothesisTokens(second)
    if (a.size < 5 || b.size < 5) return 0.0
    val intersection = a.intersect(b).size
    if (intersection < 5) return 0.0
    val union = a.union(b).size
    return if (union == 0) 0.0 else intersection.toDouble() / union.toDouble()
}

private fun runNexusExperimentSimulation(
    protocolId: String, scenario: String, sampleSize: Int = 100, seedOverride: Long? = null
): NexusExperimentSimulation {
    val now = System.currentTimeMillis()
    val seed = seedOverride ?: (now xor protocolId.hashCode().toLong() xor scenario.hashCode().toLong())
    val random = Random(seed)
    var controlErrors = 0
    var testErrors = 0
    var controlOnlyErrors = 0
    var testOnlyErrors = 0
    repeat(sampleSize) {
        val difficulty = random.nextDouble()
        val controlProbability = (0.12 + difficulty * 0.28).coerceIn(0.0, 1.0)
        val effect = when (scenario) {
            "HYPOTHETISCHER NUTZEN" -> -0.08
            "HYPOTHETISCHER SCHADEN" -> 0.08
            else -> 0.0
        }
        val testProbability = (controlProbability + effect).coerceIn(0.0, 1.0)
        // Gepaarter Vergleich: derselbe Zufallswert entscheidet beide Gruppen.
        val sharedDraw = random.nextDouble()
        val controlError = sharedDraw < controlProbability
        val testError = sharedDraw < testProbability
        if (controlError) controlErrors++
        if (testError) testErrors++
        if (controlError && !testError) controlOnlyErrors++
        if (!controlError && testError) testOnlyErrors++
    }
    return NexusExperimentSimulation(
        id = UUID.randomUUID().toString(), protocolId = protocolId, timestamp = now,
        scenario = scenario, sampleSize = sampleSize, controlErrors = controlErrors,
        testErrors = testErrors, seed = seed, pairedData = true,
        controlOnlyErrors = controlOnlyErrors, testOnlyErrors = testOnlyErrors
    )
}

private fun nexusStableHypothesisId(statement: String): String {
    val normalized = statement.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    return "H-" + UUID.nameUUIDFromBytes(normalized.toByteArray(Charsets.UTF_8)).toString()
}

private data class NexusMemoryRelation(
    val id: String, val fromId: String, val toId: String, val type: String,
    val sharedConcepts: List<String>, val strength: Double, val createdAt: Long
)

private data class NexusMemoryEvent(
    val id: String, val entryId: String, val event: String,
    val details: String, val timestamp: Long
)

private data class NexusIntegrityTestResult(
    val name: String,
    val passed: Boolean,
    val detail: String
)

private data class NexusStrategyCandidate(
    val id: String,
    val label: String,
    val signalWeight: Double,
    val noiseWeight: Double,
    val threshold: Double
)

private data class NexusStrategyScore(
    val candidate: NexusStrategyCandidate,
    val developmentCorrect: Int,
    val developmentTotal: Int,
    val holdoutCorrect: Int,
    val holdoutTotal: Int
) {
    val developmentAccuracy: Double
        get() = if (developmentTotal == 0) 0.0 else developmentCorrect.toDouble() / developmentTotal
    val holdoutAccuracy: Double
        get() = if (holdoutTotal == 0) 0.0 else holdoutCorrect.toDouble() / holdoutTotal
}

private data class NexusEvolutionBenchmarkReport(
    val timestamp: Long,
    val developmentSeed: Long,
    val holdoutSeed: Long,
    val scores: List<NexusStrategyScore>,
    val selectedCandidateId: String,
    val baselineCandidateId: String,
    val note: String
)

private data class NexusSyntheticCase(
    val signal: Double,
    val noise: Double,
    val target: Boolean
)

private const val NEXUS_EVOLUTION_MAX_CANDIDATES = 8
private const val NEXUS_EVOLUTION_DATASET_SIZE = 512

private fun nexusGenerateSyntheticDataset(seed: Long, size: Int): List<NexusSyntheticCase> {
    val random = Random(seed)
    return List(size.coerceIn(1, 5000)) {
        val signal = random.nextDouble()
        val noise = random.nextDouble()
        // Synthetic target rule, intentionally explicit and not a claim about real-world truth.
        val target = (0.75 * signal + 0.25 * noise) >= 0.5
        NexusSyntheticCase(signal, noise, target)
    }
}

private fun nexusPredict(candidate: NexusStrategyCandidate, sample: NexusSyntheticCase): Boolean =
    candidate.signalWeight * sample.signal + candidate.noiseWeight * sample.noise >= candidate.threshold

private fun nexusScoreCandidate(
    candidate: NexusStrategyCandidate,
    development: List<NexusSyntheticCase>,
    holdout: List<NexusSyntheticCase>
): NexusStrategyScore {
    val developmentCorrect = development.count { nexusPredict(candidate, it) == it.target }
    val holdoutCorrect = holdout.count { nexusPredict(candidate, it) == it.target }
    return NexusStrategyScore(candidate, developmentCorrect, development.size, holdoutCorrect, holdout.size)
}

private fun nexusGenerateStrategyCandidates(): List<NexusStrategyCandidate> = listOf(
    NexusStrategyCandidate("baseline", "Baseline: Signal pur", 1.0, 0.0, 0.5),
    NexusStrategyCandidate("balanced", "Kandidat: Signal + Rauschen gewichtet", 0.75, 0.25, 0.5),
    NexusStrategyCandidate("signal_strong", "Kandidat: starkes Signal", 1.5, 0.0, 0.75),
    NexusStrategyCandidate("noise_sensitive", "Kandidat: rauschsensitiv", 0.5, 0.5, 0.5),
    NexusStrategyCandidate("noise_negative", "Kandidat: negatives Rauschen", 1.0, -0.25, 0.5)
).take(NEXUS_EVOLUTION_MAX_CANDIDATES)

private fun nexusRunEvolutionBenchmark(
    developmentSeed: Long = 730201L,
    holdoutSeed: Long = 930207L
): NexusEvolutionBenchmarkReport {
    val candidates = nexusGenerateStrategyCandidates()
    val development = nexusGenerateSyntheticDataset(developmentSeed, NEXUS_EVOLUTION_DATASET_SIZE)
    val holdout = nexusGenerateSyntheticDataset(holdoutSeed, NEXUS_EVOLUTION_DATASET_SIZE)
    val developmentScores = candidates.map { candidate ->
        val correct = development.count { nexusPredict(candidate, it) == it.target }
        NexusStrategyScore(candidate, correct, development.size, 0, 0)
    }
    val selected = developmentScores.sortedWith(
        compareByDescending<NexusStrategyScore> { it.developmentAccuracy }
            .thenBy { it.candidate.id }
    ).first()
    val baseline = candidates.first { it.id == "baseline" }
    val evaluated = listOf(baseline, selected.candidate).distinctBy { it.id }
        .map { nexusScoreCandidate(it, development, holdout) }
    return NexusEvolutionBenchmarkReport(
        timestamp = System.currentTimeMillis(),
        developmentSeed = developmentSeed,
        holdoutSeed = holdoutSeed,
        scores = evaluated,
        selectedCandidateId = selected.candidate.id,
        baselineCandidateId = baseline.id,
        note = "Synthetische Demonstration: Kandidatenraum und Zielregel sind fest im Code definiert. Holdout wird erst nach Auswahl ausgewertet."
    )
}

private data class NexusEvidenceReviewEvent(
    val id: String, val entryId: String, val timestamp: Long,
    val previousStatus: String, val newStatus: String,
    val method: String, val reference: String, val entryVersion: Int
)


private fun nexusHasExplicitFailureMarker(entry: NexusMemoryEntry): Boolean {
    val text = entry.title + "\n" + entry.content
    return Regex("""(?i)(\[FEHLER\]|FEHLTRITT\s*:|FEHLERERFAHRUNG\s*:)""").containsMatchIn(text)
}

private data class NexusArchivedExperience(
    val archiveId: Long,
    val entryId: String,
    val archiveVersion: Int,
    val recordedAt: Long,
    val reason: String,
    val entry: NexusMemoryEntry
)

/**
 * Append-only archive. There is deliberately no update/delete API.
 * Every snapshot is stored as a separate SQLite row; the active 300-item
 * SharedPreferences index remains a cache, not the source of historical truth.
 */
private class NexusExperienceArchive(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "nexus_experience_archive_v1.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE experience_versions (" +
                "archive_id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "entry_id TEXT NOT NULL, archive_version INTEGER NOT NULL, " +
                "recorded_at INTEGER NOT NULL, reason TEXT NOT NULL, snapshot TEXT NOT NULL, " +
                "UNIQUE(entry_id, archive_version))"
        )
        db.execSQL("CREATE INDEX idx_experience_entry ON experience_versions(entry_id, archive_version)")
        db.execSQL("CREATE INDEX idx_experience_time ON experience_versions(recorded_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { }

    private fun encode(entry: NexusMemoryEntry): String {
        val concepts = JSONArray()
        entry.concepts.forEach { concepts.put(it) }
        val parents = JSONArray()
        entry.parentIds.forEach { parents.put(it) }
        return JSONObject()
            .put("id", entry.id).put("timestamp", entry.timestamp)
            .put("type", entry.type).put("title", entry.title)
            .put("content", entry.content).put("concepts", concepts)
            .put("version", entry.version).put("layer", entry.layer)
            .put("status", entry.status).put("confidence", entry.confidence)
            .put("source", entry.source).put("parentIds", parents)
            .put("updatedAt", entry.updatedAt)
            .put("evidenceType", entry.evidenceType)
            .put("evidenceMethod", entry.evidenceMethod)
            .put("evidenceReference", entry.evidenceReference)
            .put("reviewStatus", entry.reviewStatus).toString()
    }

    private fun decode(raw: String): NexusMemoryEntry {
        val obj = JSONObject(raw)
        val conceptsArray = obj.optJSONArray("concepts") ?: JSONArray()
        val concepts = buildList {
            for (i in 0 until conceptsArray.length()) {
                val value = conceptsArray.optString(i)
                if (value.isNotBlank()) add(value)
            }
        }
        val parentsArray = obj.optJSONArray("parentIds") ?: JSONArray()
        val parents = buildList {
            for (i in 0 until parentsArray.length()) {
                val value = parentsArray.optString(i)
                if (value.isNotBlank()) add(value)
            }
        }
        val stamp = obj.optLong("timestamp", System.currentTimeMillis())
        val kind = obj.optString("type", "ERFAHRUNG")
        val source = obj.optString("source", "LEGACY_MIGRATION")
        return NexusMemoryEntry(
            id = obj.optString("id"), timestamp = stamp, type = kind,
            title = obj.optString("title"), content = obj.optString("content"),
            concepts = concepts, version = obj.optInt("version", 1),
            layer = obj.optString("layer", "EXPERIENCE"),
            status = obj.optString("status", "ACTIVE"),
            confidence = obj.optDouble("confidence", 0.5).coerceIn(0.0, 1.0),
            source = source, parentIds = parents,
            updatedAt = obj.optLong("updatedAt", stamp),
            evidenceType = obj.optString("evidenceType", "UNKLAR"),
            evidenceMethod = obj.optString("evidenceMethod", "NICHT_DOKUMENTIERT"),
            evidenceReference = obj.optString("evidenceReference", ""),
            reviewStatus = obj.optString("reviewStatus", "UNGEPRUEFT")
        )
    }

    @Synchronized fun append(entry: NexusMemoryEntry, reason: String): Int {
        val db = writableDatabase
        val cursor = db.rawQuery(
            "SELECT COALESCE(MAX(archive_version), 0) FROM experience_versions WHERE entry_id = ?",
            arrayOf(entry.id)
        )
        val nextVersion = try {
            maxOf(if (cursor.moveToFirst()) cursor.getInt(0) + 1 else 1, entry.version)
        } finally { cursor.close() }
        val archivedSnapshot = entry.copy(version = nextVersion)
        val values = ContentValues().apply {
            put("entry_id", entry.id)
            put("archive_version", nextVersion)
            put("recorded_at", System.currentTimeMillis())
            put("reason", reason.take(300))
            put("snapshot", encode(archivedSnapshot))
        }
        db.insertOrThrow("experience_versions", null, values)
        return nextVersion
    }

    @Synchronized fun importLegacyOnce(entries: List<NexusMemoryEntry>, prefs: android.content.SharedPreferences) {
        if (prefs.getBoolean("experience_archive_legacy_import_v1", false)) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            entries.asReversed().forEach { entry ->
                val exists = db.rawQuery(
                    "SELECT 1 FROM experience_versions WHERE entry_id = ? LIMIT 1",
                    arrayOf(entry.id)
                ).use { it.moveToFirst() }
                if (!exists) {
                    val values = ContentValues().apply {
                        put("entry_id", entry.id)
                        put("archive_version", 1)
                        put("recorded_at", entry.timestamp)
                        put("reason", "IMPORT_ALTBESTAND")
                        put("snapshot", encode(entry))
                    }
                    db.insertOrThrow("experience_versions", null, values)
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        prefs.edit().putBoolean("experience_archive_legacy_import_v1", true).commit()
    }

    @Synchronized fun loadLatest(limit: Int = 5000): List<NexusArchivedExperience> {
        val result = mutableListOf<NexusArchivedExperience>()
        readableDatabase.rawQuery(
            "SELECT archive_id, entry_id, archive_version, recorded_at, reason, snapshot " +
                "FROM experience_versions ORDER BY recorded_at DESC, archive_id DESC LIMIT ?",
            arrayOf(limit.coerceIn(1, 20000).toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                try {
                    result.add(NexusArchivedExperience(
                        cursor.getLong(0), cursor.getString(1), cursor.getInt(2),
                        cursor.getLong(3), cursor.getString(4), decode(cursor.getString(5))
                    ))
                } catch (_: Exception) { /* one damaged snapshot must not hide other history */ }
            }
        }
        return result
    }

    @Synchronized fun loadAll(): List<NexusArchivedExperience> {
        val result = mutableListOf<NexusArchivedExperience>()
        readableDatabase.rawQuery(
            "SELECT archive_id, entry_id, archive_version, recorded_at, reason, snapshot " +
                "FROM experience_versions ORDER BY recorded_at ASC, archive_id ASC",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                try {
                    result.add(NexusArchivedExperience(
                        cursor.getLong(0), cursor.getString(1), cursor.getInt(2),
                        cursor.getLong(3), cursor.getString(4), decode(cursor.getString(5))
                    ))
                } catch (_: Exception) { }
            }
        }
        return result
    }

    @Synchronized fun count(): Long {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM experience_versions", null).use {
            return if (it.moveToFirst()) it.getLong(0) else 0L
        }
    }

    @Synchronized fun explicitFailureCount(): Long {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM experience_versions WHERE reason = ?",
            arrayOf("MARKIERTE_FEHLERERFAHRUNG")
        ).use { return if (it.moveToFirst()) it.getLong(0) else 0L }
    }

    @Synchronized fun versionsFor(entryId: String, limit: Int = 50): List<NexusArchivedExperience> {
        val result = mutableListOf<NexusArchivedExperience>()
        readableDatabase.rawQuery(
            "SELECT archive_id, entry_id, archive_version, recorded_at, reason, snapshot " +
                "FROM experience_versions WHERE entry_id = ? ORDER BY archive_version DESC LIMIT ?",
            arrayOf(entryId, limit.coerceIn(1, 500).toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                try {
                    result.add(NexusArchivedExperience(
                        cursor.getLong(0), cursor.getString(1), cursor.getInt(2),
                        cursor.getLong(3), cursor.getString(4), decode(cursor.getString(5))
                    ))
                } catch (_: Exception) { }
            }
        }
        return result
    }
}

private class NexusLivingMemory(context: Context) {
    private val prefs = context.getSharedPreferences(NEXUS_PREFS, Context.MODE_PRIVATE)
    private val experienceArchive = NexusExperienceArchive(context)
    private val relationKey = "relations_v1"
    private val eventKey = "evolution_events_v1"
    private val experimentKey = "experiments_v1"
    private val hypothesisKey = "hypotheses_v1"
    private val proposalKey = "rule_proposals_v1"
    private val evidenceReviewHistoryKey = "evidence_review_history_v1"
    private val experimentSimulationKey = "experiment_simulation_results_v1"
    private val relationLimit = 2000
    private val eventLimit = 500

    init {
        migrateLegacyEntries()
        experienceArchive.importLegacyOnce(load(), prefs)
    }

    fun archivedExperienceCount(): Long = experienceArchive.count()

    fun markedFailureExperienceCount(): Long = experienceArchive.explicitFailureCount()

    fun archivedEntries(limit: Int = 10000): List<NexusMemoryEntry> =
        experienceArchive.loadLatest(limit).map { it.entry }

    fun archivedVersions(entryId: String): List<NexusArchivedExperience> =
        experienceArchive.versionsFor(entryId)

    fun recentExperienceComparisons(limit: Int = 5): List<Pair<NexusMemoryEntry, NexusMemoryEntry>> {
        val snapshots = experienceArchive.loadLatest(10000)
        val sameRecordChanges = snapshots.groupBy { it.entryId }.values.mapNotNull { versions ->
            val ordered = versions.sortedBy { it.archiveVersion }
            if (ordered.size < 2) null else ordered[ordered.lastIndex - 1].entry to ordered.last().entry
        }
        val distinctExperiences = snapshots.map { it.entry }
            .distinctBy { it.id + "|" + it.version + "|" + it.content }
            .sortedByDescending { it.timestamp }
        val relatedNewExperiences = mutableListOf<Pair<NexusMemoryEntry, NexusMemoryEntry>>()
        for (newer in distinctExperiences) {
            val newerConcepts = newer.concepts.map { it.lowercase(Locale.ROOT) }.toSet()
            val older = distinctExperiences.firstOrNull { candidate ->
                candidate.id != newer.id && candidate.timestamp < newer.timestamp &&
                    (candidate.title.equals(newer.title, true) ||
                        candidate.concepts.map { it.lowercase(Locale.ROOT) }.toSet().intersect(newerConcepts).size >= 3)
            }
            if (older != null) relatedNewExperiences.add(older to newer)
            if (relatedNewExperiences.size >= limit * 2) break
        }
        return (sameRecordChanges + relatedNewExperiences)
            .distinctBy { it.first.id + "|" + it.second.id + "|" + it.second.version }
            .sortedByDescending { it.second.timestamp }
            .take(limit)
    }

    private fun isIndependentMemorySource(source: String): Boolean =
        source in setOf("OPENAI_API", "USER_NOTE", "EXTERNAL_OBSERVATION", "EXPERIMENT_RESULT")

    fun qualityRelations(): List<NexusMemoryRelation> {
        val byId = load().associateBy { it.id }
        return loadRelations().filter { relation ->
            val from = byId[relation.fromId]
            val to = byId[relation.toId]
            from != null && to != null &&
                isIndependentMemorySource(from.source) && isIndependentMemorySource(to.source) &&
                relation.sharedConcepts.distinct().size >= 4 && relation.strength >= 0.45 &&
                !from.title.equals(to.title, true)
        }
    }

    private fun inferLayer(type: String): String = when {
        type.contains("CONFLICT", true) || type.contains("WIDERSPRUCH", true) -> "CONFLICT"
        type.contains("POTENTIAL", true) || type.contains("HYPOTH", true) -> "POTENTIAL"
        type.contains("META", true) -> "META"
        type.contains("CORE", true) || type.contains("EVOLUTION", true) -> "EVOLUTION"
        else -> "EXPERIENCE"
    }

    fun load(): List<NexusMemoryEntry> {
        val raw = prefs.getString(NEXUS_ENTRIES, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val conceptsArray = obj.optJSONArray("concepts") ?: JSONArray()
                    val concepts = buildList {
                        for (j in 0 until conceptsArray.length()) {
                            val value = conceptsArray.optString(j)
                            if (value.isNotBlank()) add(value)
                        }
                    }
                    val parentsArray = obj.optJSONArray("parentIds") ?: JSONArray()
                    val parents = buildList {
                        for (j in 0 until parentsArray.length()) {
                            val value = parentsArray.optString(j)
                            if (value.isNotBlank()) add(value)
                        }
                    }
                    val stamp = obj.optLong("timestamp", System.currentTimeMillis())
                    val kind = obj.optString("type", "ERFAHRUNG")
                    add(NexusMemoryEntry(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        timestamp = stamp, type = kind, title = obj.optString("title"),
                        content = obj.optString("content"), concepts = concepts,
                        version = obj.optInt("version", 1),
                        layer = obj.optString("layer").ifBlank { inferLayer(kind) },
                        status = obj.optString("status", "ACTIVE"),
                        confidence = obj.optDouble("confidence", 0.5).coerceIn(0.0, 1.0),
                        source = obj.optString("source", "LEGACY_MIGRATION"),
                        parentIds = parents, updatedAt = obj.optLong("updatedAt", stamp),
                        evidenceType = obj.optString("evidenceType").ifBlank {
                            nexusInferEvidenceType(obj.optString("source", "LEGACY_MIGRATION"), kind)
                        },
                        evidenceMethod = obj.optString("evidenceMethod", "NICHT_DOKUMENTIERT"),
                        evidenceReference = obj.optString("evidenceReference", ""),
                        reviewStatus = obj.optString("reviewStatus", "UNGEPRUEFT")
                    ))
                }
            }.sortedByDescending { it.timestamp }
        } catch (_: Exception) { emptyList() }
    }

    private fun writeEntries(items: List<NexusMemoryEntry>) {
        val array = JSONArray()
        items.take(NEXUS_MEMORY_LIMIT).reversed().forEach { item ->
            val concepts = JSONArray()
            item.concepts.forEach { concepts.put(it) }
            val parents = JSONArray()
            item.parentIds.forEach { parents.put(it) }
            array.put(JSONObject()
                .put("id", item.id).put("timestamp", item.timestamp)
                .put("type", item.type).put("title", item.title)
                .put("content", item.content).put("concepts", concepts)
                .put("version", item.version).put("layer", item.layer)
                .put("status", item.status).put("confidence", item.confidence)
                .put("source", item.source).put("parentIds", parents)
                .put("updatedAt", item.updatedAt)
                .put("evidenceType", item.evidenceType)
                .put("evidenceMethod", item.evidenceMethod)
                .put("evidenceReference", item.evidenceReference)
                .put("reviewStatus", item.reviewStatus))
        }
        prefs.edit().putString(NEXUS_ENTRIES, array.toString()).apply()
    }

    @Synchronized private fun migrateLegacyEntries() {
        val raw = prefs.getString(NEXUS_ENTRIES, null) ?: return
        try {
            val array = JSONArray(raw)
            var needs = false
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                if (!obj.has("layer") || !obj.has("status") || !obj.has("confidence") ||
                    !obj.has("evidenceType") || !obj.has("evidenceMethod") ||
                    !obj.has("evidenceReference") || !obj.has("reviewStatus")) {
                    needs = true
                    break
                }
            }
            if (needs) writeEntries(load())
        } catch (_: Exception) { /* preserve unreadable legacy data untouched */ }
    }

    @Synchronized fun loadEvidenceReviewHistory(entryId: String): List<NexusEvidenceReviewEvent> {
        val raw = prefs.getString(evidenceReviewHistoryKey, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    if (entryId.isNotBlank() && obj.optString("entryId") != entryId) continue
                    add(NexusEvidenceReviewEvent(
                        id = obj.optString("id"),
                        entryId = obj.optString("entryId"),
                        timestamp = obj.optLong("timestamp"),
                        previousStatus = obj.optString("previousStatus", "UNGEPRUEFT"),
                        newStatus = obj.optString("newStatus", "UNGEPRUEFT"),
                        method = obj.optString("method", ""),
                        reference = obj.optString("reference", ""),
                        entryVersion = obj.optInt("entryVersion", 1)
                    ))
                }
            }.sortedByDescending { it.timestamp }
        } catch (_: Exception) { emptyList() }
    }

    private fun appendEvidenceReviewEvent(event: NexusEvidenceReviewEvent) {
        val raw = prefs.getString(evidenceReviewHistoryKey, "[]") ?: "[]"
        val array = try { JSONArray(raw) } catch (_: Exception) { JSONArray() }
        val obj = JSONObject()
            .put("id", event.id)
            .put("entryId", event.entryId)
            .put("timestamp", event.timestamp)
            .put("previousStatus", event.previousStatus)
            .put("newStatus", event.newStatus)
            .put("method", event.method)
            .put("reference", event.reference)
            .put("entryVersion", event.entryVersion)
        val combined = JSONArray().put(obj)
        for (i in 0 until array.length()) {
            if (combined.length() >= 500) break
            val old = array.optJSONObject(i) ?: continue
            combined.put(old)
        }
        prefs.edit().putString(evidenceReviewHistoryKey, combined.toString()).apply()
    }

    @Synchronized fun updateEvidenceReview(
        entryId: String, evidenceMethod: String, evidenceReference: String, reviewStatus: String
    ): Boolean {
        val allowed = setOf("UNGEPRUEFT", "UNENTSCHIEDEN", "VORLAEUFIG_GESTUETZT", "WIDERLEGT")
        if (reviewStatus !in allowed) return false
        val current = load()
        val target = current.firstOrNull { it.id == entryId } ?: return false
        val now = System.currentTimeMillis()
        val updated = target.copy(
            evidenceMethod = evidenceMethod.trim().ifBlank { "NICHT_DOKUMENTIERT" },
            evidenceReference = evidenceReference.trim(),
            reviewStatus = reviewStatus,
            updatedAt = now,
            version = target.version + 1
        )
        experienceArchive.append(updated, "MANUELLE_BELEGPRUEFUNG")
        writeEntries(current.map { if (it.id == entryId) updated else it })
        appendEvidenceReviewEvent(NexusEvidenceReviewEvent(
            id = UUID.randomUUID().toString(),
            entryId = entryId,
            timestamp = now,
            previousStatus = target.reviewStatus,
            newStatus = reviewStatus,
            method = updated.evidenceMethod,
            reference = updated.evidenceReference,
            entryVersion = updated.version
        ))
        return true
    }

    @Synchronized fun save(entry: NexusMemoryEntry) {
        val oldEntries = load()
        experienceArchive.append(entry, if (nexusHasExplicitFailureMarker(entry)) "MARKIERTE_FEHLERERFAHRUNG" else "NEUE_ERFAHRUNG")
        val existingRelations = loadRelations()
        val additions = mutableListOf<NexusMemoryRelation>()
        if (isIndependentMemorySource(entry.source)) {
            oldEntries.filter { isIndependentMemorySource(it.source) }.take(80).forEach { old ->
            if (old.id == entry.id) return@forEach
            val shared = entry.concepts.map { it.lowercase(Locale.ROOT) }.toSet()
                .intersect(old.concepts.map { it.lowercase(Locale.ROOT) }.toSet())
            val distinctive = shared.filterNot { it in setOf(
                "core", "zyklus", "entscheidung", "kandidaten", "score", "bericht",
                "auswertung", "widersprüche", "generation", "erinnerungen", "verwendete",
                "mögliche", "hypothesen", "neue", "untersuche", "untersuchung"
            ) }
            val sameReportFamily = old.type == entry.type && old.title.equals(entry.title, true)
            val alreadyLinked = existingRelations.any { relation ->
                relation.type == "THEMATIC_SIMILARITY" && setOf(relation.fromId, relation.toId) == setOf(entry.id, old.id)
            }
            if (distinctive.size >= 4 && !entry.title.equals(old.title, true) && !sameReportFamily && !alreadyLinked) {
                val base = minOf(entry.concepts.toSet().size, old.concepts.toSet().size).coerceAtLeast(1)
                additions.add(NexusMemoryRelation(
                    UUID.randomUUID().toString(), entry.id, old.id, "THEMATIC_SIMILARITY",
                    distinctive.toList().take(12), (distinctive.size.toDouble() / base).coerceIn(0.0, 1.0),
                    System.currentTimeMillis()
                ))
            }
        }
        }
        val selectedAdditions = additions.sortedByDescending { it.strength }.take(3)
        writeEntries(listOf(entry) + oldEntries)
        val allRelations = (existingRelations + selectedAdditions)
            .groupBy { listOf(it.fromId, it.toId, it.type).sorted().joinToString("|") }
            .values.mapNotNull { group -> group.maxByOrNull { it.strength } }
            .sortedBy { it.createdAt }
            .takeLast(relationLimit)
        writeRelations(allRelations)
    }

    fun loadRelations(): List<NexusMemoryRelation> {
        val raw = prefs.getString(relationKey, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val ca = obj.optJSONArray("sharedConcepts") ?: JSONArray()
                    val shared = buildList {
                        for (j in 0 until ca.length()) {
                            val value = ca.optString(j)
                            if (value.isNotBlank()) add(value)
                        }
                    }
                    add(NexusMemoryRelation(
                        obj.optString("id"), obj.optString("fromId"), obj.optString("toId"),
                        obj.optString("type", "SHARES_CONCEPTS"), shared,
                        obj.optDouble("strength", 0.0), obj.optLong("createdAt")
                    ))
                }
            }.sortedByDescending { it.createdAt }
        } catch (_: Exception) { emptyList() }
    }

    private fun writeRelations(items: List<NexusMemoryRelation>) {
        val array = JSONArray()
        items.takeLast(relationLimit).forEach { item ->
            val concepts = JSONArray()
            item.sharedConcepts.forEach { concepts.put(it) }
            array.put(JSONObject().put("id", item.id).put("fromId", item.fromId)
                .put("toId", item.toId).put("type", item.type)
                .put("sharedConcepts", concepts).put("strength", item.strength)
                .put("createdAt", item.createdAt))
        }
        prefs.edit().putString(relationKey, array.toString()).apply()
    }

    @Synchronized fun recordEvent(entryId: String, event: String, details: String) {
        val all = loadEvents().toMutableList()
        all.add(NexusMemoryEvent(UUID.randomUUID().toString(), entryId, event, details, System.currentTimeMillis()))
        val array = JSONArray()
        all.takeLast(eventLimit).forEach { item ->
            array.put(JSONObject().put("id", item.id).put("entryId", item.entryId)
                .put("event", item.event).put("details", item.details).put("timestamp", item.timestamp))
        }
        prefs.edit().putString(eventKey, array.toString()).apply()
    }

    fun loadEvents(): List<NexusMemoryEvent> {
        val raw = prefs.getString(eventKey, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(NexusMemoryEvent(obj.optString("id"), obj.optString("entryId"),
                        obj.optString("event"), obj.optString("details"), obj.optLong("timestamp")))
                }
            }.sortedByDescending { it.timestamp }
        } catch (_: Exception) { emptyList() }
    }

    fun loadExperiments(): List<NexusExperimentRecord> {
        val raw = prefs.getString(experimentKey, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(NexusExperimentRecord(
                        id = obj.optString("id"), timestamp = obj.optLong("timestamp"),
                        hypothesis = obj.optString("hypothesis"), metric = obj.optString("metric"),
                        baseline = obj.optString("baseline"), testObservation = obj.optString("testObservation"),
                        comparisonObservation = obj.optString("comparisonObservation"), method = obj.optString("method"),
                        dataSource = obj.optString("dataSource"), outcome = obj.optString("outcome"),
                        limitations = obj.optString("limitations")
                    ))
                }
            }.sortedByDescending { it.timestamp }
        } catch (_: Exception) { emptyList() }
    }

    @Synchronized fun saveExperiment(record: NexusExperimentRecord) {
        val all = (listOf(record) + loadExperiments()).take(100)
        val array = JSONArray()
        all.reversed().forEach { item ->
            array.put(JSONObject()
                .put("id", item.id).put("timestamp", item.timestamp)
                .put("hypothesis", item.hypothesis).put("metric", item.metric)
                .put("baseline", item.baseline).put("testObservation", item.testObservation)
                .put("comparisonObservation", item.comparisonObservation)
                .put("method", item.method).put("dataSource", item.dataSource)
                .put("outcome", item.outcome).put("limitations", item.limitations))
        }
        prefs.edit().putString(experimentKey, array.toString()).apply()
    }

    @Synchronized fun loadExperimentSimulations(): List<NexusExperimentSimulation> {
        val raw = prefs.getString(experimentSimulationKey, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(NexusExperimentSimulation(
                        id = obj.optString("id"), protocolId = obj.optString("protocolId"),
                        timestamp = obj.optLong("timestamp"), scenario = obj.optString("scenario"),
                        sampleSize = obj.optInt("sampleSize"), controlErrors = obj.optInt("controlErrors"),
                        testErrors = obj.optInt("testErrors"), seed = obj.optLong("seed"),
                        pairedData = obj.optBoolean("pairedData", false),
                        controlOnlyErrors = obj.optInt("controlOnlyErrors", 0),
                        testOnlyErrors = obj.optInt("testOnlyErrors", 0)
                    ))
                }
            }.sortedByDescending { it.timestamp }
        } catch (_: Exception) { emptyList() }
    }

    @Synchronized fun saveExperimentSimulation(result: NexusExperimentSimulation) {
        val all = (listOf(result) + loadExperimentSimulations()).take(100)
        val array = JSONArray()
        all.reversed().forEach { item ->
            array.put(JSONObject().put("id", item.id).put("protocolId", item.protocolId)
                .put("timestamp", item.timestamp).put("scenario", item.scenario)
                .put("sampleSize", item.sampleSize).put("controlErrors", item.controlErrors)
                .put("testErrors", item.testErrors).put("seed", item.seed)
                .put("pairedData", item.pairedData)
                .put("controlOnlyErrors", item.controlOnlyErrors)
                .put("testOnlyErrors", item.testOnlyErrors))
        }
        prefs.edit().putString(experimentSimulationKey, array.toString()).apply()
    }

    fun loadHypotheses(): List<NexusHypothesisRecord> {
        val raw = prefs.getString(hypothesisKey, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(NexusHypothesisRecord(
                        id = obj.optString("id"), statement = obj.optString("statement"),
                        version = obj.optInt("version", 1),
                        parentId = obj.optString("parentId").ifBlank { null },
                        generation = obj.optInt("generation", 1),
                        score = obj.optDouble("score", 0.0),
                        status = obj.optString("status", "PROPOSED"),
                        recurrenceCount = obj.optInt("recurrenceCount", 1),
                        firstSeenAt = obj.optLong("firstSeenAt"),
                        lastSeenAt = obj.optLong("lastSeenAt")
                    ))
                }
            }.sortedByDescending { it.lastSeenAt }
        } catch (_: Exception) { emptyList() }
    }

    fun findSimilarHypotheses(threshold: Double = 0.72): List<NexusHypothesisSimilarity> {
        val records = loadHypotheses()
        val matches = mutableListOf<NexusHypothesisSimilarity>()
        for (i in 0 until records.size) {
            for (j in i + 1 until records.size) {
                val first = records[i]
                val second = records[j]
                if (first.id == second.id) continue
                val similarity = nexusHypothesisTextSimilarity(first.statement, second.statement)
                if (similarity >= threshold) {
                    matches.add(NexusHypothesisSimilarity(first, second, similarity))
                }
            }
        }
        return matches.sortedByDescending { it.score }
    }

    @Synchronized fun saveHypothesis(record: NexusHypothesisRecord) {
        val old = loadHypotheses()
        val previous = old.firstOrNull { it.id == record.id }
        val merged = record.copy(
            version = previous?.version ?: record.version,
            firstSeenAt = previous?.firstSeenAt ?: record.firstSeenAt,
            recurrenceCount = (previous?.recurrenceCount ?: 0) + 1,
            status = previous?.status ?: record.status
        )
        val all = (listOf(merged) + old.filterNot { it.id == merged.id }).take(500)
        val array = JSONArray()
        all.reversed().forEach { item ->
            array.put(JSONObject()
                .put("id", item.id).put("statement", item.statement)
                .put("version", item.version).put("parentId", item.parentId ?: "")
                .put("generation", item.generation).put("score", item.score)
                .put("status", item.status).put("recurrenceCount", item.recurrenceCount)
                .put("firstSeenAt", item.firstSeenAt).put("lastSeenAt", item.lastSeenAt))
        }
        prefs.edit().putString(hypothesisKey, array.toString()).apply()
    }

    fun loadRuleProposals(): List<NexusRuleProposal> {
        val raw = prefs.getString(proposalKey, "[]") ?: "[]"
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(NexusRuleProposal(
                        id = obj.optString("id"), hypothesisId = obj.optString("hypothesisId"),
                        proposedChange = obj.optString("proposedChange"), rationale = obj.optString("rationale"),
                        testPlan = obj.optString("testPlan"), rollbackCondition = obj.optString("rollbackCondition"),
                        status = obj.optString("status", "PROPOSED_ONLY"), createdAt = obj.optLong("createdAt")
                    ))
                }
            }.sortedByDescending { it.createdAt }
        } catch (_: Exception) { emptyList() }
    }

    @Synchronized fun saveRuleProposal(record: NexusRuleProposal) {
        val all = (listOf(record) + loadRuleProposals()).take(200)
        val array = JSONArray()
        all.reversed().forEach { item ->
            array.put(JSONObject()
                .put("id", item.id).put("hypothesisId", item.hypothesisId)
                .put("proposedChange", item.proposedChange).put("rationale", item.rationale)
                .put("testPlan", item.testPlan).put("rollbackCondition", item.rollbackCondition)
                .put("status", item.status).put("createdAt", item.createdAt))
        }
        prefs.edit().putString(proposalKey, array.toString()).apply()
    }

    fun exportCompleteMemoryJson(): String {
        fun entryJson(entry: NexusMemoryEntry): JSONObject {
            val concepts = JSONArray()
            entry.concepts.forEach { concepts.put(it) }
            val parents = JSONArray()
            entry.parentIds.forEach { parents.put(it) }
            return JSONObject()
                .put("id", entry.id).put("timestamp", entry.timestamp)
                .put("type", entry.type).put("title", entry.title)
                .put("content", entry.content).put("concepts", concepts)
                .put("version", entry.version).put("layer", entry.layer)
                .put("status", entry.status).put("confidence", entry.confidence)
                .put("source", entry.source).put("parentIds", parents)
                .put("updatedAt", entry.updatedAt)
                .put("evidenceType", entry.evidenceType)
                .put("evidenceMethod", entry.evidenceMethod)
                .put("evidenceReference", entry.evidenceReference)
                .put("reviewStatus", entry.reviewStatus)
        }
        val archive = JSONArray()
        experienceArchive.loadAll().forEach { item ->
            archive.put(JSONObject()
                .put("archiveId", item.archiveId).put("entryId", item.entryId)
                .put("archiveVersion", item.archiveVersion).put("recordedAt", item.recordedAt)
                .put("reason", item.reason).put("snapshot", entryJson(item.entry)))
        }
        val active = JSONArray()
        load().forEach { active.put(entryJson(it)) }
        val relationArray = JSONArray()
        loadRelations().forEach { item ->
            val concepts = JSONArray()
            item.sharedConcepts.forEach { concepts.put(it) }
            relationArray.put(JSONObject().put("id", item.id).put("fromId", item.fromId)
                .put("toId", item.toId).put("type", item.type).put("sharedConcepts", concepts)
                .put("strength", item.strength).put("createdAt", item.createdAt))
        }
        val eventArray = JSONArray()
        loadEvents().forEach { item ->
            eventArray.put(JSONObject().put("id", item.id).put("entryId", item.entryId)
                .put("event", item.event).put("details", item.details).put("timestamp", item.timestamp))
        }
        val reviewArray = JSONArray()
        loadEvidenceReviewHistory("").forEach { item ->
            reviewArray.put(JSONObject().put("id", item.id).put("entryId", item.entryId)
                .put("timestamp", item.timestamp).put("previousStatus", item.previousStatus)
                .put("newStatus", item.newStatus).put("method", item.method)
                .put("reference", item.reference).put("entryVersion", item.entryVersion))
        }
        val experimentArray = JSONArray()
        loadExperiments().forEach { item ->
            experimentArray.put(JSONObject().put("id", item.id).put("timestamp", item.timestamp)
                .put("hypothesis", item.hypothesis).put("metric", item.metric).put("baseline", item.baseline)
                .put("testObservation", item.testObservation).put("comparisonObservation", item.comparisonObservation)
                .put("method", item.method).put("dataSource", item.dataSource)
                .put("outcome", item.outcome).put("limitations", item.limitations))
        }
        val simulationArray = JSONArray()
        loadExperimentSimulations().forEach { item ->
            simulationArray.put(JSONObject().put("id", item.id).put("protocolId", item.protocolId)
                .put("timestamp", item.timestamp).put("scenario", item.scenario)
                .put("sampleSize", item.sampleSize).put("controlErrors", item.controlErrors)
                .put("testErrors", item.testErrors).put("seed", item.seed)
                .put("pairedData", item.pairedData).put("controlOnlyErrors", item.controlOnlyErrors)
                .put("testOnlyErrors", item.testOnlyErrors))
        }
        val hypothesisArray = JSONArray()
        loadHypotheses().forEach { item ->
            hypothesisArray.put(JSONObject().put("id", item.id).put("statement", item.statement)
                .put("version", item.version).put("parentId", item.parentId)
                .put("generation", item.generation).put("score", item.score)
                .put("status", item.status).put("recurrenceCount", item.recurrenceCount)
                .put("firstSeenAt", item.firstSeenAt).put("lastSeenAt", item.lastSeenAt))
        }
        val proposalArray = JSONArray()
        loadRuleProposals().forEach { item ->
            proposalArray.put(JSONObject().put("id", item.id).put("hypothesisId", item.hypothesisId)
                .put("proposedChange", item.proposedChange).put("rationale", item.rationale)
                .put("testPlan", item.testPlan).put("rollbackCondition", item.rollbackCondition)
                .put("status", item.status).put("createdAt", item.createdAt))
        }
        return JSONObject()
            .put("format", "NEXUS_COMPLETE_MEMORY_EXPORT_V1")
            .put("createdAt", System.currentTimeMillis())
            .put("note", "Enthält gespeicherte lokale Daten. API-Schlüssel und Bridge-Token werden absichtlich nicht exportiert.")
            .put("counts", JSONObject().put("archiveVersions", experienceArchive.count())
                .put("activeEntries", active.length()).put("relations", relationArray.length())
                .put("events", eventArray.length()).put("evidenceReviews", reviewArray.length())
                .put("experiments", experimentArray.length()).put("simulations", simulationArray.length())
                .put("hypotheses", hypothesisArray.length()).put("ruleProposals", proposalArray.length()))
            .put("experienceArchive", archive).put("activeEntries", active)
            .put("relations", relationArray).put("events", eventArray)
            .put("evidenceReviewHistory", reviewArray).put("experiments", experimentArray)
            .put("experimentSimulations", simulationArray).put("hypotheses", hypothesisArray)
            .put("ruleProposals", proposalArray).toString(2)
    }

    // Deliberately no destructive clear operation: historical experiences are append-only.

    fun nextVersion(title: String): Int =
        (load().filter { it.title.equals(title, true) }.maxOfOrNull { it.version } ?: 0) + 1

    fun relevant(query: String, limit: Int = 10): List<NexusMemoryEntry> {
        val queryConcepts = nexusExtractConcepts(query).map { it.lowercase(Locale.ROOT) }.toSet()
        if (queryConcepts.isEmpty()) return emptyList()
        // Search the archive, not only the 300-item active cache. Older versions remain eligible.
        val archived = experienceArchive.loadLatest(10000).map { it.entry }
        val combined = (archived + load()).distinctBy {
            it.id + "|" + it.version + "|" + it.updatedAt + "|" + it.content.hashCode()
        }
        val direct = combined.map { entry ->
            val overlap = entry.concepts.map { it.lowercase(Locale.ROOT) }.toSet().intersect(queryConcepts).size
            val days = ((System.currentTimeMillis() - entry.timestamp).coerceAtLeast(0L) / 86_400_000L).toDouble()
            val historicalBonus = if (entry.version < (combined.filter { it.id == entry.id }.maxOfOrNull { it.version } ?: entry.version)) 0.35 else 0.0
            entry to (overlap * 10.0 + 1.0 / (1.0 + days / 30.0) + historicalBonus)
        }.filter { it.second > 1.0 }.sortedByDescending { it.second }
        val selected = direct.take(limit).map { it.first }.toMutableList()
        val ids = selected.map { it.id }.toMutableSet()
        val active = load()
        val independentIds = active.filter { isIndependentMemorySource(it.source) }.map { it.id }.toSet()
        val linkedIds = loadRelations()
            .filter { it.type == "THEMATIC_SIMILARITY" && it.strength >= 0.45 &&
                it.fromId in independentIds && it.toId in independentIds &&
                (it.fromId in ids || it.toId in ids) }
            .sortedByDescending { it.strength }
            .take(limit * 2)
            .flatMap { listOf(it.fromId, it.toId) }.toSet()
        active.filter { it.id in linkedIds && ids.add(it.id) }
            .take((limit / 2).coerceAtLeast(1)).forEach { selected.add(it) }
        return selected.take(limit)

    }
    /** Targeted retrieval of explicitly marked failures; similarity is not causal proof. */
    fun relevantFailureExperiences(query: String, limit: Int = 5): List<NexusMemoryEntry> {
        val queryConcepts = nexusExtractConcepts(query).map { it.lowercase(Locale.ROOT) }.toSet()
        if (queryConcepts.isEmpty()) return emptyList()
        return experienceArchive.loadLatest(10000).map { it.entry }
            .filter { nexusHasExplicitFailureMarker(it) }
            .distinctBy { it.id + "|" + it.version + "|" + it.content.hashCode() }
            .map { entry ->
                val overlap = entry.concepts.map { it.lowercase(Locale.ROOT) }.toSet().intersect(queryConcepts).size
                entry to overlap
            }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<NexusMemoryEntry, Int>> { it.second }.thenByDescending { it.first.timestamp })
            .take(limit).map { it.first }
    }
    }
}


private data class NexusCoreCandidate(
    val id: String, val statement: String, val parentId: String?, val generation: Int,
    val novelty: Double, val coherence: Double, val utility: Double, val robustness: Double,
    val score: Double, val left: String, val relation: String, val right: String,
    val conflict: Boolean, val validationNote: String,
    val prerequisite: String = "Voraussetzung nicht empirisch geprüft",
    val mechanism: String = "Wirkmechanismus nicht spezifiziert",
    val expectedEffect: String = "Mögliche Folge, keine bestätigte Wirkung",
    val counterCondition: String = "Gegenbedingung noch offen",
    val scenarioPolarity: String = "NONE",
    val scenarioGroup: String? = null
)

private data class NexusCoreReport(
    val candidates: List<NexusCoreCandidate>, val accepted: List<NexusCoreCandidate>,
    val decision: String, val explanation: String, val memoryUsed: Int, val depthReached: Int,
    val conflictCount: Int, val memoryLinks: List<String>,
    val contrastCount: Int = 0
)

private fun nexusConceptRole(concept: String): String = when (concept.lowercase(Locale.ROOT)) {
    "stabilisierende veränderung", "destabilisierende veränderung", "stabilität",
    "wirkung", "folge", "grenze" -> "OUTCOME"
    "rückkopplung", "anpassung", "entwicklung", "dynamik", "emergenz", "prozess" -> "PROCESS"
    "system", "gespeicherte erfahrung", "erinnerung", "veränderbare regel",
    "möglichkeit", "potential", "struktur", "information", "kontext", "beziehung" -> "ENTITY"
    else -> "UNKNOWN"
}

private fun nexusRelationFor(left: String, right: String, index: Int): String? {
    val leftRole = nexusConceptRole(left)
    val rightRole = nexusConceptRole(right)
    if (leftRole == "OUTCOME" || leftRole == "UNKNOWN" || rightRole == "UNKNOWN") return null
    if (left.equals(right, true)) return null
    return when {
        rightRole == "OUTCOME" -> listOf("beeinflusst", "verändert", "begrenzt")[index % 3]
        leftRole == "PROCESS" && rightRole == "ENTITY" -> listOf("beeinflusst", "ermöglicht", "verändert")[index % 3]
        else -> listOf("beeinflusst", "ermöglicht", "verändert", "begrenzt")[index % 4]
    }
}

private class NexusIntegratedCore(
    private val maxCandidates: Int = 24,
    private val maxDepth: Int = NEXUS_CORE_MAX_DEPTH,
    private val minimumScore: Double = 72.0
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
        val perGenerationLimit = (maxCandidates / depthLimit).coerceAtLeast(1)
        val candidates = mutableListOf<NexusCoreCandidate>()
        val seen = mutableSetOf<String>()
        var sequence = 1
        val relations = listOf("beeinflusst", "ermöglicht", "verändert", "begrenzt")
        val bridges = listOf("Rückkopplung", "Kontext", "Struktur", "Dynamik", "Anpassung", "Potential")

        fun addCandidate(left: String, relation: String, right: String, generation: Int, parent: NexusCoreCandidate?, statementOverride: String? = null, scenarioPolarity: String = "NONE", scenarioGroup: String? = null): NexusCoreCandidate? {
            if (candidates.size >= maxCandidates ||
                candidates.count { it.generation == generation } >= perGenerationLimit ||
                left.equals(right, true) || left.length < 5 || right.length < 5) return null
            val validRelation = relation in relations || relation == "stabilisiert" || relation == "destabilisiert"
            val leftRole = nexusConceptRole(left)
            val rightRole = nexusConceptRole(right)
            if (!validRelation || leftRole == "OUTCOME" || leftRole == "UNKNOWN" || rightRole == "UNKNOWN") return null
            val relationText = "$left $relation $right"
            val statement = statementOverride ?: "Hypothese: $left — $relation → $right"
            val key = relationText.lowercase(Locale.ROOT)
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
            val roleCompatible = leftRole in setOf("PROCESS", "ENTITY") &&
                rightRole in setOf("PROCESS", "ENTITY", "OUTCOME")
            val coherence = if (roleCompatible) 88.0 else 62.0
            val utility = when (rightRole) {
                "OUTCOME" -> 82.0
                "PROCESS" -> 78.0
                "ENTITY" -> 74.0
                else -> 55.0
            }
            val robustness = (92.0 - generation * 6.0).coerceAtLeast(62.0)
            val genericConcepts = setOf("system", "wirkung", "folge", "struktur", "potential", "information", "kontext")
            val genericEndpointCount = listOf(left, right).count {
                it.lowercase(Locale.ROOT) in genericConcepts
            }
            val specificityPenalty = if (scenarioPolarity != "NONE") 0.0 else genericEndpointCount * 12.0
            val rawScore = novelty * 0.30 + coherence * 0.30 + utility * 0.25 + robustness * 0.15
            val scoreBeforeConflict = (rawScore - specificityPenalty).coerceAtLeast(0.0)
            val score = if (explicitNegation) (scoreBeforeConflict - 30.0).coerceAtLeast(0.0) else scoreBeforeConflict
            val causalPrerequisite = when {
                scenarioPolarity == "STABILIZING" -> "Gespeicherte Erfahrungen müssen vor ihrer Nutzung geprüft und als hinreichend zuverlässig eingestuft werden"
                scenarioPolarity == "DESTABILIZING" -> "Gespeicherte Erfahrungen dürfen ungeprüft in Änderungen an veränderbaren Regeln einfließen"
                relation == "stabilisiert" -> "Eine Rückkopplung zu ${right} muss Abweichungen erfassen können"
                relation == "destabilisiert" -> "${left} muss auf ${right} zurückwirken können und Fehler dürfen ungeprüft weitergegeben werden"
                relation == "ermöglicht" -> "${left} muss verfügbar sein und ein wirksamer Übertragungsweg zu ${right} bestehen"
                relation == "begrenzt" -> "Für ${right} muss eine wirksame Grenze oder knappe Ressource bestehen"
                relation == "verändert" -> "${left} muss den Zustand oder die Regeln von ${right} beeinflussen können"
                else -> "Zwischen ${left} und ${right} muss eine wirksame Kopplung bestehen"
            }
            val causalMechanism = when {
                scenarioPolarity == "STABILIZING" -> "Geprüfte Erfahrungen dienen als Evidenzbasis; Regeländerungen werden nur übernommen, wenn sie die beobachtete Fehlerquote im Vergleich zur bisherigen Regel senken"
                scenarioPolarity == "DESTABILIZING" -> "Fehlerhafte oder verzerrte Erfahrungen verändern die Regel; die veränderte Regel beeinflusst spätere Rückkopplungen und kann denselben Fehler erneut verstärken"
                relation == "stabilisiert" -> "Abweichungen von ${right} werden erkannt und durch korrigierende Rückkopplung verringert"
                relation == "destabilisiert" -> "Fehler in ${left} werden in ${right} zurückgespeist und können sich dadurch verstärken"
                relation == "ermöglicht" -> "${left} stellt eine Ressource, Information oder Handlungsmöglichkeit für ${right} bereit"
                relation == "begrenzt" -> "${left} schränkt verfügbare Zustände oder Handlungen von ${right} ein"
                relation == "verändert" -> "${left} verändert eine Zustandsgröße oder Regel von ${right}"
                else -> "${left} wirkt über eine Kopplung auf den Zustand von ${right} ein"
            }
            val causalEffect = when {
                scenarioPolarity == "STABILIZING" -> "Die Zahl fehlerhafter Regeländerungen und die Abweichung zwischen Soll- und Ist-Ergebnis könnten sinken"
                scenarioPolarity == "DESTABILIZING" -> "Fehler können sich über mehrere Regel- und Rückkopplungszyklen aufschaukeln; die Abweichung könnte zunehmen"
                relation == "ermöglicht" -> "${right} könnte unter diesen Bedingungen verfügbar oder ausführbar werden"
                relation == "begrenzt" -> "Der Handlungsspielraum oder die Ausprägung von ${right} könnte abnehmen"
                relation == "stabilisiert" -> "Abweichungen in ${right} könnten kleiner oder seltener werden"
                relation == "destabilisiert" -> "Abweichungen in ${right} könnten größer oder häufiger werden"
                relation == "verändert" -> "Der Zustand oder die Ausprägung von ${right} könnte sich ändern"
                else -> "Der Zustand von ${right} könnte sich abhängig von der Kopplungsstärke verschieben"
            }
            val counterCondition = when {
                scenarioPolarity == "STABILIZING" -> "Die Prüfung ist unzuverlässig oder die gemessene Verbesserung verschwindet in einem unabhängigen Wiederholungstest"
                scenarioPolarity == "DESTABILIZING" -> "Unabhängige Validierung, Versionsvergleich und Rücknahme fehlerhafter Regeländerungen unterbrechen die Fehlerfortpflanzung"
                relation == "ermöglicht" -> "Der Übertragungsweg ist blockiert, ${left} fehlt oder ${right} besitzt keine Aufnahmefähigkeit"
                relation == "begrenzt" -> "Redundanz, Reserven oder Ausgleichsmechanismen kompensieren die Begrenzung"
                relation == "stabilisiert" -> "Die Rückmeldung ist verzögert, falsch kalibriert oder korrigiert in die falsche Richtung"
                relation == "destabilisiert" -> "Filterung, Dämpfung oder rechtzeitige Korrektur unterbrechen die Fehlerverstärkung"
                relation == "verändert" -> "${right} ist gegenüber ${left} abgeschirmt oder die Kopplung ist zu schwach"
                else -> "Die Kopplung ist schwach, verrauscht oder wird durch einen stärkeren Gegeneffekt aufgehoben"
            }
            val evidenceNote = when {
                explicitNegation -> "Möglicher Widerspruch im gespeicherten Text – Prüfung erforderlich"
                exactEvidence -> "Textähnlichkeit in gespeicherter Erinnerung gefunden – kein Wahrheitsbeleg"
                relatedMemories.isNotEmpty() -> "Thematischer Erinnerungskontext (${relatedMemories.size}) – kein direkter Beleg"
                else -> "Keine direkte Textstütze gefunden; Aussage bleibt eine unbestätigte Hypothese"
            }
            val qualityNote = if (genericEndpointCount > 0 && scenarioPolarity != "NONE")
                "Begriffsschärfe: allgemeine Begriffe; Szenariopaar bleibt für den Kontrast erhalten."
            else if (genericEndpointCount > 0)
                "Begriffsschärfe: ${genericEndpointCount} allgemeine(r) Begriff(e); Aussage wird im Score abgewertet."
            else "Begriffsschärfe: keine zusätzliche Abwertung."
            val note = "Regelbasierte Interpretationshypothese – ungeprüft. $qualityNote Voraussetzung: $causalPrerequisite. Mechanismus: $causalMechanism. Erwartete Folge: $causalEffect. Gegenbedingung: $counterCondition. Evidenz: $evidenceNote"
            val created = NexusCoreCandidate(
                id = "core_candidate_$sequence", statement = statement, parentId = parent?.id,
                generation = generation, novelty = novelty, coherence = coherence, utility = utility,
                robustness = robustness, score = score, left = left, relation = relation, right = right,
                conflict = explicitNegation, validationNote = note,
                prerequisite = causalPrerequisite, mechanism = causalMechanism, expectedEffect = causalEffect, counterCondition = counterCondition,
                scenarioPolarity = scenarioPolarity, scenarioGroup = scenarioGroup
            )
            sequence++
            candidates.add(created)
            return created
        }

        // Reserve two first-generation slots for paired stabilizing/destabilizing scenarios.
        // Scenario detection uses both canonical concepts and the original task text.
        // This prevents a lexicon variation from silently suppressing the contrast pair.
        // Detect inflected German forms directly in the original task text.
        // The lexicon is useful for candidate generation, but must not gate required scenario creation.
        val hasFeedback = concepts.any { it.equals("Rückkopplung", true) } ||
            Regex("rückkoppl\\w*|rückmeld\\w*", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val hasExperience = concepts.any {
            it.equals("gespeicherte Erfahrung", true) || it.equals("Erinnerung", true)
        } || Regex("gespeichert\\w*\\s+erfahr\\w*|erinner\\w*", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val hasRules = concepts.any { it.equals("veränderbare Regel", true) } ||
            Regex("veränderbar\\w*\\s+regel\\w*|änderbar\\w*\\s+regel\\w*", RegexOption.IGNORE_CASE).containsMatchIn(text)
        val scenariosApplicable = hasFeedback && hasExperience && hasRules && perGenerationLimit >= 2
        val reservedScenarioSlots = if (scenariosApplicable) 2 else 0
        val seedParents = mutableListOf<NexusCoreCandidate>()

        if (scenariosApplicable) {
            val stableScenario = addCandidate("Rückkopplung", "stabilisiert", "veränderbare Regel", 1, null,
                "Szenario STABILISIEREND: Geprüfte gespeicherte Erfahrungen werden über Rückkopplung nur dann in veränderbare Regeln übernommen, wenn ein unabhängiger Test eine niedrigere Fehlerquote zeigt.",
                "STABILIZING", "FEEDBACK_RULES")
            val destabilizingScenario = addCandidate("Rückkopplung", "destabilisiert", "veränderbare Regel", 1, null,
                "Szenario DESTABILISIEREND: Ungeprüfte oder verzerrte gespeicherte Erfahrungen verändern Regeln und können Fehler über weitere Rückkopplungszyklen verstärken.",
                "DESTABILIZING", "FEEDBACK_RULES")
            if (stableScenario != null && stableScenario.score >= minimumScore) seedParents.add(stableScenario)
            if (destabilizingScenario != null && destabilizingScenario.score >= minimumScore) seedParents.add(destabilizingScenario)
        }

        // Generation 1: candidate relations from task concepts; scenario slots remain protected.
        outer@ for (i in concepts.indices) {
            for (j in concepts.indices) {
                if (i == j) continue
                val relation = nexusRelationFor(concepts[i], concepts[j], i + j) ?: continue
                val created = addCandidate(concepts[i], relation, concepts[j], 1, null)
                if (created != null && !created.conflict && created.score >= minimumScore) seedParents.add(created)
                val ordinaryGenerationOneCount = candidates.count { it.generation == 1 } - reservedScenarioSlots
                if (seedParents.size >= 6 || ordinaryGenerationOneCount >= (perGenerationLimit - reservedScenarioSlots).coerceAtLeast(0) || candidates.size >= maxCandidates) break@outer
            }
        }

         // Every later generation derives only from accepted parents of the previous generation.
        var currentParents = seedParents
        var generation = 2
        while (generation <= depthLimit && currentParents.isNotEmpty() && candidates.size < maxCandidates) {
            val nextParents = mutableListOf<NexusCoreCandidate>()
            for (parent in currentParents) {
                if (parent.scenarioGroup == "FEEDBACK_RULES" && generation == 2) {
                    val child = if (parent.scenarioPolarity == "STABILIZING") {
                        addCandidate("Gespeicherte Erfahrung", "begrenzt", "veränderbare Regel", generation, parent,
                            "Folgehypothese (stabilisierend): Geprüfte gespeicherte Erfahrungen begrenzen Regeländerungen auf Anpassungen mit nachgewiesenem Nutzen.",
                            "STABILIZING", "FEEDBACK_RULES")
                    } else {
                        addCandidate("Gespeicherte Erfahrung", "destabilisiert", "Rückkopplung", generation, parent,
                            "Folgehypothese (destabilisierend): Ungeprüfte oder verzerrte gespeicherte Erfahrungen speisen fehlerhafte Signale in die Rückkopplung ein und können dadurch die nächste Regelanpassung verschlechtern.",
                            "DESTABILIZING", "FEEDBACK_RULES")
                    }
                    if (child != null && !child.conflict && child.score >= minimumScore) nextParents.add(child)
                    continue
                }
                if (parent.scenarioGroup == "FEEDBACK_RULES" && generation == 3) {
                    val grandchild = if (parent.scenarioPolarity == "STABILIZING") {
                        addCandidate("Anpassung", "begrenzt", "veränderbare Regel", generation, parent,
                            "Folgehypothese Generation 3 (stabilisierend): Anpassungen begrenzen Regeländerungen auf unabhängig bestätigte Verbesserungen; ungeprüfte Änderungen werden zurückgehalten.",
                            "STABILIZING", "FEEDBACK_RULES")
                    } else {
                        addCandidate("Dynamik", "destabilisiert", "veränderbare Regel", generation, parent,
                            "Folgehypothese Generation 3 (destabilisierend): Eine durch ungeprüfte Erfahrungen verstärkte Dynamik destabilisiert die veränderbare Regel erneut; dadurch kann die Fehlerabweichung im folgenden Rückkopplungszyklus weiter wachsen.",
                            "DESTABILIZING", "FEEDBACK_RULES")
                    }
                    if (grandchild != null && !grandchild.conflict && grandchild.score >= minimumScore) nextParents.add(grandchild)
                    continue
                }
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

        val accepted = mutableListOf<NexusCoreCandidate>()
        val eligible = candidates.filter { !it.conflict && it.score >= minimumScore }
        // Preserve the complete contrast chain before ordinary diversity filtering.
        // Otherwise two candidates with the same source concept could crowd out one polarity.
        eligible.filter { it.scenarioGroup == "FEEDBACK_RULES" }
            .sortedWith(compareBy<NexusCoreCandidate> { it.generation }.thenByDescending { it.score })
            .take(6)
            .forEach { accepted.add(it) }
        eligible.filter { it.id !in accepted.map { chosen -> chosen.id } }
            .sortedByDescending { it.score }
            .forEach { candidate ->
                val sameSourceCount = accepted.count {
                    it.scenarioGroup == null && it.left.equals(candidate.left, true)
                }
                if (accepted.size < 10 && (candidate.scenarioGroup != null || sameSourceCount < 2)) {
                    accepted.add(candidate)
                }
            }
        val conflicts = candidates.count { it.conflict }
        val contrastCount = candidates.filter { it.scenarioGroup != null }.groupBy { it.scenarioGroup }
            .values.count { group -> group.any { it.scenarioPolarity == "STABILIZING" } && group.any { it.scenarioPolarity == "DESTABILIZING" } }
        val reached = candidates.maxOfOrNull { it.generation } ?: 0
        val hasLineage = accepted.any { it.parentId != null }
        val decision = when {
            accepted.isEmpty() -> "REJECT"
            conflicts > 0 -> "REVIEW_REQUIRED"
            reached >= depthLimit && hasLineage -> "RECURSION_COMPLETE"
            hasLineage -> "EXPLORE_FURTHER"
            else -> "ACCEPT"
        }
        val explanationBase = when (decision) {
            "REJECT" -> "Kein Kandidat erreicht den heuristischen Mindestwert von $minimumScore."
            "REVIEW_REQUIRED" -> "$conflicts Kandidat(en) zeigen mögliche Widersprüche im gespeicherten Text. Bitte manuell prüfen."
            "RECURSION_COMPLETE" -> "Die begrenzte Rekursion hat Generation $reached erreicht. Das Kandidatenbudget wurde über $depthLimit Generation(en) verteilt (bis zu $perGenerationLimit je Generation); höchstens 10 diverse Kandidaten werden ausgewählt. Dies ist keine Wahrheitsbestätigung."
            "EXPLORE_FURTHER" -> "Es wurden Folge-Kandidaten erzeugt. Eine weitere Generation wäre innerhalb des Limits möglich."
            else -> "Die Ausgangsgeneration enthält geeignete Kandidaten; es entstand noch keine akzeptierte Folgegeneration."
        }
        val scenarioCandidates = candidates.filter { it.scenarioGroup == "FEEDBACK_RULES" }
        val scenarioAccepted = accepted.filter { it.scenarioGroup == "FEEDBACK_RULES" }
        val scenarioByGeneration = scenarioCandidates.groupingBy { it.generation }.eachCount().toSortedMap()
        val scenarioLineage = scenarioCandidates.sortedWith(compareBy<NexusCoreCandidate> { it.generation }.thenBy { it.scenarioPolarity })
            .joinToString(" | ") { "G${it.generation}:${it.scenarioPolarity}->${it.parentId ?: "START"}" }
        val scenarioDiagnostic = "SCENARIO-DIAG CORE 2.1: feedback=$hasFeedback; experience=$hasExperience; rules=$hasRules; depthLimit=$depthLimit; perGenerationLimit=$perGenerationLimit; applicable=$scenariosApplicable; created=${scenarioCandidates.size}; accepted=${scenarioAccepted.size}; byGeneration=$scenarioByGeneration; lineage=$scenarioLineage."
        val explanation = "$explanationBase $scenarioDiagnostic"
        return NexusCoreReport(candidates, accepted, decision, explanation, memories.size, reached, conflicts, buildMemoryLinks(memories), contrastCount)
    }

    private fun buildMemoryLinks(memories: List<NexusMemoryEntry>): List<String> {
        val links = mutableListOf<String>()
        for (i in memories.indices) {
            for (j in i + 1 until memories.size) {
                val first = memories[i].concepts.map { it.lowercase(Locale.ROOT) }.toSet()
                val second = memories[j].concepts.map { it.lowercase(Locale.ROOT) }.toSet()
                val shared = first.intersect(second)
                val distinctive = shared.filterNot { it in setOf(
                    "core", "zyklus", "entscheidung", "kandidaten", "score", "bericht",
                    "auswertung", "widersprüche", "generation", "erinnerungen", "verwendete",
                    "mögliche", "hypothesen", "neue", "untersuche", "untersuchung"
                ) }
                if (distinctive.size >= 3) {
                    links.add("Thematische Ähnlichkeit: ${memories[i].title} ↔ ${memories[j].title} (${distinctive.take(4).joinToString(", ")})")
                }
                if (links.size >= 8) return links
            }
        }
        return links
    }
}

private data class NexusEvolutionReport(
    val cycleCount: Int, val newHypotheses: List<String>, val recurringHypotheses: List<String>,
    val changedHypotheses: List<String>, val averageScore: Double, val scoreTrend: Double?,
    val conflictCount: Int, val conflictTrend: Int?, val assessment: String, val insights: List<String>
)

private class NexusEvolutionEngine {
    fun evaluate(current: NexusCoreReport, previousReports: List<NexusMemoryEntry>): NexusEvolutionReport {
        val ordered = previousReports.sortedByDescending { it.timestamp }
        val latest = ordered.firstOrNull()
        val currentStatements = current.accepted.map { it.statement }.distinct()
        val previousStatements = latest?.let { extractStatements(it.content) } ?: emptyList()
        val allPrevious = ordered.flatMap { extractStatements(it.content) }
        val newItems = currentStatements.filter { item ->
            allPrevious.none { it.equals(item, true) }
        }
        val recurring = currentStatements.filter { item ->
            allPrevious.any { it.equals(item, true) }
        }
        val changed = previousStatements.filter { old ->
            currentStatements.none { it.equals(old, true) }
        }.take(8)
        val currentAverage = current.accepted.map { it.score }.average().takeIf { it.isFinite() } ?: 0.0
        val previousAverage = latest?.let { extractScores(it.content).average().takeIf { value -> value.isFinite() } }
        val scoreTrend = if (previousAverage != null) currentAverage - previousAverage else null
        val previousConflicts = latest?.let { extractConflictCount(it.content) }
        val conflictTrend = previousConflicts?.let { current.conflictCount - it }
        val insights = mutableListOf<String>()
        if (ordered.isEmpty()) insights.add("Ausgangsbasis erstellt: Dieser CORE-Zyklus ist der erste gespeicherte Vergleichspunkt.")
        else {
            insights.add(newItems.size.toString() + " erstmals in den gespeicherten CORE-Zyklen auftretende akzeptierte Hypothese(n).")
            insights.add(recurring.size.toString() + " Hypothese(n) sind in früheren Zyklen erneut aufgetaucht.")
            insights.add(changed.size.toString() + " frühere Hypothese(n) sind im aktuellen Zyklus nicht erneut vertreten.")
            if (scoreTrend != null) insights.add("Mittlerer Score: " + signed(scoreTrend) + " Punkte gegenüber dem letzten Zyklus.")
            if (conflictTrend != null) insights.add("Mögliche Widersprüche: " + signed(conflictTrend.toDouble()) + " gegenüber dem letzten Zyklus.")
        }
        val assessment = when {
            current.accepted.isEmpty() -> "KEINE BESTÄTIGTE ENTWICKLUNG: Der aktuelle CORE-Zyklus hat keine akzeptierten Kandidaten geliefert."
            ordered.isEmpty() -> "BASELINE: Der erste Zyklus wurde als Vergleichsbasis erfasst."
            conflictTrend != null && conflictTrend > 0 -> "PRÜFUNG ERFORDERLICH: Die Zahl möglicher Widersprüche ist gestiegen."
            scoreTrend != null && scoreTrend > 2.0 && newItems.isNotEmpty() -> "POSITIVE HEURISTISCHE TENDENZ: Neue Hypothesen und ein höherer mittlerer Score wurden erkannt."
            recurring.isNotEmpty() -> "KONTINUITÄT: Frühere Hypothesen treten erneut auf; ihre Gültigkeit ist damit noch nicht bewiesen."
            else -> "VERÄNDERUNG ERKANNT: Die Ergebnisse unterscheiden sich, ein klarer positiver Trend ist aber nicht belegt."
        }
        return NexusEvolutionReport(ordered.size + 1, newItems, recurring, changed, currentAverage, scoreTrend, current.conflictCount, conflictTrend, assessment, insights)
    }

    private fun extractStatements(content: String): List<String> =
        Regex("(?m)^\\d+\\.\\s*(.+)$").findAll(content).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.distinct().toList()

    private fun extractScores(content: String): List<Double> =
        Regex("(?m)^Bewertung:\\s*([0-9]+(?:\\.[0-9]+)?)").findAll(content).mapNotNull { it.groupValues[1].toDoubleOrNull() }.toList()

    private fun extractConflictCount(content: String): Int? =
        Regex("(?i)MÖGLICHE WIDERSPRÜCHE:\\s*(\\d+)").find(content)?.groupValues?.getOrNull(1)?.toIntOrNull()

    private fun signed(value: Double): String = (if (value > 0) "+" else "") + "%.1f".format(Locale.ROOT, value)
}

private fun nexusExtractConcepts(text: String): List<String> {
    // Rule-based German concept extraction: preserve known multiword terms
    // and normalize common inflections to stable concept labels.
    val lexicon = linkedMapOf(
        "Rückkopplung" to listOf("rückkopplung", "rückkopplungen"),
        "gespeicherte Erfahrung" to listOf("gespeicherte erfahrung", "gespeicherten erfahrungen", "gespeicherte erfahrungen", "erfahrung", "erfahrungen"),
        "Erinnerung" to listOf("erinnerung", "erinnerungen", "gedächtnis", "living memory"),
        "veränderbare Regel" to listOf("veränderbare regel", "veränderbaren regeln", "regel", "regeln"),
        "stabilisierende Veränderung" to listOf("stabilisierende veränderung", "stabilisierenden veränderungen"),
        "destabilisierende Veränderung" to listOf("destabilisierende veränderung", "destabilisierenden veränderungen"),
        "Entwicklung" to listOf("entwicklung", "entwicklungen"),
        "System" to listOf("system", "systeme", "systems", "systemen"),
        "Möglichkeit" to listOf("möglichkeit", "möglichkeiten"),
        "Potential" to listOf("potential", "potenzial", "potentiale", "potenziale"),
        "Struktur" to listOf("struktur", "strukturen"),
        "Stabilität" to listOf("stabilität", "stabilitaet"),
        "Information" to listOf("information", "informationen"),
        "Dynamik" to listOf("dynamik", "dynamiken"),
        "Anpassung" to listOf("anpassung", "anpassungen"),
        "Kontext" to listOf("kontext", "kontexte"),
        "Beziehung" to listOf("beziehung", "beziehungen"),
        "Emergenz" to listOf("emergenz"),
        "Wirkung" to listOf("wirkung", "wirkungen"),
        "Folge" to listOf("folge", "folgen"),
        "Grenze" to listOf("grenze", "grenzen"),
        "Prozess" to listOf("prozess", "prozesse"),
        "Zielkonflikt" to listOf("zielkonflikt", "zielkonflikte")
    )
    val normalized = text.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}\\s-]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
    val found = mutableListOf<Pair<Int, String>>()
    lexicon.forEach { (canonical, variants) ->
        variants.forEach { variant ->
            val pattern = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(variant) + "(?![\\p{L}\\p{N}])")
            pattern.findAll(normalized).forEach { match -> found.add(match.range.first to canonical) }
        }
    }
    val ordered = found.sortedBy { it.first }.map { it.second }.distinct()
    if (ordered.isNotEmpty()) return ordered.take(20)

    val ignored = setOf(
        "aber", "auch", "oder", "und", "der", "die", "das", "ein", "eine",
        "einer", "eines", "mit", "von", "für", "auf", "ist", "sind", "wird",
        "werden", "kann", "können", "soll", "sollen", "nicht", "dass", "den",
        "dem", "des", "im", "in", "am", "an", "zu", "als", "wie", "sich",
        "über", "unter", "dann", "damit", "the", "and", "for", "with", "that",
        "untersuche", "untersuchen", "prüfe", "prüfen", "entwickle", "entwickeln",
        "berücksichtige", "berücksichtigen", "dabei", "welche", "welcher",
        "hypothese", "hypothesen", "bewertung", "bewertungen", "zielkonflikt", "zielkonflikte"
    )
    return Regex("[\\p{L}]{5,}")
        .findAll(normalized)
        .map { it.value }
        .filter { it !in ignored }
        .distinct()
        .take(12)
        .toList()
}

private fun runNexusIntegrityTests(memory: NexusLivingMemory): List<NexusIntegrityTestResult> {
    val results = mutableListOf<NexusIntegrityTestResult>()
    fun check(name: String, passed: Boolean, detail: String) {
        results.add(NexusIntegrityTestResult(name, passed, detail))
    }

    val stableA = nexusStableHypothesisId("Rückkopplung verändert gespeicherte Regeln")
    val stableB = nexusStableHypothesisId("RÜCKKOPPLUNG verändert gespeicherte Regeln!")
    check("Stabile Hypothesen-IDs", stableA == stableB,
        "Groß-/Kleinschreibung und Satzzeichen dürfen die normalisierte ID nicht verändern.")

    val sample = "Geprüfte Rückkopplung verändert gespeicherte Erfahrungen und veränderbare Regeln"
    val selfSimilarity = nexusHypothesisTextSimilarity(sample, sample)
    check("Ähnlichkeitsfunktion", selfSimilarity == 1.0,
        "Identischer ausreichend langer Text muss 1,0 ergeben; gemessen: $selfSimilarity.")
    val shortSimilarity = nexusHypothesisTextSimilarity("System und Regel", "System und Regel")
    check("Kurztext-Schutz der Ähnlichkeit", shortSimilarity == 0.0,
        "Zu kurze Texte dürfen nicht als Duplikat gelten; gemessen: $shortSimilarity.")

    val coreInput = "Untersuche, wie Rückkopplung gespeicherte Erfahrungen und veränderbare Regeln beeinflusst."
    val core = NexusIntegratedCore()
    val firstRun = core.run(coreInput, emptyList(), NEXUS_CORE_MAX_DEPTH)
    val secondRun = core.run(coreInput, emptyList(), NEXUS_CORE_MAX_DEPTH)
    val firstSignature = firstRun.candidates.map { "${it.id}|${it.statement}|${it.generation}|${it.parentId}|${it.score}" }
    val secondSignature = secondRun.candidates.map { "${it.id}|${it.statement}|${it.generation}|${it.parentId}|${it.score}" }
    check("Reproduzierbarkeit des CORE-Laufs", firstSignature == secondSignature,
        "Zwei Läufe mit identischer Eingabe und leerem Gedächtnis müssen dieselbe Kandidatenfolge erzeugen.")
    check("Rekursionsgrenze", firstRun.depthReached <= NEXUS_CORE_MAX_DEPTH && NEXUS_CORE_MAX_DEPTH == 3,
        "Erreichte Generation: ${firstRun.depthReached}; Obergrenze: $NEXUS_CORE_MAX_DEPTH.")
    val candidateById = firstRun.candidates.associateBy { it.id }
    val lineageValid = firstRun.candidates.filter { it.generation > 1 }.all { child ->
        val parent = child.parentId?.let { candidateById[it] }
        parent != null && parent.generation == child.generation - 1
    }
    check("Rekursions-Abstammung", lineageValid,
        "Folge-Kandidaten: ${firstRun.candidates.count { it.generation > 1 }}; Eltern müssen aus der direkten Vorstufe stammen.")
    check("Stabilitäts-/Destabilitäts-Kontrast", firstRun.contrastCount > 0,
        "Der eingebaute Rückkopplungs-Testfall benötigt mindestens ein vollständiges Kontrastpaar; erkannt: ${firstRun.contrastCount}.")

    // CORE 3.0 Phase A: known-control checks for the synthetic benchmark generator.
    // These validate the simulator mechanics only; they are not evidence about real NEXUS behavior.
    val benchmarkSeed = 314159265L
    val neutralControl = runNexusExperimentSimulation("CORE3_BENCHMARK_CONTROL", "NEUTRAL", 1000, benchmarkSeed)
    val neutralReplay = runNexusExperimentSimulation("CORE3_BENCHMARK_CONTROL", "NEUTRAL", 1000, benchmarkSeed)
    check("Benchmark-Kontrolle: Neutralität",
        neutralControl.pairedData &&
            neutralControl.controlErrors == neutralControl.testErrors &&
            neutralControl.controlOnlyErrors == 0 &&
            neutralControl.testOnlyErrors == 0,
        "Bei identischem Seed und neutraler Annahme müssen beide Gruppen identisch sein; nur Prüfung der synthetischen Engine.")
    check("Benchmark-Kontrolle: Reproduzierbarkeit",
        neutralControl.sampleSize == neutralReplay.sampleSize &&
            neutralControl.controlErrors == neutralReplay.controlErrors &&
            neutralControl.testErrors == neutralReplay.testErrors &&
            neutralControl.controlOnlyErrors == neutralReplay.controlOnlyErrors &&
            neutralControl.testOnlyErrors == neutralReplay.testOnlyErrors,
        "Identische Eingaben und Seeds müssen identische Messwerte liefern; IDs und Zeitstempel sind ausgenommen.")
    val benefitControl = runNexusExperimentSimulation("CORE3_BENCHMARK_CONTROL", "HYPOTHETISCHER NUTZEN", 1000, benchmarkSeed)
    check("Benchmark-Kontrolle: bekannter Nutzen",
        benefitControl.pairedData &&
            benefitControl.testErrors <= benefitControl.controlErrors &&
            benefitControl.controlOnlyErrors >= benefitControl.testOnlyErrors,
        "Der vorprogrammierte Nutzenfall darf im synthetischen Modell nicht mehr Testfehler als Kontrollfehler erzeugen.")
    val damageControl = runNexusExperimentSimulation("CORE3_BENCHMARK_CONTROL", "HYPOTHETISCHER SCHADEN", 1000, benchmarkSeed)
    check("Benchmark-Kontrolle: bekannter Schaden",
        damageControl.pairedData &&
            damageControl.testErrors >= damageControl.controlErrors &&
            damageControl.testOnlyErrors >= damageControl.controlOnlyErrors,
        "Der vorprogrammierte Schadensfall darf im synthetischen Modell nicht weniger Testfehler als Kontrollfehler erzeugen.")

    val strategyCandidates = nexusGenerateStrategyCandidates()
    val strategyRunA = nexusRunEvolutionBenchmark(730201L, 930207L)
    val strategyRunB = nexusRunEvolutionBenchmark(730201L, 930207L)
    check("Evolutionskandidaten im erlaubten Parameterraum",
        strategyCandidates.isNotEmpty() &&
            strategyCandidates.size <= NEXUS_EVOLUTION_MAX_CANDIDATES &&
            strategyCandidates.all {
                it.signalWeight in -2.0..2.0 &&
                    it.noiseWeight in -2.0..2.0 &&
                    it.threshold in 0.0..1.0
            } &&
            strategyCandidates.map { it.id }.distinct().size == strategyCandidates.size,
        "Kandidaten: ${strategyCandidates.size}; Gewichte und Schwellen müssen innerhalb fester Grenzen liegen.")
    check("Evolution: reproduzierbare Auswahl",
        strategyRunA.selectedCandidateId == strategyRunB.selectedCandidateId &&
            strategyRunA.scores.map { it.developmentCorrect to it.holdoutCorrect } ==
            strategyRunB.scores.map { it.developmentCorrect to it.holdoutCorrect },
        "Gleiche Entwicklungs- und Holdout-Seeds müssen dieselbe Kandidatenauswahl und Trefferzahlen liefern.")
    val selectedScore = strategyRunA.scores.firstOrNull { it.candidate.id == strategyRunA.selectedCandidateId }
    val baselineScore = strategyRunA.scores.firstOrNull { it.candidate.id == strategyRunA.baselineCandidateId }
    check("Evolution: Holdout-Vergleich gegen Baseline",
        selectedScore != null && baselineScore != null &&
            selectedScore.holdoutTotal == NEXUS_EVOLUTION_DATASET_SIZE &&
            baselineScore.holdoutTotal == NEXUS_EVOLUTION_DATASET_SIZE,
        "Ausgewählter Kandidat und Baseline müssen nach der Auswahl auf demselben getrennten Holdout-Satz bewertet werden.")

    val entries = memory.load()
    val validReviewStatuses = setOf("UNGEPRUEFT", "UNENTSCHIEDEN", "VORLAEUFIG_GESTUETZT", "WIDERLEGT")
    val distinctEntryIds = entries.map { it.id }.distinct().size
    check("Eindeutige Memory-IDs", distinctEntryIds == entries.size,
        "Einträge: ${entries.size}; doppelte IDs: ${entries.size - distinctEntryIds}.")
    check("Memory-Speichergrenze", entries.size <= NEXUS_MEMORY_LIMIT,
        "Einträge: ${entries.size} / $NEXUS_MEMORY_LIMIT.")
    check("Gültige Belegstatus", entries.all { it.reviewStatus in validReviewStatuses },
        "Alle Einträge müssen einen der vier definierten manuellen Prüfstatus besitzen.")
    check("Versions- und Metadatenintegrität",
        entries.all { it.version >= 1 && it.evidenceType.isNotBlank() && it.evidenceMethod.isNotBlank() },
        "Alle Einträge benötigen Version >= 1 sowie nichtleere Evidenztyp- und Methodenfelder.")

    val hypotheses = memory.loadHypotheses()
    val distinctHypothesisIds = hypotheses.map { it.id }.distinct().size
    check("Hypothesenregister-Grenze und IDs",
        hypotheses.size <= 500 && distinctHypothesisIds == hypotheses.size,
        "Hypothesen: ${hypotheses.size} / 500; eindeutige IDs: $distinctHypothesisIds.")
    check("Hypothesen-Generationen",
        hypotheses.all { it.generation in 1..NEXUS_CORE_MAX_DEPTH && it.version >= 1 },
        "Gespeicherte Hypothesen müssen Generation 1–$NEXUS_CORE_MAX_DEPTH und Version >= 1 besitzen.")

    val experiments = memory.loadExperiments()
    check("Experiment-Speichergrenze", experiments.size <= 100,
        "Experimentprotokolle: ${experiments.size} / 100.")
    val proposals = memory.loadRuleProposals()
    check("Rule-Sandbox bleibt Vorschlagsmodus",
        proposals.size <= 200 && proposals.all { it.status == "PROPOSED_ONLY" },
        "Regelvorschläge: ${proposals.size} / 200; alle müssen PROPOSED_ONLY bleiben.")

    val history = memory.loadEvidenceReviewHistory("")
    check("Prüfprotokoll-Grenze und Statuswerte",
        history.size <= 500 && history.all {
            it.newStatus in validReviewStatuses && it.previousStatus in validReviewStatuses && it.entryVersion >= 1
        },
        "Prüfereignisse: ${history.size} / 500; Statuswechsel und Versionen werden geprüft.")
    check("Legacy-Speicherschlüssel", NEXUS_ENTRIES == "entries",
        "Der bisherige SharedPreferences-Schlüssel bleibt unverändert.")

    return results
}

@Composable
private fun NexusIntegratedApp(appContext: Context, onCreateZip: (ByteArray) -> Unit) {
    val memory = remember { NexusLivingMemory(appContext) }
    val entries = remember { mutableStateListOf<NexusMemoryEntry>().apply { addAll(memory.load()) } }
    val relations = remember { mutableStateListOf<NexusMemoryRelation>().apply { addAll(memory.loadRelations()) } }
    val evolutionEvents = remember { mutableStateListOf<NexusMemoryEvent>().apply { addAll(memory.loadEvents()) } }
    val core = remember { NexusIntegratedCore() }
    val evolutionEngine = remember { NexusEvolutionEngine() }

    var prompt by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var failureTitleInput by remember { mutableStateOf("") }
    var failureDetailsInput by remember { mutableStateOf("") }
    var correctionInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("LOKALER SPEICHER UND CORE BEREIT") }
    var busy by remember { mutableStateOf(false) }
    var autoSave by remember { mutableStateOf(true) }
    var latestAnswer by remember { mutableStateOf("Noch kein CORE-Bericht vorhanden.") }
    var coreReport by remember { mutableStateOf<NexusCoreReport?>(null) }
    var evolutionReport by remember { mutableStateOf<NexusEvolutionReport?>(null) }
    var depth by remember { mutableStateOf(2f) }
    var experiments by remember { mutableStateOf(memory.loadExperiments()) }
    var experimentSimulations by remember { mutableStateOf(memory.loadExperimentSimulations()) }
    var hypotheses by remember { mutableStateOf(memory.loadHypotheses()) }
    var ruleProposals by remember { mutableStateOf(memory.loadRuleProposals()) }
    var proposalHypothesisId by remember { mutableStateOf("") }
    var proposalChange by remember { mutableStateOf("") }
    var proposalRationale by remember { mutableStateOf("") }
    var proposalTestPlan by remember { mutableStateOf("") }
    var proposalRollback by remember { mutableStateOf("") }
    var experimentHypothesis by remember { mutableStateOf("") }
    var experimentMetric by remember { mutableStateOf("") }
    var experimentBaseline by remember { mutableStateOf("") }
    var experimentObservation by remember { mutableStateOf("") }
    var experimentComparison by remember { mutableStateOf("") }
    var experimentMethod by remember { mutableStateOf("") }
    var experimentSource by remember { mutableStateOf("") }
    var experimentOutcome by remember { mutableStateOf("UNGEKLÄRT") }
    var experimentLimitations by remember { mutableStateOf("") }
    var experimentImportText by remember { mutableStateOf("") }
    var selectedEvidenceId by remember { mutableStateOf("") }
    var evidenceMethodInput by remember { mutableStateOf("") }
    var evidenceReferenceInput by remember { mutableStateOf("") }
    var evidenceReviewStatus by remember { mutableStateOf("UNGEPRUEFT") }
    var integrityTestResults by remember { mutableStateOf<List<NexusIntegrityTestResult>>(emptyList()) }
    var evolutionBenchmarkReport by remember { mutableStateOf<NexusEvolutionBenchmarkReport?>(null) }

    val cyan = Color(0xFF55E6F2)
    val background = Color(0xFF080D17)
    val panel = Color(0xFF142033)

    fun refreshEntries() {
        entries.clear()
        entries.addAll(memory.load())
        relations.clear()
        relations.addAll(memory.loadRelations())
        evolutionEvents.clear()
        evolutionEvents.addAll(memory.loadEvents())
        experiments = memory.loadExperiments()
        experimentSimulations = memory.loadExperimentSimulations()
        hypotheses = memory.loadHypotheses()
        ruleProposals = memory.loadRuleProposals()
    }

    fun saveMemory(
        type: String, title: String, content: String, layer: String? = null,
        statusValue: String? = null, confidence: Double = 0.65,
        source: String = "CORE_OR_USER", parentIds: List<String> = emptyList()
    ): NexusMemoryEntry {
        val inferred = when {
            type.contains("CONFLICT", true) -> "CONFLICT"
            type.contains("POTENTIAL", true) || type.contains("HYPOTH", true) -> "POTENTIAL"
            type.contains("META", true) -> "META"
            type.contains("CORE", true) || type.contains("EVOLUTION", true) -> "EVOLUTION"
            else -> "EXPERIENCE"
        }
        val chosenLayer = layer ?: inferred
        val entry = NexusMemoryEntry(
            id = UUID.randomUUID().toString(), timestamp = System.currentTimeMillis(),
            type = type, title = title, content = content,
            concepts = nexusExtractConcepts(content), version = memory.nextVersion(title),
            layer = chosenLayer,
            status = statusValue ?: when (chosenLayer) {
                "POTENTIAL" -> "HYPOTHESIS"
                "CONFLICT" -> "CONFLICTED"
                else -> "ACTIVE"
            },
            confidence = confidence.coerceIn(0.0, 1.0), source = source,
            parentIds = parentIds, updatedAt = System.currentTimeMillis(),
            evidenceType = nexusInferEvidenceType(source, type),
            evidenceMethod = "NICHT_DOKUMENTIERT",
            evidenceReference = "",
            reviewStatus = "UNGEPRUEFT"
        )
        memory.save(entry)
        refreshEntries()
        return entry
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
                Text("CORE 3.1 • KOMPAKTE OBERFLÄCHE • LOKALER PROTOTYP", color = Color(0xFFB7A7FF), style = MaterialTheme.typography.labelLarge)

                NexusPanel("SYSTEMSTATUS") {
                    Text(status, color = cyan, fontWeight = FontWeight.SemiBold)
                    Text("Gespeicherte Erinnerungen: ${entries.size} / $NEXUS_MEMORY_LIMIT", color = Color.LightGray)
                    Text("CORE: lokal • Living Memory: 2.2 • Hypothesenregister: aktiv • Experiment Engine: 1.1 • Regel-Sandbox: Vorschlagsmodus • KI: Cloudflare-Bridge", color = Color.LightGray)
                }

                NexusPanel("SYSTEM-DIAGNOSE") {
                    Text(
                        "Erstellt einen kompakten, kopierbaren Bericht über CORE-Zyklen, Living Memory, Beziehungen, Evolution und mögliche Konflikte. Zugangstoken und API-Schlüssel werden ausdrücklich nicht exportiert.",
                        color = Color.LightGray
                    )
                    OutlinedButton(
                        onClick = {
                            val diagnostic = buildString {
                                appendLine("NEXUS ∞ — SYSTEM-DIAGNOSE")
                                appendLine("Erstellt: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date()))
                                appendLine("App-Basis: technische integrierte Version")
                                appendLine("Status: " + status)
                                appendLine("Rekursionstiefe eingestellt: " + depth.toInt())
                                appendLine("Auto-Save: " + autoSave)
                                appendLine()
                                appendLine("=== LIVING MEMORY ===")
                                appendLine("Gesamteinträge: " + entries.size + " / " + NEXUS_MEMORY_LIMIT)
                                appendLine("Historische Beziehungen: " + relations.size)
                                appendLine("Qualitätsbeziehungen (unabhängige Quellen): " + memory.qualityRelations().size)
                                appendLine("Evidenz-Herkunft:")
                                entries.groupingBy { it.evidenceType }.eachCount().toSortedMap().forEach { (kind, count) ->
                                    appendLine("• " + kind + ": " + count)
                                }
                                appendLine("Ungeprüfte Einträge: " + entries.count { it.reviewStatus == "UNGEPRUEFT" })
                                appendLine("Hinweis: Herkunftskategorien beschreiben den Eintragstyp, sie bestätigen weder Quelle noch Wahrheit.")
                                appendLine("Gespeicherte Experimentprotokolle: " + experiments.size)
                                appendLine("Registrierte Hypothesen: " + hypotheses.size)
                                val similarHypotheses = memory.findSimilarHypotheses()
                                appendLine("Mögliche Text-Dubletten zur Prüfung: " + similarHypotheses.size)
                                similarHypotheses.take(5).forEach { match ->
                                    appendLine("ÄHNLICHKEIT " + "%.0f".format(Locale.ROOT, match.score * 100.0) +
                                        "% | " + match.first.id + " ↔ " + match.second.id)
                                    appendLine("A: " + match.first.statement.take(180))
                                    appendLine("B: " + match.second.statement.take(180))
                                }
                                appendLine("Hinweis: Textähnlichkeit ist kein Bedeutungs- oder Wahrheitsnachweis; keine automatische Zusammenführung.")
                                appendLine("Regeländerungsvorschläge (Sandbox): " + ruleProposals.size)
                                hypotheses.take(20).forEach { hypothesis ->
                                    appendLine("HYPOTHESE " + hypothesis.id + " v" + hypothesis.version +
                                        " [" + hypothesis.status + "] G" + hypothesis.generation +
                                        " Score=" + "%.1f".format(Locale.ROOT, hypothesis.score) +
                                        " Wiederholungen=" + hypothesis.recurrenceCount)
                                    appendLine("Eltern-ID: " + (hypothesis.parentId ?: "START") + " | " + hypothesis.statement.take(300))
                                }
                                ruleProposals.take(10).forEach { proposal ->
                                    appendLine("REGELVORSCHLAG [" + proposal.status + "] " + proposal.id +
                                        " | Hypothese=" + proposal.hypothesisId)
                                    appendLine("Änderung: " + proposal.proposedChange.take(250) +
                                        " | Test: " + proposal.testPlan.take(250) +
                                        " | Rollback: " + proposal.rollbackCondition.take(250))
                                }
                                experiments.take(10).forEach { experiment ->
                                    appendLine("EXPERIMENT [${experiment.outcome}] " + experiment.hypothesis.take(220))
                                    appendLine("Messgröße: " + experiment.metric + " | Baseline: " + experiment.baseline +
                                        " | Test: " + experiment.testObservation + " | Vergleich: " + experiment.comparisonObservation)
                                    appendLine("Methode: " + experiment.method.take(300) + " | Quelle: " + experiment.dataSource.take(250))
                                    appendLine("Grenzen: " + experiment.limitations.take(250))
                                }
                                appendLine("Entwicklungsereignisse: " + evolutionEvents.size)
                                listOf("EXPERIENCE", "POTENTIAL", "EVOLUTION", "CONFLICT", "META").forEach { layerName ->
                                    appendLine(layerName + ": " + entries.count { it.layer == layerName })
                                }
                                appendLine()
                                appendLine("=== ZYKLUS-STATISTIK ===")
                                appendLine("Gespeicherte CORE-Berichte: " + entries.count { it.type == "CORE_REPORT" })
                                appendLine("Gespeicherte Evolution-Auswertungen: " + entries.count { it.type == "EVOLUTION_ANALYSIS" })
                                appendLine("Gespeicherte Potential-/Hypothesen-Einträge: " + entries.count { it.layer == "POTENTIAL" })
                                appendLine("Gespeicherte Konflikt-Einträge: " + entries.count { it.layer == "CONFLICT" })
                                appendLine()
                                appendLine("=== EREIGNISTYPEN ===")
                                evolutionEvents.groupingBy { it.event }.eachCount()
                                    .toList().sortedByDescending { it.second }.take(15)
                                    .forEach { pair -> appendLine(pair.first + ": " + pair.second) }
                                appendLine()
                                appendLine("=== LETZTE ERINNERUNGEN ===")
                                entries.take(12).forEach { entry ->
                                    appendLine("[" + entry.layer + "/" + entry.status + "] " + entry.title)
                                    appendLine("Zeit: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(entry.timestamp)))
                                    appendLine("Typ/Quelle: " + entry.type + " / " + entry.source)
                                    appendLine("Sicherheit: " + (entry.confidence * 100).toInt() + "%")
                                    appendLine("Konzepte: " + entry.concepts.take(10).joinToString(", "))
                                    appendLine("Inhalt: " + entry.content.take(650).replace("\n", " "))
                                    appendLine()
                                }
                                appendLine("=== GESPEICHERTE BEZIEHUNGEN ===")
                                memory.qualityRelations().take(20).forEach { relation ->
                                    val fromTitle = entries.firstOrNull { it.id == relation.fromId }?.title ?: relation.fromId.take(8)
                                    val toTitle = entries.firstOrNull { it.id == relation.toId }?.title ?: relation.toId.take(8)
                                    appendLine(fromTitle + " <-> " + toTitle + " | " + relation.type +
                                        " | Stärke=" + "%.2f".format(Locale.ROOT, relation.strength) +
                                        " | gemeinsame Konzepte=" + relation.sharedConcepts.joinToString(", "))
                                }
                                appendLine()
                                appendLine("=== LETZTE ENTWICKLUNGSEREIGNISSE ===")
                                evolutionEvents.take(20).forEach { event ->
                                    appendLine(event.event + " | " + event.details.take(500))
                                }
                                appendLine()
                                appendLine("=== AKTUELLER CORE-LAUF (SITZUNG) ===")
                                coreReport?.let { report ->
                                    appendLine("Entscheidung: " + report.decision)
                                    appendLine("Erklärung: " + report.explanation)
                                    appendLine("Kandidaten: " + report.candidates.size)
                                    appendLine("Akzeptiert: " + report.accepted.size)
                                    appendLine("Tiefe erreicht: " + report.depthReached)
                                    appendLine("Mögliche Konflikte: " + report.conflictCount)
                                    report.candidates.take(24).forEach { candidate ->
                                        appendLine("- G" + candidate.generation + ": " + candidate.statement +
                                            " | Score=" + "%.1f".format(Locale.ROOT, candidate.score) +
                                            " | Konflikt=" + candidate.conflict +
                                            " | " + candidate.validationNote)
                                    }
                                } ?: appendLine("In dieser App-Sitzung noch kein CORE-Lauf ausgeführt.")
                                appendLine()
                                appendLine("=== AKTUELLE EVOLUTION-AUSWERTUNG (SITZUNG) ===")
                                evolutionReport?.let { report ->
                                    appendLine("Zyklen laut Auswertung: " + report.cycleCount)
                                    appendLine("Bewertung: " + report.assessment)
                                    appendLine("Mittlerer Score: " + "%.1f".format(Locale.ROOT, report.averageScore))
                                    appendLine("Score-Trend: " + (report.scoreTrend?.let { "%.1f".format(Locale.ROOT, it) } ?: "noch keine Vergleichsbasis"))
                                    appendLine("Mögliche Konflikte: " + report.conflictCount)
                                    appendLine("Konflikt-Trend: " + (report.conflictTrend?.toString() ?: "noch keine Vergleichsbasis"))
                                    appendLine("Neue Hypothesen: " + report.newHypotheses.joinToString(" | "))
                                    appendLine("Wiederkehrende Hypothesen: " + report.recurringHypotheses.joinToString(" | "))
                                    appendLine("Nicht erneut aufgetaucht: " + report.changedHypotheses.joinToString(" | "))
                                    report.insights.forEach { appendLine("Hinweis: " + it) }
                                } ?: appendLine("In dieser App-Sitzung noch keine Evolution-Auswertung vorhanden.")
                                appendLine()
                                appendLine("HINWEIS: CORE- und Evolution-Bewertungen beruhen auf deterministischen Heuristiken. Wiederholung oder ein hoher Score beweisen keine sachliche Wahrheit.")
                                appendLine("SICHERHEIT: API-Token und API-Schlüssel sind nicht Bestandteil dieses Berichts.")
                            }
                            val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("NEXUS System-Diagnose", diagnostic))
                            Toast.makeText(appContext, "Diagnosebericht kopiert. Du kannst ihn hier einfügen.", Toast.LENGTH_LONG).show()
                            status = "SYSTEM-DIAGNOSE IN ZWISCHENABLAGE KOPIERT"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("SYSTEM-DIAGNOSE KOPIEREN") }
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
                        valueRange = 1f..NEXUS_CORE_MAX_DEPTH.toFloat(),
                        steps = (NEXUS_CORE_MAX_DEPTH - 2).coerceAtLeast(0)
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
                                val previousCoreReports = memory.archivedEntries(10000).filter { it.type == "CORE_REPORT" }
                                val report = core.run(query, relevant, depth.toInt())
                                coreReport = report
                                val evolution = evolutionEngine.evaluate(report, previousCoreReports)
                                evolutionReport = evolution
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
                                if (autoSave) {
                                    val coreEntry = saveMemory(
                                        "CORE_REPORT", "CORE-Bericht", query + "\n\n" + latestAnswer,
                                        layer = "EVOLUTION", confidence = if (report.accepted.isEmpty()) 0.35 else 0.7,
                                        source = "NEXUS_CORE"
                                    )
                                    val stableIds = report.candidates.associate { it.id to nexusStableHypothesisId(it.statement) }
                                    report.accepted.forEach { candidate ->
                                        val now = System.currentTimeMillis()
                                        memory.saveHypothesis(
                                            NexusHypothesisRecord(
                                                id = stableIds[candidate.id] ?: nexusStableHypothesisId(candidate.statement),
                                                statement = candidate.statement,
                                                version = 1,
                                                parentId = candidate.parentId?.let { stableIds[it] },
                                                generation = candidate.generation,
                                                score = candidate.score,
                                                status = "PROPOSED",
                                                recurrenceCount = 1,
                                                firstSeenAt = now,
                                                lastSeenAt = now
                                            )
                                        )
                                    }
                                    refreshEntries()
                                    if (report.accepted.isNotEmpty()) {
                                        val potentialText = report.accepted.take(6).joinToString("\n") {
                                            it.statement + " (Score " + "%.1f".format(Locale.ROOT, it.score) + ")"
                                        }
                                        saveMemory(
                                            "POTENTIAL_HYPOTHESIS", "Neue Potentiale aus CORE", potentialText,
                                            layer = "POTENTIAL", statusValue = "HYPOTHESIS",
                                            confidence = report.accepted.take(6).map { it.score / 100.0 }.average(),
                                            source = "NEXUS_CORE", parentIds = listOf(coreEntry.id)
                                        )
                                    }
                                    val conflictsText = report.candidates.filter { it.conflict }
                                        .joinToString("\n") { it.statement + " — " + it.validationNote }
                                    if (conflictsText.isNotBlank()) {
                                        saveMemory(
                                            "CONFLICT_REPORT", "Zu prüfende Widersprüche", conflictsText,
                                            layer = "CONFLICT", statusValue = "CONFLICTED",
                                            confidence = 0.6, source = "NEXUS_VALIDATION",
                                            parentIds = listOf(coreEntry.id)
                                        )
                                    }
                                    val eventDetails = "Entscheidung=" + report.decision +
                                        "; Tiefe=" + report.depthReached +
                                        "; Kandidaten=" + report.candidates.size +
                                        "; akzeptiert=" + report.accepted.size +
                                        "; mögliche Widersprüche=" + report.conflictCount
                                    memory.recordEvent(coreEntry.id, "CORE_CYCLE", eventDetails)
                                    saveMemory(
                                        "META_REPORT", "Meta-Auswertung CORE",
                                        "CORE-Zyklus ausgeführt. " + eventDetails +
                                            ". Bewertungsregeln sind heuristisch und müssen getestet werden.",
                                        layer = "META", confidence = 0.55,
                                        source = "NEXUS_META_ENGINE", parentIds = listOf(coreEntry.id)
                                    )
                                    val evolutionText = buildString {
                                        appendLine(evolution.assessment)
                                        appendLine("Verglichene Zyklen: " + evolution.cycleCount)
                                        appendLine("Mittlerer Kandidaten-Score: " + "%.1f".format(Locale.ROOT, evolution.averageScore))
                                        evolution.scoreTrend?.let { appendLine("Score-Veränderung: " + "%.1f".format(Locale.ROOT, it)) }
                                        evolution.conflictTrend?.let { appendLine("Widerspruchs-Veränderung: " + it) }
                                        evolution.insights.forEach { appendLine("• " + it) }
                                        if (evolution.newHypotheses.isNotEmpty()) appendLine("NEUE HYPOTHESEN: " + evolution.newHypotheses.joinToString(" | "))
                                        if (evolution.recurringHypotheses.isNotEmpty()) appendLine("WIEDERKEHRENDE HYPOTHESEN: " + evolution.recurringHypotheses.joinToString(" | "))
                                        if (evolution.changedHypotheses.isNotEmpty()) appendLine("NICHT MEHR AUFGETAUCHT: " + evolution.changedHypotheses.joinToString(" | "))
                                        appendLine("Bewertung basiert auf deterministischen Heuristiken, nicht auf empirischem Wahrheitsnachweis.")
                                    }
                                    val evolutionEntry = saveMemory(
                                        "EVOLUTION_ANALYSIS", "Evolution Engine Auswertung", evolutionText,
                                        layer = "EVOLUTION", confidence = 0.6, source = "NEXUS_EVOLUTION_ENGINE",
                                        parentIds = listOf(coreEntry.id)
                                    )
                                    memory.recordEvent(evolutionEntry.id, "EVOLUTION_ANALYSIS", evolution.assessment)
                                    refreshEntries()
                                }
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
                        Text("Gegenübergestellte Szenariopaare: ${report.contrastCount} • kein Wahrheitsnachweis", color = Color(0xFFB7A7FF), style = MaterialTheme.typography.bodySmall)
                        if (report.memoryLinks.isNotEmpty()) {
                            Text("GEDÄCHTNISBEZIEHUNGEN", color = Color(0xFFB7A7FF), fontWeight = FontWeight.Bold)
                            report.memoryLinks.forEach { link -> Text("• $link", color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
                        }
                        report.candidates.forEach { candidate ->
                            Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2A40))) {
                                Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(candidate.statement, color = Color.White, fontWeight = FontWeight.SemiBold)
                                    if (candidate.scenarioPolarity != "NONE") Text("SZENARIO: ${candidate.scenarioPolarity} • Paar: ${candidate.scenarioGroup}", color = Color(0xFFB7A7FF), style = MaterialTheme.typography.labelSmall)
                                    Text(
                                        "Gen. ${candidate.generation} • Eltern-ID ${candidate.parentId ?: "START"} • Score ${"%.1f".format(Locale.ROOT, candidate.score)}\nVoraussetzung: ${candidate.prerequisite}\nMechanismus: ${candidate.mechanism}\nErwartete Folge: ${candidate.expectedEffect}\nGegenbedingung: ${candidate.counterCondition}\nEvidenz: ${candidate.validationNote.substringAfter("Evidenz: ")}",
                                        color = Color.LightGray,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }

                NexusPanel("EVOLUTION ENGINE 1.3") {
                    val evolution = evolutionReport
                    if (evolution == null) {
                        Text("Noch keine Entwicklungszyklen verglichen. Starte zuerst einen lokalen CORE-Zyklus.", color = Color.LightGray)
                    } else {
                        Text(evolution.assessment, color = cyan, fontWeight = FontWeight.Bold)
                        Text("Verglichene Zyklen: " + evolution.cycleCount + " • Mittlerer Score: " + "%.1f".format(Locale.ROOT, evolution.averageScore), color = Color.LightGray)
                        evolution.scoreTrend?.let { Text("Score-Trend: " + (if (it > 0) "+" else "") + "%.1f".format(Locale.ROOT, it), color = Color.LightGray) }
                        evolution.conflictTrend?.let { Text("Widerspruchs-Trend: " + (if (it > 0) "+" else "") + it, color = Color.LightGray) }
                        evolution.insights.forEach { Text("• " + it, color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
                        if (evolution.newHypotheses.isNotEmpty()) {
                            Text("ERSTMALS AUFGETRETENE HYPOTHESEN", color = Color(0xFFB7A7FF), fontWeight = FontWeight.Bold)
                            evolution.newHypotheses.take(5).forEach { Text("＋ " + it, color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
                        }
                        if (evolution.recurringHypotheses.isNotEmpty()) {
                            Text("WIEDERKEHRENDE HYPOTHESEN", color = Color(0xFFB7A7FF), fontWeight = FontWeight.Bold)
                            evolution.recurringHypotheses.take(5).forEach { Text("↻ " + it, color = Color.LightGray, style = MaterialTheme.typography.bodySmall) }
                        }
                        Text("Die Auswertung wird bei aktiviertem Auto-Speichern dauerhaft in Living Memory abgelegt. Wiederholung bedeutet noch keinen Wahrheitsnachweis.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    }
                }
                NexusPanel("EXPERIMENT ENGINE 2.8 — GEPAARTE AUSWERTUNG") {
                    Text(
                        "Hier werden Hypothesen in überprüfbare Versuche überführt. Nur tatsächlich erhobene Werte eintragen. Ein gespeicherter Datensatz ist noch keine unabhängige Bestätigung.",
                        color = Color.LightGray
                    )
                    OutlinedTextField(value = experimentHypothesis, onValueChange = { experimentHypothesis = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Zu prüfende Hypothese") })
                    OutlinedTextField(value = experimentMetric, onValueChange = { experimentMetric = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Messgröße und Einheit") })
                    OutlinedTextField(value = experimentBaseline, onValueChange = { experimentBaseline = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Ausgangswert / Baseline") })
                    OutlinedTextField(value = experimentObservation, onValueChange = { experimentObservation = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Messwert nach Änderung / Testgruppe") })
                    OutlinedTextField(value = experimentComparison, onValueChange = { experimentComparison = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Unabhängige Vergleichs- oder Kontrollgruppe") })
                    OutlinedTextField(value = experimentMethod, onValueChange = { experimentMethod = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Versuchsaufbau / Messmethode") })
                    OutlinedTextField(value = experimentSource, onValueChange = { experimentSource = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Datenquelle / Beleg / Fundstelle") })
                    OutlinedTextField(value = experimentOutcome, onValueChange = { experimentOutcome = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Vorläufiges Ergebnis: UNGEKLÄRT / GESTÜTZT / WIDERLEGT") })
                    OutlinedTextField(value = experimentLimitations, onValueChange = { experimentLimitations = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Unsicherheiten, Störfaktoren und Grenzen") })
                    Button(
                        onClick = {
                            if (experimentHypothesis.isBlank() || experimentMetric.isBlank() ||
                                experimentMethod.isBlank() || experimentOutcome.isBlank()) {
                                status = "EXPERIMENT NICHT GESPEICHERT: HYPOTHESE, MESSGRÖSSE, METHODE UND ERGEBNIS SIND ERFORDERLICH"
                            } else {
                                val record = NexusExperimentRecord(
                                    id = UUID.randomUUID().toString(), timestamp = System.currentTimeMillis(),
                                    hypothesis = experimentHypothesis.trim(), metric = experimentMetric.trim(),
                                    baseline = experimentBaseline.trim(), testObservation = experimentObservation.trim(),
                                    comparisonObservation = experimentComparison.trim(), method = experimentMethod.trim(),
                                    dataSource = experimentSource.trim(), outcome = experimentOutcome.trim().uppercase(Locale.ROOT),
                                    limitations = experimentLimitations.trim()
                                )
                                memory.saveExperiment(record)
                                refreshEntries()
                                status = "EXPERIMENTSPROTOKOLL GESPEICHERT — NICHT AUTOMATISCH VALIDiert".uppercase(Locale.ROOT)
                                experimentHypothesis = ""
                                experimentMetric = ""
                                experimentBaseline = ""
                                experimentObservation = ""
                                experimentComparison = ""
                                experimentMethod = ""
                                experimentSource = ""
                                experimentOutcome = "UNGEKLÄRT"
                                experimentLimitations = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("VERSUCHSPROTOKOLL SPEICHERN") }
                    Text("Gespeicherte Protokolle: ${experiments.size} / 100", color = cyan, fontWeight = FontWeight.Bold)
                    Text("SIMULATIONSSTART: Wähle je Protokoll eine Annahme. Alle Varianten erzeugen ausschließlich künstliche Testdaten mit 100 Fällen; sie messen kein reales NEXUS-Verhalten.", color = Color(0xFFFFC875), style = MaterialTheme.typography.bodySmall)
                    experiments.take(5).forEach { record ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2A40))) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(record.hypothesis, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("Status: ${record.outcome} • Messgröße: ${record.metric}", color = Color(0xFFB7A7FF))
                                Text("Baseline: ${record.baseline.ifBlank { "nicht angegeben" }} • Test: ${record.testObservation.ifBlank { "nicht angegeben" }} • Vergleich: ${record.comparisonObservation.ifBlank { "nicht angegeben" }}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Text("Methode: ${record.method} • Quelle: ${record.dataSource.ifBlank { "nicht angegeben" }}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                if (record.limitations.isNotBlank()) Text("Grenzen: ${record.limitations}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Text("SIMULATION STARTEN", color = cyan, fontWeight = FontWeight.Bold)
                                listOf("NEUTRAL", "HYPOTHETISCHER NUTZEN", "HYPOTHETISCHER SCHADEN").forEach { scenario ->
                                    OutlinedButton(onClick = {
                                        val result = runNexusExperimentSimulation(record.id, scenario)
                                        memory.saveExperimentSimulation(result)
                                        experimentSimulations = memory.loadExperimentSimulations()
                                        status = "SIMULATION ABGESCHLOSSEN — KÜNSTLICHE DATEN, KEIN REALER BELEG"
                                    }, modifier = Modifier.fillMaxWidth()) { Text("START: $scenario") }
                                }
                                listOf("NEUTRAL", "HYPOTHETISCHER NUTZEN", "HYPOTHETISCHER SCHADEN").forEach { scenario ->
                                    OutlinedButton(onClick = {
                                        val baseSeed = System.currentTimeMillis() xor record.id.hashCode().toLong() xor scenario.hashCode().toLong()
                                        repeat(10) { runIndex ->
                                            val result = runNexusExperimentSimulation(
                                                record.id, scenario, seedOverride = baseSeed + runIndex * 7919L
                                            )
                                            memory.saveExperimentSimulation(result)
                                        }
                                        experimentSimulations = memory.loadExperimentSimulations()
                                        status = "10 SIMULATIONSDURCHLÄUFE ABGESCHLOSSEN — NUR KÜNSTLICHE DATEN"
                                    }, modifier = Modifier.fillMaxWidth()) { Text("10 DURCHLÄUFE: $scenario") }
                                }
                                val latestSimulation = experimentSimulations.firstOrNull { it.protocolId == record.id }
                                if (latestSimulation != null) {
                                    val controlRate = latestSimulation.controlErrors * 100.0 / latestSimulation.sampleSize
                                    val testRate = latestSimulation.testErrors * 100.0 / latestSimulation.sampleSize
                                    Text("LETZTE SIMULATION • ${latestSimulation.scenario}", color = Color(0xFF76E6A5), fontWeight = FontWeight.Bold)
                                    Text("Kontrollgruppe: ${latestSimulation.controlErrors}/${latestSimulation.sampleSize} Fehler (${String.format(Locale.GERMANY, "%.1f", controlRate)}%)", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                    Text("Testgruppe: ${latestSimulation.testErrors}/${latestSimulation.sampleSize} Fehler (${String.format(Locale.GERMANY, "%.1f", testRate)}%)", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                    Text("Seed: ${latestSimulation.seed} • ${SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date(latestSimulation.timestamp))}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                                    OutlinedButton(onClick = {
                                        val replay = runNexusExperimentSimulation(
                                            latestSimulation.protocolId, latestSimulation.scenario,
                                            latestSimulation.sampleSize, latestSimulation.seed
                                        )
                                        memory.saveExperimentSimulation(replay)
                                        experimentSimulations = memory.loadExperimentSimulations()
                                        status = "WIEDERHOLUNG MIT IDENTISCHEM SEED ABGESCHLOSSEN"
                                    }, modifier = Modifier.fillMaxWidth()) { Text("LETZTEN LAUF MIT GLEICHEM SEED WIEDERHOLEN") }
                                    val scenarioRuns = experimentSimulations.filter {
                                        it.protocolId == record.id && it.scenario == latestSimulation.scenario
                                    }
                                    if (scenarioRuns.isNotEmpty()) {
                                        val controlRates = scenarioRuns.map { it.controlErrors * 100.0 / it.sampleSize }
                                        val testRates = scenarioRuns.map { it.testErrors * 100.0 / it.sampleSize }
                                        fun mean(values: List<Double>) = values.average()
                                        fun spread(values: List<Double>) = kotlin.math.sqrt(
                                            values.map { (it - mean(values)) * (it - mean(values)) }.average()
                                        )
                                        Text("AUSWERTUNG • ${scenarioRuns.size} GESPEICHERTE DURCHLÄUFE", color = cyan, fontWeight = FontWeight.Bold)
                                        Text("Kontrollgruppe: Mittel ${String.format(Locale.GERMANY, "%.1f", mean(controlRates))}% • Min ${String.format(Locale.GERMANY, "%.1f", controlRates.minOrNull() ?: 0.0)}% • Max ${String.format(Locale.GERMANY, "%.1f", controlRates.maxOrNull() ?: 0.0)}% • Streuung ${String.format(Locale.GERMANY, "%.1f", spread(controlRates))} Prozentpunkte", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                        Text("Testgruppe: Mittel ${String.format(Locale.GERMANY, "%.1f", mean(testRates))}% • Min ${String.format(Locale.GERMANY, "%.1f", testRates.minOrNull() ?: 0.0)}% • Max ${String.format(Locale.GERMANY, "%.1f", testRates.maxOrNull() ?: 0.0)}% • Streuung ${String.format(Locale.GERMANY, "%.1f", spread(testRates))} Prozentpunkte", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                        val pairedRuns = scenarioRuns.filter { it.pairedData }
                                        if (pairedRuns.isNotEmpty()) {
                                            val n = pairedRuns.sumOf { it.sampleSize }
                                            val cOnly = pairedRuns.sumOf { it.controlOnlyErrors }
                                            val tOnly = pairedRuns.sumOf { it.testOnlyErrors }
                                            val diff = (tOnly - cOnly) * 100.0 / n
                                            val variance = (cOnly + tOnly).toDouble() - (tOnly - cOnly).toDouble().let { it * it / n }
                                            val se = kotlin.math.sqrt(variance.coerceAtLeast(0.0)) * 100.0 / n
                                            Text("GEPAART: $n Fälle • Kontrolle-only=$cOnly • Test-only=$tOnly", color = cyan, style = MaterialTheme.typography.bodySmall)
                                            Text("Differenz Test−Kontrolle: ${String.format(Locale.GERMANY, "%.2f", diff)} Prozentpunkte • Näherungsweises 95%-KI [${String.format(Locale.GERMANY, "%.2f", diff - 1.96 * se)}, ${String.format(Locale.GERMANY, "%.2f", diff + 1.96 * se)}]", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                    Text("Reproduzierbarkeit: Der letzte Lauf kann mit identischem Seed erneut berechnet werden. Zufallsmodell und Effektannahme bleiben künstlich; kein Messwert und kein Wahrheitsnachweis. Der Hypothesenstatus wird nicht verändert.", color = Color(0xFFFFC875), style = MaterialTheme.typography.bodySmall)
                                }
                                val allRecordRuns = experimentSimulations.filter { it.protocolId == record.id }
                                OutlinedButton(onClick = {
                                    val report = buildString {
                                        val stamp = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY)
                                        appendLine("NEXUS CORE 2.8 — VOLLSTÄNDIGER EXPERIMENTBERICHT")
                                        appendLine("Erstellt: " + stamp.format(Date()))
                                        appendLine("Protokoll-ID: ${record.id}")
                                        appendLine("Hypothese: ${record.hypothesis}")
                                        appendLine("Messgröße: ${record.metric}")
                                        appendLine("Baseline: ${record.baseline}")
                                        appendLine("Testgruppe: ${record.testObservation}")
                                        appendLine("Kontrollgruppe: ${record.comparisonObservation}")
                                        appendLine("Methode: ${record.method}")
                                        appendLine("Datenquelle: ${record.dataSource}")
                                        appendLine("Manueller Ergebnisstatus: ${record.outcome}")
                                        appendLine("Grenzen: ${record.limitations}")
                                        appendLine("Gespeicherte Simulationsläufe: ${allRecordRuns.size}")
                                        appendLine()
                                        allRecordRuns.groupBy { it.scenario }.forEach { (scenarioName, runs) ->
                                            val controlRates = runs.map { it.controlErrors * 100.0 / it.sampleSize }
                                            val testRates = runs.map { it.testErrors * 100.0 / it.sampleSize }
                                            fun avg(values: List<Double>) = values.average()
                                            fun sd(values: List<Double>) = kotlin.math.sqrt(values.map { (it - avg(values)) * (it - avg(values)) }.average())
                                            appendLine("SZENARIO: $scenarioName")
                                            appendLine("Anzahl Läufe: ${runs.size}")
                                            appendLine("Kontrollgruppe: Mittel ${"%.2f".format(Locale.ROOT, avg(controlRates))}% | Min ${"%.2f".format(Locale.ROOT, controlRates.minOrNull() ?: 0.0)}% | Max ${"%.2f".format(Locale.ROOT, controlRates.maxOrNull() ?: 0.0)}% | SD ${"%.2f".format(Locale.ROOT, sd(controlRates))} Prozentpunkte")
                                            appendLine("Testgruppe: Mittel ${"%.2f".format(Locale.ROOT, avg(testRates))}% | Min ${"%.2f".format(Locale.ROOT, testRates.minOrNull() ?: 0.0)}% | Max ${"%.2f".format(Locale.ROOT, testRates.maxOrNull() ?: 0.0)}% | SD ${"%.2f".format(Locale.ROOT, sd(testRates))} Prozentpunkte")
                                            appendLine()
                                        }
                                        val pairedRuns = allRecordRuns.filter { it.pairedData }
                                    if (pairedRuns.isNotEmpty()) {
                                        appendLine("GEPAARTE AUSWERTUNG (nur neue CORE-2.8-Läufe, getrennt nach Szenario)")
                                        pairedRuns.groupBy { it.scenario }.forEach { (pairedScenario, scenarioPairedRuns) ->
                                            val totalN = scenarioPairedRuns.sumOf { it.sampleSize }
                                            val controlOnly = scenarioPairedRuns.sumOf { it.controlOnlyErrors }
                                            val testOnly = scenarioPairedRuns.sumOf { it.testOnlyErrors }
                                            val difference = (testOnly - controlOnly) * 100.0 / totalN
                                            val varianceNumerator = (controlOnly + testOnly).toDouble() -
                                                (testOnly - controlOnly).toDouble().let { it * it / totalN }
                                            val se = kotlin.math.sqrt(varianceNumerator.coerceAtLeast(0.0)) * 100.0 / totalN
                                            appendLine("Szenario: $pairedScenario | gepaarte Fälle: $totalN | Kontrolle-only: $controlOnly | Test-only: $testOnly")
                                            appendLine("Differenz Test minus Kontrolle: ${"%.2f".format(Locale.ROOT, difference)} Prozentpunkte")
                                            appendLine("Näherungsweises 95%-Konfidenzintervall: [${"%.2f".format(Locale.ROOT, difference - 1.96 * se)}, ${"%.2f".format(Locale.ROOT, difference + 1.96 * se)}] Prozentpunkte")
                                        }
                                        appendLine("Methode: gepaarte Differenz mit Normalapproximation; bei wenigen abweichenden Paaren vorsichtig interpretieren.")
                                    } else {
                                        appendLine("GEPAARTE AUSWERTUNG: keine gepaarten CORE-2.8-Daten vorhanden; ältere Läufe sind nicht nachträglich paarbar.")
                                    }
                                    appendLine()
                                    appendLine("EINZELERGEBNISSE")
                                        allRecordRuns.sortedBy { it.timestamp }.forEachIndexed { index, run ->
                                            appendLine("#${index + 1} | ${stamp.format(Date(run.timestamp))} | ${run.scenario} | n=${run.sampleSize} | Kontrolle=${run.controlErrors}/${run.sampleSize} (${"%.2f".format(Locale.ROOT, run.controlErrors * 100.0 / run.sampleSize)}%) | Test=${run.testErrors}/${run.sampleSize} (${"%.2f".format(Locale.ROOT, run.testErrors * 100.0 / run.sampleSize)}%) | Seed=${run.seed}")
                                        }
                                        appendLine()
                                        appendLine("HINWEIS: Simulationsdaten sind künstlich; sie sind keine realen Messungen und kein empirischer Wahrheitsnachweis. Gepaarte Analyse nur für CORE-2.8-Datensätze; 95%-Intervall ist eine Normalapproximation.")
                                    }
                                    val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("NEXUS vollständiger Experimentbericht", report))
                                    Toast.makeText(appContext, "Vollständiger Experimentbericht kopiert", Toast.LENGTH_SHORT).show()
                                }, modifier = Modifier.fillMaxWidth()) { Text("EXPERIMENTBERICHT — ALLE WERTE KOPIEREN") }
                                OutlinedButton(onClick = {
                                    val protocolJson = JSONObject()
                                        .put("id", record.id).put("timestamp", record.timestamp)
                                        .put("hypothesis", record.hypothesis).put("metric", record.metric)
                                        .put("baseline", record.baseline).put("testObservation", record.testObservation)
                                        .put("comparisonObservation", record.comparisonObservation)
                                        .put("method", record.method).put("dataSource", record.dataSource)
                                        .put("outcome", record.outcome).put("limitations", record.limitations)
                                    val runsJson = JSONArray()
                                    allRecordRuns.forEach { run ->
                                        runsJson.put(JSONObject().put("timestamp", run.timestamp)
                                            .put("scenario", run.scenario).put("sampleSize", run.sampleSize)
                                            .put("controlErrors", run.controlErrors).put("testErrors", run.testErrors)
                                            .put("seed", run.seed)
                                            .put("pairedData", run.pairedData)
                                            .put("controlOnlyErrors", run.controlOnlyErrors)
                                            .put("testOnlyErrors", run.testOnlyErrors))
                                    }
                                    val bundle = JSONObject().put("format", "NEXUS_EXPERIMENT_BUNDLE_V1")
                                        .put("protocol", protocolJson).put("simulations", runsJson).toString(2)
                                    val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("NEXUS Experiment JSON", bundle))
                                    Toast.makeText(appContext, "Vollständiges Experiment zum Übertragen kopiert", Toast.LENGTH_SHORT).show()
                                }, modifier = Modifier.fillMaxWidth()) { Text("VOLLSTÄNDIGES EXPERIMENT KOPIEREN (IMPORTFORMAT)") }
                            }
                        }
                    }
                    Text("EXPERIMENT ÜBER KOPIERTEN TEXT IMPORTIEREN", color = cyan, fontWeight = FontWeight.Bold)
                    Text("Füge hier ein zuvor mit „VOLLSTÄNDIGES EXPERIMENT KOPIEREN“ erzeugtes JSON ein. Beim Import wird eine neue Protokoll-ID vergeben; alle Simulationswerte und Seeds bleiben erhalten.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = experimentImportText, onValueChange = { experimentImportText = it },
                        modifier = Modifier.fillMaxWidth(), minLines = 5, maxLines = 12,
                        label = { Text("Vollständiges Experiment hier einfügen (JSON)") }
                    )
                    OutlinedButton(onClick = {
                        try {
                            val bundle = JSONObject(experimentImportText.trim())
                            require(bundle.optString("format") == "NEXUS_EXPERIMENT_BUNDLE_V1") { "Unbekanntes Importformat." }
                            val protocol = bundle.getJSONObject("protocol")
                            val newProtocolId = UUID.randomUUID().toString()
                            val importedRecord = NexusExperimentRecord(
                                id = newProtocolId, timestamp = System.currentTimeMillis(),
                                hypothesis = protocol.optString("hypothesis"),
                                metric = protocol.optString("metric"), baseline = protocol.optString("baseline"),
                                testObservation = protocol.optString("testObservation"),
                                comparisonObservation = protocol.optString("comparisonObservation"),
                                method = protocol.optString("method"), dataSource = protocol.optString("dataSource"),
                                outcome = protocol.optString("outcome", "UNGEKLÄRT"),
                                limitations = protocol.optString("limitations")
                            )
                            require(importedRecord.hypothesis.isNotBlank() && importedRecord.metric.isNotBlank() && importedRecord.method.isNotBlank()) {
                                "Hypothese, Messgröße und Methode müssen vorhanden sein."
                            }
                            memory.saveExperiment(importedRecord)
                            val importedRuns = bundle.optJSONArray("simulations") ?: JSONArray()
                            for (i in 0 until importedRuns.length()) {
                                val item = importedRuns.optJSONObject(i) ?: continue
                                val sample = item.optInt("sampleSize", 0)
                                val control = item.optInt("controlErrors", -1)
                                val test = item.optInt("testErrors", -1)
                                if (sample <= 0 || control !in 0..sample || test !in 0..sample) continue
                                memory.saveExperimentSimulation(NexusExperimentSimulation(
                                    id = UUID.randomUUID().toString(), protocolId = newProtocolId,
                                    timestamp = item.optLong("timestamp", System.currentTimeMillis()),
                                    scenario = item.optString("scenario", "IMPORTIERT"),
                                    sampleSize = sample, controlErrors = control, testErrors = test,
                                    seed = item.optLong("seed"),
                                    pairedData = item.optBoolean("pairedData", false),
                                    controlOnlyErrors = item.optInt("controlOnlyErrors", 0),
                                    testOnlyErrors = item.optInt("testOnlyErrors", 0)
                                ))
                            }
                            experimentImportText = ""
                            refreshEntries()
                            status = "EXPERIMENT IMPORTIERT — PROTOKOLL UND GÜLTIGE SIMULATIONEN GESPEICHERT"
                        } catch (e: Exception) {
                            status = "IMPORT FEHLGESCHLAGEN: " + (e.message ?: "Ungültige Experimentdaten")
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("EXPERIMENT EINFÜGEN & IMPORTIEREN") }
                    Text("Wichtig: GESTÜTZT/WIDERLEGT sind hier manuell dokumentierte Einschätzungen. NEXUS prüft weder die Echtheit der Quelle noch die statistische Gültigkeit automatisch.", color = Color(0xFFFFC875), style = MaterialTheme.typography.bodySmall)
                }

                NexusPanel("REGEL-SANDBOX 1.0 — NUR VORSCHLÄGE") {
                    Text(
                        "Regeländerungen werden hier ausschließlich als eindeutig protokollierte Vorschläge gespeichert. NEXUS führt sie nicht aus und verändert weder Programmcode noch Sicherheitsgrenzen. Freigabe erfordert einen externen Test und eine menschliche Entscheidung.",
                        color = Color(0xFFFFC875)
                    )
                    OutlinedTextField(value = proposalHypothesisId, onValueChange = { proposalHypothesisId = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Hypothesen-ID (optional)") })
                    OutlinedTextField(value = proposalChange, onValueChange = { proposalChange = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Vorgeschlagene Regeländerung") })
                    OutlinedTextField(value = proposalRationale, onValueChange = { proposalRationale = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Begründung und erwarteter Nutzen") })
                    OutlinedTextField(value = proposalTestPlan, onValueChange = { proposalTestPlan = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Testplan mit Baseline und Kontrollgruppe") })
                    OutlinedTextField(value = proposalRollback, onValueChange = { proposalRollback = it },
                        modifier = Modifier.fillMaxWidth(), label = { Text("Rollback-Bedingung") })
                    Button(
                        onClick = {
                            if (proposalChange.isBlank() || proposalTestPlan.isBlank() || proposalRollback.isBlank()) {
                                status = "VORSCHLAG NICHT GESPEICHERT: ÄNDERUNG, TESTPLAN UND ROLLBACK SIND ERFORDERLICH"
                            } else {
                                memory.saveRuleProposal(
                                    NexusRuleProposal(
                                        id = UUID.randomUUID().toString(),
                                        hypothesisId = proposalHypothesisId.trim(),
                                        proposedChange = proposalChange.trim(),
                                        rationale = proposalRationale.trim(),
                                        testPlan = proposalTestPlan.trim(),
                                        rollbackCondition = proposalRollback.trim(),
                                        status = "PROPOSED_ONLY",
                                        createdAt = System.currentTimeMillis()
                                    )
                                )
                                refreshEntries()
                                status = "REGELVORSCHLAG PROTOKOLLIERT — NICHT AUSGEFÜHRT"
                                proposalHypothesisId = ""
                                proposalChange = ""
                                proposalRationale = ""
                                proposalTestPlan = ""
                                proposalRollback = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("REGELVORSCHLAG IN SANDBOX SPEICHERN") }
                    Text("Registrierte Hypothesen: " + hypotheses.size + " • Regelvorschläge: " + ruleProposals.size, color = cyan, fontWeight = FontWeight.Bold)
                    hypotheses.take(8).forEach { hypothesis ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(hypothesis.id + " • G" + hypothesis.generation + " • " + hypothesis.status, color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(hypothesis.statement + " • Wiederholungen: " + hypothesis.recurrenceCount +
                                " • Score: " + "%.1f".format(Locale.ROOT, hypothesis.score), color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            Text("Eltern-ID: " + (hypothesis.parentId ?: "START"), color = Color(0xFFB7A7FF), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    ruleProposals.take(5).forEach { proposal ->
                        Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF1A2A40))) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("VORSCHLAG • " + proposal.status, color = Color(0xFFFFC875), fontWeight = FontWeight.Bold)
                                Text(proposal.proposedChange, color = Color.White)
                                Text("Test: " + proposal.testPlan, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                Text("Rollback: " + proposal.rollbackCondition, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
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
                                 val failureMemories = memory.relevantFailureExperiences(task, 5)
                                 val failureContextText = failureMemories.joinToString("\n") {
                                     "- FEHLERERFAHRUNG [ID: ${it.id}]: ${it.title}: ${it.content.take(900)}"
                                 }
                                val contextText = relevant.joinToString("\n") { "- ${it.title}: ${it.content.take(700)}" }
                                val request = buildString {
                                    appendLine("Du arbeitest als Analysepartner mit dem NEXUS-Prototyp.")
                                    appendLine("Trenne Beobachtungen, Hypothesen, Unsicherheiten und nächste Tests.")
                                    appendLine("Behaupte keine Bewusstheit und erfinde keine Messwerte.")
                                     appendLine("Prüfe ausdrücklich, ob eine abgerufene frühere Fehlererfahrung auf die aktuelle Aufgabe passen könnte.")
                                     appendLine("Textähnlichkeit beweist keine gleiche Ursache. Nenne verwendete Fehlererfahrungs-IDs und erkläre, ob sie berücksichtigt wurden.")
                                    appendLine()
                                    appendLine("AUFGABE:")
                                    appendLine(task)
                                    appendLine()
                                     appendLine("ABGERUFENE FRÜHERE FEHLERERFAHRUNGEN:")
                                     appendLine(failureContextText.ifBlank { "Keine passende ausdrücklich markierte Fehlererfahrung gefunden." })
                                     appendLine()
                                     appendLine("WEITERE RELEVANTE LOKALE ERINNERUNGEN:")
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
                                            if (autoSave) saveMemory(
                                                "KI_BERICHT", "KI-Bericht",
                                                "AUFGABE:\n$task\n\nKI-ANTWORT:\n${result.second}",
                                                layer = "EXPERIENCE", confidence = 0.7, source = "OPENAI_API"
                                            )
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

                NexusPanel("BELEGPRÜFUNG — MANUELLE PROVENIENZ") {
                    val evidenceTotal = entries.size
                    val unreviewedCount = entries.count { it.reviewStatus == "UNGEPRUEFT" }
                    val undecidedCount = entries.count { it.reviewStatus == "UNENTSCHIEDEN" }
                    val provisionallySupportedCount = entries.count { it.reviewStatus == "VORLAEUFIG_GESTUETZT" }
                    val refutedCount = entries.count { it.reviewStatus == "WIDERLEGT" }
                    Text("BELEGSTATUS-ÜBERSICHT", color = cyan, fontWeight = FontWeight.Bold)
                    Text("Gespeicherte Einträge: $evidenceTotal", color = Color.White, fontWeight = FontWeight.SemiBold)
                    Text("Ungeprüft: $unreviewedCount • Unentschieden: $undecidedCount", color = Color.LightGray)
                    Text("Vorläufig gestützt: $provisionallySupportedCount • Widerlegt: $refutedCount", color = Color.LightGray)
                    Text(
                        "Die Zählung beschreibt nur dokumentierte manuelle Statuswerte. Sie ist weder eine automatische Qualitätsbewertung noch ein Wahrheits- oder Unabhängigkeitsnachweis.",
                        color = Color(0xFFFFC875),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Wähle einen gespeicherten Eintrag aus. Dokumentiere, wie er geprüft wurde und wo der Beleg zu finden ist. Der Status ist eine manuelle Einschätzung und keine automatische Wahrheitsprüfung.",
                        color = Color.LightGray
                    )
                    val selectedEvidence = entries.firstOrNull { it.id == selectedEvidenceId }
                    if (selectedEvidence == null) {
                        Text("Noch kein Eintrag ausgewählt. Wähle unten einen Eintrag aus Living Memory.", color = Color(0xFFFFC875))
                    } else {
                        Text(selectedEvidence.title, color = Color.White, fontWeight = FontWeight.Bold)
                        Text("ID: " + selectedEvidence.id + " • Quelle: " + selectedEvidence.source +
                            " • Typ: " + selectedEvidence.evidenceType, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                        Text(selectedEvidence.content.take(500), color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(
                            value = evidenceMethodInput,
                            onValueChange = { evidenceMethodInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Prüfmethode (z. B. Messung, Dokumentenvergleich, Reproduktion)") }
                        )
                        OutlinedTextField(
                            value = evidenceReferenceInput,
                            onValueChange = { evidenceReferenceInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Quellenreferenz / Fundstelle / Messprotokoll") }
                        )
                        Text("Manueller Prüfstatus", color = cyan, fontWeight = FontWeight.SemiBold)
                        listOf("UNGEPRUEFT", "UNENTSCHIEDEN", "VORLAEUFIG_GESTUETZT", "WIDERLEGT").forEach { option ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = evidenceReviewStatus == option,
                                    onClick = { evidenceReviewStatus = option }
                                )
                                Text(option, color = Color.White, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        Button(
                            onClick = {
                                if (memory.updateEvidenceReview(
                                    selectedEvidenceId, evidenceMethodInput, evidenceReferenceInput, evidenceReviewStatus
                                )) {
                                    refreshEntries()
                                    status = "PRÜFANGABEN GESPEICHERT — MANUELLER STATUS"
                                } else {
                                    status = "PRÜFANGABEN NICHT GESPEICHERT"
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("PRÜFANGABEN SPEICHERN") }
                        val reviewHistory = memory.loadEvidenceReviewHistory(selectedEvidenceId)
                        Text("PRÜFVERLAUF (NEUESTE ZUERST)", color = cyan, fontWeight = FontWeight.Bold)
                        if (reviewHistory.isEmpty()) {
                            Text("Noch keine gespeicherten Prüfänderungen.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        } else {
                            reviewHistory.take(6).forEach { event ->
                                val dateText = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date(event.timestamp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("${dateText} • ${event.previousStatus} → ${event.newStatus}", color = Color.White, fontWeight = FontWeight.SemiBold)
                                    Text("Version ${event.entryVersion} • Methode: ${event.method}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                    if (event.reference.isNotBlank()) {
                                        Text("Referenz: ${event.reference}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                    if (selectedEvidenceId.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                val historyText = memory.loadEvidenceReviewHistory(selectedEvidenceId)
                                val selectedTitle = entries.firstOrNull { it.id == selectedEvidenceId }?.title ?: "NEXUS-Eintrag"
                                val dateFormat = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY)
                                val report = buildString {
                                    appendLine("NEXUS CORE 2.4 — MANUELLES BELEGPRÜFPROTOKOLL")
                                    appendLine("Eintrag: $selectedTitle")
                                    appendLine("Eintrags-ID: $selectedEvidenceId")
                                    appendLine("Hinweis: Manuelle Bewertungen; keine automatische Wahrheitsprüfung.")
                                    appendLine()
                                    if (historyText.isEmpty()) {
                                        appendLine("Noch keine protokollierten Prüfänderungen.")
                                    } else {
                                        historyText.forEach { event ->
                                            appendLine(dateFormat.format(Date(event.timestamp)))
                                            appendLine("Status: ${event.previousStatus} -> ${event.newStatus}")
                                            appendLine("Version: ${event.entryVersion}")
                                            appendLine("Methode: ${event.method}")
                                            if (event.reference.isNotBlank()) appendLine("Referenz: ${event.reference}")
                                            appendLine()
                                        }
                                    }
                                }
                                val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("NEXUS Belegprüfprotokoll", report))
                                Toast.makeText(appContext, "Prüfprotokoll in Zwischenablage kopiert", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("PRÜFVERLAUF KOPIEREN") }
                    }
                    Text("EINTRÄGE ZUR AUSWAHL", color = cyan, fontWeight = FontWeight.Bold)
                    entries.take(12).forEach { entry ->
                        OutlinedButton(
                            onClick = {
                                selectedEvidenceId = entry.id
                                evidenceMethodInput = entry.evidenceMethod.takeUnless { it == "NICHT_DOKUMENTIERT" }.orEmpty()
                                evidenceReferenceInput = entry.evidenceReference
                                evidenceReviewStatus = entry.reviewStatus
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(entry.title.take(72) + " • " + entry.reviewStatus, maxLines = 2)
                        }
                    }
                }

                NexusPanel("CORE 2.5 — INTEGRITÄTS- UND TESTSYSTEM") {
                    Text("Der Testlauf prüft reproduzierbare Kernlogik und den gespeicherten Datenbestand. Er verändert keine Einträge, Hypothesen, Experimente oder Regelvorschläge.", color = Color.LightGray)
                    Button(
                        onClick = {
                            integrityTestResults = runNexusIntegrityTests(memory)
                            val passed = integrityTestResults.count { it.passed }
                            status = "INTEGRITÄTSTEST ABGESCHLOSSEN: $passed / ${integrityTestResults.size} BESTANDEN"
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("INTEGRITÄTSTESTS AUSFÜHREN") }
                    if (integrityTestResults.isNotEmpty()) {
                        val passed = integrityTestResults.count { it.passed }
                        Text("ERGEBNIS: $passed / ${integrityTestResults.size} BESTANDEN",
                            color = if (passed == integrityTestResults.size) Color(0xFF76E6A5) else Color(0xFFFFC875),
                            fontWeight = FontWeight.Bold)
                        integrityTestResults.forEach { result ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text((if (result.passed) "BESTANDEN • " else "FEHLER • ") + result.name,
                                    color = if (result.passed) Color(0xFF76E6A5) else Color(0xFFFF8A80),
                                    fontWeight = FontWeight.SemiBold)
                                Text(result.detail, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val report = buildString {
                                    appendLine("NEXUS CORE 2.5 — INTEGRITÄTSTEST")
                                    appendLine("Zeitpunkt: " + SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date()))
                                    appendLine("Ergebnis: $passed / ${integrityTestResults.size} bestanden")
                                    appendLine()
                                    integrityTestResults.forEach { result ->
                                        appendLine("${if (result.passed) "PASS" else "FAIL"} — ${result.name}")
                                        appendLine(result.detail)
                                        appendLine()
                                    }
                                    appendLine("Hinweis: Lokale Softwaretests sind kein wissenschaftlicher Wahrheitsnachweis.")
                                }
                                val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("NEXUS CORE 2.5 Testbericht", report))
                                Toast.makeText(appContext, "Testbericht kopiert", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("TESTBERICHT KOPIEREN") }
                    }
                }

                NexusPanel("NEXUS CORE 3.0 — STRATEGIE-EVOLUTION (PHASE B)") {
                    Text(
                        "NEXUS erzeugt mehrere begrenzte Strategie-Kandidaten, wählt anhand eines Entwicklungsdatensatzes einen Kandidaten und vergleicht ihn anschließend mit der Baseline auf einem getrennten Holdout-Datensatz. Nur deklarative Zahlenparameter; keine Codeausführung und keine automatische Übernahme.",
                        color = Color.LightGray
                    )
                    Text(
                        "Kandidatenlimit: $NEXUS_EVOLUTION_MAX_CANDIDATES • Fälle je Datensatz: $NEXUS_EVOLUTION_DATASET_SIZE • getrennte Seeds",
                        color = cyan,
                        fontWeight = FontWeight.Bold
                    )
                    Button(
                        onClick = {
                            evolutionBenchmarkReport = nexusRunEvolutionBenchmark()
                            val report = evolutionBenchmarkReport!!
                            val winner = report.scores.firstOrNull { it.candidate.id == report.selectedCandidateId }
                            val baseline = report.scores.firstOrNull { it.candidate.id == report.baselineCandidateId }
                            status = "EVOLUTIONS-BENCHMARK ABGESCHLOSSEN — AUSWAHL: ${winner?.candidate?.id ?: "UNBEKANNT"}"
                            if (winner != null && baseline != null) {
                                latestAnswer = "CORE 3.0: ${winner.candidate.label}; Entwicklung ${String.format(Locale.GERMANY, "%.1f", winner.developmentAccuracy * 100)}%, Holdout ${String.format(Locale.GERMANY, "%.1f", winner.holdoutAccuracy * 100)}%; Baseline-Holdout ${String.format(Locale.GERMANY, "%.1f", baseline.holdoutAccuracy * 100)}%. Synthetische Demonstration, keine reale Leistungs- oder Wahrheitsbestätigung."
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("STRATEGIE-EVOLUTION STARTEN") }
                    val report = evolutionBenchmarkReport
                    if (report != null) {
                        val winner = report.scores.firstOrNull { it.candidate.id == report.selectedCandidateId }
                        val baseline = report.scores.firstOrNull { it.candidate.id == report.baselineCandidateId }
                        Text("ERGEBNIS • Auswahl anhand Entwicklungssatz", color = Color(0xFF76E6A5), fontWeight = FontWeight.Bold)
                        Text("Ausgewählter Kandidat: ${winner?.candidate?.label ?: "nicht verfügbar"}", color = Color.White, fontWeight = FontWeight.SemiBold)
                        report.scores.forEach { score ->
                            Text(
                                "${score.candidate.label} • Entwicklung: ${score.developmentCorrect}/${score.developmentTotal} (${String.format(Locale.GERMANY, "%.1f", score.developmentAccuracy * 100)}%) • Holdout: ${score.holdoutCorrect}/${score.holdoutTotal} (${String.format(Locale.GERMANY, "%.1f", score.holdoutAccuracy * 100)}%)",
                                color = Color.LightGray,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (winner != null && baseline != null) {
                            val difference = (winner.holdoutAccuracy - baseline.holdoutAccuracy) * 100.0
                            Text(
                                "Holdout-Differenz zum Ausgangssystem: ${String.format(Locale.GERMANY, "%+.2f", difference)} Prozentpunkte",
                                color = if (difference > 0.0) Color(0xFF76E6A5) else Color(0xFFFFC875),
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text("Seeds: Entwicklung ${report.developmentSeed} • Holdout ${report.holdoutSeed}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        Text(report.note, color = Color(0xFFFFC875), style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = {
                                val reportText = buildString {
                                    appendLine("NEXUS CORE 3.0 — STRATEGIE-EVOLUTION")
                                    appendLine("Zeit: " + SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date(report.timestamp)))
                                    appendLine("Auswahl: ${report.selectedCandidateId} • Baseline: ${report.baselineCandidateId}")
                                    appendLine("Development seed: ${report.developmentSeed} • Holdout seed: ${report.holdoutSeed}")
                                    report.scores.forEach { score ->
                                        appendLine("${score.candidate.id} | ${score.candidate.label}")
                                        appendLine("Parameter: signal=${score.candidate.signalWeight}, noise=${score.candidate.noiseWeight}, threshold=${score.candidate.threshold}")
                                        appendLine("Development: ${score.developmentCorrect}/${score.developmentTotal}")
                                        appendLine("Holdout: ${score.holdoutCorrect}/${score.holdoutTotal}")
                                    }
                                    appendLine(report.note)
                                    appendLine("Keine automatische Übernahme. Synthetische Testdaten sind kein empirischer Nachweis.")
                                }
                                val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("NEXUS CORE 3.0 Evolutionsbericht", reportText))
                                Toast.makeText(appContext, "Evolutionsbericht kopiert", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("EVOLUTIONSBERICHT KOPIEREN") }
                    }
                }

                NexusPanel("CORE 3.4 — FEHLERGEDÄCHTNIS UND KORREKTURVERKNÜPFUNG") {
                    Text("Speichert Fehler und Korrektur als zwei getrennte, dauerhaft angehängte Einträge. Die Korrektur verweist über ihre Parent-ID auf den ursprünglichen Fehler. Alte Einträge werden nicht überschrieben.", color = Color.LightGray)
                    OutlinedTextField(value = failureTitleInput, onValueChange = { failureTitleInput = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Kurzer Name des Fehlers") }, placeholder = { Text("z. B. TEST 002 – falsche Schlussfolgerung") })
                    OutlinedTextField(value = failureDetailsInput, onValueChange = { failureDetailsInput = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Was ist konkret schiefgelaufen?") }, placeholder = { Text("Aufgabe, falsche Antwort und erkennbare Ursache") }, minLines = 3)
                    OutlinedTextField(value = correctionInput, onValueChange = { correctionInput = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Korrektur / neue Erfahrung") }, placeholder = { Text("Was ist richtig und woran lässt es sich prüfen?") }, minLines = 3)
                    Button(onClick = {
                        if (failureTitleInput.isBlank() || failureDetailsInput.isBlank() || correctionInput.isBlank()) {
                            status = "FEHLERNAME, FEHLERBESCHREIBUNG UND KORREKTUR SIND ERFORDERLICH"
                        } else {
                            val failure = saveMemory(type = "MARKIERTE_FEHLERERFAHRUNG", title = "[FEHLER] " + failureTitleInput.trim(), content = failureDetailsInput.trim(), layer = "EXPERIENCE", confidence = 0.5, source = "USER_NOTE")
                            val correction = saveMemory(type = "FEHLERKORREKTUR", title = "[KORREKTUR] " + failureTitleInput.trim(), content = "KORREKTUR ZU FEHLER-ID ${failure.id}\n\n${correctionInput.trim()}", layer = "EXPERIENCE", confidence = 0.5, source = "USER_NOTE", parentIds = listOf(failure.id))
                            failureTitleInput = ""
                            failureDetailsInput = ""
                            correctionInput = ""
                            status = "FEHLER UND VERKNÜPFTE KORREKTUR GESPEICHERT • FEHLER-ID ${failure.id.take(8)} • KORREKTUR-ID ${correction.id.take(8)}"
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text("FEHLER + KORREKTUR GETRENNT SPEICHERN") }
                    Text("Bei neuen KI-Aufträgen sucht NEXUS zusätzlich nach passenden markierten Fehlererfahrungen. Ähnlichkeit beweist keine gleiche Ursache und garantiert keine Fehlervermeidung.", color = Color(0xFFFFC875), style = MaterialTheme.typography.bodySmall)
                }

                NexusPanel("LIVING MEMORY 3.2 — ERFAHRUNGSARCHIV") {
                    Text("Rückwärtskompatibel: bisherige Einträge wurden in ein append-only SQLite-Archiv übernommen. Korrekturen und neue Erfahrungen werden als weitere Version gespeichert. CORE-Rückblicke und Aufgabenabrufe können ältere Archivversionen mit berücksichtigen.", color = Color.LightGray)
                    OutlinedButton(
                        onClick = {
                            try {
                                onCreateZip(nexusCreateMemoryZip(memory.exportCompleteMemoryJson()))
                            } catch (e: Exception) {
                                Toast.makeText(appContext, "ZIP-Export fehlgeschlagen: ${e.message ?: "unbekannter Fehler"}", Toast.LENGTH_LONG).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("GESAMTEN SPEICHER ALS ZIP EXPORTIEREN") }
                    Text("Erstellt eine ZIP-Datei mit getrennten JSON-Dateien für Erfahrungen und Archiv, Beziehungen, Ereignisse, Prüfverläufe, Experimente, Simulationen, Hypothesen und Regelvorschläge. Android fragt nach dem Speicherort. Zugangsschlüssel werden nicht exportiert.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    val qualityRelations = memory.qualityRelations()
                    Text("Aktiver Index: ${entries.size} / $NEXUS_MEMORY_LIMIT • Archivversionen: ${memory.archivedExperienceCount()} • Historische Beziehungen: ${relations.size} • Qualitätsbeziehungen: ${qualityRelations.size} • Ereignisse: ${evolutionEvents.size}", color = cyan, fontWeight = FontWeight.Bold)
                    val comparisons = memory.recentExperienceComparisons(5)
                    if (comparisons.isNotEmpty()) {
                        Text("ALTE UND NEUE ERFAHRUNG IM VERGLEICH", color = Color(0xFFB7A7FF), fontWeight = FontWeight.Bold)
                        comparisons.forEach { (older, newer) ->
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(newer.title, color = Color.White, fontWeight = FontWeight.SemiBold)
                                Text("FRÜHER • v${older.version}: ${older.content.take(180)}", color = Color(0xFFFFC875), style = MaterialTheme.typography.bodySmall)
                                Text("NEUER • v${newer.version}: ${newer.content.take(180)}", color = Color(0xFF76E6A5), style = MaterialTheme.typography.bodySmall)
                                Text("Beide Fassungen bleiben erhalten. Der Vergleich zeigt zeitliche Änderung, nicht automatisch, welche Fassung wahr ist.", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    listOf("EXPERIENCE", "POTENTIAL", "EVOLUTION", "CONFLICT", "META").forEach { layerName ->
                        Text("$layerName: ${entries.count { it.layer == layerName }}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                    }
                    if (qualityRelations.isNotEmpty()) {
                        Text("QUALITÄTSBEZIEHUNGEN AUS UNABHÄNGIGEN QUELLEN", color = Color(0xFFB7A7FF), fontWeight = FontWeight.Bold)
                        val titles = entries.associate { it.id to it.title }
                        qualityRelations.take(6).forEach { relation ->
                            Text(
                                "${titles[relation.fromId] ?: "Erinnerung"} ↔ ${titles[relation.toId] ?: "Erinnerung"} • ${relation.sharedConcepts.take(4).joinToString(", ")}",
                                color = Color.LightGray, style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    if (evolutionEvents.isNotEmpty()) {
                        Text("ENTWICKLUNGSVERLAUF", color = Color(0xFFB7A7FF), fontWeight = FontWeight.Bold)
                        evolutionEvents.take(4).forEach { event ->
                            Text("${event.event}: ${event.details}", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    entries.take(8).forEach { entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("${entry.layer} / ${entry.status} • ${entry.title}", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(entry.content.take(220), color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                            Text("Quelle: ${entry.source} • Sicherheit: ${(entry.confidence * 100).toInt()}% • Konzepte: ${entry.concepts.take(8).joinToString(", ")}", color = Color(0xFFB7A7FF), style = MaterialTheme.typography.labelSmall)
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        "DAUERHAFTES LOKALES ERFAHRUNGSARCHIV: ${memory.archivedExperienceCount()} gespeicherte Versionen • ausdrücklich markierte Fehler: ${memory.markedFailureExperienceCount()}. Neue Erfahrungen und Korrekturen werden angehängt; frühere Versionen werden nicht überschrieben. Das Archiv ist vom 300-Einträge-Aktivindex getrennt.",
                        color = Color(0xFF76E6A5),
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "Beim Abruf berücksichtigt NEXUS auch ältere archivierte Versionen. Einen Fehler ausdrücklich markieren: Titel oder Inhalt mit [FEHLER], FEHLTRITT: oder FEHLERERFAHRUNG: beginnen. Die Markierung ist ein Hinweis, kein automatisches Wahrheitsurteil. Das Archiv liegt nur lokal auf diesem Gerät und ist noch nicht extern gesichert.",
                        color = Color.LightGray,
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Text("NEXUS ∞ • CORE 3.4 • FEHLERGEDÄCHTNIS • EXPERIMENTELLER PROTOTYP", color = Color.Gray, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }
}

@Composable
private fun NexusPanel(title: String, content: @Composable ColumnScope.() -> Unit) {
    var expanded by remember(title) {
        mutableStateOf(
            title == "SYSTEMSTATUS" ||
            title == "AUFGABE FÜR NEXUS" ||
            title.startsWith("NEXUS CORE 3.0")
        )
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF142033))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, color = Color(0xFF55E6F2), fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                Text(if (expanded) "−" else "+", color = Color(0xFF55E6F2),
                    fontWeight = FontWeight.Bold)
            }
            if (expanded) content()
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
