package at.dbi.streamdb;

import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import org.bson.Document;
import org.junit.jupiter.api.Assumptions;
import org.postgresql.ds.PGSimpleDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.concurrent.TimeUnit;

/**
 * Verbindungen zu den Datenbanken aus docker-compose – aber in EIGENEN Test-Bereichen,
 * damit die Tests die Daten der laufenden App nicht anfassen:
 * PostgreSQL-Schema "streamdb_test", Mongo-Datenbanken "streamdb_test_*".
 * Laufen die Container nicht, werden die Tests übersprungen (nicht rot).
 */
final class TestDatabases {
    private TestDatabases() {
    }

    static final String PG_URL = "jdbc:postgresql://localhost:5433/streamdb";
    static final String PG_SCHEMA = "streamdb_test";
    static final String MONGO_URI = "mongodb://localhost:27017";

    static DataSource postgres() {
        try {
            DriverManager.setLoginTimeout(3);
            try (Connection c = DriverManager.getConnection(PG_URL, "streamdb", "streamdb");
                 Statement st = c.createStatement()) {
                st.execute("CREATE SCHEMA IF NOT EXISTS " + PG_SCHEMA);
            }
        } catch (Exception e) {
            Assumptions.abort("PostgreSQL nicht erreichbar (docker compose up -d?): " + e.getMessage());
        }
        PGSimpleDataSource ds = new PGSimpleDataSource();
        ds.setURL(PG_URL + "?reWriteBatchedInserts=true&currentSchema=" + PG_SCHEMA);
        ds.setUser("streamdb");
        ds.setPassword("streamdb");
        return ds;
    }

    static MongoClient mongo() {
        MongoClient client = MongoClients.create(MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(MONGO_URI))
                .applyToClusterSettings(b -> b.serverSelectionTimeout(3, TimeUnit.SECONDS))
                .build());
        try {
            client.getDatabase("admin").runCommand(new Document("ping", 1));
        } catch (Exception e) {
            client.close();
            Assumptions.abort("MongoDB nicht erreichbar (docker compose up -d?): " + e.getMessage());
        }
        return client;
    }
}
