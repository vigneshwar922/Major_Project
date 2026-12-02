import React, { useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import {
  Activity, ArrowUpRight, Box, CheckCircle2, ChevronRight,
  Clock3, Code2, FolderGit2, GitBranch, Github, Layers3, LayoutGrid, Plus,
  ScanLine, Search, X,
} from 'lucide-react';
import './styles.css';

const storageKey = 'devibe.repository-scans.v1';
const example = 'https://github.com/spring-guides/gs-spring-boot';

function validScan(scan) {
  return scan && typeof scan.repository === 'string' && typeof scan.branch === 'string'
    && typeof scan.commitSha === 'string' && Array.isArray(scan.candidates)
    && scan.candidates.every(candidate => candidate && typeof candidate.directory === 'string'
      && Array.isArray(candidate.files) && candidate.files.every(file => typeof file === 'string'));
}

function readHistory() {
  try {
    const saved = JSON.parse(localStorage.getItem(storageKey) || '[]');
    return Array.isArray(saved) ? saved.filter(validScan).slice(0, 20) : [];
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

function ScanDialog({ dialogRef, onScan }) {
  const [url, setUrl] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const controllerRef = useRef(null);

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
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ repositoryUrl: url.trim() }),
        signal: controller.signal,
      });
      const data = await response.json().catch(() => null);
      if (controller.signal.aborted) return;
      if (!response.ok) throw new Error(data?.detail || 'The repository scan failed. Check that the Spring Boot API is running.');
      if (!validScan(data)) throw new Error('The API returned an unexpected scan result.');
      onScan({ ...data, scannedAt: new Date().toISOString() });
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
    <p>Enter a public GitHub URL to inspect its default branch.</p>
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

function ScanDetails({ scan, dialogRef }) {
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
      <a className="button secondary" href={`https://github.com/${repositoryPath}`} target="_blank" rel="noreferrer">Open on GitHub <ArrowUpRight size={15} /></a>
    </>}
  </dialog>;
}

function App() {
  const [history, setHistory] = useState(readHistory);
  const [query, setQuery] = useState('');
  const [selected, setSelected] = useState(null);
  const [notice, setNotice] = useState('');
  const scanDialog = useRef(null);
  const detailDialog = useRef(null);

  useEffect(() => {
    try {
      localStorage.setItem(storageKey, JSON.stringify(history));
    } catch {
      // History remains available in memory if browser storage is disabled.
    }
  }, [history]);

  const visible = history.filter(scan => `${scan.repository} ${scan.branch}`.toLowerCase().includes(query.trim().toLowerCase()));
  const fileCount = history.reduce((total, scan) => total + scan.candidates.reduce((n, candidate) => n + candidate.files.length, 0), 0);
  const stats = [
    { icon: ScanLine, label: 'Repository scans', value: history.length, tone: 'purple' },
    { icon: Code2, label: 'File markers found', value: fileCount, tone: 'blue' },
    { icon: Box, label: 'Container builds', value: 'Planned', tone: 'amber' },
  ];

  function saveScan(scan) {
    setHistory(previous => [scan, ...previous].slice(0, 20));
    setQuery('');
    setNotice(`Scan complete for ${scan.repository}.`);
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
        <a className="nav-current" href="#overview"><LayoutGrid size={17} /> Overview</a>
        <a href="#repositories"><FolderGit2 size={18} /> Repositories</a>
        <a href="#pipeline"><Activity size={17} /> Pipeline</a>
      </nav>
      <div className="sidebar-footer"><span className="local-dot" /> Local environment</div>
    </aside>

    <div className="main-shell" id="overview">
      <header className="topbar">
        <div className="breadcrumb"><span>Workspace</span><ChevronRight size={15} /><strong>Overview</strong></div>
        <button className="button primary" onClick={() => scanDialog.current.showModal()}><Plus size={18} /> <span>New scan</span></button>
      </header>
      <main>
        <div className="page-heading"><h1>Overview</h1><p>Analyze repositories and track your deployment workflow.</p></div>

        <section className="hero" aria-labelledby="hero-heading">
          <div className="hero-content">
            <div className="hero-label"><GitBranch size={15} /> Repository analysis</div>
            <h2 id="hero-heading">Connect your code</h2>
            <p>Bring a public GitHub repository into DeVibe and discover its build and runtime clues.</p>
            <button className="button hero-button" onClick={() => scanDialog.current.showModal()}><Github size={17} /> Connect a repository <ArrowUpRight size={16} /></button>
          </div>
          <PipelineGraphic />
        </section>

        <section className="metrics" aria-label="Workspace activity">
          {stats.map(({ icon: Icon, tone, label, value }) => <div className="metric" key={label}>
            <div className={`tile ${tone}`}><Icon size={19} /></div>
            <div><div className="metric-label">{label}</div><strong className={value === 'Planned' ? 'planned-value' : ''}>{value}</strong></div>
          </div>)}
        </section>

        <div className="lower-grid">
          <section id="repositories" className="panel">
            <div className="panel-heading">
              <div><h2>Repository scans</h2><p>Recent analysis in this browser.</p></div>
              <label className="search"><Search size={16} /><input aria-label="Filter scans by repository or branch" placeholder="Filter scans" value={query} onChange={event => setQuery(event.target.value)} /></label>
            </div>
            <div className="sr-only" role="status">{notice}</div>
            {history.length === 0 ? <div className="empty">
              <div className="tile purple"><FolderGit2 size={22} /></div>
              <h3>No repository scans yet</h3>
              <p>Connect a repository to inspect its branch, commit, and detected files.</p>
              <button className="button secondary" onClick={() => scanDialog.current.showModal()}><Plus size={16} /> Start a scan</button>
            </div> : visible.length === 0 ? <div className="empty"><Search size={24} /><h3>No matching scans</h3><button className="button secondary" onClick={() => setQuery('')}>Clear filter</button></div> :
              <ul className="scan-list">
                {visible.map((scan, index) => <li key={`${scan.scannedAt}-${index}`}><button onClick={() => showDetails(scan)}>
                  <div className="tile purple"><Github size={17} /></div>
                  <span className="scan-record"><strong>{scan.repository}</strong><small><GitBranch size={13} /> {scan.branch} <span>·</span> <code>{scan.commitSha.slice(0, 8)}</code></small></span>
                  <ChevronRight size={16} />
                </button></li>)}
              </ul>}
          </section>
          <section id="pipeline" className="panel">
            <div className="panel-heading"><div><h2>Deployment pipeline</h2><p>Current platform capabilities.</p></div><Activity size={19} className="panel-icon" /></div>
            <ol className="pipeline">
              <li><span className="pipeline-icon ready"><CheckCircle2 size={17} /></span><div><strong>Repository analysis</strong><small>Available</small></div></li>
              <li><span className="pipeline-icon"><Box size={17} /></span><div><strong>Container build and health</strong><small>Planned</small></div></li>
              <li><span className="pipeline-icon"><Clock3 size={17} /></span><div><strong>Cloud deployment</strong><small>Planned</small></div></li>
            </ol>
          </section>
        </div>
      </main>
    </div>
    <ScanDialog dialogRef={scanDialog} onScan={saveScan} />
    <ScanDetails scan={selected} dialogRef={detailDialog} />
  </div>;
}

createRoot(document.getElementById('root')).render(<App />);
