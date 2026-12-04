// Metrics page: GET /api/v1/metrics/summary?since=… (docs/ARCHITECTURE.md §15).

import { api } from './api.js';
import { DEFAULT_DAG } from './dag.js';
import { el, fmtDuration, problemCard, replace, stateBadge } from './ui.js';

const KNOWN = ['successRate', 'retriesPerRun', 'fallbacksPerRun', 'replansPerRun', 'rollbackFrequency', 'mttr',
    'unrecoveredFailures', 'endToEndLatency', 'stageLatency', 'runsByOutcome', 'since', 'terminalRuns', 'totalRuns'];

export function metricsView(root) {
    const since = el('select', {}, ['24h', '7d', '30d', '90d'].map((v) => el('option', { value: v, selected: v === '30d' }, v)));
    const body = el('div', {}, el('p', { class: 'muted' }, 'Loading metrics…'));
    const reload = el('button', { type: 'button' }, 'Refresh');

    const load = async () => {
        reload.disabled = true;
        try {
            renderSummary(body, await api.metricsSummary(since.value));
        } catch (err) {
            replace(body, problemCard(err, 'loading the metrics summary'));
        } finally {
            reload.disabled = false;
        }
    };
    since.addEventListener('change', load);
    reload.addEventListener('click', load);

    replace(root,
        el('div', { class: 'page-head' }, el('h1', {}, 'Metrics'),
            el('div', { class: 'inline' }, el('label', { class: 'small' }, 'Since ', since), reload)),
        el('p', { class: 'muted small' }, 'Computed from persisted runs, so it survives restarts. Live meters are at ',
            el('a', { href: '/actuator/metrics' }, '/actuator/metrics'), '.'),
        body);
    load();
    return () => {};
}

const pct = (v) => (typeof v === 'number' ? `${(v <= 1 ? v * 100 : v).toFixed(1)}%` : '–');
const num = (v) => (typeof v === 'number' ? (Number.isInteger(v) ? String(v) : v.toFixed(2)) : v ?? '–');

function tile(label, value, hint) {
    return el('div', { class: 'tile' }, el('div', { class: 'tile-value' }, value), el('div', { class: 'tile-label' }, label),
        hint ? el('div', { class: 'small muted' }, hint) : null);
}

function renderSummary(host, m) {
    m ||= {};
    const rollback = m.rollbackFrequency;
    const rollbackValue = rollback && typeof rollback === 'object' ? rollback.rate ?? rollback.frequency : rollback;
    const rollbackTotal = rollback && typeof rollback === 'object' ? rollback.total ?? rollback.compensations : m.totalCompensations;
    const mttr = m.mttr && typeof m.mttr === 'object' ? m.mttr : { mean: m.mttr };

    const tiles = el('div', { class: 'tiles' },
        tile('Success rate', pct(m.successRate), 'succeeded / terminal runs'),
        tile('Retries per run', num(m.retriesPerRun)),
        tile('Fallbacks per run', num(m.fallbacksPerRun)),
        tile('Re-plans per run', num(m.replansPerRun)),
        tile('Rollback frequency', pct(rollbackValue), rollbackTotal !== undefined ? `${rollbackTotal} compensations` : 'runs with a compensation'),
        tile('MTTR', fmtDuration(mttr.mean ?? mttr.value, 'mttr') || '–', 'failed attempt → next success of the stage'),
        tile('Unrecovered failures', num(m.unrecoveredFailures ?? mttr.unrecovered)));

    replace(host, tiles,
        el('div', { class: 'grid-2' },
            el('section', { class: 'card' }, el('h2', {}, 'Runs by outcome'), outcomes(m.runsByOutcome)),
            el('section', { class: 'card' }, el('h2', {}, 'End-to-end latency'), e2e(m.endToEndLatency))),
        el('section', { class: 'card' }, el('h2', {}, 'Stage latency (successful attempts)'), stageLatency(m.stageLatency)),
        other(m));
}

function outcomes(byOutcome) {
    const entries = Object.entries(byOutcome || {});
    if (!entries.length) return el('p', { class: 'muted' }, 'No terminal runs in this window.');
    const max = Math.max(1, ...entries.map(([, n]) => n));
    return el('div', { class: 'bars' }, entries.map(([state, n]) => el('div', { class: 'bar-row' },
        stateBadge(state.toUpperCase()),
        el('div', { class: 'bar-track' }, el('div', { class: `bar state-${state.toUpperCase()}`, style: `width:${(n / max) * 100}%` })),
        el('span', { class: 'num' }, n))));
}

const LATENCY_COLS = ['p50', 'p95', 'max'];

function e2e(latency) {
    if (!latency) return el('p', { class: 'muted' }, 'No data.');
    // Either {withHumanWait: {p50,…}, withoutHumanWait: {…}} or a flat {p50,…}.
    const rows = Object.entries(latency).every(([, v]) => v && typeof v === 'object')
        ? Object.entries(latency)
        : [['all', latency]];
    const label = (k) => ({ withHumanWait: 'including human wait', withoutHumanWait: 'excluding human wait' }[k] ?? k);
    return el('table', { class: 'table' },
        el('thead', {}, el('tr', {}, el('th', {}, ''), LATENCY_COLS.map((c) => el('th', { class: 'num' }, c)))),
        el('tbody', {}, rows.map(([k, v]) => el('tr', {}, el('td', {}, label(k)),
            LATENCY_COLS.map((c) => el('td', { class: 'num' }, fmtDuration(v[c] ?? v[`${c}Ms`], v[c] !== undefined ? c : `${c}Ms`) || '–'))))));
}

function stageLatency(byStage) {
    let entries = Array.isArray(byStage)
        ? byStage.map((s) => [s.stageId ?? s.stage ?? s.id, s])
        : Object.entries(byStage || {});
    if (!entries.length) return el('p', { class: 'muted' }, 'No successful stage attempts in this window.');
    const order = new Map(DEFAULT_DAG.map(([id], i) => [id, i]));
    entries = entries.sort(([a], [b]) => (order.get(a) ?? 99) - (order.get(b) ?? 99));
    const cols = ['p50', 'p95'];
    return el('table', { class: 'table' },
        el('thead', {}, el('tr', {}, el('th', {}, 'Stage'), cols.map((c) => el('th', { class: 'num' }, c)))),
        el('tbody', {}, entries.map(([id, v]) => el('tr', {}, el('td', { class: 'mono' }, id),
            cols.map((c) => el('td', { class: 'num' }, fmtDuration(v?.[c] ?? v?.[`${c}Ms`], v?.[c] !== undefined ? c : `${c}Ms`) || '–'))))));
}

function other(m) {
    const rest = Object.entries(m).filter(([k]) => !KNOWN.includes(k));
    if (!rest.length) return null;
    return el('section', { class: 'card' }, el('h2', {}, 'Other fields'),
        el('pre', {}, JSON.stringify(Object.fromEntries(rest), null, 2)));
}
