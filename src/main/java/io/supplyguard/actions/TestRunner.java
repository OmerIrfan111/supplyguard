package io.supplyguard.actions;

import io.supplyguard.core.AppConfig;
import io.supplyguard.core.ServiceException;
import java.nio.file.Path;

/** Runs a repository's tests. Repository code is untrusted. */
public interface TestRunner {
    /**
     * Installs dependencies and runs the tests of a checked-out repository.
     *
     * @param workspace directory holding the checkout
     * @param settings image and commands to use
     * @return the result, including a failed or timed-out run
     * @throws ServiceException if the tests could not be started at all
     * @requires workspace is a directory and settings is not null
     * @ensures the tested code receives no SupplyGuard secret
     */
    TestResult run(Path workspace, AppConfig.TestSettings settings);
}
