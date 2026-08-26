// Global capture of the browser's beforeinstallprompt event so a user-triggered
// "Install" button can fire the native prompt any time during the session.
// Chrome/Edge fire this once per session when the page is install-eligible.

let deferredPrompt = null;
const listeners = new Set();

function emit() {
  for (const fn of listeners) fn(getState());
}

export function getState() {
  const standalone = typeof window !== 'undefined'
    && (window.matchMedia('(display-mode: standalone)').matches || window.navigator.standalone === true);
  return {
    canPrompt: !!deferredPrompt && !standalone,
    installed: standalone,
    isIOS: typeof window !== 'undefined'
      && /iPad|iPhone|iPod/.test(window.navigator.userAgent) && !window.MSStream,
  };
}

export function subscribe(fn) {
  listeners.add(fn);
  fn(getState());
  return () => listeners.delete(fn);
}

export async function triggerInstall() {
  if (!deferredPrompt) return { outcome: 'unavailable' };
  try {
    deferredPrompt.prompt();
    const choice = await deferredPrompt.userChoice;
    deferredPrompt = null;
    emit();
    return choice;
  } catch {
    return { outcome: 'error' };
  }
}

if (typeof window !== 'undefined') {
  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    deferredPrompt = e;
    emit();
  });
  window.addEventListener('appinstalled', () => {
    deferredPrompt = null;
    emit();
  });
}
