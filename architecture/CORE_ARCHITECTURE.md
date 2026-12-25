# NEXUS CORE – Architekturgrundlage

**Projekt:** NEXUS Infinity  
**Architekturstand:** CORE 1.0 – Entwurf  
**Status:** Entwicklungsdokumentation

## Ziel

Das NEXUS CORE koordiniert begrenzte Entwicklungszyklen. Es verwaltet Eingaben, Kontext aus Living Memory, Kandidaten, Bewertungen und die Entscheidung über den nächsten Verarbeitungsschritt.

NEXUS ist derzeit ein experimenteller symbolischer Prototyp. Die hier beschriebene Architektur ist ein Entwicklungsplan und kein Nachweis für Bewusstsein oder autonome allgemeine Intelligenz.

## Zustandsmodell

\[
N_t = (X_t, P_t, G_t, M_t, \\Theta_t)
\]

- **X:** bereits erzeugte Strukturen und Kandidaten
- **P:** noch nicht untersuchte Möglichkeiten
- **G:** deklarative Erzeugungsregeln
- **M:** gespeicherte Erfahrungen und Beziehungen
- **Θ:** Schwellenwerte, Ressourcenlimits und Kontrollparameter

## Entscheidungszyklus

1. **INPUT:** Eingabe validieren und normalisieren.
2. **MEMORY:** relevante frühere Einträge aus Living Memory abrufen.
3. **POTENTIAL:** begrenzte Kandidatenmenge erzeugen.
4. **EMERGENCE:** Kandidaten zu neuen Beziehungen und Strukturen kombinieren.
5. **REALITY:** Kohärenz, Nutzen, Robustheit und Belege prüfen.
6. **META:** Ablauf und Ergebnisse bewerten.
7. **MEMORY:** Bericht, Herkunft und Unsicherheiten speichern.

## Kandidatenbewertung

Der erste heuristische Entwurf verwendet:

\[
J(c)=0.30N+0.30K+0.25U+0.15R
\]

- **N:** Neuartigkeit
- **K:** Kohärenz
- **U:** Nutzen
- **R:** Robustheit

Die Werte sind zunächst regelbasierte Schätzungen und keine empirisch validierten Messgrößen.

## Kontroll- und Sicherheitsgrenzen

- Maximale Kandidatenzahl pro Zyklus.
- Begrenzte Rekursionstiefe und Laufzeit.
- API-Aufrufe nur bei verfügbarem Budget.
- Keine automatische Ausführung generierten Codes.
- Keine Änderung von Sicherheitsregeln oder Systemberechtigungen.
- Regeländerungen werden als Vorschläge gespeichert und benötigen menschliche Freigabe.
- Ergebnisse müssen Herkunft, Bewertungsgrundlage und Unsicherheiten dokumentieren.

## Implementierungsstand

### Bereits vorhanden
- Android-App mit lokalem Living Memory 0.7.
- Persistente Speicherung über SharedPreferences.
- Cloudflare-Worker als serverseitige OpenAI-API-Brücke.
- Separater Kotlin-Baustein NexusCoreCoordinator.
- Erste NexusMemoryBridge-Schnittstelle.

### Noch zu integrieren oder zu validieren
- Tatsächliche Verbindung der Memory Bridge mit der bestehenden App-Oberfläche.
- Tests für Abruf, Speicherung, Duplikate und fehlerhafte Eingaben.
- Echte rekursive Kandidatenexpansion statt einfacher Begriffskombinationen.
- Nachvollziehbare Konfliktprüfung.
- Begrenzte, sequenzielle Entwicklungszyklen mit Kostenkontrolle.

## Leitprinzip

NEXUS soll neue Möglichkeiten erzeugen und prüfen können, ohne Hypothesen mit Tatsachen zu verwechseln oder seine Sicherheitsgrenzen selbst zu verändern.
