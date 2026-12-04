package com.jyothi.orchestrator.workspace;

/** A line added by a change, with its 1-based line number in the new file. */
public record AddedLine(int number, String text) {}
