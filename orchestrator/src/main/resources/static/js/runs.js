// Runs list: start a run, open one by id, and a table of runs with their status.

import { api } from './api.js';
import {
    asList, el, fmtTime, forgetRun, problemCard, recentRuns, rememberRun, replace, runIdOf, shortId, showProblem,
    stateBadge,
} from './ui.js';

const REFRESH_MS = 5000;

export function runsView(root) {
    const listHost = el('div', { class: 'card' }, el('p', { class: 'muted' }, 'Loading runs…'));
    const updated = el('span', { class: 'muted small' });

    const requirement = el('textarea', { rows: 3, required: true, placeholder: 'e.g. Links should be able to expire' });
    const startError = el('div');
    const startForm = el('form', {
        class: 'card', onsubmit: async (e) => {
            e.preventDefault();
            replace(startError);
            const button = startForm.querySelector('button');
            button.disabled = true;
            try {
                const created = await api.startRun(requirement.value.trim());
                const id = runIdOf(created);
                rememberRun(id);
                location.hash = `#/runs/${encodeURIComponent(id)}`;
            } catch (err) {
                replace(startError, problemCard(err, 'starting the run'));
            } finally {
                button.disabled = false;
            }
        },
    },
    el('h2', {}, 'Start a run'),
    el('label', {}, 'Requirement', requirement),
    el('div', { class: 'actions' }, el('button', { type: 'submit', class: 'primary' }, 'Start run')),
    startError);

    const openId = el('input', { type: 'text', placeholder: 'run id', required: true, spellcheck: 'false' });
    const openForm = el('form', {
        class: 'inline', onsubmit: (e) => {
            e.preventDefault();
            location.hash = `#/runs/${encodeURIComponent(openId.value.trim())}`;
        },
    }, openId, el('button', { type: 'submit' }, 'Open'));

    replace(root,
        el('div', { class: 'page-head' }, el('h1', {}, 'Runs'), openForm),
        el('div', { class: 'grid-2' },
            el('section', {}, el('div', { class: 'section-head' }, el('h2', {}, 'Runs'), updated), listHost),
            startForm));

    let stopped = false;
    let timer;
    const load = async () => {
        try {
            await renderList(listHost);
            updated.textContent = `updated ${new Date().toLocaleTimeString()}`;
        } catch (err) {
            showProblem(err, 'loading runs');
        }
        if (!stopped) timer = setTimeout(load, REFRESH_MS);
    };
    load();
    return () => {
        stopped = true;
        clearTimeout(timer);
    };
}

async function renderList(host) {
    let runs;
    let fallbackNote = null;
    try {
        runs = asList(await api.listRuns(), 'runs');
    } catch (err) {
        // GET /api/v1/runs is the only listing call; without it, show the runs this browser has opened.
        if (err.status !== 404 && err.status !== 405) throw err;
        fallbackNote = el('p', { class: 'note' },
            `The server has no run listing (${err.status}); showing runs opened from this browser.`);
        runs = await Promise.all(recentRuns().map(async (id) => {
            try {
                return await api.getRun(id);
            } catch (e) {
                if (e.status === 404) forgetRun(id);
                return { id, state: e.status === 404 ? 'NOT FOUND' : 'UNREACHABLE', requirement: e.message };
            }
        }));
    }

    runs.sort((a, b) => String(b.createdAt || '').localeCompare(String(a.createdAt || '')));
    if (!runs.length) {
        replace(host, fallbackNote, el('p', { class: 'muted' }, 'No runs yet. Start one with a plain-English requirement.'));
        return;
    }
    replace(host, fallbackNote, el('table', { class: 'table' },
        el('thead', {}, el('tr', {}, ['Run', 'Requirement', 'Status', 'Created', 'Finished'].map((h) => el('th', {}, h)))),
        el('tbody', {}, runs.map((r) => {
            const id = runIdOf(r);
            return el('tr', {},
                el('td', {}, el('a', { href: `#/runs/${encodeURIComponent(id)}`, title: id, class: 'mono' }, shortId(id))),
                el('td', { class: 'requirement' }, r.requirement || ''),
                el('td', {}, stateBadge(r.state), r.cleanupRequired ? el('span', { class: 'badge warn', title: 'Compensation failed; see the run' }, 'cleanup required') : null),
                el('td', { class: 'nowrap' }, fmtTime(r.createdAt)),
                el('td', { class: 'nowrap' }, fmtTime(r.finishedAt)));
        }))));
}
