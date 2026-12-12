package com.banking.fastpay;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.mysql.MySQLContainer;

import static org.awaitility.Awaitility.await;
import static org.springframework.test.json.JsonCompareMode.STRICT;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"spring.datasource.hikari.connection-timeout=1500",
		"spring.datasource.hikari.data-source-properties.socketTimeout=1500"
})
@ActiveProfiles({"dev", "prod"})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(MySqlTestConfiguration.class)
class ProductionReadinessTests {
	private static final String LIVENESS = "/actuator/health/liveness";
	private static final String READINESS = "/actuator/health/readiness";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private MySQLContainer mysql;

	@Test
	void deniesDeveloperAssetsEvenWhenTheDevelopmentProfileIsAlsoActive() throws Exception {
		for (String asset : new String[] {"/dev/index.html", "/dev/developer.css", "/dev/developer.js"}) {
			mvc.perform(get(asset)).andExpect(status().isUnauthorized());
			mvc.perform(head(asset)).andExpect(status().isUnauthorized());
		}
	}

	@Test
	void databaseOutageOnlyFailsReadinessAndHealthResponsesContainStatusOnly() throws Exception {
		mvc.perform(get(LIVENESS)).andExpect(status().isOk())
				.andExpect(content().json("{\"status\":\"UP\"}", STRICT));
		expectReady();

		// Pause only this test's disposable database, leaving the JVM and its web listener running.
		var docker = DockerClientFactory.instance().client();
		docker.pauseContainerCmd(mysql.getContainerId()).exec();
		try {
			mvc.perform(get(READINESS)).andExpect(status().isServiceUnavailable())
					.andExpect(content().json("{\"status\":\"DOWN\"}", STRICT));
			mvc.perform(get(LIVENESS)).andExpect(status().isOk())
					.andExpect(content().json("{\"status\":\"UP\"}", STRICT));
		} finally {
			docker.unpauseContainerCmd(mysql.getContainerId()).exec();
		}

		await().atMost(Duration.ofSeconds(20)).untilAsserted(this::expectReady);
	}

	private void expectReady() throws Exception {
		mvc.perform(get(READINESS)).andExpect(status().isOk())
				.andExpect(content().json("{\"status\":\"UP\"}", STRICT));
	}
}
