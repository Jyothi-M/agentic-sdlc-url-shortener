// Thin client for the orchestrator REST API (docs/ARCHITECTURE.md §16). Every non-2xx response is turned into
// an ApiError carrying the RFC 7807 ProblemDetail the server sent (or a synthesized one), so callers can show it.

const ACTOR_KEY = 'sdlc.actor';

export function getActor() {
    return localStorage.getItem(ACTOR_KEY) || '';
}

export function setActor(name) {
    if (name) localStorage.setItem(ACTOR_KEY, name);
    else localStorage.removeItem(ACTOR_KEY);
}

export class ApiError extends Error {
    constructor(problem) {
        super(problem.detail || problem.title || `HTTP ${problem.status}`);
        this.problem = problem;
        this.status = problem.status;
    }
}

async function request(method, path, body) {
    const headers = { Accept: 'application/json, application/problem+json' };
    const init = { method, headers, cache: 'no-store' };
    if (body !== undefined) {
        headers['Content-Type'] = 'application/json';
        init.body = JSON.stringify(body);
    }
    if (method !== 'GET') {
        const actor = getActor();
        if (actor) headers['X-Actor'] = actor;
    }

    let res;
    try {
        res = await fetch(path, init);
    } catch (e) {
        throw new ApiError({
            status: 0,
            title: 'Network error',
            detail: `${method} ${path} did not reach the orchestrator: ${e.message}`,
        });
    }

    const text = await res.text();
    let data = null;
    if (text) {
        try {
            data = JSON.parse(text);
        } catch {
            data = text;
        }
    }
    if (!res.ok) throw new ApiError(toProblem(res, method, path, data));
    return data;
}

function toProblem(res, method, path, data) {
    if (data && typeof data === 'object' && !Array.isArray(data)) {
        return { ...data, status: data.status ?? res.status, title: data.title || res.statusText || 'Request failed' };
    }
    return {
        status: res.status,
        title: res.statusText || 'Request failed',
        detail: typeof data === 'string' && data.trim() ? data.slice(0, 500) : `${method} ${path} returned ${res.status}`,
        instance: path,
    };
}

const enc = encodeURIComponent;
const runPath = (id) => `/api/v1/runs/${enc(id)}`;

export const api = {
    listRuns: () => request('GET', '/api/v1/runs'),
    startRun: (requirement) => request('POST', '/api/v1/runs', { requirement }),
    getRun: (id) => request('GET', runPath(id)),
    getAudit: (id) => request('GET', `${runPath(id)}/audit`),
    verifyAudit: (id) => request('GET', `${runPath(id)}/audit/verify`),
    approve: (id, stageId, comment) => request('POST', `${runPath(id)}/stages/${enc(stageId)}/approve`, { comment }),
    reject: (id, stageId, feedback, mode) =>
        request('POST', `${runPath(id)}/stages/${enc(stageId)}/reject`, { feedback, mode }),
    answer: (id, answers) => request('POST', `${runPath(id)}/clarifications`, { answers }),
    stop: (id) => request('POST', `${runPath(id)}/stop`),
    metricsSummary: (since) => request('GET', `/api/v1/metrics/summary?since=${enc(since)}`),
};
