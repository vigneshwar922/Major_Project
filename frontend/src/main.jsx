import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import {
  Activity, ArrowUpRight, Box, CheckCircle2, ChevronRight, Download, RefreshCw,
  Clock3, Code2, FolderGit2, GitBranch, Github, Layers3, LayoutGrid, Plus,
  ScanLine, Search, X,
} from 'lucide-react';
import './styles.css';
import AuthPage from './AuthPage.jsx';

const storageKey = 'devibe.repository-scans.v1';
const example = 'https://github.com/spring-guides/gs-spring-boot';
const pages = {
  overview: { title: 'Overview', description: 'Analyze repositories and track your deployment workflow.', icon: LayoutGrid },
  repositories: { title: 'Repositories', description: 'Browse, search and inspect your saved repository scans.', icon: FolderGit2 },
  pipeline: { title: 'Pipeline', description: 'Configure and deploy an application from a repository scan.', icon: Activity },
  deployments: { title: 'Deployments', description: 'Monitor application builds, health and deployment logs.', icon: Box },
};

function currentPage() {
  const hash = window.location.hash.slice(1);
  return Object.hasOwn(pages, hash) ? hash : 'overview';
}

function downloadJson(name, value) {
  const url = URL.createObjectURL(new Blob([JSON.stringify(value, null, 2)], { type: 'application/json' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}


function validScan(scan) {
  return scan && typeof scan.repository === 'string' && typeof scan.branch === 'string'
    && typeof scan.commitSha === 'string' && Array.isArray(scan.candidates)
    && scan.candidates.every(candidate => candidate && typeof candidate.directory === 'string'
      && Array.isArray(candidate.files) && candidate.files.every(file => typeof file === 'string'));
}

function readHistory(account) {
  try {
    const accountKey = `${storageKey}.${account.email}`;
    const legacy = account.primary ? localStorage.getItem(storageKey) : null;
    const saved = JSON.parse(localStorage.getItem(accountKey) || legacy || '[]');
    return Array.isArray(saved) ? saved.filter(validScan).slice(0, 100) : [];
  } catch {
    return [];
  }
}

function PipelineGraphic() {
  return <div className="graphic" aria-hidden="true">
    <div className="orbit orbit-outer" /><div className="orbit orbit-inner" />
    <div className="diagram-line" />
    <div className="diagram-node source"><Github size={23} /></div>
    <div className="diagram-node core"><Layers3 size={36} strokeWidth={1.5} /></div>
    <div className="diagram-node output"><Box size={22} /></div>
    <span className="diamond diamond-top" /><span className="diamond diamond-bottom" />
  </div>;
}

function ScanDialog({ dialogRef, onScan, request }) {
  const [url, setUrl] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const controllerRef = useRef(null);

  useEffect(() => { setUrl(request.url); }, [request]);

  function closeForm() {
    controllerRef.current?.abort();
    controllerRef.current = null;
    setBusy(false);
    setError('');
  }

  async function submit(event) {
    event.preventDefault();
    if (controllerRef.current) return;
    const controller = new AbortController();
    controllerRef.current = controller;
    setBusy(true);
    setError('');

    try {
      const response = await fetch('/api/repositories/analyze', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-DeVibe-Request': '1' },
        body: JSON.stringify({ repositoryUrl: url.trim() }),
        signal: controller.signal,
      });
      const data = await response.json().catch(() => null);
      if (controller.signal.aborted) return;
      if (response.status === 401) window.dispatchEvent(new Event('devibe:unauthorized'));
      if (!response.ok) throw new Error(data?.detail || 'The repository scan failed. Check that the Spring Boot API is running.');
      if (!validScan(data)) throw new Error('The API returned an unexpected scan result.');
      onScan({ ...data, scannedAt: data.scannedAt || new Date().toISOString() });
      setUrl('');
      dialogRef.current?.close();
    } catch (cause) {
      if (!controller.signal.aborted) {
        setError(cause instanceof TypeError ? 'Could not reach the DeVibe API.' : cause.message);
      }
    } finally {
      if (controllerRef.current === controller) {
        controllerRef.current = null;
        setBusy(false);
      }
    }
  }

  return <dialog ref={dialogRef} onClose={closeForm} aria-labelledby="scan-title">
    <div className="dialog-heading">
      <div className="tile"><Github size={21} /></div>
      <button type="button" className="icon-button" aria-label="Close repository scan" onClick={() => dialogRef.current.close()}><X size={20} /></button>
    </div>
    <h2 id="scan-title">Connect a repository</h2>
    <p>Enter a public GitHub URL. DeVibe verifies and retrieves the exact revision, then inspects its application files.</p>
    <form onSubmit={submit} aria-busy={busy}>
      <label htmlFor="repo-url">GitHub repository URL</label>
      <input id="repo-url" type="url" value={url} onChange={event => setUrl(event.target.value)} required
        placeholder="https://github.com/owner/repository" disabled={busy} />
      <button className="text-button" type="button" onClick={() => setUrl(example)} disabled={busy}>Use example repository</button>
      {error && <p role="alert" className="error">{error}</p>}
      <div className="dialog-actions">
        <button type="button" className="button secondary" onClick={() => dialogRef.current.close()}>Cancel</button>
        <button type="submit" className="button primary" disabled={busy}><ScanLine size={16} /> {busy ? 'Analyzing…' : 'Analyze repository'}</button>
      </div>
      <div className="sr-only" role="status">{busy ? 'Repository analysis in progress' : ''}</div>
    </form>
  </dialog>;
}

function ScanDetails({ scan, dialogRef, onRescan, onPrepare }) {
  const repositoryPath = scan?.repository.split('/').map(encodeURIComponent).join('/');
  return <dialog ref={dialogRef} aria-labelledby="details-title">
    <div className="dialog-heading">
      <div className="tile"><FolderGit2 size={21} /></div>
      <button className="icon-button" aria-label="Close scan details" onClick={() => dialogRef.current.close()}><X size={20} /></button>
    </div>
    <h2 id="details-title">{scan?.repository ?? 'Scan details'}</h2>
    {scan && <>
      <dl className="metadata">
        <div><dt>Default branch</dt><dd>{scan.branch}</dd></div>
        <div><dt>Commit SHA</dt><dd><code>{scan.commitSha}</code></dd></div>
      </dl>
      <h3>Detected files</h3>
      {scan.candidates.length === 0 && <p>No supported file markers were found.</p>}
      <ul className="candidate-list">
        {scan.candidates.map(candidate => <li key={candidate.directory}>
          <strong>{candidate.directory === '.' ? 'Repository root' : candidate.directory}</strong>
          <div className="file-list">{candidate.files.map(file => <code key={file}>{file}</code>)}</div>
        </li>)}
      </ul>
      <div className="detail-actions">
        <a className="button secondary" href={`https://github.com/${repositoryPath}`} target="_blank" rel="noreferrer">Open on GitHub <ArrowUpRight size={15} /></a>
        <button className="button secondary" onClick={() => onRescan(scan)}><RefreshCw size={15} /> Rescan</button>
        <button className="button secondary" onClick={() => downloadJson('devibe-scan.json', scan)}><Download size={15} /> Export scan</button>
        {scan.candidates.length > 0 && <button className="button primary" onClick={() => onPrepare(scan)}>Prepare deployment</button>}
      </div>
    </>}
  </dialog>;
}

function DeploymentConfiguration({ history, chosenScan, onChooseScan, onNewScan, onDeploy, cloudConfigured }) {
  const scan = history.includes(chosenScan) ? chosenScan : history[0];
  const [directory, setDirectory] = useState('');
  const candidate = scan?.candidates.find(item => item.directory === directory) ?? scan?.candidates[0];
  const recommendation = candidate?.recommendation;
  const [port, setPort] = useState('8080');
  const [healthPath, setHealthPath] = useState('/');
  useEffect(() => {
    const defaultPort = candidate?.files.includes('package.json') ? 3000 : candidate?.files.includes('requirements.txt') ? 8000 : 8080;
    setPort(String(recommendation?.containerPort ?? defaultPort));
    setHealthPath(recommendation?.healthPath ?? '/');
  }, [scan, candidate, recommendation]);
  const [publishCloud, setPublishCloud] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const profiles = candidate?.files.flatMap(file => {
    const profile = {
      'pom.xml': 'Java / Maven',
      'requirements.txt': 'Python',
      'pyproject.toml': 'Python',
      'package.json': 'JavaScript / Node.js',
    }[file];
    return profile ? [profile] : [];
  }) ?? [];
  const technologies = [...new Set(profiles)];

  function exportPlan() {
    if (!scan || !candidate) return;
    downloadJson('devibe-deployment-draft.json', {
      repositoryUrl: `https://github.com/${scan.repository}`,
      branch: scan.branch,
      commitSha: scan.commitSha,
      appDirectory: candidate.directory,
      detectedFiles: candidate.files,
      technologyCandidates: technologies,
      dockerfileMode: recommendation?.dockerfileMode ?? (candidate.files.includes('Dockerfile') ? 'reuse' : 'generate'),
      buildCommand: recommendation?.buildCommand ?? null,
      runCommand: recommendation?.runCommand ?? null,
      containerPort: Number(port),
      healthPath,
      status: 'DRAFT',
    });
  }

  async function deploy(event) {
    event.preventDefault();
    if (!scan || !candidate || busy) return;
    setBusy(true);
    setError('');
    try {
      const job = await api('/api/deployments', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-DeVibe-Request': '1' },
        body: JSON.stringify({
          repositoryUrl: `https://github.com/${scan.repository}`,
          commitSha: scan.commitSha, appDirectory: candidate.directory,
          containerPort: Number(port), healthPath, publishCloud,
        }),
      });
      onDeploy(job);
    } catch (cause) {
      setError(cause.message);
    } finally { setBusy(false); }
  }

  return <section className="panel">
    <div className="panel-heading"><div><h2>Deployment configuration</h2><p>Configure an application and start a deployment.</p></div><Box size={20} className="panel-icon" /></div>
    {!scan ? <div className="empty">
      <div className="tile purple"><FolderGit2 size={22} /></div><h3>Connect a repository to get started</h3>
      <button className="button primary" onClick={onNewScan}><Plus size={16} /> New scan</button>
    </div> : <form className="config-form" onSubmit={deploy}>
      <label>Repository scan
        <select value={history.indexOf(scan)} onChange={event => { onChooseScan(history[Number(event.target.value)]); setDirectory(''); }}>
          {history.map((item, index) => <option key={index} value={index}>{item.repository} · {item.commitSha.slice(0, 8)}</option>)}
        </select>
      </label>
      {candidate ? <>
        <label>Application directory
          <select value={candidate.directory} onChange={event => setDirectory(event.target.value)}>
            {scan.candidates.map(item => <option key={item.directory} value={item.directory}>{item.directory === '.' ? 'Repository root' : item.directory}</option>)}
          </select>
        </label>
        <div className="config-evidence"><strong>Detected technology markers</strong><p>{technologies.join(', ') || 'Dockerfile or unknown runtime'}</p>
          <div className="file-list">{candidate.files.map(file => <code key={file}>{file}</code>)}</div>
          <p>Dockerfile strategy: {recommendation?.dockerfileMode === 'review' ? 'Review required' : candidate.files.includes('Dockerfile') ? 'Reuse existing Dockerfile' : 'Generate Dockerfile'}</p>
          {recommendation && <div className="recommendation-details">
            <strong>{recommendation.profile}</strong>
            {recommendation.buildCommand && <p>Build <code>{recommendation.buildCommand}</code></p>}
            {recommendation.runCommand && <p>Run <code>{recommendation.runCommand}</code></p>}
            <p>{recommendation.note}</p>
          </div>}
          {!recommendation && <p>Rescan this repository to refresh its deployment recommendations.</p>}
        </div>
        <div className="config-fields">
          <label>Container port<input type="number" min="1" max="65535" required value={port} onChange={event => setPort(event.target.value)} /></label>
          <label>Health check path<input required pattern="/.*" value={healthPath} onChange={event => setHealthPath(event.target.value)} /></label>
        </div>
        <p>Review the port and health path. Deploy repositories you trust, since Docker builds execute repository code.</p>
        <label className="cloud-option"><input type="checkbox" checked={publishCloud} onChange={event => setPublishCloud(event.target.checked)} disabled={!cloudConfigured} /> Publish to public Cloud Run service {cloudConfigured ? '' : '(not configured)'}</label>
        {error && <p role="alert" className="deployment-error">{error}</p>}
        <div className="detail-actions">
          <button className="button primary" type="submit" disabled={busy || recommendation?.dockerfileMode === 'review'}>{busy ? 'Submitting…' : 'Deploy application'}</button>
          <button className="button secondary" type="button" onClick={exportPlan}><Download size={16} /> Export draft</button>
        </div>
      </> : <p>No supported file markers were detected. Choose another repository scan.</p>}
    </form>}
  </section>;
}

async function api(path, options) {
  const response = await fetch(path, { ...options, headers: { ...options?.headers, 'X-DeVibe-Request': '1' } });
  if (response.status === 401) window.dispatchEvent(new Event('devibe:unauthorized'));
  const data = await response.json().catch(() => null);
  if (!response.ok || data === null) throw new Error(data?.detail || 'Could not reach the deployment API.');
  return data;
}

function Deployments({ jobs, selectedId, onSelect, refresh, error }) {
  const selected = jobs.find(job => job.id === selectedId) ?? jobs[0];
  const [logs, setLogs] = useState('');
  const [events, setEvents] = useState([]);
  const [eventsError, setEventsError] = useState('');
  const [actionError, setActionError] = useState('');
  const [stopping, setStopping] = useState(false);
  useEffect(() => {
    if (!selected) return;
    let active = true;
    async function loadLogs() {
      try {
        const result = await api(`/api/deployments/${selected.id}/logs`);
        if (active) setLogs(result.logs);
      } catch (cause) { if (active) setLogs(cause.message); }
    }
    async function loadEvents() {
      try {
        const result = await api(`/api/deployments/${selected.id}/events`);
        if (active) { setEvents(result); setEventsError(''); }
      } catch (cause) { if (active) setEventsError(cause.message); }
    }
    function refreshDetails() { loadLogs(); loadEvents(); }
    setLogs('');
    setEvents([]);
    setEventsError('');
    refreshDetails();
    const interval = setInterval(refreshDetails, 4000);
    return () => { active = false; clearInterval(interval); };
  }, [selected?.id, selected?.status]);

  async function stop() {
    setStopping(true);
    setActionError('');
    try {
      await api(`/api/deployments/${selected.id}/stop`, { method: 'POST' });
      await refresh();
    } catch (cause) { setActionError(cause.message); }
    finally { setStopping(false); }
  }

  return <div className="lower-grid">
    <section className="panel">
      <div className="panel-heading"><h2>Deployment history</h2><button className="button secondary" onClick={refresh}><RefreshCw size={15} /> Refresh</button></div>
      {error && <p className="deployment-error" role="alert">{error}</p>}
      {jobs.length === 0 && <div className="empty"><Box size={25} /><h3>No deployments yet</h3><a className="button primary" href="#pipeline">Configure deployment</a></div>}
      <ul className="scan-list">{jobs.map(job => <li key={job.id}><button className={selected?.id === job.id ? 'selected-job' : ''} onClick={() => { onSelect(job.id); setActionError(''); }}>
        <span className="tile"><Box size={17} /></span><span className="scan-record"><strong>{job.request.repositoryUrl.replace('https://github.com/', '')}</strong><small>{job.status} · {job.request.commitSha.slice(0, 8)}</small></span><ChevronRight size={15} />
      </button></li>)}</ul>
    </section>
    {selected && <section className="panel"><div className="panel-heading"><div><h2>{selected.status.replaceAll('_', ' ')}</h2><p>{selected.message}</p></div></div>
      <div className="job-details">
        <p>{selected.request.appDirectory} · Port {selected.request.containerPort}</p>
        {selected.url && <a className="button primary" href={selected.url} target="_blank" rel="noreferrer">Open application <ArrowUpRight size={16} /></a>}
        {['RUNNING', 'DEPLOYED', 'UNHEALTHY', 'FAILED'].includes(selected.status) && <button className="button secondary" disabled={stopping} onClick={stop}>Stop deployment</button>}
        {actionError && <p role="alert" className="deployment-error">{actionError}</p>}
        <h3>Deployment timeline</h3>
        {eventsError && <p role="alert" className="deployment-error">{eventsError}</p>}
        <ol className="deployment-timeline">{events.map((event, index) => <li key={`${event.recordedAt}-${index}`}>
          <span className="timeline-dot" /><div><strong>{event.status.replaceAll('_', ' ')}</strong><p>{event.message}</p><small>{new Date(event.recordedAt).toLocaleString()}</small></div>
        </li>)}</ol>
        <h3>Deployment logs</h3><pre className="job-logs">{logs || 'Waiting for output…'}</pre>
      </div>
    </section>}
  </div>;
}

function App({ account, onSignout }) {
  const [history, setHistory] = useState(() => readHistory(account));
  const [historyError, setHistoryError] = useState('');
  const [jobs, setJobs] = useState([]);
  const [selectedJob, setSelectedJob] = useState(null);
  const [jobError, setJobError] = useState('');
  const [cloudConfigured, setCloudConfigured] = useState(false);

  async function refreshHistory() {
    try {
      const remote = await api('/api/repositories');
      if (!Array.isArray(remote) || !remote.every(validScan)) throw new Error('Invalid repository history response.');
      setHistory(previous => {
        const records = new Map();
        for (const scan of [...remote, ...previous]) {
          const key = scan.id || `${scan.repository}:${scan.commitSha}:${scan.scannedAt}`;
          if (!records.has(key)) records.set(key, scan);
        }
        return [...records.values()].sort((a, b) => (b.scannedAt || '').localeCompare(a.scannedAt || '')).slice(0, 100);
      });
      setHistoryError('');
    } catch (cause) { setHistoryError(cause.message); }
  }

  async function refreshJobs() {
    try { setJobs(await api('/api/deployments')); setJobError(''); }
    catch (cause) { setJobError(cause.message); }
  }

  useEffect(() => {
    refreshJobs();
    refreshHistory();
    api('/api/deployments/capabilities').then(data => setCloudConfigured(data.cloudConfigured)).catch(() => {});
    const interval = setInterval(refreshJobs, 4000);
    return () => clearInterval(interval);
  }, []);

  const [page, setPage] = useState(currentPage);
  const [chosenScan, setChosenScan] = useState(null);
  const [scanRequest, setScanRequest] = useState({ url: '' });
  useEffect(() => {
    function onHashChange() { setPage(currentPage()); window.scrollTo(0, 0); }
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState(null);
  const [notice, setNotice] = useState('');
  const scanDialog = useRef(null);
  const detailDialog = useRef(null);

  useEffect(() => {
    try {
      localStorage.setItem(`${storageKey}.${account.email}`, JSON.stringify(history));
    } catch {
      // History remains available in memory if browser storage is disabled.
    }
  }, [history]);

  const visible = history.filter(scan => `${scan.repository} ${scan.branch}`.toLowerCase().includes(query.trim().toLowerCase()));
  const fileCount = history.reduce((total, scan) => total + scan.candidates.reduce((n, candidate) => n + candidate.files.length, 0), 0);
  const stats = [
    { icon: ScanLine, label: 'Repository scans', value: history.length, tone: 'purple' },
    { icon: Code2, label: 'File markers found', value: fileCount, tone: 'blue' },
    { icon: Box, label: 'Deployments', value: jobs.length, tone: 'amber' },
  ];

  function openScan(url = '') {
    setScanRequest({ url });
    scanDialog.current.showModal();
  }

  function prepareScan(scan) {
    detailDialog.current.close();
    setChosenScan(scan);
    window.location.hash = 'pipeline';
  }

  function rescan(scan) {
    detailDialog.current.close();
    openScan(`https://github.com/${scan.repository}`);
  }

  function saveScan(scan) {
    setHistory(previous => [scan, ...previous.filter(item => item.id !== scan.id || !scan.id)].slice(0, 100));
    setQuery('');
    setNotice(`Scan complete for ${scan.repository}.`);
    setChosenScan(scan);
    window.location.hash = 'repositories';
  }

  function showDetails(scan) {
    setSelected(scan);
    detailDialog.current.showModal();
  }

  return <div className="app-shell">
    <aside className="sidebar">
      <a className="brand" href="#overview"><span className="brand-icon"><Layers3 size={20} strokeWidth={2.2} /></span><span>DeVibe</span></a>
      <div className="workspace"><span className="workspace-avatar">D</span><div><strong>DeVibe workspace</strong><small>Personal workspace</small></div></div>
      <nav aria-label="Workspace navigation">
        <span className="nav-label">WORKSPACE</span>
        {Object.entries(pages).map(([id, { title, icon: Icon }]) => <a key={id} className={page === id ? 'nav-current' : ''} aria-current={page === id ? 'page' : undefined} href={`#${id}`}><Icon size={17} /> {title}</a>)}
      </nav>
      <div className="sidebar-footer"><span className="local-dot" /> Local environment</div>
    </aside>

    <div className="main-shell">
      <header className="topbar">
        <div className="breadcrumb"><span>Workspace</span><ChevronRight size={15} /><strong>{pages[page].title}</strong></div>
        <div className="auth-session"><span className="auth-session-email" title={account.email}>{account.email}</span><button className="button secondary" onClick={onSignout}>Sign out</button><button className="button primary" onClick={() => openScan()}><Plus size={18} /> <span>New scan</span></button></div>
      </header>
      <main>
        <div className="page-heading"><h1>{pages[page].title}</h1><p>{pages[page].description}</p></div>
        {page === 'overview' && <>

        <section className="hero" aria-labelledby="hero-heading">
          <div className="hero-content">
            <div className="hero-label"><GitBranch size={15} /> Repository analysis</div>
            <h2 id="hero-heading">Connect your code</h2>
            <p>Bring a public GitHub repository into DeVibe and discover its build and runtime clues.</p>
            <button className="button hero-button" onClick={() => openScan()}><Github size={17} /> Connect a repository <ArrowUpRight size={16} /></button>
          </div>
          <PipelineGraphic />
        </section>

        <section className="metrics" aria-label="Workspace activity">
          {stats.map(({ icon: Icon, tone, label, value }) => <div className="metric" key={label}>
            <div className={`tile ${tone}`}><Icon size={19} /></div>
            <div><div className="metric-label">{label}</div><strong className={value === 'Planned' ? 'planned-value' : ''}>{value}</strong></div>
          </div>)}
        </section>

        </>}
        {page === 'pipeline' && <DeploymentConfiguration history={history} chosenScan={chosenScan} onChooseScan={setChosenScan} onNewScan={() => openScan()} cloudConfigured={cloudConfigured} onDeploy={job => { setJobs(previous => [job, ...previous.filter(item => item.id !== job.id)]); setSelectedJob(job.id); window.location.hash = 'deployments'; }} />}
        {page === 'deployments' && <Deployments jobs={jobs} selectedId={selectedJob} onSelect={setSelectedJob} refresh={refreshJobs} error={jobError} />}
        <div className={page === 'overview' ? 'lower-grid' : 'page-panels'}>
          {['overview', 'repositories'].includes(page) && <section className="panel">
            <div className="panel-heading">
              <div><h2>Repository scans</h2><p>Repository analysis saved to your workspace.</p></div>
              <label className="search"><Search size={16} /><input aria-label="Filter scans by repository or branch" placeholder="Filter scans" value={query} onChange={event => setQuery(event.target.value)} /></label>
            </div>
            <div className="sr-only" role="status">{notice}</div>
            {historyError && <div className="deployment-error" role="alert">{historyError} <button className="text-button" onClick={refreshHistory}>Retry history</button></div>}
            {history.length === 0 ? <div className="empty">
              <div className="tile purple"><FolderGit2 size={22} /></div>
              <h3>No repository scans yet</h3>
              <p>Connect a repository to inspect its branch, commit, and detected files.</p>
              <button className="button secondary" onClick={() => openScan()}><Plus size={16} /> Start a scan</button>
            </div> : visible.length === 0 ? <div className="empty"><Search size={24} /><h3>No matching scans</h3><button className="button secondary" onClick={() => setQuery('')}>Clear filter</button></div> :
              <ul className="scan-list">
                {visible.map((scan, index) => <li key={`${scan.scannedAt}-${index}`}><button onClick={() => showDetails(scan)}>
                  <div className="tile purple"><Github size={17} /></div>
                  <span className="scan-record"><strong>{scan.repository}</strong><small><GitBranch size={13} /> {scan.branch} <span>·</span> <code>{scan.commitSha.slice(0, 8)}</code></small></span>
                  <ChevronRight size={16} />
                </button></li>)}
              </ul>}
          </section>}
          {['overview', 'pipeline'].includes(page) && <section className="panel">
            <div className="panel-heading"><div><h2>Deployment pipeline</h2><p>Current platform capabilities.</p></div><Activity size={19} className="panel-icon" /></div>
            <ol className="pipeline">
              <li><span className="pipeline-icon ready"><CheckCircle2 size={17} /></span><div><strong>Repository analysis</strong><small>Available</small></div></li>
              <li><span className="pipeline-icon"><Box size={17} /></span><div><strong>Container build and health</strong><small>Docker</small></div></li>
              <li><span className="pipeline-icon"><Clock3 size={17} /></span><div><strong>Cloud deployment</strong><small>{cloudConfigured ? 'Configured' : 'Configure Cloud Run'}</small></div></li>
            </ol>
          </section>}
        </div>
      </main>
    </div>
    <ScanDialog dialogRef={scanDialog} onScan={saveScan} request={scanRequest} />
    <ScanDetails scan={selected} dialogRef={detailDialog} onRescan={rescan} onPrepare={prepareScan} />
  </div>;
}

function AuthenticatedApp() {
  const [session, setSession] = useState(null);
  const [error, setError] = useState('');

  async function refresh() {
    setError('');
    try {
      const response = await fetch('/api/auth/session');
      if (!response.ok) throw new Error('Could not check the workspace session.');
      setSession(await response.json());
    } catch (cause) {
      setError(cause.message);
    }
  }

  useEffect(() => {
    refresh();
    window.addEventListener('devibe:unauthorized', refresh);
    return () => window.removeEventListener('devibe:unauthorized', refresh);
  }, []);

  async function signout() {
    try {
      const response = await fetch('/api/auth/signout', { method: 'POST', headers: { 'X-DeVibe-Request': '1' } });
      if (!response.ok) throw new Error('Unable to sign out. Try again.');
      setSession(await response.json());
      window.location.hash = 'signin';
    } catch (cause) {
      setError(cause.message);
    }
  }

  function signedIn(data) {
    setSession(data);
    if (['#signin', '#signup', ''].includes(window.location.hash)) window.location.hash = 'overview';
  }

  if (error || !session) return <div className="auth-loading"><div><Layers3 size={32} /><strong>{error || 'Loading DeVibe…'}</strong>{error && <button className="button primary" onClick={refresh}>Try again</button>}</div></div>;
  return session.authenticated
    ? <App key={session.email} account={session} onSignout={signout} />
    : <AuthPage onAuthenticated={signedIn} onRefresh={refresh} />;
}

createRoot(document.getElementById('root')).render(<AuthenticatedApp />);
