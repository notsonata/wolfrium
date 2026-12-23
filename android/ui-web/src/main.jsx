// Wolfrium overlay: menus, notices, text input, lists and progress drawn over the game (or the library).
// Java (WebSheet.java) calls window.WolfUI.show(spec) / hide() / back() / progress(text) / reveal() / toast(text) and gets each
// answer through WolfriumHost.reply(json): {token, id, value?, closed?}. Opened in a PC browser (no Android bridge),
// the page shows a gallery of sample screens instead (preview.jsx).
// Theme: every spec carries theme ("system" | "light" | "dark", the user's choice) and systemDark (the phone's
// dark mode, which the WebView itself does not report: it follows the app's light Android theme).
import { StrictMode, useEffect, useRef, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { MotionConfig } from 'motion/react';
import './index.css';
import './drawer.css';
import { Dropdown, GameDrawer, Input, List, Menu, Notice, Progress, Toast } from './screens.jsx';
import Preview from './preview.jsx';
import Cheats from './Cheats.jsx';
import PadPicker from './PadPicker.jsx';

const host = window.WolfriumHost;
const CLOSE_MS = 170; // fade-out before the "closed" answer goes to Java

function send(answer) {
  const msg = JSON.stringify(answer);
  if (host) host.reply(msg);
  else { console.log('reply', msg); window.previewReply?.(answer); }
}

const systemDark = () => window.matchMedia?.('(prefers-color-scheme: dark)').matches ?? false;
let themeChoice = 'system', themeSystemDark = systemDark();
/** Switches the CSS palette (src/index.css) between light and dark. */
export function applyTheme(choice = themeChoice, sysDark = themeSystemDark) {
  themeChoice = choice; themeSystemDark = sysDark;
  document.documentElement.classList.toggle('dark', choice === 'dark' || (choice !== 'light' && sysDark));
}
applyTheme();

function App() {
  const [screen, setScreen] = useState(null);
  const [open, setOpen] = useState(false);
  const [progressText, setProgressText] = useState('');
  const [revealTitle, setRevealTitle] = useState('');
  const [revealed, setRevealed] = useState(false);
  const revealedNow = useRef(false);
  const [toast, setToast] = useState({ text: '', show: false });
  const token = useRef(0), current = useRef(null), closing = useRef(false), isOpen = useRef(false), toastTimer = useRef(0);

  const setOpenBoth = v => { isOpen.current = v; setOpen(v); };

  // An answer that keeps the screen up (toggles, choices, keepOpen rows).
  const reply = answer => {
    if (answer.id === 'theme') applyTheme(answer.value);  // the theme choice shows at once; Java stores it
    send({ token: token.current, ...answer });
  };

  // Answers and closes; a screen shown meanwhile is left alone.
  const close = answer => {
    if (closing.current) return;
    closing.current = true;
    setOpenBoth(false);
    const mine = token.current;
    setTimeout(() => {
      if (mine === token.current) { setScreen(null); closing.current = false; current.current = null; }
      send({ token: mine, closed: true, ...(answer || { id: '__closed' }) });
    }, CLOSE_MS);
  };

  useEffect(() => {
    window.WolfUI = {
      show(spec) {
        if (typeof spec === 'string') spec = JSON.parse(spec);
        token.current = spec.token ?? token.current + 1;
        current.current = spec; closing.current = false;
        if (spec.theme) applyTheme(spec.theme, spec.systemDark ?? systemDark());
        setProgressText(spec.message || '');
        setRevealed(false); revealedNow.current = false; setRevealTitle('');
        setScreen(spec);
        // A screen replacing another one stays up; a new one fades in.
        if (!isOpen.current) requestAnimationFrame(() => requestAnimationFrame(() => {
          if (current.current === spec && !closing.current) setOpenBoth(true);
        }));
      },
      hide() { if (current.current) { closing.current = false; close(null); } },
      // Android back button: dismiss when allowed; returns whether a screen was up.
      back() {
        const s = current.current;
        if (!s) return false;
        if (s.type === 'cheats' && !window.dispatchEvent(new Event('cheats-back', { cancelable: true }))) return true;
        if (s.type === 'progress' && revealedNow.current) close({ id: 'revealed' }); // a finished import: back leaves it
        else if (s.dismissible !== false && s.type !== 'progress') close({ id: '__dismiss' });
        return true;
      },
      progress(text) { setProgressText(text); },
      // The work behind a progress screen with a picture is done: the picture comes out of the mosaic, then the
      // screen closes and answers { id: 'revealed', closed: true }.
      // text: the label of the finished state («Importado»); title: what it is about (the game's name).
      reveal(text, title) { if (text) setProgressText(text); setRevealTitle(title || ''); setRevealed(true); revealedNow.current = true; },
      // Before a toast with no screen up: the theme setting and the phone's dark mode, from Java.
      theme(choice, sysDark) { applyTheme(choice, sysDark); },
      toast(text, ms = 2200) {
        setToast({ text, show: true });
        clearTimeout(toastTimer.current);
        toastTimer.current = setTimeout(() => setToast(t => ({ ...t, show: false })), ms);
      },
    };
    host?.ready?.();
  }, []);

  const props = screen && { key: screen.token, spec: screen, open, reply, close };
  const Screen = screen && { drawer: GameDrawer, cheats: Cheats, padpicker: PadPicker, menu: Menu, dropdown: Dropdown, notice: Notice, input: Input, list: List, progress: Progress }[screen.type];
  return (
    // reducedMotion="user": with the system's "remove animations" setting, only fades remain.
    <MotionConfig reducedMotion="user">
      {!host && <Preview />}
      {Screen && <Screen {...props} message={progressText} revealed={revealed} revealTitle={revealTitle} />}
      <Toast {...toast} />
    </MotionConfig>
  );
}

createRoot(document.getElementById('root')).render(<StrictMode><App /></StrictMode>);
