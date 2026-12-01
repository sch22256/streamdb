# Cloud-Vergleich (Bonus): lokal vs. MongoDB Atlas

Derselbe Code läuft gegen eine Datenbank in der Cloud. Nur die Verbindung ist eine andere.
Danach gibt es drei zusätzliche Varianten, die im Frontend und in k6 genauso funktionieren wie die lokalen:

| Variante | Store-ID | Pflicht? |
|---|---|---|
| MongoDB Atlas (embedded) | `embedded-cloud` | ja – das ist der Cloud-Vergleich |
| MongoDB Atlas (referencing) | `referenced-cloud` | kommt automatisch mit |
| PostgreSQL in der Cloud | `postgres-cloud` | optional (z. B. Neon oder Supabase) |

## 1. Atlas-Cluster anlegen (einmalig, ca. 10 Minuten)

Diese Schritte müsst ihr selbst machen (Account, Passwort):

1. Auf <https://www.mongodb.com/cloud/atlas/register> einen kostenlosen Account anlegen.
2. **Cluster erstellen:** Free-Tier (M0) wählen, Provider **AWS**, Region **Frankfurt (eu-central-1)**. Die Region möglichst nah wählen, sonst misst man vor allem die Entfernung.
3. **Datenbank-Benutzer anlegen** (Database Access): Benutzername + Passwort, Rolle „Read and write to any database".
4. **IP freigeben** (Network Access): „Add Current IP Address". Zuhause und in der Schule ist die IP verschieden, dann jeweils neu hinzufügen.
5. **Connection String holen:** Cluster → *Connect* → *Drivers* → Java. Er sieht so aus:
   `mongodb+srv://BENUTZER:<db_password>@cluster0.abcde.mongodb.net/?retryWrites=true&w=majority&appName=Cluster0`

## 2. Verbindung eintragen

```bash
cp cloud.properties.example cloud.properties
```

In `cloud.properties` den Connection String eintragen und `<db_password>` durch das echte Passwort ersetzen:

```properties
streamdb.cloud.mongo-uri=mongodb+srv://BENUTZER:PASSWORT@cluster0.abcde.mongodb.net/?retryWrites=true&w=majority&appName=Cluster0
```

`cloud.properties` steht in `.gitignore` und landet nicht im Repository. **Das Passwort niemals committen oder abgeben.**

App neu starten (`./mvnw spring-boot:run`). Im Log steht `Cloud-MongoDB konfiguriert`. Im Frontend erscheinen zwei
zusätzliche Karten „MongoDB Atlas …" mit **Latenz**-Anzeige. Beim ersten Start werden dort automatisch 1.000 Filme angelegt
(Datenbanken `streamdb_cloud_embedded` und `streamdb_cloud_referenced`).

### Optional: PostgreSQL in der Cloud

Bei einem Anbieter mit Free-Tier (z. B. Neon oder Supabase) eine Datenbank anlegen und in `cloud.properties` eintragen.
Die URL im **JDBC-Format** mit `jdbc:` am Anfang, Benutzer und Passwort extra:

```properties
streamdb.cloud.postgres-url=jdbc:postgresql://HOST/DATENBANK?sslmode=require
streamdb.cloud.postgres-user=BENUTZER
streamdb.cloud.postgres-password=PASSWORT
```

## 3. Messen

**Im Frontend:** Tab *Benchmark* → bei „Datenbanken" die lokalen **und** die Cloud-Varianten anhaken → starten.
Unter den Ergebnissen steht die Tabelle **„Cloud-Vergleich"** (lokal → Cloud, mit Faktor).

**Mit k6:**

```bash
docker compose run --rm -e STORES=postgres,embedded,referenced,embedded-cloud,referenced-cloud -e SCALES=100,1000,10000 -e VARIANTS=plain,index k6 run /scripts/benchmark.js
```

Im Ergebnis `results/k6-benchmark-latest.md` gibt es dann den Abschnitt „Cloud-Vergleich".

**Tipp für den Free-Tier:** Bis 10.000 Filme messen. Der M0-Cluster hat nur 512 MB Speicher, und „Find ohne Filter" überträgt bei
100.000 Filmen rund 100 MB pro Durchlauf übers Internet. Das dauert lange und belastet die Transfer-Grenzen des Free-Tiers.

## 4. Was man erwarten kann (für die Präsentation)

* **Latenz:** Die Karten zeigen die Round-Trip-Zeit eines leeren Kommandos. Lokal liegt sie unter 1 ms, zu Atlas in Frankfurt typischerweise im
  zweistelligen ms-Bereich. Jede Operation zahlt mindestens einen Round-Trip.
* **Viele kleine Zugriffe leiden am stärksten:** Insert im Modus `single` (1 Round-Trip pro Film), Detailseite. Bulk-Inserts
  (`insertMany` schickt viele Dokumente pro Round-Trip) und Aggregationen (laufen komplett auf dem Server) leiden weniger.
* **Große Ergebnisse:** „Find ohne Filter" wird durch die Bandbreite begrenzt, Projektionen helfen in der Cloud viel mehr als lokal.
* **Schreiben ist sicherer, aber langsamer:** Atlas ist ein Replica Set aus 3 Servern. Mit `w=majority` bestätigt Atlas
  erst, wenn die Mehrheit der Server geschrieben hat. Lokal (Standalone, `w:1`) fällt das weg.
* **Free-Tier ist geteilte Hardware:** Ausreißer sind normal. Deshalb mehrere Wiederholungen (`REPEAT`) und Min/Max anschauen.

## Technisch: wie das eingebaut ist

* [`application.properties`](../src/main/resources/application.properties) importiert optional `./cloud.properties`.
* [`StoreConfig`](../src/main/java/at/dbi/streamdb/config/StoreConfig.java) legt, wenn eine Cloud-URI gesetzt ist, einen zweiten
  `MongoClient` an und erzeugt damit **dieselben Store-Klassen** (`MongoEmbeddedStore`, `MongoReferencedStore`, `PostgresStore`) mit anderem Typ.
* Jeder Store misst per `ping()` die Round-Trip-Zeit ([`MovieStore.ping()`](../src/main/java/at/dbi/streamdb/store/MovieStore.java)).
* Ist die Cloud nicht erreichbar, startet die App trotzdem. Die Karte zeigt dann „nicht erreichbar" mit der Fehlermeldung.
