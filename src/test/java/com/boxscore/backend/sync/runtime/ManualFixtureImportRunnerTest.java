package com.boxscore.backend.sync.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;

class ManualFixtureImportRunnerTest {
    @Test
    void runnerIsWorkerOnlyAndRequiresAnExplicitEnableProperty() {
        assertThat(ManualFixtureImportRunner.class.getAnnotation(Profile.class).value()).containsExactly("worker");
        ConditionalOnProperty condition = ManualFixtureImportRunner.class.getAnnotation(ConditionalOnProperty.class);
        assertThat(condition.name()).containsExactly("ingestion.manual.enabled");
        assertThat(condition.havingValue()).isEqualTo("true");
        assertThat(condition.matchIfMissing()).isFalse();
    }
}
