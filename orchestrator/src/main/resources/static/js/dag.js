// Renders a run's DAG coloured by stage state. Uses Mermaid from cdn.jsdelivr.net when it can be loaded and
// falls back to a plain layered layout (no network needed) when it can't.

import { el, replace } from './ui.js';

const MERMAID_URL = 'https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.esm.min.mjs';

/** workflows/sdlc.yml, used when the run response doesn't carry each stage's dependsOn. Keep in sync. */
export const DEFAULT_DAG = [
    ['intake', []],
    ['ambiguity-check', ['intake']],
    ['impact-analysis', ['ambiguity-check']],
    ['design', ['impact-analysis']],
    ['design-approval', ['design']],
    ['implementation', ['design-approval']],
    ['tests', ['implementation']],
    ['docs', ['implementation']],
    ['policy-scan', ['implementation']],
    ['join', ['tests', 'docs', 'policy-scan']],
    ['validation', ['join']],
    ['release-readiness', ['validation']],
    ['final-approval', ['release-readiness']],
];

// Fill / stroke per state; mirrored in dashboard.css (.state-*).
const STATE_STYLE = {
    PENDING: ['#f1f3f5', '#adb5bd'],
    READY: ['#e7f1ff', '#4c8bf5'],
    RUNNING: ['#cfe2ff', '#0b5ed7'],
    AWAITING_APPROVAL: ['#fff3cd', '#b58900'],
    AWAITING_CLARIFICATION: ['#fff3cd', '#b58900'],
    SUCCEEDED: ['#d1e7dd', '#2e7d32'],
    FAILED: ['#f8d7da', '#c62828'],
    SKIPPED: ['#f8f9fa', '#ced4da'],
    INVALIDATED: ['#e9ecef', '#6c757d'],
    ROLLED_BACK: ['#e8dcf5', '#6f42c1'],
    UNKNOWN: ['#ffffff', '#adb5bd'],
};

/** stages: [{id, state, generation, dependsOn?}] (latest generation per id). Returns [[id, deps], ...]. */
export function graphOf(stages) {
    const byId = new Map(stages.map((s) => [s.id, s]));
    const haveDeps = stages.some((s) => Array.isArray(s.dependsOn));
    const graph = haveDeps
        ? stages.map((s) => [s.id, (s.dependsOn || []).filter((d) => byId.has(d))])
        : DEFAULT_DAG.map(([id, deps]) => [id, [...deps]]); // stages not created yet are drawn as PENDING
    const known = new Set(graph.map(([id]) => id));
    for (const s of stages) if (!known.has(s.id)) graph.push([s.id, []]);
    return graph;
}

function mermaidText(s) {
    return String(s).replace(/[^A-Za-z0-9 _.:\-/]/g, (c) => `#${c.charCodeAt(0)};`);
}

export function mermaidDefinition(stages) {
    const byId = new Map(stages.map((s) => [s.id, s]));
    const graph = graphOf(stages);
    const nodeId = new Map(graph.map(([id], i) => [id, `n${i}`]));
    const lines = ['flowchart TD'];
    for (const [id] of graph) {
        const s = byId.get(id) || { state: 'PENDING' };
        const state = STATE_STYLE[s.state] ? s.state : 'UNKNOWN';
        const sub = [s.state || 'PENDING', s.generation > 1 ? `gen ${s.generation}` : null].filter(Boolean).join(' · ');
        lines.push(`    ${nodeId.get(id)}["<b>${mermaidText(id)}</b><br/><small>${mermaidText(sub.replaceAll('_', ' '))}</small>"]:::${state}`);
    }
    for (const [id, deps] of graph) for (const d of deps) lines.push(`    ${nodeId.get(d)} --> ${nodeId.get(id)}`);
    for (const [state, [fill, stroke]] of Object.entries(STATE_STYLE)) {
        const extra = state === 'RUNNING' ? ',stroke-width:3px' : state === 'SKIPPED' ? ',stroke-dasharray:4 3' : '';
        lines.push(`    classDef ${state} fill:${fill},stroke:${stroke},color:#212529${extra}`);
    }
    return lines.join('\n');
}

let mermaidPromise;
function loadMermaid() {
    mermaidPromise ??= import(MERMAID_URL)
        .then(({ default: mermaid }) => {
            mermaid.initialize({ startOnLoad: false, securityLevel: 'strict', theme: 'neutral', flowchart: { useMaxWidth: true } });
            return mermaid;
        })
        .catch((e) => {
            console.warn('Mermaid unavailable, using the built-in layout', e);
            return null;
        });
    return mermaidPromise;
}

let renderSeq = 0;

/** Re-renders only when the definition changed, so polling doesn't flicker. */
export async function renderDag(container, stages) {
    const def = mermaidDefinition(stages);
    if (container.dataset.def === def) return;
    container.dataset.def = def;
    if (!container.firstChild) renderFallback(container, stages);

    const mermaid = await loadMermaid();
    if (container.dataset.def !== def) return; // a newer render started meanwhile
    if (!mermaid) {
        renderFallback(container, stages);
        return;
    }
    try {
        const { svg } = await mermaid.render(`dag-svg-${++renderSeq}`, def);
        if (container.dataset.def !== def) return;
        container.innerHTML = svg; // Mermaid output with securityLevel 'strict'; labels were escaped above
    } catch (e) {
        console.warn('Mermaid render failed, using the built-in layout', e);
        renderFallback(container, stages);
    }
}

/** Layered layout: one row per topological level. */
function renderFallback(container, stages) {
    const byId = new Map(stages.map((s) => [s.id, s]));
    const graph = graphOf(stages);
    const level = new Map();
    const deps = new Map(graph);
    const depth = (id, seen = new Set()) => {
        if (level.has(id)) return level.get(id);
        if (seen.has(id)) return 0;
        seen.add(id);
        const d = Math.max(-1, ...(deps.get(id) || []).map((p) => depth(p, seen))) + 1;
        level.set(id, d);
        return d;
    };
    graph.forEach(([id]) => depth(id));
    const rows = [];
    for (const [id] of graph) (rows[level.get(id)] ||= []).push(id);
    replace(container, el('div', { class: 'dag-fallback' },
        rows.map((ids) => el('div', { class: 'dag-row' },
            ids.map((id) => {
                const s = byId.get(id) || { state: 'PENDING' };
                return el('div', { class: `dag-node state-${s.state}`, title: `depends on: ${(deps.get(id) || []).join(', ') || 'nothing'}` },
                    el('strong', {}, id), el('small', {}, `${(s.state || 'PENDING').replaceAll('_', ' ')}${s.generation > 1 ? ` · gen ${s.generation}` : ''}`));
            })))));
}

export function dagLegend() {
    return el('div', { class: 'legend' },
        Object.keys(STATE_STYLE).filter((s) => s !== 'UNKNOWN' && s !== 'AWAITING_CLARIFICATION')
            .map((s) => el('span', { class: `badge state-${s}` }, s.replaceAll('_', ' '))));
}
