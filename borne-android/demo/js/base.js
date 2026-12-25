'use strict';
/* Les briques communes, avec les mêmes noms que dans l'appli Android : géographie, unités, couleurs, réglages. */

const RAD = Math.PI / 180;
const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
const two = v => String(v).padStart(2, '0');

const Geo = {
  /* Mercator normalisé : le monde entier tient dans [0, 1] x [0, 1]. */
  mx: lon => (lon + 180) / 360,
  my: lat => (1 - Math.asinh(Math.tan(lat * RAD)) / Math.PI) / 2,
  lon: mx => mx * 360 - 180,
  lat: my => Math.atan(Math.sinh(Math.PI * (1 - 2 * my))) / RAD,
  metersPerUnit: lat => 40075016.686 * Math.cos(lat * RAD),
  distance(a, b) {
    const h = Math.sin((b.lat - a.lat) * RAD / 2) ** 2 +
      Math.cos(a.lat * RAD) * Math.cos(b.lat * RAD) * Math.sin((b.lon - a.lon) * RAD / 2) ** 2;
    return 2 * 6371008.8 * Math.asin(Math.sqrt(Math.min(1, h)));
  },
  /* Cap de a vers b, en degrés, 0 = nord. */
  bearing(a, b) {
    const d = (b.lon - a.lon) * RAD, p = a.lat * RAD, q = b.lat * RAD;
    return Geo.norm360(Math.atan2(Math.sin(d) * Math.cos(q), Math.cos(p) * Math.sin(q) - Math.sin(p) * Math.cos(q) * Math.cos(d)) / RAD);
  },
  norm360: d => ((d % 360) + 360) % 360,
  norm180(d) { d = Geo.norm360(d); return d > 180 ? d - 360 : d; },
};

/* ---- Réglages, gardés dans ce navigateur seulement ------------------------------------------ */

const HOME = { name: 'Maison', address: 'Rue Daguerre, 75014 Paris', lat: 48.83430, lon: 2.32890 };
const WORK = { name: 'Travail', address: 'Rue de Turenne, 75003 Paris', lat: 48.85720, lon: 2.36420 };

/* Des destinations d'exemple, pour avoir quelque chose à toucher dès la première recherche. */
const SEEN = [
  { name: 'Musée du Louvre', address: 'Rue de Rivoli, 75001 Paris', lat: 48.86115, lon: 2.33586 },
  { name: 'Place de la Bastille', address: '75004 Paris', lat: 48.85346, lon: 2.36875 },
  { name: "Gare d'Austerlitz", address: 'Avenue Pierre Mendès France, 75013 Paris', lat: 48.84125, lon: 2.36645 },
];

const DEFAULTS = {
  theme: 'AUTO', cap: 'NATIONALE', miles: false, voice: true, fullscreen: true, keepAwake: true, dockRight: false,
  avoidTolls: false, avoidMotorways: false, shuffle: false, headingUp: true, gps: 'waze', miniBorne: true, miniRight: false,
  miniHeight: 0.4, home: HOME, work: WORK, recents: SEEN, phoneApp: null, pinned: ['radio', 'bluetooth', 'meteo'],
  mediaAccess: false, homeRole: true, turned: 'auto',
};
const Prefs = structuredClone(DEFAULTS);
const KEY = 'borne-demo';

function loadPrefs(from) {
  try { Object.assign(Prefs, JSON.parse(localStorage.getItem(KEY) || '{}')); } catch { /* navigation privée : on repart des valeurs d'origine */ }
  if (from) Object.assign(Prefs, from);
}
function savePrefs() { try { localStorage.setItem(KEY, JSON.stringify(Prefs)); } catch { /* rien à garder */ } }
function resetPrefs() { Object.assign(Prefs, structuredClone(DEFAULTS)); try { localStorage.removeItem(KEY); } catch { /* idem */ } }

const near = (a, b) => Geo.distance(a, b) < 40;
function remember(place) {
  Prefs.recents = [place, ...Prefs.recents.filter(r => !near(r, place))].slice(0, 12);
  savePrefs();
}

/* ---- Unités, à la française ------------------------------------------------------------------ */

const Units = {
  speed: ms => Math.round(ms * (Prefs.miles ? 2.236936 : 3.6)),
  get speedUnit() { return Prefs.miles ? 'mph' : 'km/h'; },
  /* Valeur et unité séparées : « 1,2 » et « km ». */
  distance(m) {
    m = Math.max(0, m);
    const step = (v, s) => Math.max(s, Math.round(v / s) * s);
    const comma = v => v.toFixed(1).replace('.', ',');
    if (Prefs.miles) {
      const mi = m / 1609.344;
      return mi < 0.19 ? [`${step(m * 3.28084, 50)}`, 'ft'] : [mi < 10 ? comma(mi) : `${Math.round(mi)}`, 'mi'];
    }
    if (m < 975) return [`${m < 100 ? step(m, 10) : step(m, 50)}`, 'm'];
    return [m < 9950 ? comma(m / 1000) : `${Math.round(m / 1000)}`, 'km'];
  },
  distanceText: m => Units.distance(m).join('\u00A0'),
  spokenDistance(m) {
    const step = (v, s) => Math.max(s, Math.round(v / s) * s);
    if (Prefs.miles) {
      const mi = m / 1609.344;
      return mi < 0.19 ? `${step(m * 3.28084, 50)} pieds` : mi < 0.3 ? 'un quart de mile' : mi < 0.7 ? 'un demi-mile' : mi < 1.25 ? 'un mile' : `${Math.round(mi)} miles`;
    }
    if (m < 100) return `${step(m, 10)} mètres`;
    if (m < 950) return `${step(m, 50)} mètres`;
    if (m < 1250) return 'un kilomètre';
    if (m < 1750) return 'un kilomètre et demi';
    return `${Math.round(m / 1000)} kilomètres`;
  },
  duration(s) {
    const min = Math.max(1, Math.round(s / 60));
    return min < 60 ? `${min}\u00A0min` : `${Math.floor(min / 60)}\u00A0h\u00A0${two(min % 60)}`;
  },
  clock(t) { const d = new Date(t); return `${two(d.getHours())}:${two(d.getMinutes())}`; },
  track(s) { s = Math.max(0, Math.floor(s)); return `${Math.floor(s / 60)}:${two(s % 60)}`; },
};

/* ---- Couleurs « trafic » du nuancier RAL, celles de la peinture routière --------------------- */

const CAPS = {
  NATIONALE: { label: 'Nationale', code: 'N', day: '#C1121C', night: '#A50F18', ink: '#FFFFFF' },
  DEPARTEMENTALE: { label: 'Départementale', code: 'D', day: '#F7B500', night: '#D29A00', ink: '#1F2122' },
  FORESTIERE: { label: 'Forestière', code: 'RF', day: '#007A4D', night: '#00663F', ink: '#FFFFFF' },
  METROPOLITAINE: { label: 'Métropolitaine', code: 'M', day: '#00679F', night: '#005788', ink: '#FFFFFF' },
};

const PALETTE = {
  ground: ['#C4C9C6', '#0E1011'], plate: ['#F7F7F3', '#1C1F20'], 'plate-edge': ['#2A292A', '#4B5152'],
  press: ['rgba(0,0,0,.13)', 'rgba(255,255,255,.2)'], ink: ['#1F2122', '#ECEBE4'], 'ink-soft': ['#565C5B', '#A3A9A7'],
  line: ['#D5D9D5', '#2F3435'], well: ['#E7E9E4', '#2A2E2F'], green: ['#007A4D', '#00663F'], good: ['#007A4D', '#45B98A'],
  blue: ['#00558C', '#004B7C'], red: ['#C1121C', '#C0262E'], yellow: ['#F7B500', '#D29A00'], stone: ['#F7F7F3', '#25292A'],
  /* La plaque de rue, et la petite borne sur l'autre appli. */
  enamel: ['#17458C', '#14386F'], rim: ['#14694B', '#1E5C46'], mini: ['#2A292A', '#5A6162'],
  float: ['transparent', '#2F3435'],
};

const Theme = {
  night: false,
  get(name) { return PALETTE[name][this.night ? 1 : 0]; },
  get cap() { const c = CAPS[Prefs.cap]; return this.night ? c.night : c.day; },
  refresh() {
    this.night = Prefs.theme === 'NIGHT' || (Prefs.theme === 'AUTO' && SunTimes.isNight(Date.now(), 48.85, 2.34));
    const root = document.getElementById('verre');
    for (const name in PALETTE) root.style.setProperty(`--${name}`, this.get(name));
    root.style.setProperty('--cap', this.cap);
    root.style.setProperty('--on-cap', CAPS[Prefs.cap].ink);
    root.classList.toggle('night', this.night);
    return this.night;
  },
};

/* Jour ou nuit d'après la hauteur du soleil : on bascule quand on allume les feux. */
const SunTimes = {
  isNight: (now, lat, lon) => SunTimes.elevation(now, lat, lon) < -3,
  elevation(now, lat, lon) {
    const d = new Date(now), hour = d.getUTCHours() + d.getUTCMinutes() / 60;
    const day = Math.floor((now - Date.UTC(d.getUTCFullYear(), 0, 1)) / 864e5);
    const g = 2 * Math.PI / 365 * (day + (hour - 12) / 24), { sin, cos } = Math;
    const eq = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g));
    const dec = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) + 0.000907 * sin(2 * g) - 0.002697 * cos(3 * g) + 0.00148 * sin(3 * g);
    const angle = ((hour * 60 + eq + 4 * lon) / 4 - 180) * RAD;
    return Math.asin(clamp(sin(lat * RAD) * sin(dec) + cos(lat * RAD) * cos(dec) * cos(angle), -1, 1)) / RAD;
  },
};

/* Le cartouche des numéros de route, aux couleurs réglementaires. */
const Shield = {
  colors(ref, road = 0) {
    const c = ref[0].toUpperCase();
    if (c === 'A' || c === 'N') return [Theme.get('red'), '#FFFFFF'];
    if (c === 'D') return [Theme.get('yellow'), '#1F2122'];
    if (c === 'E') return [Theme.get('green'), '#FFFFFF'];
    if (c === 'M') return [Theme.get('blue'), '#FFFFFF'];
    return road >= 6 ? [Theme.get('red'), '#FFFFFF'] : ['#F7F7F3', '#1F2122'];
  },
  /* Fond d'un panneau : bleu vers l'autoroute, vert vers une nationale, blanc sinon. */
  panel(ref) { const c = (ref || ' ')[0].toUpperCase(); return c === 'A' ? 'to-motorway' : c === 'N' ? 'to-national' : 'to-local'; },
};

/* ---- Écrire dans la page --------------------------------------------------------------------- */

/* Un élément et ses enfants. `html` ne sert qu'aux dessins écrits ici ; tout autre texte passe par append. */
function el(tag, props, ...children) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k === 'html') node.innerHTML = v;
    else if (k.startsWith('on')) node.addEventListener(k.slice(2), v);
    else node.setAttribute(k === 'cls' ? 'class' : k, v === true ? '' : v);
  }
  node.append(...children.flat().filter(c => c != null && c !== false));
  return node;
}
/* Un bouton ; `name` est ce que dit un lecteur d'écran. */
const press = (cls, name, onclick, ...children) => el('button', { type: 'button', cls, 'aria-label': name, onclick }, ...children);
const pic = (name, cls = '') => { const s = el('span', { cls: `pic ${cls}`, html: icon(name) }); return s; };
const setText = (node, value) => { if (node.textContent !== value) node.textContent = value; };
const show = (node, on) => { node.hidden = !on; };

/* Un appui long ouvre quelque chose sous le doigt : le clic du relâchement ne doit rien y toucher. */
const Held = { on: false };
addEventListener('pointerdown', () => { Held.on = false; }, true);
addEventListener('click', e => {
  if (!Held.on || !e.detail) return; // sans doigt ni souris (clavier), le clic est voulu
  Held.on = false;
  e.preventDefault(); e.stopImmediatePropagation();
}, true);

/* Appui long, ou clic droit à la souris. */
function onHold(node, act) {
  let timer = 0, x = 0, y = 0;
  const cancel = () => { clearTimeout(timer); timer = 0; };
  const hold = () => { cancel(); Held.on = true; act(); };
  node.addEventListener('pointerdown', e => {
    if (e.button) return;
    x = e.clientX; y = e.clientY;
    cancel();
    timer = setTimeout(hold, 480);
  });
  node.addEventListener('pointermove', e => { if (Math.hypot(e.clientX - x, e.clientY - y) > 9) cancel(); });
  for (const t of ['pointerup', 'pointercancel', 'pointerleave']) node.addEventListener(t, cancel);
  node.addEventListener('contextmenu', e => { e.preventDefault(); if (!Held.on) hold(); });
  return node;
}
