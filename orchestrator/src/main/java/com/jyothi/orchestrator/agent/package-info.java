/**
 * Agents that execute stages: {@code Agent#execute(StageContext)} returns an {@code AgentResult}.
 * Real agents ({@code agent.claude}, {@code app.agents.provider=claude-code}) all run headless
 * Claude Code ({@code claude -p}, per-profile tool restrictions, the stage's git worktree as working directory);
 * {@code FakeAgent} (scriptable) is the default and what tests use. Built-ins ({@code builtin:merge},
 * {@code builtin:mvn-verify}, {@code builtin:open-draft-pr}) act only through {@code Workspace}.
 * Depends on {@code workflow}, {@code artifact}, {@code workspace}, {@code common}.
 */
package com.jyothi.orchestrator.agent;
