// Small helpers shared by the pages. Everything here that does not touch the DOM is unit tested.

export function fmtBytes(bytes) {
  const n = Number(bytes) || 0;
  if (n < 1024) return `${n} B`;
  const units = ['KB', 'MB', 'GB', 'TB'];
  let value = n / 1024;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit += 1;
  }
  return `${value.toFixed(value >= 100 ? 0 : 1)} ${units[unit]}`;
}

/** "3 min ago", "2 h ago", "5 d ago"; an ISO timestamp or a date in, a short phrase out. */
export function fmtAgo(value, now = Date.now()) {
  if (!value) return '–';
  const then = new Date(value).getTime();
  if (Number.isNaN(then)) return '–';
  const seconds = Math.max(0, Math.round((now - then) / 1000));
  if (seconds < 45) return 'just now';
  if (seconds < 3600) return `${Math.round(seconds / 60)} min ago`;
  if (seconds < 86400) return `${Math.round(seconds / 3600)} h ago`;
  return `${Math.round(seconds / 86400)} d ago`;
}

/** A duration in seconds as "45 s", "12 min", "3.5 h" or "2.1 d". */
export function fmtDuration(seconds) {
  if (seconds === null || seconds === undefined) return '–';
  const s = Number(seconds);
  if (s < 90) return `${Math.round(s)} s`;
  if (s < 5400) return `${Math.round(s / 60)} min`;
  if (s < 129600) return `${(s / 3600).toFixed(1)} h`;
  return `${(s / 86400).toFixed(1)} d`;
}

export function fmtDateTime(value) {
  if (!value) return '–';
  const d = new Date(value);
  return Number.isNaN(d.getTime()) ? '–' : d.toLocaleString();
}

/** "linux/amd64", with "any" shown as a wildcard. */
export function platformLabel(os, arch) {
  const o = !os || os === 'any' ? '*' : os;
  const a = !arch || arch === 'any' ? '*' : arch;
  return o === '*' && a === '*' ? 'any platform' : `${o}/${a}`;
}

/** Splits "a, b\nc" into trimmed, non-empty items. */
export function splitList(text) {
  return String(text || '')
    .split(/[\n,]/)
    .map((item) => item.trim())
    .filter(Boolean);
}

/** A tool-name slug like the server's Names.normalize. */
export function slug(text) {
  return String(text || '')
    .trim()
    .toLowerCase()
    .replace(/[^a-z0-9.+]+/g, '-')
    .replace(/-{2,}/g, '-')
    .replace(/^-+|-+$/g, '');
}

/** The Bootstrap-ish colour class of a status word. */
export function statusBadge(status) {
  switch (status) {
    case 'APPROVED':
    case 'FULFILLED':
    case 'COMPLETED':
    case 'DONE':
      return 'badge-good';
    case 'DISCOVERED':
    case 'PENDING':
    case 'ABORTED':
      return 'badge-warn';
    case 'REVOKED':
    case 'REJECTED':
    case 'FAILED':
      return 'badge-bad';
    default:
      return 'badge';
  }
}

export function basePath() {
  const meta = typeof document === 'undefined' ? null : document.querySelector('meta[name="gofer-base-path"]');
  return meta ? meta.content.replace(/\/$/, '') : '';
}

function readCookie(name) {
  const match = document.cookie.split('; ').find((c) => c.startsWith(`${name}=`));
  return match ? decodeURIComponent(match.split('=')[1]) : '';
}

/** fetch() for the admin API: base path, CSRF header, JSON in and out, errors as exceptions. */
export async function api(path, { method = 'GET', body, form } = {}) {
  const headers = { Accept: 'application/json' };
  const options = { method, headers, credentials: 'same-origin' };
  if (method !== 'GET') headers['X-XSRF-TOKEN'] = readCookie('XSRF-TOKEN');
  if (form) {
    options.body = form;
  } else if (body !== undefined) {
    headers['Content-Type'] = 'application/json';
    options.body = JSON.stringify(body);
  }
  const response = await fetch(basePath() + path, options);
  if (response.redirected && response.url.includes('/login')) {
    window.location.href = response.url;
    throw new Error('Your session expired. Please sign in again.');
  }
  const text = await response.text();
  let data = null;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    data = null;
  }
  if (!response.ok) {
    throw new Error((data && data.message) || `${response.status} ${response.statusText}`);
  }
  return data;
}

export async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    const area = document.createElement('textarea');
    area.value = text;
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    let ok = false;
    try {
      ok = document.execCommand('copy');
    } catch {
      ok = false;
    }
    area.remove();
    return ok;
  }
}
