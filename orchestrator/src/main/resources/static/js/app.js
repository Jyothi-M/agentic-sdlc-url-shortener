// Hash router: #/runs, #/runs/{id}, #/metrics. Each view returns a cleanup function that stops its polling.

import { getActor, setActor } from './api.js';
import { metricsView } from './metrics.js';
import { runDetailView } from './run-detail.js';
import { runsView } from './runs.js';
import { clearProblems } from './ui.js';

const view = document.getElementById('view');
let cleanup = () => {};

function route() {
    cleanup();
    clearProblems();
    const hash = location.hash.replace(/^#\/?/, '');
    const [page, ...rest] = hash.split('/');
    let nav = 'runs';
    if (page === 'runs' && rest.length && rest[0]) {
        cleanup = runDetailView(view, decodeURIComponent(rest.join('/')));
    } else if (page === 'metrics') {
        nav = 'metrics';
        cleanup = metricsView(view);
    } else {
        if (page !== 'runs') history.replaceState(null, '', '#/runs');
        cleanup = runsView(view);
    }
    document.querySelectorAll('[data-nav]').forEach((a) => a.classList.toggle('active', a.dataset.nav === nav));
}

const actor = document.getElementById('actor');
actor.value = getActor();
actor.addEventListener('change', () => setActor(actor.value.trim()));

window.addEventListener('hashchange', route);
route();
