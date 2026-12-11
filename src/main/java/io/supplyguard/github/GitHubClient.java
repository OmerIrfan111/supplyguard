package io.supplyguard.github;

import io.supplyguard.core.ServiceException;
import java.util.Optional;

/**
 * The GitHub operations the agent needs. There is deliberately no operation that merges a pull
 * request or writes to the default branch (NFR-3). Implementations must be safe for use by many
 * threads.
 */
public interface GitHubClient {
    /**
     * Reads a file.
     *
     * @param repo repository as owner/name
     * @param ref commit or branch
     * @param path path inside the repository
     * @return the untrusted content, or empty if there is no such file
     * @throws ServiceException if GitHub cannot be read
     * @requires no argument is null
     * @ensures nothing is changed
     */
    Optional<String> readFile(String repo, String ref, String path);

    /**
     * Finds the commit at the tip of a branch.
     *
     * @param repo repository
     * @param branch branch name
     * @return the commit identifier, or empty if there is no such branch
     * @throws ServiceException if GitHub cannot be read
     * @requires no argument is null
     * @ensures nothing is changed
     */
    Optional<String> branchHead(String repo, String branch);

    /**
     * Names the repository's default branch.
     *
     * @param repo repository
     * @return the default branch, such as main
     * @throws ServiceException if GitHub cannot be read
     * @requires repo is not null
     * @ensures nothing is changed
     */
    String defaultBranch(String repo);

    /**
     * Lists the file paths at a commit or branch.
     *
     * @param repo repository
     * @param ref commit or branch
     * @return paths of regular files, using forward slashes
     * @throws ServiceException if GitHub cannot be read
     * @requires no argument is null
     * @ensures nothing is changed
     */
    java.util.List<String> listFiles(String repo, String ref);

    /**
     * Creates or replaces one file on an agent branch, as one commit.
     *
     * @param repo repository
     * @param branch an agent branch
     * @param path path inside the repository
     * @param content new content
     * @param message commit message
     * @throws IllegalArgumentException if branch is not under {@value NewPullRequest#BRANCH_PREFIX}
     * @throws ServiceException if the file cannot be written
     * @requires the branch exists
     * @ensures only the agent branch changes
     */
    void writeFile(String repo, String branch, String path, String content, String message);

    /**
     * Creates an agent branch.
     *
     * @param repo repository
     * @param branch new branch name
     * @param fromCommit commit to start from
     * @throws IllegalArgumentException if branch is not under {@value NewPullRequest#BRANCH_PREFIX}
     * @throws ServiceException if the branch cannot be created
     * @requires no argument is null
     * @ensures the branch exists and no other branch is changed
     */
    void createBranch(String repo, String branch, String fromCommit);

    /**
     * Deletes an agent branch.
     *
     * @param repo repository
     * @param branch branch name
     * @throws IllegalArgumentException if branch is not under {@value NewPullRequest#BRANCH_PREFIX}
     * @throws ServiceException if the branch cannot be deleted
     * @requires no argument is null
     * @ensures the branch does not exist
     */
    void deleteBranch(String repo, String branch);

    /**
     * Finds an open pull request or issue that carries a marker, to avoid creating it twice.
     *
     * @param repo repository
     * @param marker hidden text written into the body
     * @return its address, or empty if none carries the marker
     * @throws ServiceException if GitHub cannot be read
     * @requires no argument is null
     * @ensures nothing is changed
     */
    Optional<String> findByMarker(String repo, String marker);

    /**
     * Opens a pull request for a person to review.
     *
     * @param request what to open
     * @return its HTTPS address
     * @throws ServiceException if it cannot be opened
     * @requires the head branch exists
     * @ensures one new pull request exists and nothing is merged
     */
    String openPullRequest(NewPullRequest request);

    /**
     * Opens an issue.
     *
     * @param repo repository
     * @param title title
     * @param body explanation
     * @return its HTTPS address
     * @throws ServiceException if it cannot be opened
     * @requires no argument is null
     * @ensures one new issue exists
     */
    String openIssue(String repo, String title, String body);

    /**
     * Adds a comment to an issue or pull request.
     *
     * @param url address of the issue or pull request
     * @param body comment text
     * @throws ServiceException if the comment cannot be added
     * @requires url was returned by this client
     * @ensures the comment is added
     */
    void comment(String url, String body);
}
