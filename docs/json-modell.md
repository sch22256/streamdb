# Datenmodelle: relational, embedded, referencing

Domäne: **Streaming-Plattform**. Ein Film hat Genres (m:n), eine Besetzung aus Schauspielern
(m:n mit Rolle und Reihenfolge) und Reviews von Usern (1:n).
Der wichtigste Use Case im Frontend ist die **Film-Detailseite**: Titel, Genres, Besetzung mit Namen, Reviews.

## 1. Relationales Referenzmodell (PostgreSQL, 6 Tabellen)

```mermaid
erDiagram
    MOVIE ||--o{ MOVIE_GENRE : hat
    GENRE ||--o{ MOVIE_GENRE : "gehört zu"
    MOVIE ||--o{ MOVIE_ACTOR : besetzt
    ACTOR ||--o{ MOVIE_ACTOR : "spielt in"
    MOVIE ||--o{ REVIEW : bekommt

    MOVIE { bigint id PK
            varchar title
            int release_year
            int duration_min
            numeric rating
            numeric price }
    GENRE { int id PK
            varchar name UK }
    ACTOR { int id PK
            varchar first_name
            varchar last_name
            int birth_year }
    MOVIE_GENRE { bigint movie_id PK,FK
                  int genre_id PK,FK }
    MOVIE_ACTOR { bigint movie_id PK,FK
                  int actor_id PK,FK
                  varchar role_name
                  int billing }
    REVIEW { bigint id PK
             bigint movie_id FK
             varchar user_name
             int stars
             text comment
             timestamptz created_at }
```

* **Zwei m:n-Beziehungen**: `movie_genre` und `movie_actor` (mit Attributen `role_name`, `billing`)
* **1:n**: `review.movie_id`
* Integrität per DDL: `NOT NULL`, `CHECK (stars BETWEEN 1 AND 5)`, `CHECK (rating BETWEEN 0 AND 10)`, FKs mit `ON DELETE CASCADE`
* DDL: [`src/main/resources/sql/schema.sql`](../src/main/resources/sql/schema.sql)

Die Detailseite braucht **4 Abfragen bzw. Joins** (movie, movie_genre⋈genre, movie_actor⋈actor, review).

## 2. MongoDB „optimiert auf Frontend" (EMBEDDED) – Pflichtteil

**Ein Film = ein Dokument.** Alles, was die Detailseite anzeigt, steckt im Dokument, inklusive des
Schauspielernamens (bewusst denormalisiert). Collection: `streamdb_embedded.movies`.

```json
{
  "_id": 12,
  "title": "The Eternal Highway",
  "releaseYear": 1987,
  "durationMin": 157,
  "rating": 7.8,
  "price": 4.99,
  "genres": ["Action", "Thriller"],
  "cast": [
    { "actorId": 3166, "name": "Henriette Weber", "role": "Kassandra Weis", "billing": 1 },
    { "actorId": 3733, "name": "Conner Weight",   "role": "Jared Pinnock",  "billing": 2 },
    { "actorId": 1986, "name": "Jacqueline Koob", "role": "Sky Kastner",    "billing": 3 }
  ],
  "reviews": [
    { "user": "friederike.lewke", "stars": 3, "comment": "Für einen Filmabend perfekt, würde ich wieder schauen.",
      "createdAt": { "$date": "2015-06-14T23:32:18.745Z" } },
    { "user": "miriam.ertl", "stars": 4, "comment": "Leider sehr vorhersehbar, unbedingt im Original schauen.",
      "createdAt": { "$date": "2019-03-13T02:35:37.098Z" } }
  ]
}
```

| Relational | Embedded | Begründung |
|---|---|---|
| `genre` + `movie_genre` | `genres: [String]` | 15 fixe Werte, ändern sich nie → String-Array reicht, Multikey-Index möglich |
| `actor` + `movie_actor` | `cast: [{actorId, name, role, billing}]` | Detailseite zeigt Namen → Name wird **mitgespeichert** (Denormalisierung). `actorId` bleibt als Referenz erhalten |
| `review` | `reviews: [ … ]` | Reviews gehören fachlich zum Film und werden immer mit ihm angezeigt. Max. ~6 pro Film → kein Problem mit 16-MB-Limit |
| `ON DELETE CASCADE` | – | nicht nötig: löscht man das Dokument, sind Cast und Reviews mit weg |

**Preis der Denormalisierung:** Ändert sich ein Schauspielername, muss **jeder Film** angepasst werden,
in dem er mitspielt (`updateMany` mit `arrayFilters`). Relational ist das ein einziges `UPDATE actor`.
→ eigene Benchmark-Operation „Update Schauspieler-Name".

Mapping-Code: [`MongoEmbeddedStore.toDocument()`](../src/main/java/at/dbi/streamdb/store/MongoEmbeddedStore.java)

## 3. MongoDB mit REFERENCING (Bonus)

Drei Collections in `streamdb_referenced`, Verweise wie Fremdschlüssel:

```json
// movies – Besetzung nur mit actorId, keine Reviews
{ "_id": 12, "title": "The Eternal Highway", "releaseYear": 1987, "durationMin": 157, "rating": 7.8, "price": 4.99,
  "genres": ["Action", "Thriller"],
  "cast": [ { "actorId": 3166, "role": "Kassandra Weis", "billing": 1 },
            { "actorId": 3733, "role": "Jared Pinnock",  "billing": 2 },
            { "actorId": 1986, "role": "Sky Kastner",    "billing": 3 } ] }

// actors
{ "_id": 3166, "firstName": "Henriette", "lastName": "Weber", "birthYear": 1962 }

// reviews – verweist per movieId auf den Film
{ "_id": { "$oid": "6b094df41544a8e44fc38fda" }, "movieId": 12, "user": "friederike.lewke", "stars": 3,
  "comment": "Für einen Filmabend perfekt, würde ich wieder schauen.", "createdAt": { "$date": "2015-06-14T23:32:18.745Z" } }
```

Die Detailseite braucht jetzt eine Aggregation mit **zwei `$lookup`** (reviews über `movieId`, actors über `cast.actorId`).
`reviews.movieId` hat in jeder Variante einen Index (wie ein FK-Index), sonst wäre `$lookup` ein Nested-Loop über alle Reviews.

## 4. Abfragen, die das Embedded-Modell „umdrehen" ($unwind, Bonus)

Das Embedded-Dokument ist auf „Film anzeigen" optimiert. Diese Abfragen fragen aber **quer** über alle Filme:

**Top-10-Schauspieler** (Wer spielt in den meisten Filmen?)

```js
db.movies.aggregate([
  { $unwind: "$cast" },                                   // 1 Dokument pro Rolle
  { $group: { _id: "$cast.actorId", name: { $first: "$cast.name" },
              movies: { $sum: 1 }, avgRating: { $avg: "$rating" } } },
  { $sort: { movies: -1, _id: 1 } },
  { $limit: 10 }
])
```
```sql
SELECT a.id, a.first_name || ' ' || a.last_name, COUNT(*) AS movies, AVG(m.rating)
FROM movie_actor ma JOIN actor a ON a.id = ma.actor_id JOIN movie m ON m.id = ma.movie_id
GROUP BY a.id, a.first_name, a.last_name ORDER BY movies DESC, a.id LIMIT 10;
```

**Ø Sterne pro Genre** – zwei Arrays werden ausgerollt (genres × reviews):

```js
db.movies.aggregate([
  { $project: { genres: 1, "reviews.stars": 1 } },
  { $unwind: "$genres" },
  { $unwind: "$reviews" },
  { $group: { _id: "$genres", reviews: { $sum: 1 }, avgStars: { $avg: "$reviews.stars" } } },
  { $sort: { _id: 1 } }
])
```
```sql
SELECT g.name, COUNT(*), AVG(r.stars)
FROM movie_genre mg JOIN genre g ON g.id = mg.genre_id JOIN review r ON r.movie_id = mg.movie_id
GROUP BY g.name ORDER BY g.name;
```

## 5. JSON-Schema (Bonus)

`$jsonSchema`-Validatoren mit `validationLevel: strict` und `validationAction: error`:

* [`embedded-movie.schema.json`](../src/main/resources/mongo/embedded-movie.schema.json): Pflichtfelder, Typen (`int`, `double`, `date`), Wertebereiche, Genre-`enum`, `uniqueItems`, verschachtelte `required` in `cast[]` und `reviews[]`, `additionalProperties: false`
* [`referenced-movie`](../src/main/resources/mongo/referenced-movie.schema.json), [`referenced-actor`](../src/main/resources/mongo/referenced-actor.schema.json), [`referenced-review`](../src/main/resources/mongo/referenced-review.schema.json)

Die Verletzungs-Tests stehen in [`SchemaTests`](../src/main/java/at/dbi/streamdb/store/SchemaTests.java) (14 Fälle), werden von
[`SchemaValidationTest`](../src/test/java/at/dbi/streamdb/SchemaValidationTest.java) (JUnit) und im Frontend (Tab „JSON-Schema") ausgeführt.
