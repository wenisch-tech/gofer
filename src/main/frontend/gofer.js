import Alpine from 'alpinejs';
import { drawDownloads } from './charts.mjs';
import { renderIcons } from './icons.mjs';
import {
  api, copyText, fmtAgo, fmtBytes, fmtDateTime, fmtDuration, platformLabel, slug, splitList, statusBadge,
  basePath,
} from './util.mjs';

// ── Theme ─────────────────────────────────────────────────────────────────────────────────────

const preferredTheme = (() => {
  try {
    return localStorage.getItem('gofer-theme') || 'light';
  } catch {
    return 'light';
  }
})();

function applyTheme(theme) {
  document.documentElement.setAttribute('data-theme', theme);
  document.dispatchEvent(new CustomEvent('gofer:themechange', { detail: { theme } }));
}
applyTheme(preferredTheme);

function refreshIcons() {
  renderIcons();
  document.querySelectorAll('.btn-icon[title]:not([aria-label])').forEach((button) => {
    button.setAttribute('aria-label', button.title);
  });
}
window.refreshIcons = refreshIcons;

// ── Live events ───────────────────────────────────────────────────────────────────────────────

/** One EventSource per page; components listen on `window.goferEvents` for "requests" and "catalog". */
const goferEvents = new EventTarget();
window.goferEvents = goferEvents;

function connectEvents() {
  if (!window.EventSource || !document.querySelector('[data-live]')) return;
  const source = new EventSource(basePath() + '/api/admin/events');
  for (const name of ['requests', 'catalog']) {
    source.addEventListener(name, (event) => goferEvents.dispatchEvent(new CustomEvent(name, { detail: event.data })));
  }
  source.onopen = () => document.dispatchEvent(new CustomEvent('gofer:live', { detail: true }));
  source.onerror = () => document.dispatchEvent(new CustomEvent('gofer:live', { detail: false }));
}

// ── Shell ─────────────────────────────────────────────────────────────────────────────────────

Alpine.store('toasts', {
  items: [],
  push(message, kind = 'success') {
    const id = Date.now() + Math.random();
    this.items.push({ id, message, kind });
    setTimeout(() => { this.items = this.items.filter((t) => t.id !== id); }, kind === 'danger' ? 8000 : 4000);
  },
});
const toast = (message, kind) => Alpine.store('toasts').push(message, kind);

Alpine.data('shell', () => ({
  mobileOpen: false,
  theme: preferredTheme,
  live: false,
  pending: Number(document.querySelector('[data-pending]')?.dataset.pending || 0),
  toggleTheme() {
    this.theme = this.theme === 'dark' ? 'light' : 'dark';
    applyTheme(this.theme);
    try { localStorage.setItem('gofer-theme', this.theme); } catch { /* private mode */ }
  },
  init() {
    document.addEventListener('gofer:themechange', () => this.$nextTick(refreshIcons));
    document.addEventListener('gofer:live', (e) => { this.live = e.detail; });
    goferEvents.addEventListener('requests', () => this.refreshPending());
    this.refreshPending();
  },
  async refreshPending() {
    if (!document.querySelector('[data-pending]')) return;
    try { this.pending = (await api('/api/admin/status')).pending; } catch { /* signed out or offline */ }
  },
}));

// ── Shared pieces ─────────────────────────────────────────────────────────────────────────────

const helpers = { fmtBytes, fmtAgo, fmtDuration, fmtDateTime, platformLabel, statusBadge, slug, copyText };

/** The upload form used by the inbox and the catalog. */
function uploadMixin(onDone) {
  return {
    upload: null,
    openUpload(prefill = {}) {
      this.upload = {
        file: null, fileName: '', toolName: '', displayName: '', version: '', os: '', arch: '',
        approve: true, fulfillIds: [], requests: [], busy: false, error: null, dragging: false, ...prefill,
      };
      this.$nextTick(refreshIcons);
    },
    closeUpload() { this.upload = null; },
    pickFile(event) {
      const file = event.target?.files?.[0] || event.dataTransfer?.files?.[0];
      if (!file) return;
      this.upload.file = file;
      this.upload.fileName = file.name;
      this.upload.dragging = false;
    },
    async submitUpload() {
      const u = this.upload;
      if (!u.file) { u.error = 'Choose a file first.'; return; }
      u.busy = true;
      u.error = null;
      const form = new FormData();
      form.append('file', u.file);
      for (const key of ['toolName', 'displayName', 'version', 'os', 'arch']) {
        if (u[key]) form.append(key, u[key]);
      }
      form.append('approve', String(u.approve));
      if (u.fulfillIds.length) form.append('fulfill', u.fulfillIds.join(','));
      try {
        const saved = await api('/api/admin/artifacts', { method: 'POST', form });
        toast(`${saved.toolName} ${saved.version || ''} uploaded${u.approve ? ' and approved' : ''}.`.replace('  ', ' '));
        this.upload = null;
        await onDone(this);
      } catch (e) {
        u.error = e.message;
      } finally {
        if (this.upload) this.upload.busy = false;
      }
    },
  };
}

// ── Request inbox ─────────────────────────────────────────────────────────────────────────────

Alpine.data('inbox', () => ({
  ...helpers,
  ...uploadMixin((self) => self.load()),
  tab: 'pending',
  groups: [],
  history: [],
  loading: true,
  error: null,
  rejecting: null,
  async load() {
    try {
      const data = await api('/api/admin/requests');
      this.groups = data.pending;
      this.history = data.history;
      this.error = null;
    } catch (e) {
      this.error = e.message;
    } finally {
      this.loading = false;
      this.$nextTick(refreshIcons);
    }
  },
  init() {
    this.load();
    goferEvents.addEventListener('requests', () => this.load());
    goferEvents.addEventListener('catalog', () => this.load());
  },
  uploadFor(group) {
    const first = group.requests[0];
    this.openUpload({
      toolName: slug(group.name),
      version: first.version || '',
      os: first.os && first.os !== 'any' ? first.os : '',
      arch: first.arch && first.arch !== 'any' ? first.arch : '',
      fulfillIds: group.requests.map((r) => r.id),
      requests: group.requests,
    });
  },
  async fulfillWith(group, artifactId) {
    try {
      for (const request of group.requests) {
        await api(`/api/admin/requests/${request.id}/fulfill`, { method: 'POST', body: { artifactId } });
      }
      toast(`Answered ${group.requests.length} request(s) for ${group.name}.`);
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
    }
  },
  askReject(group) { this.rejecting = { group, note: '', busy: false }; },
  async confirmReject() {
    const { group, note } = this.rejecting;
    this.rejecting.busy = true;
    try {
      for (const request of group.requests) {
        await api(`/api/admin/requests/${request.id}/reject`, { method: 'POST', body: { note } });
      }
      toast(`Declined ${group.name}.`);
      this.rejecting = null;
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
      this.rejecting.busy = false;
    }
  },
}));

// ── Catalog ───────────────────────────────────────────────────────────────────────────────────

Alpine.data('catalog', () => ({
  ...helpers,
  ...uploadMixin((self) => self.load()),
  items: [],
  loading: true,
  error: null,
  filter: '',
  editing: null,
  confirmDelete: null,
  scanning: false,
  get groups() {
    const q = this.filter.trim().toLowerCase();
    const map = new Map();
    for (const a of this.items) {
      const hay = [a.toolName, a.displayName, a.fileName, ...(a.aliases || [])].join(' ').toLowerCase();
      if (q && !hay.includes(q)) continue;
      if (!map.has(a.toolName)) map.set(a.toolName, []);
      map.get(a.toolName).push(a);
    }
    return [...map.entries()].map(([name, items]) => ({ name, items }));
  },
  async load() {
    try {
      this.items = await api('/api/admin/artifacts');
      this.error = null;
    } catch (e) {
      this.error = e.message;
    } finally {
      this.loading = false;
      this.$nextTick(refreshIcons);
    }
  },
  init() {
    this.load();
    goferEvents.addEventListener('catalog', () => this.load());
  },
  async act(item, action, message) {
    try {
      await api(`/api/admin/artifacts/${item.id}/${action}`, { method: 'POST' });
      toast(message);
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
    }
  },
  approve(item) { return this.act(item, 'approve', `${item.toolName} approved. Agents can use it now.`); },
  revoke(item) { return this.act(item, 'revoke', `${item.toolName} withdrawn.`); },
  reanalyze(item) { return this.act(item, 'reanalyze', 'Analysis queued.'); },
  async scan() {
    this.scanning = true;
    try {
      const r = await api('/api/admin/artifacts/scan', { method: 'POST' });
      toast(r.skipped ? 'A scan is already running.'
        : `Scan finished: ${r.added} new, ${r.changed} changed, ${r.missing} missing.`);
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
    } finally {
      this.scanning = false;
    }
  },
  edit(item) {
    this.editing = {
      id: item.id, toolName: item.toolName, displayName: item.displayName || '', version: item.version || '',
      os: item.os, arch: item.arch, aliases: (item.aliases || []).join(', '), summary: item.summary || '',
      capabilities: (item.capabilities || []).join('\n'), usage: item.usage || '',
      requires: (item.requires || []).join(', '), busy: false, error: null,
    };
    this.$nextTick(refreshIcons);
  },
  async saveEdit() {
    const e = this.editing;
    e.busy = true;
    e.error = null;
    try {
      await api(`/api/admin/artifacts/${e.id}`, {
        method: 'PUT',
        body: {
          toolName: e.toolName, displayName: e.displayName, version: e.version, os: e.os, arch: e.arch,
          aliases: splitList(e.aliases), summary: e.summary, capabilities: splitList(e.capabilities),
          usage: e.usage, requires: splitList(e.requires),
        },
      });
      toast('Saved. The description is now yours; the AI will not overwrite it.');
      this.editing = null;
      await this.load();
    } catch (err) {
      e.error = err.message;
      e.busy = false;
    }
  },
  async remove() {
    const item = this.confirmDelete;
    try {
      await api(`/api/admin/artifacts/${item.id}`, { method: 'DELETE' });
      toast(`${item.fileName} deleted from the bucket.`);
      this.confirmDelete = null;
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
    }
  },
}));

// ── Agents ────────────────────────────────────────────────────────────────────────────────────

Alpine.data('agents', () => ({
  ...helpers,
  items: [],
  loading: true,
  error: null,
  form: { name: '', description: '', busy: false, error: null },
  issued: null,
  confirmDelete: null,
  mcpUrl: '',
  async load() {
    try {
      this.items = await api('/api/admin/agents');
      this.error = null;
    } catch (e) {
      this.error = e.message;
    } finally {
      this.loading = false;
      this.$nextTick(refreshIcons);
    }
  },
  async init() {
    this.load();
    try { this.mcpUrl = (await api('/api/admin/status')).mcpUrl; } catch { /* shown without */ }
  },
  async create() {
    this.form.busy = true;
    this.form.error = null;
    try {
      const result = await api('/api/admin/agents', {
        method: 'POST', body: { name: this.form.name, description: this.form.description },
      });
      this.issued = { ...result, verb: 'created' };
      this.form = { name: '', description: '', busy: false, error: null };
      await this.load();
    } catch (e) {
      this.form.error = e.message;
      this.form.busy = false;
    }
  },
  async rotate(agent) {
    try {
      const result = await api(`/api/admin/agents/${agent.id}/rotate`, { method: 'POST' });
      this.issued = { ...result, verb: 'rotated' };
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
    }
  },
  async toggle(agent) {
    try {
      await api(`/api/admin/agents/${agent.id}/enabled`, { method: 'POST', body: { enabled: !agent.enabled } });
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
    }
  },
  async remove() {
    const agent = this.confirmDelete;
    try {
      await api(`/api/admin/agents/${agent.id}`, { method: 'DELETE' });
      toast(`${agent.name} removed.`);
      this.confirmDelete = null;
      await this.load();
    } catch (e) {
      toast(e.message, 'danger');
    }
  },
  get claudeCommand() {
    return `claude mcp add --transport http gofer ${this.mcpUrl} --header "Authorization: Bearer ${this.issued?.token || ''}"`;
  },
  async copy(text) { toast((await copyText(text)) ? 'Copied.' : 'Copy failed; select the text manually.', 'success'); },
}));

// ── Statistics ────────────────────────────────────────────────────────────────────────────────

Alpine.data('stats', () => ({
  ...helpers,
  range: 'WEEK',
  data: null,
  loading: true,
  error: null,
  chart: null,
  log: { items: [], total: 0, page: 0, size: 15 },
  base: basePath(),
  async load() {
    try {
      this.data = await api(`/api/admin/stats?range=${this.range}`);
      this.error = null;
      this.$nextTick(() => { this.draw(); refreshIcons(); });
    } catch (e) {
      this.error = e.message;
    } finally {
      this.loading = false;
    }
    await this.loadLog();
  },
  async loadLog() {
    try {
      const r = await api(`/api/admin/downloads?page=${this.log.page}&size=${this.log.size}`);
      this.log.items = r.items;
      this.log.total = r.total;
    } catch { /* the rest of the page still works */ }
  },
  draw() {
    if (!this.$refs.chart || !this.data) return;
    if (this.chart) this.chart.destroy();
    this.chart = drawDownloads(this.$refs.chart, this.data.perDay);
  },
  init() {
    this.load();
    document.addEventListener('gofer:themechange', () => this.draw());
    goferEvents.addEventListener('requests', () => this.load());
  },
  setRange(range) { this.range = range; this.load(); },
  page(delta) {
    const last = Math.max(0, Math.ceil(this.log.total / this.log.size) - 1);
    this.log.page = Math.min(last, Math.max(0, this.log.page + delta));
    return this.loadLog();
  },
  get successRate() {
    if (!this.data) return '–';
    const all = this.data.downloads + this.data.aborted + this.data.failed;
    return all === 0 ? '–' : `${Math.round((this.data.downloads / all) * 100)} %`;
  },
}));

// ── Connect ───────────────────────────────────────────────────────────────────────────────────

Alpine.data('connect', () => ({
  ...helpers,
  status: null,
  async init() {
    try { this.status = await api('/api/admin/status'); } catch { /* page still shows the static help */ }
    this.$nextTick(refreshIcons);
    goferEvents.addEventListener('catalog', async () => {
      try { this.status = await api('/api/admin/status'); } catch { /* ignore */ }
    });
  },
  async copy(text) { toast((await copyText(text)) ? 'Copied.' : 'Copy failed; select the text manually.'); },
}));

window.Alpine = Alpine;
document.addEventListener('alpine:initialized', refreshIcons);
connectEvents();
Alpine.start();
