package in.FluxGateShield.Gateway;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Full application context = REAL MySQL/MongoDB, Redis, Kafka and (Management) Flyway migrations.
 * Skipped by default so a plain "mvn test" never touches local data.
 * Run only against test infrastructure: FLUXGATESHIELD_INTEGRATION_TESTS=true mvn test
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "FLUXGATESHIELD_INTEGRATION_TESTS", matches = "true")
class SmartGatewayServiceApplicationTests {

	@Test
	void contextLoads() {
	}

}
