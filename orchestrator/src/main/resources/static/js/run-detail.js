// Run detail: header and budgets, Stop, the DAG coloured by stage state, pending approval/clarification forms,
// the stage table, and the audit trail with chain verification. Refreshes every 2 s while the run is live.

import { api } from './api.js';
import { dagLegend, graphOf, renderDag } from './dag.js';
import {
    TERMINAL_RUN_STATES, asList, el, fmtDuration, fmtMillis, fmtTime, problemCard, rememberRun, replace, showProblem,
    stateBadge, toast, toMillis,
} from './ui.js';

const REFRESH_MS = 2000;

// Where "reject with feedback" re-plans from, per workflows/sdlc.yml; shown when the API doesn't say.
const REWORK_TARGET = { 'design-approval': 'design', 'final-approval': 'implementation', 'policy-scan': 'implementation' };

export function runDetailView(root, runId) {
    rememberRun(runId);

    const header = el('section', { class: 'card run-header' }, el('p', { class: 'muted' }, 'Loading run…'));
    const dagHost = el('div', { class: 'dag' });
    const pendingHost = el('section');
    const stagesHost = el('div');
    const auditHost = el('div');
    const verifyHost = el('div');
    const updated = el('span', { class: 'muted small' });
    const autoRefresh = el('input', { type: 'checkbox', checked: true });

    const stopButton = el('button', { type: 'button', class: 'danger', disabled: true }, 'Stop run');
    stopButton.addEventListener('click', async () => {
        if (!confirm('Safe-stop this run? Running agents are cancelled, compensations run, and the run ends HALTED.')) return;
        stopButton.disabled = true;
        try {
            await api.stop(runId);
            toast('Stop requested');
            await refresh();
        } catch (err) {
            showProblem(err, 'stopping the run');
            stopButton.disabled = false;
        }
    });

    const verifyButton = el('button', { type: 'button' }, 'Verify chain');
    let lastVerify = null;
    verifyButton.addEventListener('click', async () => {
        verifyButton.disabled = true;
        try {
            lastVerify = await api.verifyAudit(runId);
            renderVerify(verifyHost, lastVerify, current);
            markInvalidRow(auditHost, lastVerify);
        } catch (err) {
            replace(verifyHost, problemCard(err, 'verifying the audit chain'));
        } finally {
            verifyButton.disabled = false;
        }
    });
    const reloadAuditButton = el('button', { type: 'button', class: 'link' }, 'Reload');
    reloadAuditButton.addEventListener('click', () => loadAudit(true));

    replace(root,
        el('div', { class: 'page-head' },
            el('h1', {}, el('a', { href: '#/runs', class: 'crumb' }, 'Runs'), ' / ', el('span', { class: 'mono' }, runId)),
            el('div', { class: 'inline' },
                el('label', { class: 'small' }, autoRefresh, ` Auto-refresh (${REFRESH_MS / 1000}s)`), updated, stopButton)),
        header,
        pendingHost,
        el('section', { class: 'card' }, el('div', { class: 'section-head' }, el('h2', {}, 'DAG'), dagLegend()), dagHost),
        el('section', { class: 'card' }, el('h2', {}, 'Stages'), stagesHost),
        el('section', { class: 'card' },
            el('div', { class: 'section-head' }, el('h2', {}, 'Audit trail'), el('div', { class: 'inline' }, reloadAuditButton, verifyButton)),
            verifyHost, auditHost));

    let current = null;
    let stopped = false;
    let timer;
    let auditSignature = null;
    let pendingKey = null;

    async function loadAudit(force) {
        const signature = current
            ? String(current.auditEventCount ?? current.auditHeadHash ?? JSON.stringify([current.state, current.stages]))
            : null;
        if (!force && signature === auditSignature) return;
        try {
            const events = asList(await api.getAudit(runId), 'events');
            auditSignature = signature;
            renderAudit(auditHost, events);
            if (lastVerify) markInvalidRow(auditHost, lastVerify);
        } catch (err) {
            replace(auditHost, problemCard(err, 'loading the audit trail'));
        }
    }

    async function refresh() {
        let run;
        try {
            run = await api.getRun(runId);
        } catch (err) {
            if (!current) replace(header, problemCard(err, `loading run ${runId}`));
            else showProblem(err, 'refreshing the run');
            return;
        }
        current = run;
        const all = normalizeStages(run);
        const latest = latestGenerations(all);
        const terminal = TERMINAL_RUN_STATES.has(run.state);

        renderHeader(header, run);
        stopButton.disabled = terminal;
        renderDag(dagHost, latest).catch((e) => console.error(e));
        renderStages(stagesHost, all, latest);

        const checkpoints = terminal ? [] : checkpointsOf(run, latest);
        const key = JSON.stringify(checkpoints.map((c) => [c.kind, c.stageId, c.generation, c.questions.map((q) => q.id)]));
        if (key !== pendingKey) {
            pendingKey = key;
            renderPending(pendingHost, checkpoints, runId, async () => {
                pendingKey = null;
                await refresh();
            });
        }

        await loadAudit(false);
        updated.textContent = `updated ${new Date().toLocaleTimeString()}`;
        if (terminal && autoRefresh.checked) {
            autoRefresh.checked = false;
            updated.textContent += ' · run finished, auto-refresh off';
        }
    }

    const tick = async () => {
        if (!stopped && autoRefresh.checked && !document.hidden) await refresh();
        if (!stopped) timer = setTimeout(tick, REFRESH_MS);
    };
    refresh().then(() => {
        if (!stopped) timer = setTimeout(tick, REFRESH_MS);
    });

    return () => {
        stopped = true;
        clearTimeout(timer);
    };
}

// ---- Normalisation (tolerant of field-name variants until the API lands) -----------------------------------

function normalizeStages(run) {
    return asList(run.stages ?? []).map((s) => {
        const attempts = Array.isArray(s.attempts) ? s.attempts : [];
        const last = attempts[attempts.length - 1];
        const startedAt = s.startedAt ?? attempts[0]?.startedAt;
        const finishedAt = s.finishedAt ?? (s.state === 'RUNNING' ? null : last?.finishedAt);
        let durationMs = toMillis(s.durationMs, 'durationMs') ?? toMillis(s.duration, 'duration');
        if (durationMs === null && startedAt) {
            const end = finishedAt ? Date.parse(finishedAt) : s.state === 'RUNNING' ? Date.now() : NaN;
            const ms = end - Date.parse(startedAt);
            if (!Number.isNaN(ms)) durationMs = ms;
        }
        return {
            id: s.stageId ?? s.id ?? s.name,
            state: s.state,
            generation: s.generation ?? 1,
            dependsOn: s.dependsOn,
            attempts,
            attemptCount: Array.isArray(s.attempts) ? attempts.length : (s.attempts ?? s.attemptCount ?? 0),
            agent: last?.agent ?? s.agent,
            fallback: Boolean(last?.fallback),
            startedAt,
            finishedAt,
            durationMs,
            notBefore: s.notBefore,
        };
    });
}

function latestGenerations(stages) {
    const byId = new Map();
    for (const s of stages) {
        const prev = byId.get(s.id);
        if (!prev || s.generation > prev.generation) byId.set(s.id, s);
    }
    return [...byId.values()];
}

function checkpointsOf(run, latest) {
    let cps = run.pendingCheckpoints ?? run.pendingCheckpoint ?? run.pending ?? null;
    if (cps && !Array.isArray(cps)) cps = [cps];
    if (!cps?.length) {
        // Derive from stage states if the response has no explicit checkpoint.
        cps = latest.filter((s) => s.state === 'AWAITING_APPROVAL').map((s) => ({ stageId: s.id, generation: s.generation }));
        if (run.state === 'AWAITING_CLARIFICATION' && !cps.some((c) => c.stageId === 'ambiguity-check')) {
            cps.push({ type: 'CLARIFICATION', stageId: 'ambiguity-check' });
        }
    }
    return cps.map((c) => {
        const questions = (c.questions ?? []).map((q, i) => typeof q === 'string'
            ? { id: `q${i + 1}`, text: q }
            : { id: String(q.id ?? `q${i + 1}`), text: q.text ?? q.question ?? JSON.stringify(q) });
        const clarification = /CLARIF/i.test(String(c.type ?? c.kind ?? '')) || questions.length > 0 || c.stageId === 'ambiguity-check';
        return { ...c, questions, kind: clarification ? 'clarification' : 'approval' };
    });
}

// ---- Rendering -------------------------------------------------------------------------------------------

function renderHeader(host, run) {
    const pr = run.pullRequestUrl ?? run.prUrl ?? run.pullRequest?.url;
    const reason = run.reason ?? run.stateReason ?? run.haltReason ?? run.failureReason;
    const facts = [
        ['Status', stateBadge(run.state)],
        reason ? ['Reason', reason] : null,
        run.workflowName || run.workflowVersion ? ['Workflow', `${run.workflowName ?? 'sdlc'} v${run.workflowVersion ?? '?'}`] : null,
        run.baseRef ? ['Base', el('span', { class: 'mono' }, run.baseRef)] : null,
        run.branch ? ['Branch', el('span', { class: 'mono' }, run.branch)] : null,
        pr && /^https?:\/\//.test(pr) ? ['Pull request', el('a', { href: pr, target: '_blank', rel: 'noopener noreferrer' }, pr)] : null,
        ['Created', fmtTime(run.createdAt)],
        run.finishedAt ? ['Finished', fmtTime(run.finishedAt)] : null,
        run.auditHeadHash ? ['Audit head', el('span', { class: 'mono', title: run.auditHeadHash }, `${run.auditHeadHash.slice(0, 16)}… (${run.auditEventCount ?? '?'} events)`)] : null,
    ].filter(Boolean);

    replace(host,
        el('p', { class: 'requirement-text' }, run.requirement || ''),
        run.cleanupRequired ? el('p', { class: 'note warn' }, 'Cleanup required: a compensation failed. The run report lists what was left behind (branch, PR, worktree).') : null,
        el('div', { class: 'grid-2' },
            el('dl', { class: 'facts' }, facts.map(([k, v]) => [el('dt', {}, k), el('dd', {}, v)])),
            renderBudgets(run)));
}

function renderBudgets(run) {
    const b = run.budgets ?? run.budget;
    const rows = [];
    if (b && typeof b === 'object') {
        for (const [key, v] of Object.entries(b)) {
            if (v && typeof v === 'object') {
                const used = v.used ?? v.spent;
                const max = v.max ?? v.limit;
                const isTime = /time|duration/i.test(key);
                const fmt = (x) => (isTime ? fmtDuration(x, key) : x ?? '?');
                rows.push([key, `${fmt(used)} / ${fmt(max)}`, typeof used === 'number' && typeof max === 'number' && max > 0 ? used / max : null]);
            } else {
                rows.push([key, /time|duration/i.test(key) ? fmtDuration(v, key) : String(v), null]);
            }
        }
    } else {
        for (const key of ['agentCallsUsed', 'retriesUsed', 'replansUsed']) if (run[key] !== undefined) rows.push([key, String(run[key]), null]);
    }
    if (!rows.length) return el('div');
    return el('div', {}, el('h3', {}, 'Budgets used'),
        el('dl', { class: 'facts' }, rows.map(([k, v, ratio]) => [
            el('dt', {}, k),
            el('dd', {}, v, ratio === null ? null : el('meter', { min: 0, max: 1, low: 0.7, high: 0.9, optimum: 0, value: ratio }))])));
}

function renderStages(host, all, latest) {
    const order = new Map(graphOf(latest).map(([id], i) => [id, i]));
    const rows = [...all].sort((a, b) => (order.get(a.id) ?? 99) - (order.get(b.id) ?? 99) || b.generation - a.generation);
    replace(host, el('table', { class: 'table' },
        el('thead', {}, el('tr', {}, ['Stage', 'State', 'Generation', 'Attempts', 'Duration', 'Agent', 'Started'].map((h) => el('th', {}, h)))),
        el('tbody', {}, rows.map((s) => el('tr', { class: s.state === 'INVALIDATED' ? 'invalidated' : null },
            el('td', { class: 'mono' }, s.id),
            el('td', {}, stateBadge(s.state), s.notBefore && s.state === 'READY' ? el('div', { class: 'small muted' }, `retry after ${fmtTime(s.notBefore)}`) : null),
            el('td', { class: 'num' }, s.generation),
            el('td', { class: 'num' }, attemptsCell(s)),
            el('td', { class: 'num nowrap' }, s.durationMs === null ? '' : fmtMillis(s.durationMs), s.state === 'RUNNING' ? el('span', { class: 'muted' }, ' …') : null),
            el('td', { class: 'mono' }, s.agent ?? '', s.fallback ? el('span', { class: 'badge warn' }, 'fallback') : null),
            el('td', { class: 'nowrap' }, fmtTime(s.startedAt)))))));
}

function attemptsCell(s) {
    if (!s.attempts.length) return String(s.attemptCount);
    return el('details', {},
        el('summary', {}, String(s.attemptCount)),
        el('ol', { class: 'attempts' }, s.attempts.map((a) => el('li', {},
            el('span', { class: 'mono' }, a.agent ?? ''), a.fallback ? ' (fallback)' : '', ': ',
            stateBadge(a.outcome ?? (a.finishedAt ? 'DONE' : 'RUNNING')),
            a.failureReason ? el('div', { class: 'small' }, a.failureReason) : null,
            a.startedAt ? el('div', { class: 'small muted' }, fmtTime(a.startedAt), a.finishedAt ? ` → ${fmtTime(a.finishedAt)}` : '') : null))));
}

function renderPending(host, checkpoints, runId, onDone) {
    if (!checkpoints.length) {
        replace(host);
        return;
    }
    replace(host, checkpoints.map((c) => (c.kind === 'clarification'
        ? clarificationPanel(c, runId, onDone)
        : approvalPanel(c, runId, onDone))));
}

function checkpointContext(c) {
    const artifacts = asList(c.artifacts ?? c.artifactVersions ?? []);
    return [
        c.summary ? el('p', {}, c.summary) : null,
        c.since || c.awaitingSince ? el('p', { class: 'small muted' }, `waiting since ${fmtTime(c.since ?? c.awaitingSince)}`) : null,
        artifacts.length ? el('div', {}, el('h3', {}, 'Artifact versions under review'),
            el('ul', { class: 'artifacts' }, artifacts.map((a) => el('li', {},
                el('span', { class: 'mono' }, `${a.key} v${a.version}`),
                a.sha256 ? el('span', { class: 'muted mono small', title: a.sha256 }, ` ${a.sha256.slice(0, 12)}…`) : null,
                a.content !== undefined ? el('details', {}, el('summary', {}, 'content'),
                    el('pre', {}, typeof a.content === 'string' ? a.content : JSON.stringify(a.content, null, 2))) : null)))) : null,
    ];
}

function approvalPanel(c, runId, onDone) {
    const stageId = c.stageId;
    const rework = c.reworkTarget ?? REWORK_TARGET[stageId];
    const approveError = el('div');
    const rejectError = el('div');

    const comment = el('textarea', { rows: 2, placeholder: 'optional comment' });
    const approveForm = el('form', {
        onsubmit: async (e) => {
            e.preventDefault();
            await submit(approveForm, approveError, 'approving', () => api.approve(runId, stageId, comment.value.trim() || null), `Approved ${stageId}`, onDone);
        },
    }, el('h3', {}, 'Approve'), el('label', {}, 'Comment', comment),
    el('div', { class: 'actions' }, el('button', { type: 'submit', class: 'primary' }, 'Approve')), approveError);

    const feedback = el('textarea', { rows: 3, required: true, placeholder: 'what should change, and why' });
    const replan = el('input', { type: 'radio', name: `mode-${stageId}`, value: 'replan', checked: true });
    const abort = el('input', { type: 'radio', name: `mode-${stageId}`, value: 'abort' });
    const rejectForm = el('form', {
        onsubmit: async (e) => {
            e.preventDefault();
            const mode = abort.checked ? 'abort' : 'replan';
            if (mode === 'abort' && !confirm('Reject and abort? Compensations run and the run ends ROLLED_BACK.')) return;
            await submit(rejectForm, rejectError, 'rejecting', () => api.reject(runId, stageId, feedback.value.trim(), mode),
                mode === 'abort' ? `Rejected ${stageId}; run aborting` : `Rejected ${stageId}; re-planning`, onDone);
        },
    }, el('h3', {}, 'Reject with feedback'), el('label', {}, 'Feedback', feedback),
    el('fieldset', { class: 'modes' },
        el('label', {}, replan, ` Re-plan${rework ? ` from ${rework}` : ''}`),
        el('label', {}, abort, ' Abort (roll back the run)')),
    el('div', { class: 'actions' }, el('button', { type: 'submit', class: 'danger' }, 'Reject')), rejectError);

    return el('section', { class: 'card pending' },
        el('h2', {}, 'Approval needed: ', el('span', { class: 'mono' }, stageId), c.generation > 1 ? el('span', { class: 'muted' }, ` (gen ${c.generation})`) : null),
        checkpointContext(c),
        el('div', { class: 'grid-2' }, approveForm, rejectForm));
}

function clarificationPanel(c, runId, onDone) {
    const error = el('div');
    const fields = c.questions.length
        ? c.questions.map((q) => ({ id: q.id, label: q.text, input: el('textarea', { rows: 2, required: true }) }))
        : [{ id: 'general', label: 'The analysis has open questions. Answer them here.', input: el('textarea', { rows: 3, required: true }) }];
    const form = el('form', {
        onsubmit: async (e) => {
            e.preventDefault();
            const answers = Object.fromEntries(fields.map((f) => [f.id, f.input.value.trim()]));
            await submit(form, error, 'answering', () => api.answer(runId, answers), 'Answers sent; re-planning', onDone);
        },
    },
    fields.map((f) => el('label', {}, f.label, f.input)),
    el('div', { class: 'actions' }, el('button', { type: 'submit', class: 'primary' }, 'Answer')), error);

    return el('section', { class: 'card pending' },
        el('h2', {}, 'Clarification needed'),
        checkpointContext(c),
        form);
}

async function submit(form, errorHost, verb, call, successMessage, onDone) {
    replace(errorHost);
    const buttons = form.querySelectorAll('button');
    buttons.forEach((b) => { b.disabled = true; });
    try {
        await call();
        toast(successMessage);
        await onDone();
    } catch (err) {
        if (err.status === 409) {
            // The checkpoint moved on (re-planned, already decided, or no longer waiting). Refreshing re-renders
            // this panel, so report in the persistent banner instead of inline.
            showProblem(err, `${verb}: the checkpoint changed since this page loaded; review the refreshed run and try again`);
            await onDone();
        } else {
            replace(errorHost, problemCard(err, verb));
        }
    } finally {
        buttons.forEach((b) => { b.disabled = false; });
    }
}

function renderAudit(host, events) {
    if (!events.length) {
        replace(host, el('p', { class: 'muted' }, 'No audit events yet.'));
        return;
    }
    replace(host, el('div', { class: 'scroll' }, el('table', { class: 'table audit' },
        el('thead', {}, el('tr', {}, ['Seq', 'Time', 'Actor', 'Type', 'Stage', 'Hash', 'Payload'].map((h) => el('th', {}, h)))),
        el('tbody', {}, events.map((e) => el('tr', { dataset: { seq: String(e.seq) } },
            el('td', { class: 'num' }, e.seq),
            el('td', { class: 'nowrap' }, fmtTime(e.occurredAt ?? e.createdAt)),
            el('td', { class: 'mono' }, e.actor ?? ''),
            el('td', { class: 'mono' }, e.type ?? ''),
            el('td', { class: 'mono nowrap' }, e.stageId ?? '', e.generation ? el('span', { class: 'muted' }, ` g${e.generation}${e.attempt ? `/a${e.attempt}` : ''}`) : null),
            el('td', { class: 'mono small', title: e.hash ?? '' }, e.hash ? `${e.hash.slice(0, 12)}…` : ''),
            el('td', {}, e.payload === undefined || e.payload === null ? '' : el('details', {}, el('summary', {}, 'payload'),
                el('pre', {}, typeof e.payload === 'string' ? e.payload : JSON.stringify(e.payload, null, 2))))))))));
}

function renderVerify(host, v, run) {
    const anchorMismatch = run?.auditHeadHash && v.headHash && run.auditHeadHash !== v.headHash;
    const ok = v.valid && !anchorMismatch;
    replace(host, el('div', { class: `verify ${ok ? 'ok' : 'bad'}`, role: 'status' },
        el('strong', {}, ok ? 'Chain valid' : 'Chain INVALID'),
        ` · ${v.events ?? '?'} events`,
        v.headHash ? [' · head ', el('span', { class: 'mono', title: v.headHash }, `${v.headHash.slice(0, 16)}…`)] : null,
        v.firstInvalidSeq !== undefined && v.firstInvalidSeq !== null ? ` · first invalid seq ${v.firstInvalidSeq}` : null,
        anchorMismatch ? ' · head hash differs from the one stored on the run (events missing from the end?)' : null,
        el('span', { class: 'muted small' }, ` · checked ${new Date().toLocaleTimeString()}`)));
}

function markInvalidRow(host, v) {
    host.querySelectorAll('tr.tampered').forEach((r) => r.classList.remove('tampered'));
    if (v.firstInvalidSeq === undefined || v.firstInvalidSeq === null) return;
    const row = host.querySelector(`tr[data-seq="${CSS.escape(String(v.firstInvalidSeq))}"]`);
    if (row) {
        row.classList.add('tampered');
        row.scrollIntoView({ block: 'nearest' });
    }
}
