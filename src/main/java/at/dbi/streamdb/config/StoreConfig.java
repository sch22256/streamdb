package at.dbi.streamdb.config;

import at.dbi.streamdb.bench.BenchmarkService;
import at.dbi.streamdb.seed.DataGenerator;
import at.dbi.streamdb.store.MongoEmbeddedStore;
import at.dbi.streamdb.store.MongoReferencedStore;
import at.dbi.streamdb.store.MovieStore;
import at.dbi.streamdb.store.PostgresStore;
import at.dbi.streamdb.store.SchemaTests;
import at.dbi.streamdb.store.StoreType;
import at.dbi.streamdb.store.Stores;
import at.dbi.streamdb.store.Variant;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.util.concurrent.TimeUnit;

@Configuration
public class StoreConfig {

    private static final Logger log = LoggerFactory.getLogger(StoreConfig.class);

    /** Datenbanknamen in der Cloud (eigene Namen, damit man die Cloud auch lokal simulieren kann). */
    public static final String CLOUD_DB_EMBEDDED = "streamdb_cloud_embedded";
    public static final String CLOUD_DB_REFERENCED = "streamdb_cloud_referenced";

    @Bean(destroyMethod = "close")
    public MongoClient mongoClient(@Value("${streamdb.mongo.uri}") String uri) {
        return MongoClients.create(uri);
    }

    @Bean
    public DataGenerator dataGenerator(@Value("${streamdb.seed:42}") long seed) {
        return new DataGenerator(seed);
    }

    /**
     * Die lokalen Stores (immer) plus die Cloud-Stores, falls in cloud.properties eine Verbindung steht.
     * Für die Cloud wird derselbe Code verwendet – nur mit anderer Verbindung.
     */
    @Bean
    public Stores stores(DataSource dataSource, MongoClient mongoClient,
                         @Value("${streamdb.cloud.mongo-uri:}") String cloudMongoUri,
                         @Value("${streamdb.cloud.postgres-url:}") String cloudPgUrl,
                         @Value("${streamdb.cloud.postgres-user:}") String cloudPgUser,
                         @Value("${streamdb.cloud.postgres-password:}") String cloudPgPassword) {
        Stores stores = new Stores(
                new PostgresStore(dataSource),
                new MongoEmbeddedStore(mongoClient),
                new MongoReferencedStore(mongoClient));

        if (!cloudMongoUri.isBlank()) {
            MongoClient cloud = MongoClients.create(MongoClientSettings.builder()
                    .applyConnectionString(new ConnectionString(cloudMongoUri))
                    .applicationName("streamdb")
                    .applyToClusterSettings(b -> b.serverSelectionTimeout(15, TimeUnit.SECONDS))
                    .build());
            stores.closeOnShutdown(cloud);
            stores.add(new MongoEmbeddedStore(cloud, CLOUD_DB_EMBEDDED, StoreType.EMBEDDED_CLOUD));
            stores.add(new MongoReferencedStore(cloud, CLOUD_DB_REFERENCED, StoreType.REFERENCED_CLOUD));
            log.info("Cloud-MongoDB konfiguriert: {}", new ConnectionString(cloudMongoUri).getHosts());
        }
        if (!cloudPgUrl.isBlank()) {
            HikariDataSource ds = new HikariDataSource();
            // Multi-Row-INSERTs auch in der Cloud, sonst wäre der Bulk-Vergleich unfair
            ds.setJdbcUrl(cloudPgUrl.contains("reWriteBatchedInserts") ? cloudPgUrl
                    : cloudPgUrl + (cloudPgUrl.contains("?") ? "&" : "?") + "reWriteBatchedInserts=true");
            ds.setUsername(cloudPgUser);
            ds.setPassword(cloudPgPassword);
            ds.setMaximumPoolSize(5);
            ds.setPoolName("cloud-postgres");
            stores.closeOnShutdown(ds);
            stores.add(new PostgresStore(ds, StoreType.POSTGRES_CLOUD));
            log.info("Cloud-PostgreSQL konfiguriert");
        }
        return stores;
    }

    @Bean
    public SchemaTests schemaTests(MongoClient mongoClient, DataGenerator generator) {
        return new SchemaTests(mongoClient, generator);
    }

    /** Beim ersten Start: Struktur anlegen und 1.000 Filme pro DB schreiben, damit das Frontend Daten hat. */
    @Bean
    public ApplicationRunner initialSeed(Stores stores, BenchmarkService bench) {
        return args -> {
            for (MovieStore s : stores.all()) {
                try {
                    if (!s.exists()) {
                        var t = bench.reset(s.type(), Variant.PLAIN, 1_000);
                        log.info("{}: Struktur angelegt und 1.000 Filme geschrieben ({} ms)", s.type().label(), t.ms());
                    }
                } catch (Exception e) {
                    // z. B. Cloud nicht erreichbar – die App soll trotzdem starten
                    log.warn("{} nicht erreichbar: {}", s.type().label(), e.getMessage());
                }
            }
        };
    }
}
