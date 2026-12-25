# Integration: NexusMemoryBridge

## Datei hinzufügen
Lege `NexusMemoryBridge.kt` im selben Kotlin-Paket `com.nexus.infinity` ab wie `MainActivity.kt` und `NexusCoreCoordinator.kt`.

## Zwei Sichtbarkeiten ändern
In `MainActivity.kt` ändere ausschließlich:

- `private data class MemoryEntry` zu `internal data class MemoryEntry`
- `private class LivingMemory(context: Context)` zu `internal class LivingMemory(context: Context)`

Beide Typen werden von der neuen Bridge-Datei verwendet. Ihre übrigen Eigenschaften und Methoden bleiben unverändert.

## Aufruf aus der UI
Die Bridge wird mit dem App-Kontext erstellt und kann dann einen lokalen Core-Zyklus starten:

```kotlin
val coreBridge = NexusMemoryBridge(appContext)
val result = coreBridge.execute(prompt, requestedDepth = 1)
val report = result.report
```

Dieser Aufruf gehört später in einen Hintergrundthread oder eine Coroutine, nicht direkt in den UI-Hauptthread.

## Was die Bridge erledigt
- Sucht höchstens zehn gespeicherte Erinnerungen mit gemeinsamen Konzeptbegriffen.
- Überträgt diese als `CoreMemory` an `NexusCoreCoordinator`.
- Begrenzt die angeforderte Tiefe auf den konfigurierten Maximalwert.
- Speichert den Zyklusbericht als `CORE_REPORT` im vorhandenen lokalen Living Memory.
- Meldet zurück, wie viele Erinnerungen genutzt und ob der Bericht gespeichert wurde.

## Wichtige Einschränkung
Das ist eine erste lokale Integration. Die Auswahl relevanter Erinnerungen beruht auf gemeinsamen Begriffen. Sie ist keine semantische Suche. Der Core ruft keine OpenAI-API auf; API-Budget bleibt daher deaktiviert.

## Test
1. App bauen.
2. Eine Erinnerung mit mehreren klaren Konzeptbegriffen speichern.
3. Einen Core-Zyklus mit einer verwandten Eingabe ausführen.
4. Prüfen, ob `memoriesUsed` größer als null ist.
5. Im Gedächtnisverlauf nach einem Eintrag vom Typ `CORE_REPORT` suchen.
6. App neu starten und prüfen, ob der Bericht erhalten bleibt.