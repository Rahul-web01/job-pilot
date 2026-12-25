package com.jobpilot.db;

import static org.assertj.core.api.Assertions.assertThat;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Runs the app against a real PostgreSQL (Testcontainers): Flyway applies the migrations and Hibernate
 * validates that the entities match them. Skipped when Docker isn't available.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = { "jobpilot.search-cron=0 0 0 1 1 *", "jobpilot.data-dir=target/it-data" })
@ActiveProfiles("postgres")
class PostgresSchemaIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    JobRepository jobs;

    @Test
    void migrationsMatchTheEntitiesAndJobsCanBeSaved() {
        Job j = new Job();
        j.setExternalKey("it:1");
        j.setSource("it");
        j.setCompany("Acme");
        j.setTitle("Java Developer");
        j.setStatus(JobStatus.FOUND);
        jobs.save(j);
        assertThat(jobs.findByStatusOrderByScoreDescFoundAtDesc(JobStatus.FOUND)).extracting(Job::getCompany).contains("Acme");
    }
}
