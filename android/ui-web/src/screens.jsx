// The screen types Java can show (WebSheet.java builds them). Menus and the map list are full pages; notices,
// text input and progress are dialogs. Each answers through `reply` (stays open) or `close` (answers and goes away).
// Built with BoardUI components (src/components, MIT) on Wolfrium's layout and palette (orange accent, our neutrals);
// Inter / Inter Display through BoardUI's theme.
import { useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { motion } from 'motion/react';
import { DistortionWave } from 'distortion-waves';
import Icon from './Icon.jsx';
import { Button } from '@/components/base/buttons/button';
import { SwitchTrack } from '@/components/base/switch/switch';
import { RadioDot } from '@/components/base/radio/radio';
import { Input as BoardInput } from '@/components/base/input/input';
import { Spinner } from '@/components/base/spinner/spinner';
import { ProgressBar } from '@/components/base/progress/progress';
import { Modal, ModalFooter } from '@/components/base/modal/modal';
import { WOLF_URL, pictureUrl } from './wolf.jsx';
import { MENU_ITEM, MENU_ITEM_COMPACT, MENU_ITEM_ACTIVE, MENU_ITEMS_CONTAINER } from '@/components/base/dropdown/menu-styles';
import MASCOT_PEEK from './assets/mascota-borde.png';
import MASCOT_LYING from './assets/mascota-tumbada.png';
import { t } from './i18n.js';
// The in-game menu's last section ('Herramientas' / 'Tools') shows as a short «More» tab.
const tools = title => title === 'Herramientas' || title === 'Tools';

const cx = (...c) => c.filter(Boolean).join(' ');
const EASE = [0.2, 0.8, 0.2, 1];
const TAP = { scale: 0.97 };

// ---------------------------------------------------------------- page (menus, lists)

/**
 * A full-screen page in the style of Android settings screens: a top bar (back arrow, the game's picture when
 * spec.image is set, the title, and the subtitle on the right) that stays while the content scrolls under it.
 */
function Page({ spec, open, onBack, children }) {
  return (
    <motion.div
      className="no-scrollbar safe-bottom fixed inset-0 z-10 overflow-y-auto bg-page text-ink"
      initial={{ opacity: 0, x: 24 }} animate={open ? { opacity: 1, x: 0 } : { opacity: 0, x: 24 }}
      transition={{ duration: open ? 0.22 : 0.16, ease: EASE }}
    >
      <header className="safe-top safe-x sticky top-0 z-10 bg-page">
        <div className="mx-auto flex min-h-16 max-w-4xl items-center gap-3 py-2 short:min-h-14">
          <motion.button aria-label={t('Volver', 'Back')} onClick={onBack} whileTap={TAP}
            className="-ml-2.5 grid h-11 w-11 shrink-0 place-items-center rounded-xl text-ink active:bg-raised">
            <Icon name="back" size={22} />
          </motion.button>
          {spec.image && <img src={pictureUrl(spec.image)} alt="" className="h-11 w-11 shrink-0 rounded-lg object-cover" />}
          {/* The whole title, on two lines if needed; the subtitle takes what is left on the right. */}
          <h1 className={cx('line-clamp-2 min-w-0 text-xl font-bold leading-tight', spec.subtitle ? 'max-w-[60%] shrink-0' : 'flex-1')}>{spec.title}</h1>
          {spec.subtitle && <p className="min-w-0 flex-1 truncate text-right text-[13px] text-ink-muted">{spec.subtitle}</p>}
        </div>
      </header>
      <div className="safe-x mx-auto max-w-4xl pb-4">{children}</div>
    </motion.div>
  );
}

// ---------------------------------------------------------------- dropdown (BoardUI compact menu)

/**
 * A small menu under the button that opened it (spec.anchor: the button's box in CSS px, `right` measured from
 * the right edge). One option is checked (spec.value); tapping an option closes with its id, tapping outside
 * closes with __dismiss. BoardUI's compact dropdown panel (menu-styles.ts), with a motion fade instead of the
 * react-aria data attributes.
 */
export function Dropdown({ spec, open, close }) {
  const a = spec.anchor || { bottom: 64, right: 16 };
  return (
    <div className="fixed inset-0 z-100" onClick={() => close({ id: '__dismiss' })}>
      <motion.div role="menu" aria-label={spec.title} onClick={e => e.stopPropagation()}
        style={{ top: a.bottom + 6, right: a.right, transformOrigin: 'top right' }}
        initial={{ opacity: 0, scale: 0.95, filter: 'blur(2px)' }}
        animate={open ? { opacity: 1, scale: 1, filter: 'blur(0px)' } : { opacity: 0, scale: 0.95, filter: 'blur(2px)' }}
        transition={{ duration: 0.15, ease: 'easeOut' }}
        className="fixed w-max min-w-[220px] max-w-[calc(100vw-32px)] rounded-[14px] border border-border-button-default bg-background-primary-default p-1 shadow-dropdown">
        {spec.title && <p className="px-2 pb-1 pt-1.5 text-xs font-medium text-text-tertiary">{spec.title}</p>}
        <div className={MENU_ITEMS_CONTAINER}>
          {spec.options.map(o => {
            const on = o.id === spec.value;
            return (
              <button key={o.id} role="menuitemradio" aria-checked={on} onClick={() => close({ id: o.id })}
                className={cx(MENU_ITEM, MENU_ITEM_COMPACT, 'rounded-[10px] text-sm active:bg-dropdown-item-hover-background', on && MENU_ITEM_ACTIVE)}>
                <span className={cx('flex-1', on && 'font-medium')}>{o.label}</span>
                <span className={cx('text-accent', !on && 'invisible')}><Icon name="check" size={16} /></span>
              </button>
            );
          })}
        </div>
      </motion.div>
    </div>
  );
}

// ---------------------------------------------------------------- dialog (notice, input, progress)

/**
 * Dims what is behind (the game or the library) and centers a flat panel. `leaving` fades both out slowly while
 * a wave crosses the panel, then calls onLeft.
 */
export function Dialog({ open, onScrim, leaving, onLeft, panel, scrim, children }) {
  const out = { duration: 0.85, delay: 0.3, ease: 'easeIn' };
  return (
    <motion.div className={cx('safe-dialog fixed inset-0 z-10 flex items-center justify-center', scrim || 'bg-black/50')}
      initial={{ opacity: 0 }} animate={{ opacity: open && !leaving ? 1 : 0 }}
      transition={leaving ? out : { duration: open ? 0.18 : 0.14 }}
      onAnimationComplete={() => { if (leaving) onLeft?.(); }}
      onClick={e => { if (e.target === e.currentTarget && !leaving) onScrim(); }}>
      <motion.div role="dialog" aria-modal="true"
        initial={{ opacity: 0, y: 16 }}
        animate={leaving ? { opacity: 0, y: -12, scale: 0.98 } : open ? { opacity: 1, y: 0 } : { opacity: 0, y: 16 }}
        transition={leaving ? out : { duration: open ? 0.22 : 0.14, ease: EASE }}
        className={panel || 'flex max-h-full w-full max-w-[400px] flex-col overflow-hidden rounded-xl bg-surface text-ink'}>
        {children}
      </motion.div>
    </motion.div>
  );
}

// Our button styles on BoardUI's Button variants.
const VARIANT = { primary: 'primary', ghost: 'secondary', danger: 'danger' };
// BoardUI's Button takes an icon component; ours are by name.
const iconCache = {};
const named = name => iconCache[name] ||= ({ className }) => <Icon name={name} size={17} className={className} />;

function Buttons({ buttons, stack, onPress }) {
  return (
    <div className={cx('flex flex-wrap gap-2 px-5 pb-4 pt-1 short:px-4 short:pb-3', stack && 'flex-col')}>
      {buttons.map(b => (
        <Button key={b.id} onClick={() => onPress(b.id)} variant={VARIANT[b.style] || 'secondary'}
          leadingIcon={b.icon ? named(b.icon) : undefined}
          className="min-h-11 flex-auto whitespace-nowrap rounded-xl px-4 text-[15px]">
          {b.label}
        </Button>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------- menu rows
// Plain rows on the page (no cards): icon, label with a grey line under it, and the control on the right.

// BoardUI's switch drawing; the whole row is the control.
const Switch = ({ on }) => <SwitchTrack state={{ isSelected: on, isDisabled: false, isFocusVisible: false }} size="md" />;

function RowText({ it, second }) {
  const line = second ?? it.detail;
  return (
    <span className="min-w-0 flex-1">
      <span className={cx('block text-base leading-snug', it.style === 'danger' && 'text-danger')}>{it.label}</span>
      {line && <span className="mt-0.5 block text-sm leading-snug text-ink-muted">{line}</span>}
    </span>
  );
}

const RowIcon = ({ it }) => it.icon
  ? <Icon name={it.icon} size={22} className={it.style === 'danger' ? 'text-danger' : 'text-ink-2'} />
  : null;

// The pressed highlight reaches a little past the text on both sides.
const ROW = '-mx-3 flex w-[calc(100%+1.5rem)] min-h-[64px] items-center gap-4 rounded-xl px-3 py-3 text-left active:bg-surface short:min-h-[54px] short:py-2';

/** The options of a choice row, in a dialog: tapping one picks it and closes. */
function Picker({ it, value, pick, cancel }) {
  return createPortal(
    <Dialog open onScrim={cancel}>
      <h1 className="px-5 pb-2 pt-5 text-lg font-bold">{it.label}</h1>
      <div className="no-scrollbar overflow-y-auto px-2 pb-3">
        {it.options.map(o => {
          const on = o.id === value;
          return (
            <button key={o.id} onClick={() => pick(o.id)}
              className={cx('flex min-h-[52px] w-full items-center gap-3 rounded-xl px-3 text-left text-base active:bg-raised',
                on && 'font-semibold text-accent')}>
              <RadioDot selected={on} size="md" />
              <span className="flex-1">{o.label}</span>
            </button>
          );
        })}
      </div>
    </Dialog>, document.body);
}

function Row({ it, reply, close }) {
  const [value, setValue] = useState(it.value);
  const [picking, setPicking] = useState(false);

  if (it.kind === 'note') return <p className="py-3 text-sm leading-snug text-ink-muted">{it.label}</p>;

  if (it.kind === 'toggle') {
    return (
      <button role="switch" aria-checked={!!value} className={ROW}
        onClick={() => { const on = !value; setValue(on); reply({ id: it.id, value: on }); }}>
        <RowIcon it={it} /><RowText it={it} /><Switch on={!!value} />
      </button>
    );
  }

  if (it.kind === 'choice') {
    const current = it.options.find(o => o.id === value);
    return (
      <>
        <button className={ROW} onClick={() => setPicking(true)}>
          <RowIcon it={it} /><RowText it={it} />
          <span className="max-w-[40%] shrink-0 truncate text-sm font-semibold text-accent">{current?.label}</span>
        </button>
        {picking && <Picker it={it} value={value} cancel={() => setPicking(false)}
          pick={id => { setPicking(false); setValue(id); reply({ id: it.id, value: id }); }} />}
      </>
    );
  }

  const tail = it.count != null
    ? <span className={cx('grid h-6 min-w-6 shrink-0 place-items-center rounded-xl px-2 text-xs font-bold',
        it.count ? 'bg-accent text-white' : 'bg-raised text-ink-2')}>{it.count}</span>
    : it.value != null
      ? <span className="shrink-0 text-sm font-semibold text-accent">{it.value}</span>
      : null;
  return (
    <button className={ROW} onClick={() => (it.keepOpen ? reply({ id: it.id }) : close({ id: it.id }))}>
      <RowIcon it={it} /><RowText it={it} />{tail}
    </button>
  );
}

const SECTION = { hidden: { opacity: 0, y: 8 }, shown: { opacity: 1, y: 0, transition: { duration: 0.2, ease: EASE } } };

export function Menu({ spec, open, reply, close }) {
  return (
    <Page spec={spec} open={open} onBack={() => close({ id: '__dismiss' })}>
      <motion.div initial="hidden" animate="shown" transition={{ staggerChildren: 0.04, delayChildren: 0.04 }}
        className={cx(spec.columns ? 'grid items-start gap-x-10 cols:grid-cols-2' : '')}>
        {spec.sections.map((sec, i) => (
          <motion.section key={i} variants={SECTION} className="pb-2">
            {sec.title && <h2 className="pb-1 pt-4 text-[13px] font-semibold text-accent">{sec.title}</h2>}
            {sec.items.map(it => <Row key={it.id} it={it} reply={reply} close={close} />)}
          </motion.section>
        ))}
      </motion.div>
    </Page>
  );
}

// In-game options only. Reply immediately, but keep each selection when switching tabs.
function DrawerItem({ it, value, change, close }) {
  if (it.kind === 'note') return <p className="game-setting text-[13px] leading-snug text-ink-2">{it.label}</p>;
  if (it.kind === 'choice') {
    return (
      <div className="game-setting" role="group" aria-label={it.label} data-setting={it.id}>
        <div className="game-setting-label"><RowIcon it={it} /><RowText it={it} /></div>
        <div className={cx('game-switches', it.options.length > 4 && 'wrap')}>
          {it.options.map(o => (
            <button key={o.id} aria-pressed={o.id === value}
              onClick={() => { if (o.id !== value) change(o.id); }}>
              {o.label}
            </button>
          ))}
        </div>
      </div>
    );
  }
  const toggle = it.kind === 'toggle';
  return (
    <button className="game-setting game-setting-label" data-setting={it.id} role={toggle ? 'switch' : undefined}
      aria-checked={toggle ? !!value : undefined}
      onClick={() => toggle ? change(!value) : close({ id: it.id })}>
      <RowIcon it={it} /><RowText it={it} />
      {toggle ? <Switch on={!!value} /> : <>
        {it.count != null && <span className="game-count">{it.count}</span>}
        <Icon name="chevron" size={15} className="text-ink-muted" />
      </>}
    </button>
  );
}

export function GameDrawer({ spec, open, reply, close }) {
  const [tab, setTab] = useState(spec.initialTab ?? 0);
  const [values, setValues] = useState({});
  const dismiss = () => close({ id: '__dismiss' });
  const handle = useRef(null);
  const panel = useRef(null);
  useEffect(() => { if (open) panel.current?.focus({ preventScroll: true }); }, [open]);
  const section = spec.sections[tab];
  const moveTab = e => {
    const count = spec.sections.length;
    const next = { ArrowRight: (tab + 1) % count, ArrowLeft: (tab + count - 1) % count,
      Home: 0, End: count - 1 }[e.key];
    if (next == null) return;
    e.preventDefault();
    setTab(next);
    e.currentTarget.children[next].focus();
  };
  const duration = open ? 0.22 : 0.15;
  return (
    <div className="fixed inset-0 z-20 flex justify-end" onKeyDown={e => {
      if (e.key === 'Escape') dismiss();
    }}>
      <motion.div aria-hidden="true" className="absolute inset-0 bg-black/40" onClick={dismiss}
        initial={{ opacity: 0 }} animate={{ opacity: open ? 1 : 0 }} transition={{ duration }} />
      <motion.aside ref={panel} tabIndex={-1} role="dialog" aria-modal="true" aria-labelledby="game-options-title"
        className="game-drawer relative flex min-h-0 flex-col bg-surface text-ink outline-none"
        initial={{ x: '100%' }} animate={{ x: open ? '0%' : '100%' }}
        transition={{ duration, ease: EASE }}>
        <header className="flex shrink-0 items-center gap-3" onPointerDown={e => {
          if (e.isPrimary) handle.current = [e.clientX, e.clientY];
        }} onPointerCancel={() => { handle.current = null; }} onPointerUp={e => {
          const start = handle.current;
          handle.current = null;
          if (start && e.clientX - start[0] > 64 && Math.abs(e.clientY - start[1]) < 36) dismiss();
        }}>
          <img src={pictureUrl(spec.image || 'wolf')} alt="" className="size-10 shrink-0 rounded-xl object-cover" />
          <div className="min-w-0 flex-1">
            <div className="flex flex-wrap items-baseline gap-x-2">
              <h1 id="game-options-title" className="text-lg font-bold leading-tight">{spec.title}</h1>
              {spec.version && <span className="text-xs font-medium text-ink-2">{spec.version}</span>}
            </div>
            <p className="mt-0.5 truncate text-[13px] text-ink-2">{spec.subtitle}</p>
          </div>
          <button aria-label={t('Cerrar opciones', 'Close options')} className="game-close" onClick={dismiss}>
            <Icon name="x" size={18} />
          </button>
        </header>
        <div className="game-tabs" role="tablist" aria-label={t('Secciones', 'Sections')} onKeyDown={moveTab}>
          {spec.sections.map((sec, i) => (
            <button key={i} id={'game-tab-' + i} role="tab" aria-controls="game-settings"
              aria-label={tools(sec.title) ? t('Más herramientas', 'More tools') : sec.title} aria-selected={tab === i} tabIndex={tab === i ? 0 : -1}
              onClick={() => setTab(i)}>
              {tools(sec.title) ? t('Más', 'More') : sec.title}
            </button>
          ))}
        </div>
        <div key={tab} className="game-settings" role="tabpanel" id="game-settings" aria-labelledby={'game-tab-' + tab}>
          {section.items.map(it => (
            <DrawerItem key={it.id} it={it} close={close} value={values[it.id] ?? it.value}
              change={value => {
                setValues(prev => ({ ...prev, [it.id]: value }));
                reply({ id: it.id, value });
              }} />
          ))}
        </div>
      </motion.aside>
    </div>
  );
}

// ---------------------------------------------------------------- list (map explorer)

export function List({ spec, open, close }) {
  const [query, setQuery] = useState('');
  const items = useMemo(() => {
    const q = query.trim().toLowerCase();
    return spec.items.filter(it => !q || String(it.label).toLowerCase().includes(q) || String(it.num ?? '').startsWith(q));
  }, [spec.items, query]);
  return (
    <Page spec={spec} open={open} onBack={() => close({ id: '__dismiss' })}>
      {spec.search && (
        <BoardInput value={query} onChange={setQuery} placeholder={spec.searchHint || t('Buscar', 'Search')} aria-label={spec.searchHint || t('Buscar', 'Search')}
          leadingIcon={named('search')} className="mb-3" fieldClassName="h-12 rounded-xl" />
      )}
      <div className="grid grid-cols-[repeat(auto-fill,minmax(200px,1fr))] gap-1.5">
        {items.map(it => (
          <motion.button key={it.id} onClick={() => close({ id: it.id })} whileTap={TAP}
            className="flex items-center gap-3 rounded-xl bg-surface px-4 py-3 text-left active:bg-raised">
            <span className="w-8 shrink-0 text-sm font-bold tabular-nums text-accent">{it.num ?? ''}</span>
            <span className="line-clamp-2 break-words text-[14px] font-semibold leading-tight">{it.label}</span>
          </motion.button>
        ))}
      </div>
      {items.length === 0 && <div className="py-10 text-center text-sm text-ink-muted">{spec.emptyText || t('Sin resultados', 'No results')}</div>}
    </Page>
  );
}

// ---------------------------------------------------------------- notice

const TONES = {
  error: { icon: 'stop', color: 'text-danger' },
  warning: { icon: 'alert', color: 'text-accent' },
  info: { icon: 'info', color: 'text-accent' },
  success: { icon: 'success', color: 'text-accent' },
};

export function Notice({ spec, open, close }) {
  const tone = TONES[spec.tone] || TONES.info;
  const buttons = spec.buttons || [{ id: 'ok', label: t('Aceptar', 'OK'), style: 'primary' }];
  // spec.wave: pressing a button sends a colour wave (distortion-waves, MIT) up the panel from it, and the notice
  // fades out while the wave crosses it, then answers. live={false}: the pressed button's own animation would
  // otherwise keep re-taking the panel's picture and the wave never got drawn.
  const wave = useRef(null);
  const foot = useRef(null);
  const [leaving, setLeaving] = useState(null);
  const answered = useRef(false);
  const finish = () => { if (leaving && !answered.current) { answered.current = true; close({ id: leaving }); } };
  const press = id => {
    if (!spec.wave || !wave.current) { close({ id }); return; }
    if (leaving) return;
    setLeaving(id);
    wave.current.play({ source: foot.current });
  };
  useEffect(() => {
    if (!leaving) return undefined;
    const t = setTimeout(finish, 2000); // in case the fade never reports its end
    return () => clearTimeout(t);
  });
  const body = (
    <div className="relative flex min-h-0 flex-col overflow-hidden rounded-xl">
      {/* spec.logo: Wolfrium's fox, large in the top right corner of the panel, fading out towards the text. */}
      {spec.logo && (
        <img src={WOLF_URL} alt="" aria-hidden="true"
          className="pointer-events-none absolute -right-3 -top-3 w-40 select-none opacity-30 short:w-28"
          style={{ maskImage: 'linear-gradient(to bottom left, #000 35%, transparent 85%)', WebkitMaskImage: 'linear-gradient(to bottom left, #000 35%, transparent 85%)' }} />
      )}
      <div className="no-scrollbar relative overflow-y-auto px-5 pb-3 pt-5 short:pt-4">
        {spec.image
          ? <img src={pictureUrl(spec.image)} alt="" className={cx('mb-3 h-14 w-14 short:mb-2 short:h-11 short:w-11', spec.image === 'wolf' ? 'object-contain' : 'rounded-xl object-cover')} />
          : <Icon name={spec.icon || tone.icon} size={28} className={cx('mb-3 short:mb-2', tone.color)} />}
        <h1 className="mb-1.5 text-lg font-bold">{spec.title}</h1>
        {spec.message && <p className="whitespace-pre-wrap text-sm leading-normal text-ink-2">{spec.message}</p>}
        {spec.mascot && <img src={MASCOT_LYING} alt="" aria-hidden="true" className="pointer-events-none mx-auto mt-3 w-[170px] select-none short:hidden" />}
        {spec.trace && (
          <details open={!!spec.traceOpen} className="mt-4 overflow-hidden rounded-xl bg-raised">
            <summary className="flex items-center gap-2 px-3.5 py-3 text-[13px] font-semibold text-ink-2">
              <Icon name="code" size={15} />{spec.traceLabel || t('Detalles técnicos', 'Technical details')}
            </summary>
            <pre className="max-h-[32vh] select-text overflow-auto whitespace-pre-wrap break-words px-3.5 pb-3 text-xs tabular-nums leading-relaxed text-ink-2">
              {spec.trace}
            </pre>
          </details>
        )}
      </div>
      <div ref={foot} className="relative"><Buttons buttons={buttons} stack={spec.stack} onPress={press} /></div>
    </div>
  );
  return (
    <Dialog open={open} leaving={!!leaving} onLeft={finish} onScrim={() => spec.dismissible !== false && close({ id: '__dismiss' })}
      panel={spec.mascot ? 'relative mt-[112px] flex max-h-[calc(100%-112px)] w-full max-w-[400px] flex-col rounded-xl text-ink' : undefined}>
      {/* spec.mascot: Wolfrium's fox girl peeking over the top edge, her fingers on the panel (design/mascota, borde_s3). */}
      {spec.mascot && (
        <img src={MASCOT_PEEK} alt="" aria-hidden="true"
          className="pointer-events-none absolute left-1/2 z-10 w-[168px] max-w-none -translate-x-1/2 select-none"
          style={{ bottom: 'calc(100% - 11px)' }} />
      )}
      {spec.wave
        ? <DistortionWave ref={wave} type="vertical" palette="sunset" cornerRadius={12} live={false} className="wave-root overflow-hidden rounded-xl bg-surface">{body}</DistortionWave>
        : body}
    </Dialog>
  );
}

// ---------------------------------------------------------------- text input

export function Input({ spec, open, close }) {
  const [text, setText] = useState(spec.value ?? '');
  const field = useRef(null);
  const max = spec.maxLength > 0 ? spec.maxLength : 0;
  useEffect(() => {
    const t = setTimeout(() => { field.current?.focus(); field.current?.select(); }, 220);
    return () => clearTimeout(t);
  }, []);
  const press = id => close(id === 'ok' ? { id, value: text } : { id });
  const buttons = [
    ...(spec.cancelable ? [{ id: 'cancel', label: spec.cancelLabel || t('Cancelar', 'Cancel'), style: 'ghost' }] : []),
    { id: 'ok', label: spec.okLabel || t('Aceptar', 'OK'), style: 'primary' },
  ];
  return (
    <Dialog open={open} onScrim={() => {}}>
      <div className="px-5 pb-4 pt-6 short:pt-4">
        <div className="mb-4 flex items-center gap-3">
          <Icon name={spec.icon || 'keyboard'} size={22} className="text-accent" />
          <h1 className="text-xl font-bold">{spec.title}</h1>
        </div>
        {spec.message && <p className="mb-3 text-sm text-ink-2">{spec.message}</p>}
        <BoardInput ref={field} value={text} onChange={setText} maxLength={max || undefined} aria-label={spec.title}
          autoComplete="off" spellCheck={false} onKeyDown={e => { if (e.key === 'Enter') press('ok'); }}
          fieldClassName="h-[52px] rounded-xl"
          trailingAddon={max > 0 ? <span className="pr-3 text-xs tabular-nums text-text-tertiary">{[...text].length}/{max}</span> : undefined} />
      </div>
      <Buttons buttons={buttons} onPress={press} />
    </Dialog>
  );
}

// ---------------------------------------------------------------- progress

// spec.image: the game's picture ('wolf' for Wolfrium's fox). The screen is BoardUI's Modal: the picture, the game's
// name (spec.name, or the name WolfUI.reveal() brings) and the current step over its progress bar, which sweeps while
// the work runs. When Java calls WolfUI.reveal() the bar fills in green, the step becomes «Importado» with a check, and
// an «Aceptar» button appears; it stays until that button, a tap outside or Android's back.
const GREEN_FILL = { '--color-accent-500': 'var(--color-green-500)' };

function DoneCheck() {
  return (
    <motion.span className="grid size-4 shrink-0 place-items-center rounded-full bg-green-500 text-white" aria-hidden="true"
      initial={{ scale: 0 }} animate={{ scale: 1 }} transition={{ type: 'spring', stiffness: 520, damping: 18 }}>
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="3.6" strokeLinecap="round" strokeLinejoin="round" className="size-2.5">
        <motion.path d="M5 12.5l4.5 4.5L19 7.5" initial={{ pathLength: 0 }} animate={{ pathLength: 1 }}
          transition={{ delay: 0.15, duration: 0.28, ease: 'easeOut' }} />
      </svg>
    </motion.span>
  );
}

export function Progress({ spec, open, message, revealed, revealTitle, close }) {
  const [fill, setFill] = useState(0);
  useEffect(() => {
    if (!revealed) return undefined;
    if (!spec.image) { close({ id: 'revealed' }); return undefined; }
    const raf = requestAnimationFrame(() => setFill(100)); // from empty, so the bar visibly fills
    return () => cancelAnimationFrame(raf);
  }, [revealed]);
  const leave = () => { if (revealed) close({ id: 'revealed' }); };
  if (spec.image) {
    const name = revealTitle || spec.name || spec.title;
    return (
      <Modal isOpen={open} onOpenChange={o => { if (!o) leave(); }} isDismissable={revealed} isKeyboardDismissDisabled
        size="sm" aria-label={name} overlayClassName="px-9" className="border-0">
        <div className="flex items-center gap-3 px-4">
          <img src={pictureUrl(spec.image)} alt=""
            className={cx('size-14 shrink-0', spec.image === 'wolf' ? 'object-contain' : 'rounded-xl object-cover')} />
          <div className="min-w-0 flex-1">
            <p className="line-clamp-2 text-title-3-semibold text-text-primary">{name}</p>
            <p className="mt-0.5 flex items-center gap-1.5 text-body-regular text-text-secondary">
              {revealed ? <DoneCheck /> : <Spinner size="xs" className="text-accent-500" aria-hidden />}
              <span className="truncate">{message}</span>
            </p>
          </div>
        </div>
        <div className="px-4 pt-2" style={revealed ? GREEN_FILL : undefined}>
          {revealed
            ? <ProgressBar value={fill} aria-label={message} />
            : <ProgressBar isIndeterminate aria-label={message} />}
        </div>
        {revealed && (
          <motion.div initial={{ opacity: 0, y: 6 }} animate={{ opacity: 1, y: 0 }} transition={{ delay: 0.35, duration: 0.25, ease: EASE }}>
            <ModalFooter>
              <Button variant="primary" onClick={leave} className="h-11 w-full rounded-xl text-[15px]">{spec.okLabel || t('Aceptar', 'OK')}</Button>
            </ModalFooter>
          </motion.div>
        )}
      </Modal>
    );
  }
  return (
    <Dialog open={open} onScrim={() => spec.dismissible !== false && close({ id: '__dismiss' })}>
      <div className="px-5 py-5">
        <Spinner size="lg" className="mb-3 text-accent" aria-label={spec.title} />
        <h1 className="mb-1.5 text-lg font-bold">{spec.title}</h1>
        <p className="whitespace-pre-wrap text-sm leading-normal text-ink-2">{message}</p>
        <ProgressBar isIndeterminate aria-label={spec.title} className="mt-4" />
      </div>
    </Dialog>
  );
}

// ---------------------------------------------------------------- toast

export function Toast({ text, show }) {
  return (
    <motion.div initial={false} animate={show ? { opacity: 1, y: 0 } : { opacity: 0, y: 16 }}
      transition={{ duration: 0.18, ease: EASE }} style={{ x: '-50%' }}
      className="pointer-events-none fixed bottom-7 left-1/2 z-20 flex items-center gap-2.5 rounded-xl bg-ink px-4 py-3 text-sm font-semibold text-page">
      <Icon name="check" size={16} className="text-accent" />
      <span>{text}</span>
    </motion.div>
  );
}
