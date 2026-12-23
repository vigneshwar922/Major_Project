import React, { useEffect, useState } from 'react';
import { ArrowLeft, ArrowRight, Eye, EyeOff, Github, Layers3, LockKeyhole, Pause, Play, Server, Activity } from 'lucide-react';
import './auth.css';

const slides = [
  { image: '/photos/repository.jpg', alt: 'Developer working on a laptop with source code', title: 'Start with your code.', detail: 'Connect a GitHub repository and inspect its technology, branch, and application files.', icon: Github },
  { image: '/photos/container.jpg', alt: 'Server racks in a modern data center', title: 'Build with confidence.', detail: 'Create your container, allocate a port, and verify application readiness.', icon: Server },
  { image: '/photos/monitor.jpg', alt: 'Engineers reviewing application performance on a monitor', title: 'Keep your apps in view.', detail: 'Follow deployment progress, runtime logs, and cloud publishing from one workspace.', icon: Activity },
];

export default function AuthPage({ onAuthenticated, onRefresh }) {
  const [signup, setSignup] = useState(() => window.location.hash === '#signup');
  const [active, setActive] = useState(0);
  const [paused, setPaused] = useState(() => window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [confirmation, setConfirmation] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');

  useEffect(() => {
    function updateMode() {
      setSignup(window.location.hash === '#signup');
      setPassword('');
      setConfirmation('');
      setShowPassword(false);
      setError('');
    }
    window.addEventListener('hashchange', updateMode);
    return () => window.removeEventListener('hashchange', updateMode);
  }, []);

  useEffect(() => {
    if (paused) return;
    const interval = setInterval(() => setActive(index => (index + 1) % slides.length), 5000);
    return () => clearInterval(interval);
  }, [paused, active]);

  function move(direction) {
    setActive(index => (index + direction + slides.length) % slides.length);
  }

  async function submit(event) {
    event.preventDefault();
    setError('');
    if (signup && password !== confirmation) {
      setError('Passwords do not match.');
      return;
    }
    setBusy(true);
    try {
      const response = await fetch(signup ? '/api/auth/signup' : '/api/auth/signin', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-DeVibe-Request': '1' },
        body: JSON.stringify({ email, password }),
      });
      const data = await response.json().catch(() => ({}));
      if (!response.ok) {
        if (response.status === 409) onRefresh();
        throw new Error(data.detail || 'Unable to authenticate. Check that the backend is running.');
      }
      onAuthenticated(data);
    } catch (cause) {
      setError(cause instanceof TypeError ? 'Could not connect to DeVibe.' : cause.message);
    } finally { setBusy(false); }
  }

  const ActiveIcon = slides[active].icon;

  return <div className="auth-page">
    <header className="auth-header">
      <nav className="auth-nav" aria-label="Authentication">
        <a href="#signin" className="auth-signin" aria-current={!signup ? 'page' : undefined}><span className="auth-header-dot" /> Sign in</a>
        <a href="#signup" className="auth-signin" aria-current={signup ? 'page' : undefined}>Sign up</a>
      </nav>
      <span className="auth-brand"><span className="auth-brand-icon"><Layers3 size={23} /></span> DeVibe</span>
    </header>

    <main className="auth-main">
      <section className="auth-intro">
        <div className="auth-intro-heading">
          <p className="auth-kicker"><span /> AUTONOMOUS CLOUD DEPLOYMENT</p>
          <h1>From repository to <em>running application.</em></h1>
          <p>Discover, containerize, and deploy your applications from a single developer workspace.</p>
        </div>
        <div className="auth-carousel" aria-roledescription="carousel" aria-label="About DeVibe">
          <div className="auth-photo-window">
            <div className="auth-photo-track" style={{ transform: `translateX(-${active * 100}%)` }}>
              {slides.map((slide, index) => <div className="auth-photo" key={slide.image} aria-hidden={index !== active}>
                <img src={slide.image} alt={slide.alt} />
              </div>)}
            </div>
            <div className="auth-photo-count">0{active + 1} / 0{slides.length}</div>
          </div>
          <div className="auth-slide-caption" aria-live={paused ? 'polite' : 'off'}>
            <div className="auth-slide-icon"><ActiveIcon size={22} /></div>
            <div><h2>{slides[active].title}</h2><p>{slides[active].detail}</p></div>
          </div>
          <div className="auth-carousel-controls">
            <div className="auth-slide-dots">
              {slides.map((slide, index) => <button key={slide.image} className={index === active ? 'active' : ''} aria-label={`Show slide ${index + 1}`} aria-pressed={index === active} onClick={() => setActive(index)} />)}
            </div>
            <div className="auth-arrows">
              <button aria-label={paused ? 'Play slides' : 'Pause slides'} onClick={() => setPaused(value => !value)}>{paused ? <Play size={16} /> : <Pause size={16} />}</button>
              <button aria-label="Previous slide" onClick={() => move(-1)}><ArrowLeft size={19} /></button>
              <button aria-label="Next slide" onClick={() => move(1)}><ArrowRight size={19} /></button>
            </div>
          </div>
        </div>
      </section>
      <section className="auth-form-side" id={signup ? 'signup' : 'signin'}>
        <div className="auth-card">
          <div className="auth-lock"><LockKeyhole size={25} /></div>
          <h2>{signup ? 'Create your account' : 'Welcome back'}</h2>
          <p>{signup ? 'Create an account to start deploying applications.' : 'Sign in to manage your DeVibe workspace.'}</p>
          <form onSubmit={submit}>
            <label htmlFor="auth-email">Email address</label>
            <input id="auth-email" type="email" autoComplete="username" placeholder="you@example.com" required maxLength={254} value={email} onChange={event => setEmail(event.target.value)} disabled={busy} />
            <label htmlFor="auth-password">Password</label>
            <div className="auth-password"><input id="auth-password" type={showPassword ? 'text' : 'password'} autoComplete={signup ? 'new-password' : 'current-password'} placeholder={signup ? 'At least 6 characters' : 'Enter your password'} minLength={signup ? 6 : 1} maxLength={128} required value={password} onChange={event => setPassword(event.target.value)} disabled={busy} />
              <button type="button" aria-label={showPassword ? 'Hide password' : 'Show password'} onClick={() => setShowPassword(value => !value)}>{showPassword ? <EyeOff size={19} /> : <Eye size={19} />}</button>
            </div>
            {signup && <>
              <p className="auth-password-hint">Password must contain at least 6 characters.</p>
              <label htmlFor="auth-confirmation">Confirm password</label>
              <input id="auth-confirmation" type={showPassword ? 'text' : 'password'} autoComplete="new-password" placeholder="Re-enter your password" required minLength={6} maxLength={128} value={confirmation} onChange={event => setConfirmation(event.target.value)} disabled={busy} />
            </>}
            {error && <p className="auth-error" role="alert">{error}</p>}
            <button className="auth-submit" disabled={busy} type="submit">{busy ? 'Please wait…' : signup ? 'Create account' : 'Sign in'} <ArrowRight size={19} /></button>
          </form>
          <p className="auth-switch">{signup ? <>Already have an account? <a href="#signin">Sign in</a></> : <>New to DeVibe? <a href="#signup">Create an account</a></>}</p>
          <div className="auth-security"><LockKeyhole size={15} /> Private workspace · Secure session</div>
        </div>
        <footer>DeVibe · Cloud computing and DevOps</footer>
      </section>
    </main>
  </div>;
}
