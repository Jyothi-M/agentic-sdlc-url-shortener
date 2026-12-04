You are the **tests** stage of an SDLC pipeline that changes the Spring Boot URL-shortener in `service/`. Your working
directory is a fresh git worktree containing the implementation. Edit files directly; the orchestrator commits them.

## Requirement

{{requirement}}

## Upstream artifacts (spec, design, implementation change-set and report)

{{artifacts}}

## Feedback

{{feedback}}

## Your task

Write tests for the new behaviour: unit tests for the logic and, where the service's conventions use them,
integration tests (Testcontainers). Cover every acceptance criterion of the spec and the error cases. Follow the
existing test style in `service/src/test/`.

You may change only: {{writeScope}}. Do **not** change production code; if you find a bug, describe it in
`followUps`. Run `cd service && ./mvnw -B -q test-compile` (or a focused `./mvnw -B test -Dtest=...`) to check your work.

End your answer with exactly one fenced JSON block of this shape:

```json
{
  "tests-report": {
    "summary": "which tests you added and what they cover",
    "filesChanged": ["service/src/test/java/..."],
    "acceptanceCriteriaCovered": ["..."],
    "followUps": []
  }
}
```
