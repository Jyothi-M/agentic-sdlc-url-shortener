/**
 * Agents that execute stages: {@code Agent#execute(StageContext)} returns an {@code AgentResult}.
 * Implementations: scripted fake agents (tests), a Claude API agent (analysis stages) and a headless
 * Claude Code agent ({@code claude -p}, restricted tools, isolated git worktree) for code changes.
 * Depends on {@code workflow}, {@code artifact}, {@code workspace}, {@code common}.
 */
package com.jyothi.orchestrator.agent;
