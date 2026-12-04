package com.jyothi.orchestrator.workspace;

public record PullRequestInfo(int number, String url, String branch, boolean draft) {}
