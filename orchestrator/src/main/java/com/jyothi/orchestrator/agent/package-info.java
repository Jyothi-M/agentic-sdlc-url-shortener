/**
 * Agents that execute stages: {@code Agent#execute(StageContext)} returns an {@code AgentResult}.
 * Real agents all run headless Claude Code ({@code claude -p}, restricted tools, isolated git worktree;
 * next PR); until then {@code FakeAgent} (scriptable) stands in. Built-ins ({@code builtin:merge},
 * {@code builtin:mvn-verify}, {@code builtin:open-draft-pr}) act only through {@code Workspace}.
 * Depends on {@code workflow}, {@code artifact}, {@code workspace}, {@code common}.
 */
package com.jyothi.orchestrator.agent;
