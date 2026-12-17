package com.boxscore.backend.sync.runtime;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Scheduling infrastructure is enabled only for the separate worker runtime. */
@Configuration
@Profile("worker")
@EnableScheduling
public class WorkerSchedulingConfiguration {
}
