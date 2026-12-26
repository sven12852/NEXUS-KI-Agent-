# NEXUS CORE 3.0 – Evolutionsarchitektur

Status: Architekturentwurf; noch nicht in der Android-App implementiert.
Zielplattform: bestehende Kotlin-/Jetpack-Compose-App auf Android.
Leitprinzip: messbare Verbesserung statt behaupteter Selbstentwicklung.

## 1. Ziel

CORE 3.0 ergänzt NEXUS um einen kontrollierten Entwicklungszyklus. Das System soll mehrere Strategiekandidaten für eine klar definierte Aufgabe erzeugen, diese unter identischen Bedingungen prüfen, Ergebnisse nachvollziehbar vergleichen und eine mögliche Verbesserung zur menschlichen Freigabe vorschlagen.

Eine bessere Benchmark-Leistung ist zunächst nur ein Ergebnis innerhalb der definierten Testaufgaben. Sie beweist weder allgemeine Intelligenz noch Bewusstsein oder wissenschaftliche Wahrheit.

## 2. Nicht-Ziele und unveränderliche Grenzen

- Kein autonomes Umschreiben oder Nachladen von Kotlin-Code.
- Keine dynamische Codeausführung, Skript-Engine, Reflexions-Tricks oder beliebige Plugin-Ausführung.
- Keine Änderung an Sicherheitsregeln, Berechtigungen, Sandbox-Grenzen oder Netzwerkfreigaben durch Evolutionskandidaten.
- Keine automatische Übernahme einer Kandidatenstrategie in den produktiven Standard.
- Keine Behauptung, simulierte Daten seien reale empirische Evidenz.
- Keine Löschung bestehender Erinnerungen, Experimente, Hypothesen oder Prüfprotokolle.
- Kein Zugriff auf Betriebssystem, Dateien oder Konten außerhalb der ausdrücklich vorhandenen App-Funktionen.

Kandidaten dürfen ausschließlich deklarative, typisierte Parameter und Strategiebeschreibungen verändern, die der App-Code explizit unterstützt und validiert.

## 3. Evolutionszyklus

1. **Aufgabe definieren:** Benchmark-Aufgabe, Eingaben, Erfolgskriterium, Ressourcenlimit und Testdatensatz festlegen.
2. **Ausgangsversion einfrieren:** Aktuelle Strategie samt Konfiguration und Versions-ID unveränderlich protokollieren.
3. **Kandidaten erzeugen:** Mehrere unterschiedliche, begrenzte Konfigurationen aus einem festen erlaubten Parameterraum vorschlagen.
4. **Validieren:** Typen, Wertebereiche, Pflichtfelder und Sicherheitsregeln prüfen. Ungültige Kandidaten werden abgelehnt.
5. **Trainings-/Entwicklungsprüfung:** Kandidaten auf einem Entwicklungsdatensatz ausführen, ohne daraus schon einen Sieg abzuleiten.
6. **Unabhängige Prüfung:** Gewinnerkandidat und Baseline auf zurückgehaltenen, zuvor nicht zur Auswahl verwendeten Aufgaben vergleichen.
7. **Bewerten:** Erfolgsrate, Fehlerarten, Laufzeit, Ressourcenverbrauch und Streuung gemeinsam ausweisen.
8. **Entscheiden:** Nur wenn vorab definierte Akzeptanzkriterien erfüllt sind, wird eine Freigabeempfehlung erstellt. Die Übernahme bleibt manuell.
9. **Protokollieren:** Kandidaten, Parameter, Seeds, Datensatzversion, Ergebnisse, Ablehnungsgründe und Freigabeentscheidung dauerhaft nachvollziehbar speichern.
10. **Rollback:** Die vorherige freigegebene Strategie bleibt jederzeit wiederherstellbar.

## 4. Benchmark-Integrität

- Entwicklungs- und Prüfdaten werden getrennt gehalten.
- Der Prüfsatz darf nicht zur Kandidatenauswahl oder Parameteroptimierung verwendet werden.
- Baseline und Kandidat erhalten dieselben Aufgaben und vergleichbare Bedingungen.
- Zufalls-Seeds und Testfall-IDs werden gespeichert; Wiederholungen müssen reproduzierbar sein.
- Wo Zufall eine Rolle spielt, sind mehrere Seeds und Streuungsmaße erforderlich.
- Ein neutraler Kontrollfall muss zeigen, dass der Evaluator keinen künstlichen Vorteil erzeugt.
- Ein bekannter positiver und negativer Kontrollfall prüft, ob die Auswertung erwartete Unterschiede korrekt erkennt.
- Ergebnisse aus synthetischen Simulationen werden ausdrücklich als synthetisch markiert.
- Ein Benchmark-Erfolg gilt nur für den getesteten Aufgabenbereich; Generalisierung erfordert neue, unabhängige Aufgaben.

## 5. Datenmodell (Entwurf)

### EvolutionRun
- runId, createdAt, taskId, baselineVersionId
- developmentDatasetVersion, holdoutDatasetVersion
- seedSet, resourceLimits, status, stopReason

### StrategyCandidate
- candidateId, runId, parentCandidateId
- strategyType, typedParameters, candidateVersion
- validationStatus, validationMessages

### BenchmarkResult
- resultId, runId, candidateId, datasetVersion
- sampleCount, successes, failures, errorCategories
- runtimeSummary, resourceSummary, seedSet
- effectEstimate, uncertaintyInterval, limitations

### PromotionProposal
- proposalId, runId, candidateId, baselineVersionId
- acceptanceChecks, evidenceSummary, status
- humanDecision, decisionAt, rollbackTarget

Diese Daten werden in einem neuen, versionierten Speicherbereich abgelegt. Bestehende SharedPreferences-Schlüssel und JSON-Formate bleiben unverändert. Alte Datensätze erhalten sichere Standardwerte; Migrationen sind nicht destruktiv.

## 6. Vorläufige Akzeptanzkriterien

CORE 3.0 darf erst als implementiert gelten, wenn mindestens folgende Tests bestehen:

1. Ein identischer Kandidat mit identischen Eingaben und Seeds erzeugt reproduzierbare Ergebnisse.
2. Ungültige oder außerhalb des Parameterraums liegende Kandidaten werden abgewiesen.
3. Der Holdout-Datensatz wird nicht zur Kandidatenauswahl verwendet.
4. Baseline und Kandidat erhalten dieselben Testfälle.
5. Ein neutraler Kandidat wird nicht systematisch bevorzugt.
6. Bekannte positive und negative Kontrollfälle werden korrekt erkannt.
7. Ein Kandidat mit schlechterer Leistung wird nicht zur Freigabe empfohlen.
8. Ein Kandidat mit besserem Mittelwert, aber unzureichender Unsicherheit wird als unentschieden markiert.
9. Eine Freigabe erfordert eine explizite menschliche Entscheidung.
10. Rollback stellt die vorherige freigegebene Strategie wieder her.
11. Alte Erinnerungen, Experimente, Hypothesen und CORE-2.x-Daten bleiben lesbar.
12. Kein Kandidat kann Code ausführen oder Sicherheitsgrenzen verändern.

## 7. Implementierungsreihenfolge

### Phase A – Messgrundlage
- Benchmark-Aufgaben und Metriken definieren.
- Entwicklungs- und Holdout-Datensätze trennen.
- Baseline-Runner und reproduzierbare Auswertung ergänzen.
- Kontrolltests für den Evaluator hinzufügen.

### Phase B – begrenzte Kandidaten-Evolution
- Typisiertes Strategy-Parameter-Modell einführen.
- Kandidatengenerator innerhalb eines kleinen, festen Parameterraums ergänzen.
- Kandidaten validieren und gegeneinander testen.

### Phase C – Selektion und Freigabe
- Vergleich mit Baseline und Unsicherheitsbewertung.
- Promotion-Vorschlag mit menschlicher Freigabe.
- Versionierung, Audit und Rollback.

### Phase D – Meta-Lernen
- Auswerten, welche Suchstrategien bei welchen Aufgabentypen nützlich sind.
- Meta-Strategien zunächst nur als Kandidaten testen.
- Meta-Lernen darf den Holdout-Satz nicht beeinflussen.

## 8. Erste konkrete Demonstration

Die erste Demonstration soll bewusst klein und überprüfbar sein: NEXUS wählt zwischen mehreren erlaubten Strategien für eine klar definierte synthetische Klassifikations- oder Entscheidungsaufgabe. Der Evaluator prüft Baseline und Kandidaten auf denselben Entwicklungsfällen und anschließend auf einem getrennten Holdout-Satz. Ein neutraler Kontrollkandidat und reproduzierbare Seeds prüfen die Messpipeline.

Erst wenn diese Demonstration zuverlässig funktioniert, wird die Evolutionslogik auf weitere NEXUS-Aufgaben erweitert.

## 9. Statussprache

- **ENTWURF:** Architektur beschrieben, noch nicht implementiert.
- **IMPLEMENTIERT:** Code vorhanden, aber Tests noch nicht vollständig bestanden.
- **LOKAL GETESTET:** definierte Tests auf dem Android-Prototyp bestanden.
- **UNABHÄNGIG BESTÄTIGT:** Ergebnisse auf einem getrennten Prüfsatz reproduziert.
- **FREIGEGEBEN:** menschliche Entscheidung zur Nutzung einer Kandidatenversion dokumentiert.

Keine dieser Statusstufen ist ein Beleg für Bewusstsein oder allgemeine Intelligenz.
