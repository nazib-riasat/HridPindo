import { Component } from 'react';

export default class ErrorBoundary extends Component {
  constructor(props) {
    super(props);
    this.state = { error: null, info: null };
  }

  static getDerivedStateFromError(error) {
    return { error };
  }

  componentDidCatch(error, info) {
    this.setState({ info });
    console.error('[ErrorBoundary]', error, info);
  }

  reset = () => this.setState({ error: null, info: null });

  copyDetails = async () => {
    const stack = this.state.error?.stack || String(this.state.error);
    const componentStack = this.state.info?.componentStack || '';
    try {
      await navigator.clipboard.writeText(`${stack}\n${componentStack}`);
    } catch { /* clipboard unavailable — nothing to do */ }
  };

  render() {
    if (!this.state.error) return this.props.children;

    const stack = this.state.error?.stack || String(this.state.error);
    const componentStack = this.state.info?.componentStack || '';
    // Raw stack traces are a dev affordance; patients get a friendly screen
    // with a copy-details button for support (IMPROVEMENTS F5).
    const showStacks = import.meta.env.DEV;

    return (
      <div style={{
        minHeight: '100vh', padding: 24, background: 'var(--warning-light)',
        color: 'var(--text)', fontFamily: showStacks ? 'ui-monospace, Menlo, monospace' : 'var(--font-sans)',
      }}>
        <div style={{ maxWidth: 720, margin: '0 auto' }}>
          <h1 style={{ fontSize: 20, fontWeight: 700, marginBottom: 8 }}>Something went wrong on this screen.</h1>
          <p style={{ fontSize: 13, color: 'var(--text-secondary)', marginBottom: 16 }}>
            {showStacks
              ? 'The page hit a runtime error. Details below — please share this with the developer.'
              : 'The page hit an unexpected error. You can try again, or copy the technical details to share with support.'}
          </p>
          {showStacks && (
            <>
              <pre style={{
                whiteSpace: 'pre-wrap', wordBreak: 'break-word',
                background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 12,
                padding: 14, fontSize: 12, lineHeight: 1.5, marginBottom: 12,
              }}>{stack}</pre>
              {componentStack && (
                <pre style={{
                  whiteSpace: 'pre-wrap', wordBreak: 'break-word',
                  background: 'var(--surface)', border: '1px solid var(--border)', borderRadius: 12,
                  padding: 14, fontSize: 11, lineHeight: 1.5, color: 'var(--text-secondary)', marginBottom: 12,
                }}>{componentStack}</pre>
              )}
            </>
          )}
          <div style={{ display: 'flex', gap: 10, flexWrap: 'wrap' }}>
            <button onClick={this.reset} style={btn(true)}>Try again</button>
            <button onClick={() => { window.location.href = '/'; }} style={btn(false)}>Go home</button>
            {!showStacks && (
              <button onClick={this.copyDetails} style={btn(false)}>Copy details</button>
            )}
          </div>
        </div>
      </div>
    );
  }
}

function btn(primary) {
  return {
    padding: '10px 18px', borderRadius: 12,
    background: primary ? 'var(--accent)' : 'var(--surface)',
    color: primary ? 'var(--on-accent)' : 'var(--accent-ink)',
    border: primary ? '1px solid transparent' : '1px solid var(--border)',
    fontWeight: 700, fontSize: 13, cursor: 'pointer', fontFamily: 'var(--font-sans)',
  };
}
