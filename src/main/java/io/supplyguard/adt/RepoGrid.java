package io.supplyguard.adt;

import io.supplyguard.core.Dependency;
import io.supplyguard.core.Finding;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * All monitored repositories.
 *
 * <p>Abstraction function: AF(states) = the set of monitored repositories, each with what is known
 * about it.
 *
 * <p>Rep invariant: every key equals the name of the state it maps to.
 *
 * <p>Safety from rep exposure: states are never returned; callers get {@link RepoSnapshot} copies
 * and lists of names.
 *
 * <p>Thread safety: one fair {@link ReentrantLock} guards the map and every state in it; each
 * public method holds it from its first checkRep to its last. Lock order for the whole program:
 * grid lock, then database lock. No method here calls the database, and no code that holds the
 * database lock calls the grid, so the two locks cannot form a cycle.
 */
public final class RepoGrid {
    private final Map<String, RepoState> states = new LinkedHashMap<>();
    private final ReentrantLock lock = new ReentrantLock(true);

    /**
     * Creates a grid with no repositories.
     *
     * @requires true
     * @ensures size() is 0
     */
    public RepoGrid() {
        assert checkRep();
    }

    /**
     * Starts monitoring a repository.
     *
     * @param name repository as owner/name
     * @return true if it was added, false if it was already monitored
     * @throws NullPointerException if name is null
     * @throws IllegalArgumentException if name is not owner/name
     * @requires true
     * @ensures the repository is monitored
     */
    public boolean register(String name) {
        lock.lock();
        try {
            assert checkRep();
            boolean added = false;
            if (!states.containsKey(name)) {
                states.put(name, new RepoState(name));
                added = true;
            }
            assert checkRep();
            return added;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Tells whether a repository is monitored.
     *
     * @param name repository name
     * @return true if it is
     * @requires true
     * @ensures nothing is mutated
     */
    public boolean contains(String name) {
        lock.lock();
        try {
            assert checkRep();
            boolean known = states.containsKey(name);
            assert checkRep();
            return known;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Lists the monitored repositories.
     *
     * @return their names in alphabetical order, as an unmodifiable list
     * @requires true
     * @ensures nothing is mutated
     */
    public List<String> names() {
        lock.lock();
        try {
            assert checkRep();
            List<String> names = new ArrayList<>(states.keySet());
            names.sort(null);
            assert checkRep();
            return List.copyOf(names);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Counts the monitored repositories.
     *
     * @return how many there are
     * @requires true
     * @ensures nothing is mutated
     */
    public int size() {
        lock.lock();
        try {
            assert checkRep();
            int size = states.size();
            assert checkRep();
            return size;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Copies what is known about a repository.
     *
     * @param name repository name
     * @return an immutable snapshot taken while no other thread changes it
     * @throws IllegalArgumentException if the repository is not monitored
     * @requires true
     * @ensures nothing is mutated
     */
    public RepoSnapshot snapshot(String name) {
        lock.lock();
        try {
            assert checkRep();
            RepoSnapshot snapshot = state(name).snapshot();
            assert checkRep();
            return snapshot;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Replaces a repository's inventory.
     *
     * @param name repository name
     * @param dependencies its current dependencies
     * @return how many open findings were closed
     * @throws IllegalArgumentException if the repository is not monitored
     * @throws NullPointerException if dependencies or an element is null
     * @requires true
     * @ensures see {@link RepoState#setInventory}
     */
    public int setInventory(String name, Collection<Dependency> dependencies) {
        lock.lock();
        try {
            assert checkRep();
            int closed = state(name).setInventory(dependencies);
            assert checkRep();
            return closed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Records an unresolved finding.
     *
     * @param name repository name
     * @param finding the finding
     * @return true if it was new
     * @throws IllegalArgumentException if the repository is not monitored, or as for {@link
     *     RepoState#openFinding}
     * @requires true
     * @ensures see {@link RepoState#openFinding}
     */
    public boolean openFinding(String name, Finding finding) {
        lock.lock();
        try {
            assert checkRep();
            boolean added = state(name).openFinding(finding);
            assert checkRep();
            return added;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Resolves a finding.
     *
     * @param name repository name
     * @param id the finding's id
     * @return true if it was open
     * @throws IllegalArgumentException if the repository is not monitored
     * @requires true
     * @ensures no finding with this id is open in that repository
     */
    public boolean closeFinding(String name, String id) {
        lock.lock();
        try {
            assert checkRep();
            boolean removed = state(name).closeFinding(id);
            assert checkRep();
            return removed;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Records the commit that was analysed.
     *
     * @param name repository name
     * @param sha the commit
     * @throws IllegalArgumentException if the repository is not monitored or sha is blank
     * @requires true
     * @ensures the snapshot of the repository shows sha as last analysed
     */
    public void recordAnalysed(String name, String sha) {
        lock.lock();
        try {
            assert checkRep();
            state(name).recordAnalysed(sha);
            assert checkRep();
        } finally {
            lock.unlock();
        }
    }

    private RepoState state(String name) {
        RepoState state = states.get(Objects.requireNonNull(name, "name"));
        if (state == null) {
            throw new IllegalArgumentException("Repository is not monitored: " + name);
        }
        return state;
    }

    private boolean checkRep() {
        for (Map.Entry<String, RepoState> e : states.entrySet()) {
            assert e.getKey().equals(e.getValue().name());
        }
        return true;
    }
}
