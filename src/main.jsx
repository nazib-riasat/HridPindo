import React from 'react';
import ReactDOM from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { AuthProvider } from './context/AuthContext';
import { LanguageProvider } from './i18n';
import { ThemeProvider } from './context/ThemeContext';
import App from './App';
import InstallPrompt from './components/InstallPrompt';
import ErrorBoundary from './components/ErrorBoundary';
import './styles/global.css';

// Pinch-zoom stays ENABLED (IMPROVEMENTS F5): our patients skew older and must
// be able to magnify text. Accidental double-tap zoom is suppressed via
// `touch-action: manipulation` in global.css instead of event blocking.

ReactDOM.createRoot(document.getElementById('root')).render(
  <React.StrictMode>
    <BrowserRouter>
      <ThemeProvider>
        <LanguageProvider>
          <AuthProvider>
            <ErrorBoundary>
              <App />
            </ErrorBoundary>
            <InstallPrompt />
          </AuthProvider>
        </LanguageProvider>
      </ThemeProvider>
    </BrowserRouter>
  </React.StrictMode>
);
