// The control editor's panel: what a new on-screen button does (game actions or a keyboard), and the hidden controls
// to bring back. Buttons are drawn as TouchPad.java draws them on the pad. One tap answers { id } and closes.
import { useEffect, useRef, useState } from 'react';
import { motion } from 'motion/react';
import Icon from './Icon.jsx';
import { t } from './i18n.js';
import './pad-picker.css';

const EASE = [0.2, 0.8, 0.2, 1];
const TURN = { up: -90, down: 90, left: 180, right: 0 };
const LETTERS = { ok: 'A', cancel: 'B', sub: 'X' };

function Glyph({ id }) {
  if (id in TURN) return <path d="M9.5 6.5 18 12l-8.5 5.5z" transform={`rotate(${TURN[id]} 12 12)`} />;
  switch (id) {
    case 'fast': return <path d="M5 7l7 5-7 5zM12.5 7l7 5-7 5z" />;
    case 'others': return <><circle cx="6" cy="12" r="1.7" /><circle cx="12" cy="12" r="1.7" /><circle cx="18" cy="12" r="1.7" /></>;
    case 'menu': case 'start': return <path className="line" d="M6 8h12M6 12h12M6 16h12" />;
    case 'joy': return <><circle className="line" cx="12" cy="12" r="8" /><circle cx="12" cy="12" r="4" /></>;
    case 'dpad': return <path d="M9.5 4h5v5.5H20v5h-5.5V20h-5v-5.5H4v-5h5.5z" />;
    case 'face': return <><circle cx="12" cy="6" r="2.6" /><circle cx="12" cy="18" r="2.6" /><circle cx="6" cy="12" r="2.6" /><circle cx="18" cy="12" r="2.6" /></>;
    case 'mouse0': case 'mouse1': case 'mouse2': return <>
      <rect className="line" x="6.5" y="4" width="11" height="16" rx="5.5" />
      {id === 'mouse0' && <path d="M12 4v6.5H6.5v-1A5.5 5.5 0 0 1 12 4z" />}
      {id === 'mouse1' && <path d="M12 4v6.5h5.5v-1A5.5 5.5 0 0 0 12 4z" />}
      {id === 'mouse2' && <rect x="10.6" y="6" width="2.8" height="5" rx="1.4" />}
    </>;
    default: return null;
  }
}

function Tile({ it, pick }) {
  const key = it.id.includes('key:'), id = it.id.replace('show:', '');
  return (
    <button className="pad-tile" onClick={() => pick(it.id)}
      aria-label={it.label + (it.on ? ', ' + t('ya en pantalla', 'already on screen') : '')}>
      <span className="pad-button" data-action={id} data-key={key || undefined} aria-hidden="true">
        {key ? it.cap : LETTERS[id] || <svg viewBox="0 0 24 24"><Glyph id={id} /></svg>}
      </span>
      <span className="pad-tile-text">
        <span className="pad-tile-label">{it.label}</span>
        {it.detail && <span className="pad-tile-detail">{it.detail}</span>}
      </span>
      {it.on && <span className="pad-on" aria-hidden="true" />}
    </button>
  );
}

function Actions({ groups, pick }) {
  return groups.map(g => (
    <section key={g.title}>
      <h2 className="pad-title">{g.title}</h2>
      <div className={'pad-tiles' + (g.wide ? ' wide' : '')}>{g.items.map(it => <Tile key={it.id} it={it} pick={pick} />)}</div>
    </section>
  ));
}

function Keyboard({ groups, pick }) {
  return groups.map((g, i) => (
    <section key={i}>
      {g.title && <h2 className="pad-title">{g.title}</h2>}
      <div className="pad-keys">
        {g.rows.map((row, r) => (
          // Ten key widths a row in the letters block: shorter rows are centred, as on a keyboard.
          <div key={r} style={i ? undefined : { paddingInline: Math.max(0, 10 - row.reduce((n, k) => n + k.wide, 0)) * 5 + '%' }}>
            {row.map(k => (
              <button key={k.id} className="pad-key" style={{ flexGrow: k.wide }} data-long={k.cap.length > 1 || undefined}
                aria-label={k.label + (k.on ? ', ' + t('ya en pantalla', 'already on screen') : '')} onClick={() => pick(k.id)}>
                {k.cap}{k.on && <span className="pad-on" aria-hidden="true" />}
              </button>
            ))}
          </div>
        ))}
      </div>
    </section>
  ));
}

export default function PadPicker({ spec, open, close }) {
  const tabs = [['actions', t('Botones', 'Buttons')], ['keyboard', t('Teclado', 'Keyboard')]];
  if (spec.hidden.length) tabs.push(['hidden', t('Ocultos', 'Hidden') + ' · ' + spec.hidden.length]);
  const [tab, setTab] = useState(spec.tab || 'actions');
  const panel = useRef(null);
  useEffect(() => { if (open) panel.current?.focus({ preventScroll: true }); }, [open]);
  const dismiss = () => close({ id: '__dismiss' });
  const pick = id => close({ id });
  const moveTab = e => {
    const at = tabs.findIndex(x => x[0] === tab), n = tabs.length;
    const next = { ArrowRight: (at + 1) % n, ArrowLeft: (at + n - 1) % n, Home: 0, End: n - 1 }[e.key];
    if (next == null) return;
    e.preventDefault();
    setTab(tabs[next][0]);
    e.currentTarget.children[next].focus();
  };
  const duration = open ? 0.22 : 0.15;
  return (
    <div className="fixed inset-0 z-20 flex justify-end" onKeyDown={e => { if (e.key === 'Escape') dismiss(); }}>
      <motion.div aria-hidden="true" className="absolute inset-0 bg-black/40" onClick={dismiss}
        initial={{ opacity: 0 }} animate={{ opacity: open ? 1 : 0 }} transition={{ duration }} />
      <motion.aside ref={panel} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby="pad-picker-title" data-style={spec.style}
        className="game-drawer pad-picker relative flex min-h-0 flex-col bg-surface text-ink outline-none"
        initial={{ x: '100%' }} animate={{ x: open ? '0%' : '100%' }} transition={{ duration, ease: EASE }}>
        <header className="flex shrink-0 items-center gap-3">
          <div className="min-w-0 flex-1">
            <h1 id="pad-picker-title" className="text-lg font-bold leading-tight">{spec.title}</h1>
            <p className="mt-0.5 truncate text-[13px] text-ink-2">{spec.subtitle}</p>
          </div>
          <button aria-label={t('Cerrar', 'Close')} className="game-close" onClick={dismiss}><Icon name="x" size={18} /></button>
        </header>
        <div className="game-tabs" role="tablist" onKeyDown={moveTab}>
          {tabs.map(([id, label]) => (
            <button key={id} id={'pad-tab-' + id} role="tab" aria-controls="pad-panel" aria-selected={tab === id}
              tabIndex={tab === id ? 0 : -1} onClick={() => setTab(id)}>{label}</button>
          ))}
        </div>
        <div key={tab} className="game-settings" role="tabpanel" id="pad-panel" aria-labelledby={'pad-tab-' + tab}>
          {tab === 'keyboard' ? <Keyboard groups={spec.keyboard} pick={pick} />
            : <Actions pick={pick} groups={tab === 'hidden' ? [{ title: t('Toca para volver a mostrarlo', 'Tap to show it again'), items: spec.hidden }] : spec.actions} />}
        </div>
      </motion.aside>
    </div>
  );
}
