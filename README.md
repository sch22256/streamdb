# StreamDB – PostgreSQL vs. MongoDB (embedded & referencing)

Vergleich einer relationalen Datenbank mit zwei MongoDB-Modellen anhand einer **Streaming-Plattform**
(Filme, Genres, Schauspieler, Reviews). Ein Programm kann in alle drei Varianten schreiben,
dieselben CRUD-Operationen ausführen und die Laufzeiten vergleichen – per **k6**, per **Web-Frontend** oder per **JUnit**.

| Variante | Speicherung | Detailseite eines Films |
|---|---|---|
| **PostgreSQL** (Referenz) | 6 Tabellen, 2× m:n, 1× 1:n | 4 Abfragen / Joins |
| **MongoDB embedded** („optimiert auf Frontend") | 1 Dokument pro Film | 1 Zugriff |
| **MongoDB referencing** (Bonus) | `movies` + `actors` + `reviews` | Aggregation mit 2× `$lookup` |

Optional laufen dieselben drei Varianten zusätzlich in der **Cloud** (MongoDB Atlas, optional PostgreSQL), um lokal mit Cloud zu vergleichen.

Modelle im Detail: **[docs/json-modell.md](docs/json-modell.md)** · Cloud einrichten: **[docs/cloud.md](docs/cloud.md)** · Bonus-Vorschlag für die Lehrkraft: **[docs/bonus-vorschlag.md](docs/bonus-vorschlag.md)**

## Schnellstart

Voraussetzungen: Docker Desktop und ein JDK ab 21. Maven ist über den Wrapper dabei, k6 läuft als Container.

```bash
docker compose up -d
```

```bash
./mvnw spring-boot:run
```

Danach <http://localhost:8080> öffnen. Beim ersten Start werden in jede DB 1.000 Filme geschrieben.

**Benchmark mit k6** (App muss laufen):

```bash
docker compose run --rm k6 run /scripts/benchmark.js
```

Kleiner/schneller Lauf, z. B. für die Präsentation:

```bash
docker compose run --rm -e SCALES=100,1000 -e VARIANTS=plain,index -e REPEAT=3 k6 run /scripts/benchmark.js
```

Lasttest (10 parallele User pro DB, Mix aus Detailseite / Liste / Insert):

```bash
docker compose run --rm k6 run /scripts/load.js
```

**Cloud-Vergleich** (nach Einrichtung laut [docs/cloud.md](docs/cloud.md)):

```bash
docker compose run --rm -e STORES=postgres,embedded,referenced,embedded-cloud,referenced-cloud -e SCALES=100,1000,10000 k6 run /scripts/benchmark.js
```

**JUnit-Tests** (brauchen die Docker-DBs, verwenden aber eigene Test-Schemas/-Datenbanken):

```bash
./mvnw test
```

## Was wo umgesetzt ist

| Anforderung | Umsetzung |
|---|---|
| Rel. Projekt, ≥ 3 Tabellen, m:n | [`sql/schema.sql`](src/main/resources/sql/schema.sql): `movie`, `genre`, `actor`, `movie_genre` (m:n), `movie_actor` (m:n mit Rolle), `review` (1:n) |
| Skalierbarer Seed 10 – 100.000 | [`DataGenerator`](src/main/java/at/dbi/streamdb/seed/DataGenerator.java): Film *i* = `Random(seed, i)` → beliebig skalierbar, in allen DBs identisch |
| JSON-Modell embedded (1 P.) | [`MongoEmbeddedStore`](src/main/java/at/dbi/streamdb/store/MongoEmbeddedStore.java), Beschreibung in [docs/json-modell.md](docs/json-modell.md) |
| Lauffähige Implementierung (1 P.) | Gemeinsames Interface [`MovieStore`](src/main/java/at/dbi/streamdb/store/MovieStore.java) mit 3 Implementierungen |
| Writes 100 / 1.000 / 100.000 | `POST /api/bench/write` – Bulk (JDBC-Batch bzw. `insertMany`) oder Single (Commit bzw. `insertOne` pro Film) |
| 4 Finds | ohne Filter · Filter (Sci-Fi ab 2000) · + Projektion (Titel, Jahr, Rating) · + Sortierung (Rating ↓) |
| Update mit / ohne Filter | Preis −10 % für Filme vor 1970 · Preis +5 % für alle |
| Delete mit Filter | Filme mit Rating < 3.0 (relational per `ON DELETE CASCADE`) |
| **Bonus k6** | [`k6/benchmark.js`](k6/benchmark.js), [`k6/load.js`](k6/load.js) |
| **Bonus `$unwind`** | Top-Schauspieler (`$unwind cast`), Ø Sterne pro Genre (2× `$unwind`) vs. SQL `GROUP BY` |
| **Bonus Referencing** | [`MongoReferencedStore`](src/main/java/at/dbi/streamdb/store/MongoReferencedStore.java) – alle Operationen, alle Laufzeiten |
| **Bonus JSON-Schema** | [`src/main/resources/mongo/*.schema.json`](src/main/resources/mongo), Variante `schema`, [`SchemaValidationTest`](src/test/java/at/dbi/streamdb/SchemaValidationTest.java) |
| **Bonus Index** | Variante `index` (Indizes in [`PostgresStore.INDEXES`](src/main/java/at/dbi/streamdb/store/PostgresStore.java) bzw. [`MongoSupport.MOVIE_INDEXES`](src/main/java/at/dbi/streamdb/store/MongoSupport.java)) + Explain-Ansicht |
| **Bonus Cloud** | [docs/cloud.md](docs/cloud.md): dieselben Stores gegen MongoDB Atlas (optional Cloud-PostgreSQL), Latenz-Messung, Tabelle „Cloud-Vergleich" in Frontend und k6 |
| **Bonus Frontend** | [`static/`](src/main/resources/static): CRUD auf allen DBs, Benchmark-Steuerung, Diagramme, Explain, Schema-Tests |

## Aufbau

```
k6/                      benchmark.js (Messsuite), load.js (Lasttest)
docs/                    Datenmodell, Bonus-Vorschlag
results/                 Ergebnisse der Läufe (k6 + Frontend), als Markdown/JSON/CSV
src/main/java/at/dbi/streamdb/
  model/                 Movie, CastMember, Review, Actor, Ergebnis-Typen
  seed/DataGenerator     deterministischer, skalierbarer Seed
  store/MovieStore       gemeinsames Interface
  store/PostgresStore    JDBC, 6 Tabellen
  store/MongoEmbedded…   1 Dokument pro Film
  store/MongoReferenced… movies/actors/reviews + $lookup
  store/SchemaTests      Testfälle, die das JSON-Schema verletzen
  bench/BenchmarkService Messung (Einzelschritte für k6, Suite-Jobs fürs Frontend)
  web/                   REST-API
src/main/resources/
  sql/schema.sql         DDL
  mongo/*.schema.json    $jsonSchema-Validatoren
  static/                Frontend (HTML/CSS/JS, Chart.js)
src/test/java/           JUnit: Generator, Konsistenz aller 3 Stores, Schema-Verletzungen
```

## Wie gemessen wird

* **Gleiche Daten:** Der Generator erzeugt Film *i* immer gleich. Jede DB bekommt dieselben Filme.
* **Gleiche Ergebnisse:** [`StoreConsistencyTest`](src/test/java/at/dbi/streamdb/StoreConsistencyTest.java) prüft, dass alle drei Implementierungen dieselben Filme, Projektionen, Sortierungen, Aggregationen und Update-/Delete-Zahlen liefern.
* **Gemessen wird serverseitig** mit `System.nanoTime()` um den DB-Zugriff inkl. Mapping auf Java-Objekte. Nicht gemessen: Datengenerierung, HTTP, JSON-Serialisierung, `setup`, `ANALYZE`.
* **Ablauf je Variante × Skalierung × DB:** Struktur neu anlegen → N Filme schreiben → jede Operation `REPEAT`-mal (Delete 1×). Davor ein Warm-up (JIT, Caches).
* **Fairness:** beide DBs in Docker mit je ~1 GB Cache (`shared_buffers`, `wiredTigerCacheSizeGB`), jeweils mit Standard-Einstellungen.
  **Achtung beim Schreiben:** PostgreSQL wartet beim Commit auf den WAL-Flush (`synchronous_commit=on`).
  Ein Standalone-MongoDB bestätigt mit Write Concern `w:1` **ohne** auf das Journal zu warten (Flush alle 100 ms).
  Das bevorzugt Mongo vor allem bei Single-Inserts. Für einen Vergleich mit gleicher Durability:
  `streamdb.mongo.uri=mongodb://localhost:27017/?journal=true` in `application.properties`.
* **Varianten:** `plain` (nur PK + FK-Index `review.movie_id` bzw. `reviews.movieId`), `index` (zusätzliche Indizes auf `release_year`, `rating`, Genre und Schauspieler), `schema` (Mongo mit `$jsonSchema`-Validator; relational ist das Schema immer aktiv).

| Variante `index` | PostgreSQL | MongoDB |
|---|---|---|
| Filter Genre + Jahr | `movie_genre(genre_id, movie_id)`, `movie(release_year)` | `{genres: 1, releaseYear: 1}` (Multikey) |
| Update vor 1970 | `movie(release_year)` | `{releaseYear: 1}` |
| Delete Rating < 3 | `movie(rating)` | `{rating: 1}` |
| Schauspieler umbenennen | `movie_actor(actor_id)` | `{"cast.actorId": 1}` (Multikey) |

## Ergebnisse

Vollständiger k6-Lauf (bulk, 5 Wiederholungen, Varianten `plain`, `index`, `schema`, Skalierungen 100 / 1.000 / 100.000, Dauer ca. 5 min)
auf einem Mac (Apple Silicon, 8 Kerne, Docker-VM mit 4 GB):
**[results/k6-benchmark-2026-11-27T09-35-31.md](results/k6-benchmark-2026-11-27T09-35-31.md)** (alle Tabellen) · JSON daneben.
Ein zweiter, unabhängiger Lauf ([…T09-47-00.md](results/k6-benchmark-2026-11-27T09-47-00.md)) liefert dieselben Größenordnungen
(z. B. Insert 100.000: 5 913 / 3 103 / 3 997 ms statt 5 849 / 3 135 / 3 901 ms). Die Messung ist also reproduzierbar.
Bei 100 und 1.000 Filmen liegen fast alle Werte unter 10 ms und sind stark vom Overhead geprägt.
Aussagekräftig ist vor allem die Skalierung **100.000**.

### 100.000 Filme, ohne Zusatz-Index (Mittelwert in ms)

| Operation | PostgreSQL | Mongo embedded | Mongo referencing |
|---|---:|---:|---:|
| Insert bulk (100.000 Filme ≙ 1,1 Mio. Zeilen) | 5 849 | **3 135** | 3 901 |
| Find ohne Filter (vollständige Filme) | **736** | 1 057 | 3 106 |
| Find mit Filter (4 614 Treffer, vollständig) | 98.7 | **79.9** | 166.0 |
| Find + Projektion | **13.9** | 38.4 | 37.4 |
| Find + Projektion + Sortierung | **14.8** | 42.4 | 40.7 |
| `$unwind` Top-Schauspieler | **59.1** | 188.0 | 181.7 |
| 2× `$unwind` Ø Sterne pro Genre | **41.2** | 193.1 | 2 414 |
| Update mit Filter (26 295 Filme) | **60.9** | 214.0 | 177.5 |
| Update ohne Filter (100 000 Filme) | **212.4** | 720.1 | 542.4 |
| Update Schauspieler-Name | **0.79** (1 Zeile) | 78.7 (111 Dokumente!) | 0.94 (1 Dokument) |
| Delete mit Filter (4 515 Filme) | 55.2 | **37.9** | 100.4 |

### Index-Vergleich bei 100.000 Filmen (ohne → mit Index, ms)

| Operation | PostgreSQL | Mongo embedded | Mongo referencing |
|---|---:|---:|---:|
| Find mit Filter | 98.7 → 75.3 | 79.9 → **52.3** | 166.0 → 150.2 |
| Find + Projektion | 13.9 → **7.5** | 38.4 → 10.4 | 37.4 → 9.6 |
| Find + Projektion + Sortierung | 14.8 → **9.4** | 42.4 → 15.4 | 40.7 → 14.2 |
| Update Schauspieler-Name | 0.79 → 0.77 | 78.7 → **1.95** | 0.94 → 1.04 |
| Insert bulk | 5 849 → 6 569 (+12 %) | 3 135 → 4 140 (+32 %) | 3 901 → 4 833 (+24 %) |
| Update ohne Filter | 212 → **401** (+89 %) | 720 → 718 | 542 → 556 |
| Delete mit Filter | 55 → 86 | 38 → 82 | 100 → 158 |

### JSON-Schema bei 100.000 Filmen (ohne → mit Validator, ms)

| Operation | Mongo embedded | Mongo referencing |
|---|---:|---:|
| Insert bulk | 3 135 → 3 862 (+23 %) | 3 901 → 4 495 (+15 %) |
| Update mit Filter | 214 → 391 (+83 %) | 178 → 281 (+58 %) |
| Update ohne Filter | 720 → 1 346 (+87 %) | 542 → 966 (+78 %) |
| Find ohne Filter | 1 057 → 1 064 (±0) | 3 106 → 3 098 (±0) |

### Erkenntnisse (für das Prüfungsgespräch)

1. **Embedded gewinnt dort, wo das Modell zum Use Case passt.** Insert (1 Dokument statt 11 Zeilen in 4 Tabellen inkl. FK-Prüfung),
   Find mit Filter auf vollständige Filme (keine Joins) und Delete (kein Cascade nötig).
2. **Find ohne Filter: PostgreSQL ist schneller als embedded.** Das liegt nicht am Server: `explain()` zeigt nur **29 ms** für den Collection-Scan.
   Die übrige Zeit geht für die Übertragung von ~93 MB BSON und das Dekodieren in `Document`-Maps und Java-Records drauf. JDBC liest dagegen flache, schmale Zeilen.
3. **Projektionen und Aggregationen sind die Stärke von SQL.** PostgreSQL liest nur die benötigten Spalten bzw. schmale Join-Tabellen.
   Mongo muss das ganze Dokument (inkl. Reviews) anfassen und erzeugt beim `$unwind` pro Rolle ein Zwischendokument (Faktor 3–5).
4. **Referencing kostet genau dort, wo wieder „gejoint" werden muss:** Find ohne Filter 3× langsamer als embedded.
   „Ø Sterne pro Genre" braucht 100.000 `$lookup`s: **59× langsamer** als SQL. Dafür ist das Umbenennen eines Schauspielers wieder ein einziger Schreibzugriff.
5. **Preis der Denormalisierung:** Schauspieler umbenennen ist embedded **100× langsamer** (111 Dokumente, Collection-Scan).
   Mit Multikey-Index auf `cast.actorId` sind es nur noch 2 ms, aber immer noch 111 Schreibzugriffe statt 1.
6. **Indizes beschleunigen selektive Reads** (Projektion in Mongo bis 3,9×) und **verlangsamen Writes** (Insert +12–32 %).
   PostgreSQL-Updates werden mit Index sogar ~2× langsamer, obwohl `price` nicht indiziert ist. Grund: MVCC schreibt eine neue Zeilenversion.
   Ohne Platz auf der Seite ist kein HOT-Update möglich (laut `pg_stat_user_tables` waren nur 19 % HOT), also muss jede neue Version in **alle** Indizes.
   MongoDB/WiredTiger aktualisiert nur Indizes, deren Schlüssel sich ändern, deshalb ändert sich dort nichts.
   Deletes werden in beiden Systemen mit Index langsamer (mehr Index-Einträge zu entfernen, Mongo-Multikey-Indizes haben pro Film bis zu 11 Einträge).
7. **JSON-Schema** kostet beim Insert 15–23 %. Bei Updates sind es 58–87 %, weil nach jedem Update das *ganze* Dokument neu validiert wird. Reads sind unbeeinflusst.
8. **Cloud:** Ergebnisse nach Einrichtung von Atlas ergänzen (siehe [docs/cloud.md](docs/cloud.md), Abschnitt „Was man erwarten kann").
9. **Fairness-Hinweis:** Mongo (Standalone, `w:1`) bestätigt Writes vor dem Journal-Flush, PostgreSQL erst nach dem WAL-Flush (siehe oben).
