package com.boxscore.backend.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.OffsetDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;

class DatabasePreflightRunnerTest {
    @Test
    void runnerIsPreflightOnlyExplicitAndReturnsAfterPassingReport() {
        assertThat(DatabasePreflightRunner.class.getAnnotation(Profile.class).value()).containsExactly("preflight");
        ConditionalOnProperty condition = DatabasePreflightRunner.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(condition.name()).containsExactly("database.preflight.enabled");
        assertThat(condition.havingValue()).isEqualTo("true");
        assertThat(condition.matchIfMissing()).isFalse();
        DatabasePreflightService service = mock(DatabasePreflightService.class);
        when(service.inspect(null, null)).thenReturn(report(DatabasePreflightService.PreflightStatus.PASS));

        new DatabasePreflightRunner(service, "", "").run(mock(ApplicationArguments.class));
    }

    @Test
    void nonPassingResultCausesNonzeroRunnerFailure() {
        DatabasePreflightService service = mock(DatabasePreflightService.class);
        when(service.inspect(null, null)).thenReturn(report(DatabasePreflightService.PreflightStatus.BLOCKED));

        assertThatThrownBy(() -> new DatabasePreflightRunner(service, "", "").run(mock(ApplicationArguments.class)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("did not pass");
    }

    private static DatabasePreflightService.PreflightReport report(DatabasePreflightService.PreflightStatus status) {
        return new DatabasePreflightService.PreflightReport(status, OffsetDateTime.now(), true, null, null, 4,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
