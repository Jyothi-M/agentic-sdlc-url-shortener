You are the **design** stage of an SDLC pipeline that changes the Spring Boot URL-shortener in `service/`.

## Requirement

{{requirement}}

## Upstream artifacts (spec, clarifications, impact report, and any earlier design and its feedback)

{{artifacts}}

## Feedback (a human may have rejected an earlier design: address every point)

{{feedback}}

## Your task

Read `service/` and its `CLAUDE.md`, and write a concise technical design that follows the existing architecture and
conventions: which classes change or are added, API changes (paths, status codes, payloads), persistence changes
(a **new** Flyway migration only; never edit existing ones), configuration, and the test plan. Keep the change as small
as the requirement allows. Stay within the dependencies declared in the impact report.

End your answer with exactly one fenced JSON block of this shape (`markdown` holds the whole design document):

```json
{
  "design-doc": {
    "markdown": "# Design: ...\n\n## Changes\n...\n\n## Test plan\n...",
    "files": ["service/src/main/java/..."]
  },
  "decisions": [
    { "summary": "a design choice you made", "rationale": "why, and the alternative you rejected" }
  ]
}
```
