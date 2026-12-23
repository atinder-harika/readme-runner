package dev.atinder.readmerunner.entity;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest
@Testcontainers
class RunTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18");

    @Autowired
    TestEntityManager entityManager;

    @Test
    void newRunIsSavedAsQueuedText() {
        Run saved = entityManager.persistFlushFind(new Run("https://github.com/a/b", "abc123"));

        assertThat(saved.getStatus()).isEqualTo(RunStatus.QUEUED);

        Object status = entityManager.getEntityManager()
                .createNativeQuery("SELECT status FROM runs WHERE id = ?1")
                .setParameter(1, saved.getId())
                .getSingleResult();
        assertThat(status).isEqualTo("QUEUED");
    }
}
