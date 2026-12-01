package at.dbi.streamdb;

import at.dbi.streamdb.seed.DataGenerator;
import at.dbi.streamdb.store.SchemaTests;
import com.mongodb.client.MongoClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestInstance;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Bonus "JSON-Schema": Dokumente, die das $jsonSchema verletzen, müssen von MongoDB abgelehnt werden
 * (Fehlercode 121 – DocumentValidationFailure). Ohne Validator geht alles durch.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SchemaValidationTest {

    private MongoClient client;
    private SchemaTests schemaTests;

    @BeforeAll
    void connect() {
        client = TestDatabases.mongo();
        schemaTests = new SchemaTests(client, new DataGenerator(42));
    }

    @AfterAll
    void close() {
        if (client != null) {
            client.close();
        }
    }

    /** Ein eigener JUnit-Test pro Fall – im Test-Report sieht man jeden Fall einzeln. */
    @TestFactory
    Stream<DynamicTest> withSchema_invalidDocumentsAreRejected() {
        List<SchemaTests.Outcome> outcomes = schemaTests.run(true);
        return outcomes.stream().map(o -> DynamicTest.dynamicTest(o.id() + ": " + o.description(), () -> {
            assertThat(o.accepted())
                    .as("%s sollte %s werden. Fehler: %s", o.id(), o.expectAccepted() ? "akzeptiert" : "abgelehnt", o.error())
                    .isEqualTo(o.expectAccepted());
            if (!o.accepted()) {
                assertThat(o.error()).contains("Code 121").contains("Document failed validation");
            }
        }));
    }

    @Test
    void withSchema_mostCasesAreViolations() {
        List<SchemaTests.Outcome> outcomes = schemaTests.run(true);
        assertThat(outcomes.stream().filter(o -> !o.accepted()).count()).isGreaterThanOrEqualTo(10);
    }

    @Test
    void withoutSchema_everythingIsAccepted() {
        assertThat(schemaTests.run(false)).allMatch(SchemaTests.Outcome::accepted);
    }
}
