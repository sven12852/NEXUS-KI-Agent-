# NEXUS CORE – Datenfluss und Testplan

## Zielbild

MainActivity soll UI-Aufgaben übernehmen und die Verarbeitung an eine Bridge delegieren. Die Bridge koordiniert Memory und Core. Der Core bleibt möglichst unabhängig von Android-UI und Storage.

MainActivity → NexusMemoryBridge → LivingMemory

NexusMemoryBridge → NexusCoreCoordinator

NexusMemoryBridge → LivingMemory (CORE_REPORT speichern)

## Geplanter Aufruf
1. Nutzereingabe aus der UI lesen.
2. Eingabe validieren (nicht leer, sinnvolle Maximallänge).
3. Bridge mit Eingabe und aktuellen Parametern aufrufen.
4. Bridge lädt relevanten Kontext.
5. Coordinator führt einen begrenzten Zyklus aus.
6. Bridge speichert den Bericht.
7. UI zeigt Ergebnis, Kandidaten und eventuelle Speicherfehler.

## Grenzen des aktuellen Prototyps
- Kandidatenbildung basiert auf expliziten Regeln und Begriffskombinationen.
- Bewertungswerte sind heuristische Scores, keine objektiven Messungen.
- Eine gemeldete nächste Generation bedeutet nicht automatisch, dass weitere Generationen bereits ausgeführt wurden.
- Die sieben Engine-Karten in der UI sind derzeit keine sieben unabhängig laufenden KI-Systeme.
- Der externe OpenAI-Dienst liefert zusätzliche Analyse; er ersetzt nicht die lokale Core-Logik.

## Testreihenfolge
### A. Build und Stabilität
- Projekt nach jeder Änderung vollständig bauen.
- App starten und leere, kurze und lange Eingaben prüfen.
- Fehlerzustände sichtbar darstellen.

### B. Memory-Verhalten
- Einen Eintrag speichern.
- App vollständig schließen und erneut öffnen.
- Prüfen, ob der Eintrag vorhanden ist.
- Core-Bericht speichern und erneut laden.

### C. Kontextnutzung
- Zwei thematisch ähnliche Erinnerungen speichern.
- Eine neue verwandte Eingabe ausführen.
- Prüfen, ob die Bridge passende Einträge auswählt.
- Eine unverbundene Eingabe ausführen und unnötige Treffer vermeiden.

### D. Ressourcenbegrenzung
- Kandidatenzahl und Rekursionstiefe begrenzen.
- Keine parallelen automatischen API-Zyklen starten.
- Vor jedem externen API-Aufruf Budget- und Laufzeitprüfung vorsehen.

## Nächster Implementierungsschritt
Die Bridge zunächst als einzelne Kotlin-Klasse integrieren und separat kompilieren. Danach MainActivity so ändern, dass sie die Bridge statt direkter Core-/Memory-Aufrufe verwendet. Erst nach erfolgreichen Tests die automatische Entwicklungsplanung ergänzen.