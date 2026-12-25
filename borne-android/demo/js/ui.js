'use strict';
/* Les pièces de l'interface, portées de ui/*.kt. Une unité de l'appli vaut ici un pixel : tout l'écran
   est ensuite réduit ou agrandi d'un bloc à la taille de la tablette. */

/* ---- Boutons --------------------------------------------------------------------------------- */

const iconButton = (name, label, cls, act) => press(`key ${cls}`, label, act, pic(name));
const wordButton = (label, cls, act, name, size) => {
  const b = press(`word ${cls}`, null, act, name && pic(name), el('span', { cls: 'cut' }, label));
  if (size) b.style.fontSize = `${size}px`;
  return b;
};
const swapIcon = (button, name) => { const at = button.querySelector('.pic'); if (at.dataset.name !== name) { at.dataset.name = name; at.innerHTML = icon(name); } };
const words = (title, detail, cls = '') => el('span', { cls: `words ${cls}` }, el('b', {}, title), detail && el('span', { cls: 'soft' }, detail));

function toggle(name, on, act) {
  const b = el('button', { type: 'button', cls: 'toggle', role: 'switch', 'aria-label': name, 'aria-checked': `${on}` });
  b.addEventListener('click', () => { const now = b.getAttribute('aria-checked') !== 'true'; b.setAttribute('aria-checked', `${now}`); act(now); });
  return b;
}

/* Choix exclusif sur une ligne : Auto | Jour | Nuit. */
function segments(name, options, value, act) {
  const bar = el('div', { cls: 'seg', role: 'group', 'aria-label': name });
  const keys = options.map(([v, label]) => {
    const b = el('button', { type: 'button', 'aria-pressed': `${v === value}` }, label);
    b.addEventListener('click', () => {
      if (b.getAttribute('aria-pressed') === 'true') return;
      keys.forEach(k => k.setAttribute('aria-pressed', `${k === b}`));
      act(v);
    });
    return b;
  });
  bar.append(...keys);
  return bar;
}

/* ---- La borne au bord de l'écran ------------------------------------------------------------- */

class Dock {
  constructor(app) {
    const items = [['HOME', 'borne', 'Accueil'], ['MAP', 'map', 'Carte'], ['MUSIC', 'music', 'Musique'], ['PHONE', 'phone', 'Téléphone'], ['APPS', 'apps', 'Applications']];
    this.clock = el('span'); this.km = el('b'); this.unit = el('span');
    this.items = {};
    const keys = items.map(([id, name, label]) => (this.items[id] = press('item', label, () => app.select(id), pic(name))));
    onHold(this.items.MAP, () => app.chooseGps(() => app.openMap()));
    onHold(this.items.PHONE, () => app.choosePhone(() => {}));
    this.view = el('nav', { cls: 'dock', 'aria-label': 'Écrans' }, el('div', { cls: 'cap' }, this.clock), keys,
      press('trip', 'Compteur du trajet', () => app.showTrip(), this.km, this.unit));
    this.tick();
  }
  select(id) { for (const [k, b] of Object.entries(this.items)) if (k === id) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current'); }
  tick() {
    setText(this.clock, Units.clock(Date.now()));
    const [value, unit] = Trip.meters < 50 ? ['0', Prefs.miles ? 'mi' : 'km'] : Units.distance(Trip.meters);
    setText(this.km, value); setText(this.unit, unit);
  }
}

/* ---- Panneaux de direction ------------------------------------------------------------------- */

/* Un contour aux angles arrondis, comme les coins des vrais panneaux. */
function rounded(points, r) {
  const n = points.length, at = (p, q, d) => { const l = Math.hypot(q[0] - p[0], q[1] - p[1]) || 1, t = Math.min(d / l, 0.5); return `${(p[0] + (q[0] - p[0]) * t).toFixed(1)} ${(p[1] + (q[1] - p[1]) * t).toFixed(1)}`; };
  return points.map((p, i) => `${i ? 'L' : 'M'}${at(p, points[(i + n - 1) % n], r)}Q${p[0].toFixed(1)} ${p[1].toFixed(1)} ${at(p, points[(i + 1) % n], r)}`).join('') + 'Z';
}

/* Sa pointe dit de quel côté se trouve la destination, sa couleur si elle est loin. */
class Sign {
  static HEIGHT = 78;
  constructor(name, iconName, act, { place = null, over = '' } = {}) {
    Object.assign(this, { name, place, over, side: 'right', drawn: '' });
    this.shape = el('span', { cls: 'shape' });
    this.label = el('span', { cls: 'name cut' }, over && el('small', {}, over), name);
    this.value = el('b'); this.unit = el('span');
    this.view = press(`sign ${place ? '' : 'empty'}`, over ? `${over} : ${name}` : name, act, this.shape,
      el('span', { cls: 'ahead', html: '<svg viewBox="0 0 26 38" width="26" height="38" aria-hidden="true"><path d="M13 0l13 16h-9v21H9V16H0z" fill="currentColor"/></svg>' }),
      pic(iconName), this.label, place && el('span', { cls: 'far' }, this.value, this.unit));
  }

  update(fix) {
    if (this.place && fix) {
      const m = Geo.distance(fix, this.place), angle = Geo.norm180(Geo.bearing(fix, this.place) - fix.bearing);
      // Une marge évite que le panneau batte d'un côté à l'autre dans les virages.
      this.side = Math.abs(angle) < (this.side === 'ahead' ? 34 : 24) ? 'ahead' : angle < 0 ? 'left' : 'right';
      const [value, unit] = Units.distance(m);
      setText(this.value, value); setText(this.unit, unit);
      this.tone = m < 10000 ? 'near' : m < 60000 ? 'mid' : 'long';
    }
    this.draw();
  }

  draw() {
    const w = this.view.offsetWidth, h = Sign.HEIGHT, tip = h * 0.38, half = h / 2, key = `${w}|${this.side}|${this.tone}|${this.value.textContent.length}`;
    if (!w || key === this.drawn) return;
    this.drawn = key;
    this.view.dataset.side = this.side;
    this.view.dataset.tone = this.tone || 'near';
    // Un nom long rétrécit un peu avant d'être coupé.
    for (let size = this.place ? 26 : 23; size >= 19; size--) { this.label.style.fontSize = `${size}px`; if (this.label.scrollWidth <= this.label.clientWidth) break; }
    const outline = d => {
      if (this.side === 'ahead') return [[d, d], [w - d, d], [w - d, h - d], [d, h - d]];
      const point = d / Math.sin(Math.atan(half / tip)), shoulder = point + (half - d) * tip / half, x = v => this.side === 'right' ? w - v : v, far = this.side === 'right' ? d : w - d;
      return [[far, d], [x(shoulder), d], [x(point), half], [x(shoulder), h - d], [far, h - d]];
    };
    this.shape.innerHTML = this.place
      ? `<svg viewBox="0 0 ${w} ${h}"><path class="back" d="${rounded(outline(0), 9)}"/><path class="rim" d="${rounded(outline(5), 6)}"/></svg>`
      : `<svg viewBox="0 0 ${w} ${h}"><path class="back" d="${rounded(outline(2), 6)}"/><path class="rim" d="${rounded(outline(2), 6)}"/></svg>`;
  }
}

/* ---- Vitesse et nom de rue ------------------------------------------------------------------- */

class SpeedPlate {
  constructor() { this.value = el('b', {}, '–'); this.unit = el('span'); this.view = el('div', { cls: 'speed float' }, this.value, this.unit); this.update(null); }
  update(fix) { setText(this.value, fix ? `${Units.speed(fix.speed)}` : '–'); setText(this.unit, Units.speedUnit); }
}

/* La plaque émaillée de la rue où l'on roule. */
class StreetPlaque {
  constructor() { this.ref = el('b', { cls: 'ref' }); this.name = el('b', { cls: 'enamel cut' }); this.view = el('div', { cls: 'plaque', hidden: true }, this.ref, this.name); }
  update(fix) {
    const { name = '', ref = null, road = 0 } = fix?.street || {};
    setText(this.name, name); setText(this.ref, ref || '');
    show(this.name, !!name); show(this.ref, !!ref); show(this.view, !!name || !!ref);
    if (ref) { const [back, ink] = Shield.colors(ref, road); this.ref.style.cssText = `background:${back};color:${ink}`; }
  }
}

/* La progression du morceau, en marquage au sol : tirets devant, ligne continue derrière. */
class RoadBar {
  constructor(seek) {
    this.done = el('i');
    this.view = el('div', { cls: `road ${seek ? 'seek' : ''}` }, this.done);
    if (!seek) return;
    Object.entries({ role: 'slider', tabindex: 0, 'aria-label': 'Position dans le morceau', 'aria-valuemin': 0, 'aria-valuemax': 100 }).forEach(([k, v]) => this.view.setAttribute(k, v));
    const at = e => { const r = this.view.getBoundingClientRect(); return clamp((e.clientX - r.left) / r.width, 0, 1); };
    this.view.addEventListener('pointerdown', e => { try { this.view.setPointerCapture(e.pointerId); } catch { /* doigt déjà levé */ } this.drag = at(e); this.paint(this.drag); });
    this.view.addEventListener('pointermove', e => { if (this.drag != null) { this.drag = at(e); this.paint(this.drag); } });
    this.view.addEventListener('pointerup', e => { if (this.drag == null) return; const f = at(e); this.drag = null; seek(f); });
    this.view.addEventListener('pointercancel', () => { this.drag = null; });
    this.view.addEventListener('keydown', e => { const d = { ArrowRight: 0.03, ArrowUp: 0.03, ArrowLeft: -0.03, ArrowDown: -0.03 }[e.key]; if (d) { e.preventDefault(); seek(clamp(this.fraction + d, 0, 1)); } });
  }
  paint(f) { this.done.style.width = `${(f * 100).toFixed(2)}%`; }
  set(f) { this.fraction = f; if (this.drag == null) this.paint(f); if (this.view.hasAttribute('role')) this.view.setAttribute('aria-valuenow', Math.round(f * 100)); }
}

/* ---- Flèche d'une manœuvre, sur une grille de 48 --------------------------------------------- */

function maneuverIcon(m) {
  const S = (d, w = 6.4, more = '') => `<path d="${d}" fill="none" stroke="currentColor" stroke-width="${w}" stroke-linejoin="round" ${more}/>`;
  const tip = (x, y, angle, size = 9.6) => `<path transform="translate(${x} ${y}) rotate(${angle})" d="M0 ${-size * 1.25}L${size} ${size * 0.12}H${-size}Z"/>`;
  const faint = 'opacity=".35"', s = m.turn < 0 ? -1 : 1;
  let d = '';
  if (m.kind === 'ARRIVE') d = '<path d="M11 6h4.5v38H11zM18 7h23l-6 9 6 9H18z"/>';
  else if (m.kind === 'ROUNDABOUT') {
    // On entre par le bas et l'on tourne dans le sens inverse des aiguilles.
    const r = 10.5, cy = 25, sweep = Math.min(359, 180 - m.turn < 25 ? 540 - m.turn : 180 - m.turn), end = (90 - sweep) * RAD, out = m.turn * RAD;
    const ex = 24 + Math.sin(out) * (r + 3.5), ey = cy - Math.cos(out) * (r + 3.5);
    d = `<circle cx="24" cy="${cy}" r="${r}" fill="none" stroke="currentColor" stroke-width="5.4" ${faint}/>` +
      S(`M24 46V${cy + r}A${r} ${r} 0 ${sweep > 180 ? 1 : 0} 0 ${(24 + Math.cos(end) * r).toFixed(2)} ${(cy + Math.sin(end) * r).toFixed(2)}L${ex.toFixed(2)} ${ey.toFixed(2)}`, 5.4) +
      tip(ex.toFixed(2), ey.toFixed(2), m.turn, 7.4) + (m.exit ? `<text x="24" y="${cy + 4}" font-size="11" font-weight="700" text-anchor="middle">${m.exit}</text>` : '');
  } else if (m.kind === 'FORK') {
    const x = 24 - s * 7;
    d = S(`M${x} 30V6`, 6.4, faint) + S(`M${x} 44V32Q${x} 26 ${x + s * 5} 22L${x + s * 12} 15`) + tip(x + s * 12, 15, s * 45);
  } else {
    const size = Math.abs(m.turn);
    if (m.kind === 'DEPART' || !size) d = S('M24 44V18') + tip(24, 18, 0);
    else if (size <= 60) { const x = 24 - s * 6; d = S(`M${x} 44V28Q${x} 24 ${x + s * 3} 21L${x + s * 9} 15`) + tip(x + s * 9, 15, s * 45); }
    else if (size <= 112) { const x = 24 - s * 9; d = S(`M${x} 44V26Q${x} 18 ${x + s * 8} 18H${x + s * 13}`) + tip(x + s * 13, 18, s * 90); }
    else if (size <= 160) { const x = 24 - s * 9; d = S(`M${x} 44V13L${x + s * 14} 27`) + tip(x + s * 14, 27, s * 135); }
    else d = S('M34 44V19A10 10 0 0 0 14 19V27') + tip(14, 27, 180);
  }
  return `<svg viewBox="0 0 48 48" fill="currentColor" aria-hidden="true">${d}</svg>`;
}

/* ---- Le panneau de la prochaine manœuvre ----------------------------------------------------- */

class GuidePlate {
  constructor() {
    this.icon = el('span', { cls: 'arrow' }); this.distance = el('b', { cls: 'distance' }); this.street = el('b', { cls: 'street' });
    this.then = el('span', { cls: 'arrow small' }); this.thenBox = el('span', { cls: 'then' }, 'puis', this.then);
    this.view = el('div', { cls: 'guide', hidden: true }, this.icon, el('div', { cls: 'say' }, el('div', { cls: 'top' }, this.distance, this.thenBox), this.street));
  }
  update({ route, progress: p }) {
    const next = p?.next || route.maneuvers[0], after = p?.then && next.kind !== 'ARRIVE' && p.then.along - next.along < 180 ? p.then : null;
    this.view.dataset.panel = next.kind === 'ARRIVE' ? 'to-local' : Shield.panel(next.ref);
    if (this.shown !== next) { this.shown = next; this.icon.innerHTML = maneuverIcon(next); }
    setText(this.distance, p ? Units.distanceText(p.toNext) : '');
    setText(this.street, p ? Phrases.title(next) : "Suivez l'itinéraire");
    show(this.thenBox, !!after);
    if (after && this.after !== after) { this.after = after; this.then.innerHTML = maneuverIcon(after); }
  }
}

/* Arrivée, temps et distance restants, sur une ligne. */
class EtaStrip {
  constructor() {
    this.arrival = el('b'); this.time = el('b'); this.distance = el('b');
    this.view = el('div', { cls: 'eta' }, [[this.arrival, 'arrivée'], [this.time, 'restant'], [this.distance, 'à parcourir']].map(([v, label]) => el('span', {}, v, label)));
  }
  update({ route, progress: p }) {
    const seconds = p ? p.seconds : route.duration;
    setText(this.arrival, Units.clock(Date.now() + seconds * 1000));
    setText(this.time, Units.duration(seconds));
    setText(this.distance, Units.distanceText(p ? p.remaining : route.length));
  }
}

/* ---- À l'écoute ------------------------------------------------------------------------------ */

class MusicCard {
  constructor(open) {
    this.art = el('span', { cls: 'cover' }); this.title = el('b'); this.artist = el('span', { cls: 'soft cut' });
    this.bar = new RoadBar();
    this.play = iconButton('play', 'Lecture', 'ink main', () => Music.toggle());
    this.view = el('section', { cls: 'card music', 'aria-label': "À l'écoute" },
      press('now', 'Ouvrir la musique', open, this.art, el('span', { cls: 'words' }, this.title, this.artist)), this.bar.view,
      el('div', { cls: 'keys' }, iconButton('prev', 'Précédent', 'well', () => Music.previous()), this.play, iconButton('next', 'Suivant', 'well', () => Music.next())));
    this.update();
  }
  update() {
    const { song } = Music;
    if (this.shown !== song) { this.shown = song; this.art.innerHTML = coverArt(song.artist); setText(this.title, song.title); setText(this.artist, song.artist); }
    paintPlay(this.play);
    this.tick();
  }
  tick() { this.bar.set(Music.position / Music.song.seconds); }
}
function paintPlay(button) { swapIcon(button, Music.playing ? 'pause' : 'play'); button.setAttribute('aria-label', Music.playing ? 'Pause' : 'Lecture'); }

/* ---- Icônes d'applis ------------------------------------------------------------------------- */

/* Des applis d'exemple ; chaque tablette a les siennes. Waze garde un pictogramme neutre : son logo lui appartient. */
const APPS = [
  ['bluetooth', 'Bluetooth', '#1467C8', 'phone'], ['calculatrice', 'Calculatrice', '#8A6B4F', 'plusminus'], ['camera', 'Caméra de recul', '#3A4449', 'camera'],
  ['egaliseur', 'Égaliseur', '#9C3587', 'sliders'], ['fichiers', 'Fichiers', '#B87503', 'folder'], ['galerie', 'Galerie', '#23805A', 'picture'],
  ['horloge', 'Horloge', '#3C4C8F', 'recent'], ['meteo', 'Météo', '#2A7FA8', 'sun'], ['navigateur', 'Navigateur', '#2C6E9F', 'globe'],
  ['parametres', 'Paramètres', '#59636B', 'settings'], ['radio', 'Radio FM', '#7A2E8E', 'radio'], ['video', 'Vidéo', '#B63333', 'play'], ['waze', 'Waze', '#3F6E9E', 'recenter'],
].map(([id, name, color, glyph]) => ({ id, name, color, glyph }));
const appOf = id => APPS.find(a => a.id === id) || null;
const appIcon = app => el('span', { cls: 'tile', style: `background:${app.color}`, html: icon(app.glyph) });

/* ---- Panneau posé par-dessus l'écran --------------------------------------------------------- */

class Sheet {
  constructor(title, close) {
    this.close = close;
    this.body = el('div', { cls: 'body' });
    const id = `titre-${Sheet.count = (Sheet.count || 0) + 1}`;
    this.view = el('div', { cls: 'veil', onclick: e => { if (e.target === this.view) close(); } },
      el('section', { cls: 'sheet', role: 'dialog', 'aria-modal': 'true', 'aria-labelledby': id },
        el('header', {}, el('h2', { id }, title), iconButton('close', 'Fermer', 'clear', close)), this.body));
  }
  option(label, { detail, glyph, app, act = () => {} } = {}) {
    this.body.append(el('button', { type: 'button', cls: 'option', onclick: () => { this.close(); act(); } }, app ? appIcon(app) : glyph && pic(glyph), words(label, detail)));
    return this;
  }
  note(text) { this.body.append(el('p', { cls: 'soft' }, text)); return this; }
  figures(...cells) { this.body.append(el('div', { cls: 'figures' }, cells.map(([value, label]) => el('span', {}, el('b', {}, value), label)))); return this; }
}

/* ---- La petite borne, posée sur l'autre appli ------------------------------------------------ */

class MiniBorne {
  constructor(app) {
    this.app = app;
    const key = (name, label, act) => press('', label, act, pic(name));
    this.play = key('play', 'Lecture', () => Music.toggle());
    this.view = el('div', { cls: 'mini', role: 'group', 'aria-label': 'Petite borne' }, press('cap', 'Revenir à Borne', () => app.comeBack(), pic('borne')), this.play, key('next', 'Titre suivant', () => Music.next()));
    this.drag();
    this.stopListening = Music.onChange.listen(() => paintPlay(this.play));
    paintPlay(this.play);
  }

  /* La place laissée par les barres d'Android. */
  room() { const { view } = this, box = view.offsetParent; return box ? [box.clientWidth - view.offsetWidth, box.clientHeight - view.offsetHeight] : [0, 0]; }
  move(x, y) { const [w, h] = this.room(); this.x = clamp(x, 0, w); this.y = clamp(y, 0, h); this.view.style.translate = `${this.x}px ${this.y}px`; }
  place() { const [w, h] = this.room(); this.move(Prefs.miniRight ? w - 8 : 8, h * Prefs.miniHeight); }

  drag() {
    const { view } = this;
    let from = null, dragged = 0;
    view.addEventListener('pointerdown', e => { from = { x: this.x, y: this.y, px: e.clientX, py: e.clientY, id: e.pointerId, on: false }; view.classList.remove('settle'); });
    addEventListener('pointermove', this.moving = e => {
      if (!from || e.pointerId !== from.id) return;
      const dx = (e.clientX - from.px) / this.app.k, dy = (e.clientY - from.py) / this.app.k;
      if (!from.on && Math.hypot(dx, dy) > 16) from.on = true;
      if (from.on) this.move(from.x + dx, from.y + dy);
    });
    addEventListener('pointerup', this.ending = () => {
      if (from?.on) {
        // Lâchée, elle rejoint le bord le plus proche : au milieu, elle cacherait la route.
        const [w, h] = this.room();
        dragged = Date.now();
        Prefs.miniRight = this.x > w / 2; Prefs.miniHeight = h ? this.y / h : 0;
        savePrefs();
        view.classList.add('settle');
        this.place();
      }
      from = null;
    });
    addEventListener('pointercancel', this.ending);
    view.addEventListener('click', e => { if (Date.now() - dragged < 400) { e.preventDefault(); e.stopImmediatePropagation(); } }, true);
  }

  remove() {
    this.stopListening();
    removeEventListener('pointermove', this.moving);
    removeEventListener('pointerup', this.ending);
    removeEventListener('pointercancel', this.ending);
    this.view.remove();
  }
}
