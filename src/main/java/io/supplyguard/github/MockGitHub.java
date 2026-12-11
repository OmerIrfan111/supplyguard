package io.supplyguard.github;

import io.supplyguard.core.Checks;
import io.supplyguard.core.ServiceException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * An in-memory GitHub for tests, the simulator and demos (NFR-7). Like the real client it has no
 * merge operation and refuses to write to any branch outside {@value NewPullRequest#BRANCH_PREFIX}.
 *
 * <p>Abstraction function: a set of repositories, each with a default branch and named branches
 * holding a commit id and a snapshot of files, plus the pull requests, issues and comments opened.
 *
 * <p>Rep invariant: every repository has its default branch; every pull request's head was an agent
 * branch when it was opened.
 *
 * <p>Safety from rep exposure: observers return copies.
 *
 * <p>Thread safety: every method is synchronized.
 */
public final class MockGitHub implements GitHubClient {
    private static final String HOST = "https://github.com/";

    /** One branch. */
    private record Branch(String commit, Map<String, String> files) {}

    /** One issue. */
    private record Issue(
            String repo, String url, String title, String body, List<String> comments) {}

    private final Map<String, String> defaults = new HashMap<>();
    private final Map<String, Map<String, Branch>> repos = new HashMap<>();
    private final Map<String, Branch> commits = new HashMap<>();
    private final List<NewPullRequest> pulls = new ArrayList<>();
    private final Map<String, Issue> issues = new LinkedHashMap<>();
    private int counter;
    private boolean failNextPull;

    /**
     * Creates an empty mock.
     *
     * @requires true
     * @ensures there are no repositories
     */
    public MockGitHub() {
        // empty
    }

    /**
     * Creates a repository, or pushes new content to its default branch.
     *
     * @param repo owner/name
     * @param defaultBranch name of the default branch
     * @param files content by path
     * @throws IllegalArgumentException if repo is not owner/name or defaultBranch is an agent
     *     branch
     * @requires no argument is null
     * @ensures the default branch holds files at a new commit
     */
    public synchronized void addRepo(String repo, String defaultBranch, Map<String, String> files) {
        Checks.repository(repo);
        if (defaultBranch.startsWith(NewPullRequest.BRANCH_PREFIX)) {
            throw new IllegalArgumentException("The default branch cannot be an agent branch");
        }
        defaults.put(repo, defaultBranch);
        repos.computeIfAbsent(repo, r -> new HashMap<>()).put(defaultBranch, commit(files));
    }

    /**
     * Makes the next openPullRequest call fail, as if the agent crashed just before it.
     *
     * @requires true
     * @ensures exactly the next openPullRequest throws ServiceException
     */
    public synchronized void failNextPullRequest() {
        failNextPull = true;
    }

    /**
     * Copies a branch's files.
     *
     * @param repo repository
     * @param branch branch
     * @return files by path, sorted
     * @throws IllegalArgumentException if the repository or branch does not exist
     * @requires no argument is null
     * @ensures nothing is mutated
     */
    public synchronized Map<String, String> files(String repo, String branch) {
        Branch b =
                branch(repo, branch)
                        .orElseThrow(() -> new IllegalArgumentException("No branch " + branch));
        return new TreeMap<>(b.files());
    }

    /**
     * Lists branch names.
     *
     * @param repo repository
     * @return branch names, sorted
     * @requires repo is not null
     * @ensures nothing is mutated
     */
    public synchronized Set<String> branches(String repo) {
        return new TreeSet<>(repos.getOrDefault(repo, Map.of()).keySet());
    }

    /**
     * Lists the pull requests opened.
     *
     * @return in order of opening
     * @requires true
     * @ensures nothing is mutated
     */
    public synchronized List<NewPullRequest> pullRequests() {
        return List.copyOf(pulls);
    }

    /**
     * Lists the issue addresses opened.
     *
     * @return in order of opening
     * @requires true
     * @ensures nothing is mutated
     */
    public synchronized List<String> issues() {
        return List.copyOf(issues.keySet());
    }

    /**
     * Reads an issue's body.
     *
     * @param url issue address
     * @return the body
     * @throws IllegalArgumentException if there is no such issue
     * @requires url is not null
     * @ensures nothing is mutated
     */
    public synchronized String issueBody(String url) {
        return issue(url).body();
    }

    /**
     * Lists the comments on an issue or pull request.
     *
     * @param url its address
     * @return comments in order
     * @requires url is not null
     * @ensures nothing is mutated
     */
    public synchronized List<String> comments(String url) {
        Issue i = issues.get(url);
        return i == null ? List.of() : List.copyOf(i.comments());
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized Optional<String> readFile(String repo, String ref, String path) {
        return branch(repo, ref).map(b -> b.files().get(path));
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized Optional<String> branchHead(String repo, String branch) {
        Map<String, Branch> r = repos.get(repo);
        return r == null || !r.containsKey(branch)
                ? Optional.empty()
                : Optional.of(r.get(branch).commit());
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized String defaultBranch(String repo) {
        String d = defaults.get(repo);
        if (d == null) {
            throw new ServiceException("No repository " + repo, null);
        }
        return d;
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized List<String> listFiles(String repo, String ref) {
        return List.copyOf(
                new TreeSet<>(branch(repo, ref).map(Branch::files).orElse(Map.of()).keySet()));
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized void writeFile(
            String repo, String branch, String path, String content, String message) {
        requireAgentBranch(branch);
        Map<String, Branch> r = repo(repo);
        Branch b = r.get(branch);
        if (b == null) {
            throw new ServiceException("No branch " + branch, null);
        }
        Map<String, String> files = new HashMap<>(b.files());
        files.put(path, content);
        r.put(branch, commit(files));
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized void createBranch(String repo, String branch, String fromCommit) {
        requireAgentBranch(branch);
        Map<String, Branch> r = repo(repo);
        Branch from = commits.get(fromCommit);
        if (from == null) {
            throw new ServiceException("No commit " + fromCommit, null);
        }
        if (r.containsKey(branch)) {
            throw new ServiceException("Branch already exists: " + branch, null);
        }
        r.put(branch, from);
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized void deleteBranch(String repo, String branch) {
        requireAgentBranch(branch);
        repo(repo).remove(branch);
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized Optional<String> findByMarker(String repo, String marker) {
        for (int i = 0; i < pulls.size(); i++) {
            NewPullRequest p = pulls.get(i);
            if (p.repo().equals(repo) && p.body().contains(marker)) {
                return Optional.of(pullUrl(p.repo(), i));
            }
        }
        return issues.values().stream()
                .filter(x -> x.repo().equals(repo) && x.body().contains(marker))
                .map(Issue::url)
                .findFirst();
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized String openPullRequest(NewPullRequest request) {
        if (failNextPull) {
            failNextPull = false;
            throw new ServiceException("Simulated crash before the pull request", null);
        }
        if (branchHead(request.repo(), request.head()).isEmpty()) {
            throw new ServiceException("No branch " + request.head(), null);
        }
        pulls.add(request);
        return pullUrl(request.repo(), pulls.size() - 1);
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized String openIssue(String repo, String title, String body) {
        repo(repo);
        String url = HOST + repo + "/issues/" + (1000 + issues.size());
        issues.put(url, new Issue(repo, url, title, body, new ArrayList<>()));
        return url;
    }

    /**
     * {@inheritDoc}
     *
     * @requires as stated by {@link GitHubClient}
     * @ensures as stated by {@link GitHubClient}
     */
    @Override
    public synchronized void comment(String url, String body) {
        issues.computeIfAbsent(url, u -> new Issue("", u, "", "", new ArrayList<>()))
                .comments()
                .add(body);
    }

    private Issue issue(String url) {
        Issue i = issues.get(url);
        if (i == null) {
            throw new IllegalArgumentException("No issue " + url);
        }
        return i;
    }

    private static String pullUrl(String repo, int index) {
        return HOST + repo + "/pull/" + (index + 1);
    }

    private Map<String, Branch> repo(String repo) {
        Map<String, Branch> r = repos.get(repo);
        if (r == null) {
            throw new ServiceException("No repository " + repo, null);
        }
        return r;
    }

    private Optional<Branch> branch(String repo, String ref) {
        Map<String, Branch> r = repos.get(repo);
        if (r == null) {
            return Optional.empty();
        }
        Branch b = r.get(ref);
        if (b == null) {
            b = commits.get(ref);
        }
        return Optional.ofNullable(b);
    }

    private Branch commit(Map<String, String> files) {
        Branch b = new Branch(String.format("c%039d", ++counter), Map.copyOf(files));
        commits.put(b.commit(), b);
        return b;
    }

    static void requireAgentBranch(String branch) {
        if (!branch.startsWith(NewPullRequest.BRANCH_PREFIX)
                || branch.length() == NewPullRequest.BRANCH_PREFIX.length()) {
            throw new IllegalArgumentException(
                    "SupplyGuard only writes to branches under " + NewPullRequest.BRANCH_PREFIX);
        }
    }
}
