package io.supplyguard.adt;

import io.supplyguard.core.Checks;
import io.supplyguard.core.Dependency;
import io.supplyguard.core.Finding;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What the agent knows about one repository.
 *
 * <p>Abstraction function: AF(name, inventory, findings, lastSha) = the repository {@code name}
 * that uses exactly the packages in {@code inventory}, has the unresolved findings in {@code
 * findings}, and was last analysed at commit {@code lastSha} (never, if null).
 *
 * <p>Rep invariant: {@code name} is owner/name; every finding belongs to this repository, is stored
 * under its own id, and concerns a package in {@code inventory}.
 *
 * <p>Safety from rep exposure: fields are private and final; inputs are copied on the way in;
 * observers return unmodifiable copies; {@link Dependency} and {@link Finding} are immutable.
 *
 * <p>Thread safety: none. An instance is confined to one {@link RepoGrid}, which guards it with its
 * lock and never hands it out.
 */
public final class RepoState {
    private final String name;
    private final Set<Dependency> inventory = new LinkedHashSet<>();
    private final Map<String, Finding> findings = new LinkedHashMap<>();
    private String lastSha;

    /**
     * Creates the state of a repository nothing is known about yet.
     *
     * @param name repository as owner/name
     * @throws NullPointerException if name is null
     * @throws IllegalArgumentException if name is not owner/name
     * @requires true
     * @ensures the inventory and the findings are empty and no commit is recorded
     */
    public RepoState(String name) {
        this.name = Checks.repository(name);
        assert checkRep();
    }

    /**
     * Tells the repository name.
     *
     * @return the name as owner/name
     * @requires true
     * @ensures nothing is mutated
     */
    public String name() {
        assert checkRep();
        String result = name;
        assert checkRep();
        return result;
    }

    /**
     * Lists the known dependencies.
     *
     * @return an unmodifiable copy
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Dependency> inventory() {
        assert checkRep();
        List<Dependency> copy = List.copyOf(inventory);
        assert checkRep();
        return copy;
    }

    /**
     * Lists the unresolved findings.
     *
     * @return an unmodifiable copy in the order opened
     * @requires true
     * @ensures nothing is mutated
     */
    public List<Finding> openFindings() {
        assert checkRep();
        List<Finding> copy = List.copyOf(findings.values());
        assert checkRep();
        return copy;
    }

    /**
     * Tells the last commit analysed.
     *
     * @return the commit, or empty if none was analysed
     * @requires true
     * @ensures nothing is mutated
     */
    public Optional<String> lastAnalysedSha() {
        assert checkRep();
        Optional<String> sha = Optional.ofNullable(lastSha);
        assert checkRep();
        return sha;
    }

    /**
     * Replaces the inventory.
     *
     * @param dependencies the repository's current dependencies
     * @return how many open findings were closed because their package is no longer used
     * @throws NullPointerException if dependencies or an element is null
     * @requires true
     * @ensures inventory() holds exactly the given dependencies; no open finding concerns a package
     *     outside it
     */
    public int setInventory(Collection<Dependency> dependencies) {
        assert checkRep();
        Set<Dependency> copy = new LinkedHashSet<>(dependencies);
        copy.forEach(Objects::requireNonNull);
        inventory.clear();
        inventory.addAll(copy);
        int before = findings.size();
        findings.values().removeIf(f -> !inventory.contains(f.dependency()));
        assert checkRep();
        return before - findings.size();
    }

    /**
     * Records an unresolved finding.
     *
     * @param finding the finding
     * @return true if it was new, false if a finding with that id was already open
     * @throws NullPointerException if finding is null
     * @throws IllegalArgumentException if it belongs to another repository or concerns a package
     *     outside the inventory
     * @requires true
     * @ensures a finding with this id is open
     */
    public boolean openFinding(Finding finding) {
        assert checkRep();
        Objects.requireNonNull(finding, "finding");
        if (!finding.repo().equals(name)) {
            throw new IllegalArgumentException("Finding belongs to " + finding.repo());
        }
        if (!inventory.contains(finding.dependency())) {
            throw new IllegalArgumentException("Package is not in the inventory");
        }
        boolean added = findings.putIfAbsent(finding.id(), finding) == null;
        assert checkRep();
        return added;
    }

    /**
     * Resolves a finding.
     *
     * @param id the finding's id
     * @return true if it was open, false if there was none with that id
     * @throws NullPointerException if id is null
     * @requires true
     * @ensures no finding with this id is open
     */
    public boolean closeFinding(String id) {
        assert checkRep();
        boolean removed = findings.remove(Objects.requireNonNull(id, "id")) != null;
        assert checkRep();
        return removed;
    }

    /**
     * Records the commit that was analysed.
     *
     * @param sha the commit
     * @throws NullPointerException if sha is null
     * @throws IllegalArgumentException if sha is blank
     * @requires true
     * @ensures lastAnalysedSha() equals sha
     */
    public void recordAnalysed(String sha) {
        assert checkRep();
        lastSha = Checks.text(sha, "sha");
        assert checkRep();
    }

    /**
     * Copies the whole state.
     *
     * @return an immutable snapshot
     * @requires true
     * @ensures later changes to this state do not affect the snapshot
     */
    public RepoSnapshot snapshot() {
        assert checkRep();
        RepoSnapshot snapshot =
                new RepoSnapshot(name, inventory(), openFindings(), lastAnalysedSha());
        assert checkRep();
        return snapshot;
    }

    private boolean checkRep() {
        Checks.repository(name);
        for (Map.Entry<String, Finding> e : findings.entrySet()) {
            assert e.getKey().equals(e.getValue().id());
            assert e.getValue().repo().equals(name);
            assert inventory.contains(e.getValue().dependency());
        }
        return true;
    }
}
