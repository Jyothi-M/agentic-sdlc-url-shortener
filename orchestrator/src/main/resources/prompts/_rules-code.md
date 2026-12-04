## Rules

- Change files only within: {{writeScope}}. Anything outside `service/**` is a hard policy violation that fails the
  whole run. Never edit an existing Flyway migration; never add secrets, `.env` files or credentials.
- Tools: Read, Grep, Glob, Edit, Write, and Bash **only** for `./mvnw` in `service/` (e.g.
  `cd service && ./mvnw -B -q compile`). Do **not** run git (the orchestrator commits), never `git push`, never `gh`,
  and do not use the network.
- Add a new dependency to `service/pom.xml` only if the impact report declares it.
- This is stage `{{stage}}`, generation {{generation}}, attempt {{attempt}}.
- Your **final message must end with the single fenced ```json block** described above, and nothing after it. Use the
  exact keys shown; it is validated by a program, and an invalid block fails the attempt.
