package muninn.app;

import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import muninn.testkit.containers.LogicalPostgresResource;
import org.junit.jupiter.api.Test;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.matchesPattern;

@QuarkusTest
@WithTestResource(LogicalPostgresResource.class)
class ReplicationAdminIT {

    @Test
    void mostraSlotConfiguradoAtivoComLag() {
        given()
                .when().get("/admin/replication")
                .then()
                .statusCode(200)
                .body("currentWalLsn", matchesPattern("[0-9A-F]+/[0-9A-F]+"))
                .body("configuredSlot", equalTo(LogicalPostgresResource.SLOT))
                .body("configuredSlotExists", equalTo(true))
                .body("slots.find { it.name == 'muninn_slot' }.active", equalTo(true))
                .body("slots.find { it.name == 'muninn_slot' }.plugin", equalTo("pgoutput"))
                .body("slots.find { it.name == 'muninn_slot' }.lagBytes", greaterThanOrEqualTo(0))
                .body("slots.find { it.name == 'muninn_slot' }.retainedWalBytes", greaterThanOrEqualTo(0));
    }

    @Test
    void healthDoDatasourceDaOrigemEstaUp() {
        given()
                .when().get("/q/health/ready")
                .then()
                .statusCode(200)
                .body("status", equalTo("UP"));
    }
}