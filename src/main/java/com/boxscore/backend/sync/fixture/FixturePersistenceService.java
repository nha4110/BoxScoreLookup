package com.boxscore.backend.sync.fixture;

import java.util.Objects;

import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.Assessment;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.Outcome;
import com.boxscore.backend.sync.fixture.FixturePersistenceRepository.ResolvedFixture;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Commits each fixture, its participants, and its provider reference atomically. */
@Service
public class FixturePersistenceService {
    private final FixturePersistenceRepository repository;
    private final TransactionTemplate fixtureTransaction;

    public FixturePersistenceService(FixturePersistenceRepository repository,
            PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.fixtureTransaction = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        this.fixtureTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Assessment preview(ResolvedFixture fixture) {
        return repository.assess(fixture);
    }

    public Assessment persist(ResolvedFixture fixture) {
        try {
            return fixtureTransaction.execute(status -> repository.persist(fixture));
        } catch (DuplicateKeyException duplicate) {
            // A competing writer may have committed the provider identity first. Re-read outside
            // the failed transaction; the V4 unique constraints remain the final concurrency guard.
            Assessment afterRace = Objects.requireNonNull(
                    fixtureTransaction.execute(status -> repository.assess(fixture)),
                    "Fixture assessment must return a result after a uniqueness race.");
            if (afterRace.outcome() == Outcome.INSERTED) {
                throw new FixturePersistenceRepository.ImportValidationException(
                        "A V4 provider-reference uniqueness conflict needs manual review.");
            }
            return afterRace;
        }
    }
}
