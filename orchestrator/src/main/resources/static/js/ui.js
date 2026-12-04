// DOM and formatting helpers. Server text is only ever inserted as text nodes (never via innerHTML).

export function el(tag, attrs = {}, ...children) {
    const node = document.createElement(tag);
    for (const [key, value] of Object.entries(attrs || {})) {
        if (value === undefined || value === null || value === false) continue;
        if (key === 'class') node.className = value;
        else if (key === 'dataset') Object.assign(node.dataset, value);
        else if (key.startsWith('on') && typeof value === 'function') node.addEventListener(key.slice(2), value);
        else if (value === true) node.setAttribute(key, '');
        else node.setAttribute(key, String(value));
    }
    append(node, children);
    return node;
}

function append(node, children) {
    for (const child of children) {
        if (child === undefined || child === null || child === false) continue;
        if (Array.isArray(child)) append(node, child);
        else node.append(child instanceof Node ? child : document.createTextNode(String(child)));
    }
}

export function replace(node, ...children) {
    node.replaceChildren();
    append(node, children);
    return node;
}

// ---- ProblemDetail rendering -------------------------------------------------------------------------------

const STANDARD_FIELDS = new Set(['type', 'title', 'status', 'detail', 'instance']);

/** Renders a ProblemDetail (or any error) as a card: status, title, detail, then every extension member. */
export function problemCard(error, context, onDismiss) {
    const p = error?.problem || { title: error?.name || 'Error', detail: error?.message || String(error) };
    const extras = Object.entries(p).filter(([k, v]) => !STANDARD_FIELDS.has(k) && v !== undefined && v !== null);
    return el('div', { class: 'problem', role: 'alert' },
        el('div', { class: 'problem-head' },
            el('strong', {}, p.status ? `${p.status} ${p.title || ''}` : p.title || 'Error'),
            context ? el('span', { class: 'muted' }, ` while ${context}`) : null,
            onDismiss ? el('button', { class: 'link dismiss', type: 'button', title: 'Dismiss', onclick: onDismiss }, '×') : null),
        p.detail ? el('p', {}, p.detail) : null,
        (p.type && p.type !== 'about:blank') || p.instance || extras.length
            ? el('dl', { class: 'problem-fields' },
                p.type && p.type !== 'about:blank' ? [el('dt', {}, 'type'), el('dd', {}, p.type)] : null,
                p.instance ? [el('dt', {}, 'instance'), el('dd', {}, p.instance)] : null,
                extras.map(([k, v]) => [el('dt', {}, k), el('dd', {}, typeof v === 'object' ? el('pre', {}, JSON.stringify(v, null, 2)) : String(v))]))
            : null);
}

/** Shows an error in the global banner area. Repeated identical errors (e.g. while polling) are shown once. */
export function showProblem(error, context) {
    const host = document.getElementById('problems');
    const p = error?.problem || {};
    const key = `${context}|${p.status}|${p.title}|${p.detail || error?.message}`;
    if ([...host.children].some((c) => c.dataset.key === key)) return;
    const card = problemCard(error, context, () => card.remove());
    card.dataset.key = key;
    host.append(card);
    console.error(context, error);
}

export function clearProblems() {
    replace(document.getElementById('problems'));
}

export function toast(message) {
    const node = el('div', { class: 'toast' }, message);
    document.getElementById('toasts').append(node);
    setTimeout(() => node.remove(), 4000);
}

// ---- Formatting -------------------------------------------------------------------------------------------

export const TERMINAL_RUN_STATES = new Set(['SUCCEEDED', 'FAILED', 'HALTED', 'ROLLED_BACK']);

export function stateBadge(state) {
    const s = state || 'UNKNOWN';
    return el('span', { class: `badge state-${s}` }, s.replaceAll('_', ' '));
}

export function fmtTime(value) {
    if (!value) return '';
    const d = new Date(value);
    return Number.isNaN(d.getTime()) ? String(value) : d.toLocaleString();
}

/** Milliseconds → "1h 2m", "3m 4s", "5.2s", "120ms". */
export function fmtMillis(ms) {
    if (ms === undefined || ms === null || Number.isNaN(ms)) return '';
    if (ms < 1000) return `${Math.round(ms)}ms`;
    const s = ms / 1000;
    if (s < 60) return `${s.toFixed(s < 10 ? 1 : 0)}s`;
    const m = Math.floor(s / 60);
    if (m < 60) return `${m}m ${Math.round(s % 60)}s`;
    const h = Math.floor(m / 60);
    if (h < 48) return `${h}h ${m % 60}m`;
    return `${Math.floor(h / 24)}d ${h % 24}h`;
}

/**
 * A duration as the API may send it: an ISO-8601 string ("PT1M30S"), a number of seconds (Jackson's default
 * for java.time.Duration), or a number of milliseconds when the field name ends in "Ms"/"Millis".
 */
export function toMillis(value, key = '') {
    if (value === undefined || value === null || value === '') return null;
    if (typeof value === 'number') return /(Ms|Millis)$/.test(key) ? value : value * 1000;
    if (typeof value === 'string') {
        const m = value.match(/^P(?:(\d+(?:\.\d+)?)D)?(?:T(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(-?\d+(?:\.\d+)?)S)?)?$/);
        if (m) {
            const [, d = 0, h = 0, min = 0, sec = 0] = m;
            return (((+d * 24 + +h) * 60 + +min) * 60 + +sec) * 1000;
        }
        const n = Number(value);
        if (!Number.isNaN(n)) return toMillis(n, key);
    }
    return null;
}

export function fmtDuration(value, key) {
    const ms = toMillis(value, key);
    return ms === null ? (value === null || value === undefined ? '' : String(value)) : fmtMillis(ms);
}

export function shortId(id) {
    const s = String(id ?? '');
    return s.length > 12 ? `${s.slice(0, 8)}…` : s;
}

// ---- Runs this browser has seen (fallback when the list endpoint is unavailable) ----------------------

const RECENT_KEY = 'sdlc.recentRuns';

export function recentRuns() {
    try {
        return JSON.parse(localStorage.getItem(RECENT_KEY)) || [];
    } catch {
        return [];
    }
}

export function rememberRun(id) {
    if (!id) return;
    const ids = [String(id), ...recentRuns().filter((r) => r !== String(id))].slice(0, 25);
    localStorage.setItem(RECENT_KEY, JSON.stringify(ids));
}

export function forgetRun(id) {
    localStorage.setItem(RECENT_KEY, JSON.stringify(recentRuns().filter((r) => r !== String(id))));
}

/** Accepts a bare array, a Spring Page ({content: [...]}) or {runs|items|events: [...]}. */
export function asList(data, ...keys) {
    if (Array.isArray(data)) return data;
    for (const k of ['content', 'items', ...keys]) if (Array.isArray(data?.[k])) return data[k];
    return [];
}

export function runIdOf(run) {
    return run?.id ?? run?.runId;
}
