# CORE ↔ Living Memory – Integrationsvertrag

**Stand:** Entwurf für NEXUS CORE 1.0  
**Zweck:** Festlegen, wie der Kotlin-Core vorhandene lokale Erinnerungen nutzt und neue Zyklusberichte speichert.

## 1. Verantwortlichkeiten

### Living Memory
Living Memory bleibt für dauerhafte lokale Speicherung zuständig:
- Einträge laden und speichern.
- Eintrags-IDs und Versionsnummern verwalten.
- Erfahrungen und CORE-Berichte persistent halten.
- Gespeicherte Einträge nach einem App-Neustart wieder bereitstellen.

### NexusCoreCoordinator
Der Coordinator führt einen begrenzten Verarbeitungslauf aus: Eingabe und Kontext entgegennehmen, Kandidaten erzeugen und heuristisch bewerten sowie eine strukturierte Zyklusmeldung zurückgeben. Er soll nicht selbst Android-Storage verwalten.

### NexusMemoryBridge
Die Bridge verbindet beide Seiten: relevante Memory-Einträge auswählen, in das Core-Kontextformat übertragen, den Core-Zyklus starten und den Ergebnisbericht als neuen Memory-Eintrag speichern.

## 2. Geplanter Ablauf
1. App erhält eine Nutzereingabe.
2. Bridge extrahiert Suchbegriffe/Konzepte.
3. Bridge lädt passende Einträge aus Living Memory.
4. Bridge wandelt diese in CoreMemory-Objekte um.
5. NexusCoreCoordinator.runCycle() verarbeitet Eingabe und Kontext.
6. Bridge speichert den CoreCycleReport als CORE_REPORT.
7. App zeigt Bericht und gespeicherten Status an.

## 3. Datenvertrag
Die Eingabe umfasst den ursprünglichen Text, eine begrenzte Liste relevanter Erinnerungen sowie Potential-, Rekursionstiefen- und Schwellenwertparameter. Die Ausgabe umfasst verarbeitete Eingabe, verwendete Konzepte, Kandidaten, Generationen, angenommene Kandidaten und die nächste Core-Entscheidung.

Die konkreten Feldnamen müssen mit den tatsächlich vorhandenen Kotlin-Dateien übereinstimmen. Bei Änderungen am Datenmodell ist dieser Vertrag anzupassen.

## 4. Android-Implementierung
Die vorhandene Living-Memory-Implementierung nutzt lokale persistente Speicherung über SharedPreferences und JSON. Die Bridge soll diese Speicherung wiederverwenden und keine zweite Datenbank anlegen.

Für den Zugriff aus einer separaten Kotlin-Datei müssen MemoryEntry und LivingMemory innerhalb desselben Moduls sichtbar sein. Falls sie aktuell als private deklariert sind, ist die Sichtbarkeit gezielt auf internal zu ändern. Keine weiteren Sichtbarkeiten unnötig öffnen.

## 5. Integrationsregeln
- Memory-Abfragen müssen begrenzt sein (z. B. höchstens 10 relevante Einträge pro Zyklus).
- Bei gleicher Relevanz darf Aktualität als sekundäres Sortierkriterium dienen.
- Ein gespeicherter Bericht muss als CORE-Bericht gekennzeichnet sein.
- Speicherfehler müssen an die UI zurückgegeben oder protokolliert werden.
- Ein Memory-Eintrag ist Kontext, kein Beweis für die Wahrheit seines Inhalts.
- Keine automatische Löschung oder Überschreibung älterer Erinnerungen ohne ausdrückliche Regel.
- KI-Antworten und Core-Hypothesen müssen als solche markiert bleiben.

## 6. Abnahmetests
| Test | Erwartetes Ergebnis |
|---|---|
| Leeres Memory | Core-Zyklus läuft ohne Absturz |
| Passender Memory-Eintrag | Eintrag wird als Kontext übergeben |
| Unpassender Eintrag | Eintrag wird nicht unnötig geladen |
| Erfolgreicher Zyklus | CORE-Bericht wird gespeichert |
| App-Neustart | gespeicherter Bericht bleibt vorhanden |
| Fehler beim Speichern | Fehler wird sichtbar, kein Erfolg vorgetäuscht |
| Sehr lange Eingabe | Eingabe wird begrenzt oder sauber abgelehnt |

## 7. Aktueller Status
- Living Memory 0.7 wurde in der App getestet; Einträge blieben nach einem Neustart erhalten.
- NexusCoreCoordinator.kt wurde separat eingefügt und erfolgreich gebaut.
- Die Bridge-Datei und die vollständige Verbindung zur App-Oberfläche sind noch separat zu integrieren und zu testen.
- Relevanzbewertung und Konzeptabgleich sind derzeit heuristisch; sie stellen kein semantisches Verständnis sicher.