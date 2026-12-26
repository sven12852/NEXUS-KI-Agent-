# NEXUS CORE 2.4 – technische Spezifikation

Status: Entwurf auf Basis der Prüfung von CORE 2.3  
Geltungsbereich: Android/Kotlin-Prototyp, lokale Datenhaltung mit SharedPreferences  
Grundsatz: Bestehende Daten und Sicherheitsgrenzen bleiben erhalten. Diese Spezifikation ändert noch keinen Kotlin-Code.

## 1. Ziele und Nicht-Ziele

CORE 2.4 verbessert die Nachvollziehbarkeit von Hypothesen, Rekursion und Evidenz. Es soll keine wissenschaftliche Validierung vortäuschen und keine autonome Code- oder Regel-Ausführung ermöglichen.

Nicht-Ziele:
- kein beliebiges Selbstmodifizieren des Programmcodes;
- keine automatische Ausführung gespeicherter Regelvorschläge;
- keine Gleichsetzung von Wiederholung, Score oder KI-Ausgabe mit Wahrheit;
- keine Löschung oder automatische Verschmelzung ähnlicher Hypothesen.

## 2. Hypothesen-Deduplizierung 2.0

### Bestand in CORE 2.3
- Exakte normalisierte Aussagen erhalten eine stabile UUID-basierte Hypothesen-ID.
- Beim erneuten Speichern derselben ID wird der Wiederholungszähler erhöht.
- Kandidaten im lokalen CORE werden zusätzlich anhand des normalisierten Relationstripletts (links, Relation, rechts) innerhalb eines Laufs dedupliziert.
- Thematische Speicherbeziehungen werden nach Endpunkten und Beziehungstyp dedupliziert.

### Erweiterung
1. Exakte Duplikate bleiben über die bestehende stabile ID erkennbar.
2. Eine zweite, konservative Ähnlichkeitsprüfung markiert mögliche semantische Duplikate.
3. Ähnlichkeit führt ausschließlich zu einem Hinweisstatus, niemals zu automatischer Löschung, Zusammenführung oder Überschreibung.
4. Unterschiedliche Elternlinien, Quellen, Versionen und Zeitstempel bleiben nachvollziehbar.
5. Die Ähnlichkeitsprüfung muss ihre Vergleichsmerkmale und ihren Schwellenwert offenlegen.

### Akzeptanztests
- identischer Text mit anderer Groß-/Kleinschreibung wird als exaktes Duplikat erkannt;
- identische Relationstripletts werden innerhalb eines CORE-Laufs nur einmal aufgenommen;
- ähnlich formulierte, aber nicht identische Aussagen werden als mögliche Duplikate markiert und bleiben getrennt gespeichert;
- gegensätzliche Aussagen werden niemals allein wegen hoher Textähnlichkeit verschmolzen;
- Eltern-IDs und Quellinformationen bleiben nach dem Speichern erhalten.

## 3. Kontrollierte Rekursion

### Bestand in CORE 2.3
- Standard- und Maximalwert sind derzeit drei Generationen (`maxDepth = 3`).
- Die angeforderte Tiefe wird auf diesen Maximalwert begrenzt.
- Folgegenerationen entstehen aus akzeptierten Elternkandidaten der vorherigen Generation.
- Kandidatenbudget und Akzeptanzgrenzen begrenzen die Berechnung zusätzlich.

### Erweiterung
1. Drei Generationen bleiben in CORE 2.4 der Standard und zunächst auch die getestete Obergrenze.
2. Tiefenlimit, Kandidatenbudget und Abbruchgrund werden zentral als explizite Laufparameter geführt.
3. Jeder Folge-Kandidat muss eine gültige Elternreferenz besitzen; Waisen-Kandidaten werden abgewiesen oder als Startkandidaten gekennzeichnet.
4. Abbruchgründe (Tiefenlimit, Kandidatenbudget, keine geeigneten Eltern, Zeit-/Ressourcenlimit) werden im Bericht getrennt ausgewiesen.
5. Eine spätere Erhöhung der Obergrenze ist eine separate, durch Tests zu begründende Änderung – keine automatische Freigabe in CORE 2.4.

### Akzeptanztests
- angeforderte Tiefe 1, 2 und 3 erzeugt höchstens die angeforderte Zahl an Generationen;
- eine Anforderung oberhalb der Obergrenze wird sicher begrenzt und im Bericht ausgewiesen;
- jeder Kandidat ab Generation 2 verweist auf einen existierenden Elternkandidaten aus der Vorstufe;
- Kandidaten- und Zeitbudgets werden auch bei ungünstigen Eingaben eingehalten;
- der Bericht behauptet nicht, dass erreichte Tiefe einen Erkenntnis- oder Wahrheitsfortschritt beweist.

## 4. Evidenz- und Quellenmodell

### Bestand in CORE 2.3
- Kandidaten werden heuristisch bewertet; Textstellen können als Evidenzhinweis dienen.
- Experimentprotokolle sind manuell erfassbare Datensätze.
- Quelltypen wie OPENAI_API, USER_NOTE, EXTERNAL_OBSERVATION und EXPERIMENT_RESULT werden als Quellenkategorien behandelt. Diese Kategorien beweisen für sich allein keine tatsächliche Unabhängigkeit.

### Erweiterung
Jede Evidenzangabe soll mindestens unterscheiden:
- zugehörige Hypothesen-ID;
- Evidenztyp (Beobachtung, Messung, Dokument, manuelle Einschätzung, KI-Ausgabe);
- Quelle/Referenz und Erhebungsmethode;
- Erhebungszeitpunkt;
- beobachteter Wert bzw. Befund;
- Einschränkungen und mögliche Interessenkonflikte;
- Prüfstatus und Prüfer-/Prüfvermerk.

Quellenunabhängigkeit darf nicht allein aus einem Quellenlabel abgeleitet werden. Bis eine nachvollziehbare Prüfung dokumentiert ist, lautet der Status sinngemäß „Unabhängigkeit ungeprüft“.

### Statusregeln
- UNGEPRÜFT: keine ausreichende Prüfung dokumentiert;
- UNENTSCHIEDEN: Daten liegen vor, reichen aber nicht für eine belastbare Bewertung;
- VORLÄUFIG_GESTÜTZT: dokumentierte Daten sprechen dafür, aber die Prüfung ist begrenzt;
- WIDERLEGT: dokumentierte Daten widersprechen der Hypothese unter den angegebenen Bedingungen.

Ein Statuswechsel benötigt einen gespeicherten Prüfvermerk und eine Referenz auf die zugrunde liegenden Evidenzdatensätze. Wiederholung, CORE-Score und KI-Text dürfen allein keinen Status auf „gestützt“ oder „widerlegt“ setzen.

### Akzeptanztests
- wiederholte identische KI-Berichte zählen nicht als unabhängige Bestätigung;
- zwei Datensätze mit gleichem Ursprung werden nicht automatisch als unabhängige Quellen gezählt;
- eine manuelle Einschätzung bleibt als solche gekennzeichnet;
- ohne dokumentierte Evidenz bleibt eine Hypothese UNGEPRÜFT;
- jede Statusänderung ist mit Zeitpunkt, Begründung und Evidenzreferenz nachvollziehbar.

## 5. Migration und Kompatibilität

- Bestehende SharedPreferences-Schlüssel und JSON-Felder bleiben lesbar.
- Neue Felder erhalten sichere Standardwerte beim Laden älterer Datensätze.
- Keine destruktive Migration und kein pauschales Löschen bestehender Einträge.
- Vor einer Änderung an Speicherformaten sind Lade-/Speichertests mit Legacy-Daten erforderlich.
- Vorhandene IDs, Elternbeziehungen und Experimentprotokolle bleiben erhalten.

## 6. Sicherheits- und Qualitätsgrenzen

- Regel-Sandbox bleibt ein reiner Vorschlagsmodus; keine Ausführung von natürlichem Text oder beliebigem Kotlin-Code.
- Keine Änderung an Betriebssystemrechten, Netzwerkberechtigungen oder Sicherheitskontrollen durch Hypothesen.
- Jede Erweiterung erhält nachvollziehbare Tests und einen klaren Rückfallweg.
- Scores werden als heuristische Priorisierung, nicht als Wahrscheinlichkeit oder Wahrheitsmaß bezeichnet.

## 7. Umsetzungsreihenfolge

1. Regressionstests und Legacy-Daten-Kompatibilität absichern.
2. Hypothesen-Deduplizierung 2.0 implementieren und testen.
3. Rekursionsparameter und Abbruchdiagnostik zentralisieren; Obergrenze zunächst bei 3 belassen.
4. Evidenz-/Quellenmodell ergänzen und alte Datensätze als ungeprüft migrieren.
5. UI und Diagnosebericht so anpassen, dass Status und Grenzen klar sichtbar sind.

Freigabekriterium: CORE 2.4 gilt erst dann als umgesetzt, wenn die Tests bestanden und die Änderungen im Android-Projekt erfolgreich gebaut und auf dem Gerät geprüft wurden. Ein GitHub-Commit allein ist kein Build- oder Gerätetest.
