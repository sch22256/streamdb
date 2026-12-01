# Vorschlag Bonuspunkte – Projekt „StreamDB: PostgreSQL vs. MongoDB"

**Team:** _Name 1_, _Name 2_
**Projekt:** Streaming-Plattform (Filme, Genres, Schauspieler, Reviews) in Java 21 / Spring Boot,
PostgreSQL 17 und MongoDB 8 in Docker, Benchmarks mit k6.

## Pflichtteil (max. 6 Punkte)

| Schritt | Umsetzung |
|---|---|
| 1 – relationales Projekt mit skalierbarem Seed | 6 Tabellen mit 2 m:n-Beziehungen (`movie_genre`, `movie_actor` mit Attributen) und 1:n (`review`). Deterministischer Generator, skalierbar von 10 bis 1.000.000 Filmen (gleicher Seed = gleiche Daten in allen DBs) |
| 2 – Mongo-Variante „optimiert auf Frontend" | Embedded-Modell: ein Dokument pro Film mit Genres, Besetzung (inkl. Name) und Reviews. Offizieller MongoDB Java Driver, ohne Spring Data |
| 3 – CRUD-Tests mit Laufzeiten | Writes in 100 / 1.000 / 100.000 · 4 Finds (ohne Filter, Filter, + Projektion, + Sortierung) · Update mit/ohne Filter · Delete mit Filter. Alles relational und in Mongo, hintereinander in einem Programm |

## Bonus-Vorschläge

| # | Erweiterung | laut Angabe | Umsetzung |
|---|---|---:|---|
| 1 | **Tests mit k6** statt Unit-Tests | Extrapunkte | `k6/benchmark.js` (Messsuite, schreibt Markdown/JSON-Report) und `k6/load.js` (Lasttest mit 10 parallelen Usern pro DB) |
| 2 | **Aggregation mit `$unwind`** + Vergleich mit SQL | 0,5 | „Top-Schauspieler" (`$unwind cast`) und „Ø Sterne pro Genre" (2× `$unwind`) gegen `GROUP BY` mit Joins |
| 3 | **Referencing-Modell** + erneuter Vergleich aller Laufzeiten | 1,0 | Dritte Variante mit `movies`, `actors`, `reviews` und `$lookup`. Alle Operationen laufen auf allen drei Modellen |
| 4 | **JSON-Schema**, Laufzeitvergleich, Verletzungs-Tests | 0,75 | `$jsonSchema` für alle Collections. Insert-Laufzeiten mit/ohne Validator. 14 Testfälle (12 Verletzungen) in JUnit und im Frontend |
| 5 | **Frontend** (CRUD + Tests) | 1,5 | Web-Frontend: Daten aller 3 DBs anzeigen, Insert/Read/Update/Delete per Button mit Laufzeit, Benchmark konfigurieren und starten (DBs, Skalierung, mit/ohne Index, mit/ohne Schema), Ergebnisse als Diagramm und Tabelle |
| 6 | **Index-Vergleich** | 1,0 | Variante „index": Compound-/Multikey-Indizes in Mongo bzw. B-Tree-Indizes in PostgreSQL. Alle Laufzeiten mit und ohne Index |
| 7 | **Cloud-Vergleich** | 0,5 | Dieselben Stores gegen MongoDB Atlas (optional Cloud-PostgreSQL). Latenz-Messung pro DB, Vergleich lokal ↔ Cloud im Frontend und in k6 |
| | **Summe beantragt** | **5,25 + k6** | |

## „Irgendwas Cooles" – zur Verhandlung

| Idee | Was es zeigt |
|---|---|
| **Explain-Ansicht** für alle 3 DBs nebeneinander (`EXPLAIN ANALYZE` bzw. `explain("executionStats")`) | *Warum* ein Index wirkt: `COLLSCAN` → `IXSCAN`, `Seq Scan` → `Index Scan`, geprüfte Dokumente vs. Treffer |
| **Denormalisierungs-Kosten**: Update „Schauspieler umbenennen" | Embedded muss jeden Film ändern (`arrayFilters`), relational und referenced nur 1 Datensatz |
| **Konsistenz-Tests**: alle 3 Implementierungen liefern nachweislich dieselben Ergebnisse | Faire Messung: Laufzeiten sind nur vergleichbar, wenn die Ergebnisse gleich sind |
| **Bulk vs. Single-Insert** umschaltbar | JDBC-Batch/`insertMany` vs. Commit/`insertOne` pro Film |
