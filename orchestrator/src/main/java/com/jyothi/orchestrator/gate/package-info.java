/**
 * Entry and exit gates: named checks evaluated before a stage starts and after it finishes
 * (e.g. required artifacts present, clarifications answered, build green). A failed gate fails the attempt.
 * Depends on {@code artifact}, {@code workspace}, {@code workflow}, {@code common}.
 */
package com.jyothi.orchestrator.gate;
