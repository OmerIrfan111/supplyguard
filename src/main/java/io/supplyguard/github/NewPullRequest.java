package io.supplyguard.github;

public record NewPullRequest(String repo, String head, String base, String title, String body) {}
