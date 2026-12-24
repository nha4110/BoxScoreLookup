package com.boxscore.backend.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.boxscore.backend.BoxScoreApplication;
import com.boxscore.backend.controller.FootballController;
import com.boxscore.backend.controller.HealthController;
import com.boxscore.backend.domain.catalog.Sport;
import com.boxscore.backend.repository.catalog.SportRepository;
import com.boxscore.backend.security.BackendSecretFilter;
import com.boxscore.backend.sync.runtime.WorkerSchedulingConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "BACKEND_SECRET=test-only-backend-secret")
@AutoConfigureMockMvc
@ActiveProfiles("api")
class DatabaseFoundationIntegrationTest {

    @Container
    @SuppressWarnings("resource") // Lifecycle owned by the JUnit 5 @Testcontainers extension.
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("schema_v4.sql"),
                    "/docker-entrypoint-initdb.d/01-boxscore-v4.sql")
            .withDatabaseName("boxscore_test")
            .withUsername("test_owner")
            .withPassword("test_owner_password");

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> java.util.Objects.requireNonNull(POSTGRES.getJdbcUrl()));
        registry.add("spring.datasource.username", () -> java.util.Objects.requireNonNull(POSTGRES.getUsername()));
        registry.add("spring.datasource.password", () -> java.util.Objects.requireNonNull(POSTGRES.getPassword()));
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "2");
        registry.add("spring.datasource.hikari.minimum-idle", () -> "0");
    }

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private SportRepository sportRepository;

    @Autowired
    private DatabaseReadinessService databaseReadinessService;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    void repositoryReadsActiveSportsFromTheV4CatalogTable() {
        UUID activeId = UUID.randomUUID();
        UUID inactiveId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO catalog.sports (id, name, slug, is_active) VALUES (?, ?, ?, TRUE)",
                activeId, "Test Sport " + activeId, "test-sport-" + activeId);
        jdbcTemplate.update(
                "INSERT INTO catalog.sports (id, name, slug, is_active) VALUES (?, ?, ?, FALSE)",
                inactiveId, "Inactive Sport " + inactiveId, "inactive-sport-" + inactiveId);

        var activeSports = sportRepository.findActive();
        assertThat(activeSports)
                .extracting(sport -> sport.id())
                .contains(activeId)
                .doesNotContain(inactiveId);
        Sport activeSport = activeSports.stream()
                .filter(sport -> sport.id().equals(activeId))
                .findFirst()
                .orElseThrow();
        assertThat(activeSport.name()).isEqualTo("Test Sport " + activeId);
        assertThat(activeSport.slug()).isEqualTo("test-sport-" + activeId);
        assertThat(activeSport.description()).isNull();
        assertThat(activeSport.createdAt()).isNotNull();
    }

    @Test
    void readinessChecksDatabaseConnectivity() {
        assertThat(databaseReadinessService.isDatabaseConnectionReady()).isTrue();
    }

    @Test
    void readinessEndpointReportsDatabaseState() throws Exception {
        mockMvc.perform(get("/ready"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.databaseConnectivity").value("UP"));
    }

    @Test
    void defaultProfileRetainsTheApiRuntime() {
        try (ConfigurableApplicationContext defaultContext = new SpringApplicationBuilder(BoxScoreApplication.class)
                .profiles()
                .run(
                        "--server.port=0",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--BACKEND_SECRET=test-only-backend-secret",
                        "--spring.datasource.hikari.maximum-pool-size=2",
                        "--spring.datasource.hikari.minimum-idle=0")) {
            assertThat(defaultContext.getBeansOfType(FootballController.class)).hasSize(1);
            assertThat(defaultContext.getBeansOfType(HealthController.class)).hasSize(1);
            assertThat(defaultContext.getBeansOfType(BackendSecretFilter.class)).hasSize(1);
            assertThat(defaultContext.getBeansOfType(WorkerSchedulingConfiguration.class)).isEmpty();
        }
    }

    @Test
    void apiProfileDoesNotEnableWorkerScheduling() {
        assertThat(applicationContext.getBeansOfType(WorkerSchedulingConfiguration.class)).isEmpty();
        assertThat(applicationContext.getBeansOfType(FootballController.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(HealthController.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(BackendSecretFilter.class)).hasSize(1);
    }

    @Test
    void workerProfileStartsWithoutAWebServerOrApiSecurityFilter() {
        try (ConfigurableApplicationContext workerContext = new SpringApplicationBuilder(BoxScoreApplication.class)
                .profiles("worker")
                .run(
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        "--spring.datasource.hikari.maximum-pool-size=2",
                        "--spring.datasource.hikari.minimum-idle=0")) {
            assertThat(workerContext).isNotInstanceOf(WebServerApplicationContext.class);
            assertThat(workerContext.containsBean("backendSecretFilter")).isFalse();
            assertThat(workerContext.getBeansOfType(FootballController.class)).isEmpty();
            assertThat(workerContext.getBeansOfType(HealthController.class)).isEmpty();
            assertThat(workerContext.getBeansOfType(WorkerSchedulingConfiguration.class)).hasSize(1);
        }
    }
}
