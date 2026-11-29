import { useState, useEffect, useRef, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { Eye, EyeOff, Sparkles, ArrowRight } from 'lucide-react';
import { useAuth } from '../auth/AuthContext';
import ThemeToggle from '../components/ThemeToggle';
import { isGoogleEmail } from '../utils/authValidation';

/**
 * Tenant login page — password login and signup.
 */
export default function LoginPage({ initialSignup = false }: { initialSignup?: boolean }) {
  const { login, signup } = useAuth();
  const [isSignup, setIsSignup] = useState(() => {
    if (initialSignup) return true;
    if (typeof window !== 'undefined' && window.location.pathname === '/signup') return true;
    return false;
  });
  const [tenantName, setTenantName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const errorRef = useRef<HTMLDivElement>(null);

  async function handleSubmit(e: FormEvent) {
    e.preventDefault();
    setError('');

    const trimmedEmail = email.trim();
    if (isSignup && !isGoogleEmail(trimmedEmail)) {
      setError('Email must be from Google domain (@gmail.com)');
      errorRef.current?.focus();
      return;
    }

    setSubmitting(true);

    try {
      if (isSignup) {
        await signup(tenantName, trimmedEmail, password);
      } else {
        await login(trimmedEmail, password);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Authentication failed');
    } finally {
      setSubmitting(false);
    }
  }

  async function handleDemoLogin() {
    setError('');
    setSubmitting(true);
    try {
      await login('demo@gmail.com', 'DemoTenant2026!');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Demo account sign in failed');
    } finally {
      setSubmitting(false);
    }
  }

  useEffect(() => {
    if (typeof window !== 'undefined' && window.location.search.includes('demo')) {
      handleDemoLogin();
    }
  }, []);

  return (
    <div className="login-container">
      <div style={{ position: 'absolute', top: 20, right: 24, zIndex: 10 }}>
        <ThemeToggle />
      </div>

      <div className="login-card">
        <div className="login-header">
          <Link
            to="/"
            style={{
              width: 36,
              height: 36,
              borderRadius: 'var(--radius-control)',
              backgroundColor: 'var(--color-signal)',
              display: 'grid',
              placeItems: 'center',
              fontWeight: 800,
              color: '#FFFFFF',
              fontSize: 18,
              textDecoration: 'none',
              letterSpacing: '-0.02em',
              boxShadow: '0 2px 6px rgba(37, 99, 235, 0.3)',
            }}
          >
            N
          </Link>
          <h1 style={{ fontSize: 20, fontWeight: 700, letterSpacing: '-0.02em', color: 'var(--color-harbor)' }}>
            {isSignup ? 'Create Account' : 'Sign In'}
          </h1>
          <p style={{ color: 'var(--color-ink-2)', fontSize: 13 }}>
            {isSignup ? 'Set up your Notify tenant workspace' : 'Access your Notify tenant dashboard'}
          </p>
        </div>

        {error && (
          <div
            ref={errorRef}
            tabIndex={-1}
            role="alert"
            className="login-error"
            style={{ marginBottom: 16 }}
          >
            {error}
          </div>
        )}

        <form onSubmit={handleSubmit} className="login-form">
          {isSignup && (
            <div className="form-group">
              <label htmlFor="tenantName">Organization Name</label>
              <input
                id="tenantName"
                type="text"
                value={tenantName}
                onChange={e => setTenantName(e.target.value)}
                placeholder="Acme Corp"
                required
                autoComplete="organization"
              />
            </div>
          )}

          <div className="form-group">
            <label htmlFor="email">{isSignup ? 'Google Email (@gmail.com)' : 'Email'}</label>
            <input
              id="email"
              type="email"
              value={email}
              onChange={e => setEmail(e.target.value)}
              placeholder={isSignup ? 'you@gmail.com' : 'you@example.com'}
              pattern={isSignup ? "^[a-zA-Z0-9._%+-]+@[gG][mM][aA][iI][lL]\\.[cC][oO][mM]$" : undefined}
              title={isSignup ? "Email must be a valid @gmail.com address" : undefined}
              required
              autoComplete="email"
            />
          </div>

          <div className="form-group">
            <label htmlFor="password">Password</label>
            <div className="password-input-wrapper">
              <input
                id="password"
                type={showPassword ? 'text' : 'password'}
                value={password}
                onChange={e => setPassword(e.target.value)}
                placeholder={isSignup ? 'Min. 8 characters' : '••••••••'}
                required
                minLength={isSignup ? 8 : undefined}
                autoComplete={isSignup ? 'new-password' : 'current-password'}
              />
              <button
                type="button"
                className="password-toggle-btn"
                onClick={() => setShowPassword(prev => !prev)}
                aria-label={showPassword ? 'Hide password' : 'Show password'}
                title={showPassword ? 'Hide password' : 'Show password'}
              >
                {showPassword ? <EyeOff size={16} /> : <Eye size={16} />}
              </button>
            </div>
          </div>

          <button
            type="submit"
            className="btn btn-primary"
            style={{ width: '100%', padding: '10px 16px', marginTop: 6 }}
            disabled={submitting}
          >
            {submitting ? 'Please wait…' : (isSignup ? 'Create Account' : 'Sign In')}
          </button>
        </form>

        {/* Visitor Demo Account Access */}
        <div style={{ display: 'flex', alignItems: 'center', margin: '18px 0 14px', gap: 12 }}>
          <div style={{ flex: 1, height: 1, backgroundColor: 'var(--color-rail)' }} />
          <span style={{ fontSize: 11, fontWeight: 600, color: 'var(--color-ink-3)', textTransform: 'uppercase', letterSpacing: '0.05em' }}>
            or explore
          </span>
          <div style={{ flex: 1, height: 1, backgroundColor: 'var(--color-rail)' }} />
        </div>

        <div
          className="demo-account-card"
          style={{
            padding: '14px 16px',
            borderRadius: 'var(--radius-control)',
            backgroundColor: 'var(--color-chalk)',
            border: '1px solid var(--color-rail)',
            display: 'flex',
            flexDirection: 'column',
            gap: 8,
          }}
        >
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <span style={{ fontSize: 13, fontWeight: 700, color: 'var(--color-harbor)', display: 'flex', alignItems: 'center', gap: 6 }}>
              <Sparkles size={15} style={{ color: 'var(--color-signal)' }} />
              Explore as Visitor
            </span>
            <span className="badge-mono" style={{ fontSize: 10, padding: '1px 6px', backgroundColor: 'var(--color-paper)' }}>
              Live Demo
            </span>
          </div>
          <p style={{ fontSize: 12, color: 'var(--color-ink-2)', margin: 0, lineHeight: 1.5 }}>
            Explore a pre-configured tenant workspace with live delivery metrics, sent &amp; failed notifications, templates, and DLQ entries.
          </p>
          <button
            type="button"
            className="btn btn-secondary"
            onClick={handleDemoLogin}
            disabled={submitting}
            style={{
              width: '100%',
              padding: '9px 14px',
              fontSize: 12,
              fontWeight: 600,
              display: 'flex',
              alignItems: 'center',
              justifyContent: 'center',
              gap: 6,
              marginTop: 2,
            }}
          >
            <span>{submitting ? 'Entering Demo Workspace…' : 'Use Demo Account to Explore'}</span>
            <ArrowRight size={14} />
          </button>
        </div>

        <div className="login-footer">
          <button
            type="button"
            className="login-toggle"
            onClick={() => { setIsSignup(!isSignup); setError(''); }}
          >
            {isSignup ? 'Already have an account? Sign in' : "Don't have an account? Sign up"}
          </button>
          <div style={{ marginTop: 14 }}>
            <Link
              to="/admin/login"
              style={{
                fontSize: 12,
                color: 'var(--color-ink-3)',
                textDecoration: 'none',
                fontWeight: 500,
              }}
            >
              Operator Sign In →
            </Link>
          </div>
        </div>
      </div>
    </div>
  );
}
