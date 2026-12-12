package io.supplyguard.codescan;

import java.nio.file.Path;
import java.util.List;

/** Reads a checked-out repository's own code and reports risky places (FR-22). */
public interface CodeScanner {
    /**
     * Scans the code in a workspace. The code is only read, never run.
     *
     * @param workspace the checked-out repository
     * @return the findings, worst first
     * @throws CodeScanException with a message for the user, if the scan could not be done
     * @requires workspace is an existing directory
     * @ensures workspace is not changed
     */
    List<CodeFinding> scan(Path workspace) throws CodeScanException;
}
