-- Usage reported by headless Claude Code (claude -p --output-format json) for each attempt.
alter table stage_attempt add column cost_usd          double precision;
alter table stage_attempt add column agent_duration_ms bigint  not null default 0;
alter table stage_attempt add column num_turns         integer not null default 0;
