'use strict';
/* La voiture de la démo, le guidage, la voix et le compteur du trajet. */

/* Tout ce qui prévient plusieurs écrans : la position, le guidage, la musique. */
class Signal {
  constructor() { this.ears = new Set(); }
  listen(f) { this.ears.add(f); return () => this.ears.delete(f); }
  tell(value) { for (const f of [...this.ears]) f(value); }
}

/* ---- Compteur du trajet ---------------------------------------------------------------------- */

const Trip = {
  meters: 0, seconds: 0,
  get average() { return this.seconds < 20 ? 0 : this.meters / this.seconds; },
  add(meters, seconds, speed) { if (speed >= 1) { this.meters += meters; this.seconds += seconds; } },
  reset() { this.meters = this.seconds = 0; },
};

/* ---- La voiture ------------------------------------------------------------------------------ */

/* Elle suit toujours un itinéraire : celui du guidage, ou une promenade sans fin entre ces endroits. */
const STROLL = [
  { lat: 48.84630, lon: 2.34130 }, // rue Soufflot
  { lat: 48.85100, lon: 2.33340 }, // place Saint-Sulpice
  { lat: 48.85400, lon: 2.33300 }, // Saint-Germain-des-Prés
  { lat: 48.85720, lon: 2.34150 }, // Pont-Neuf
  { lat: 48.85560, lon: 2.36000 }, // rue Saint-Antoine
  { lat: 48.85320, lon: 2.36900 }, // place de la Bastille
  { lat: 48.84350, lon: 2.36420 }, // Jardin des Plantes
  { lat: 48.84970, lon: 2.35640 }, // Institut du monde arabe
  { lat: 48.83910, lon: 2.33700 }, // Port-Royal
  { lat: 48.84660, lon: 2.34420 }, // place du Panthéon
];

const Drive = {
  route: null, s: 0, v: 0, rate: 1, leg: 0,
  holds: new Set(),          // pourquoi la voiture est arrêtée : « user », « panel », « arrived », « hidden »
  fix: null, onFix: new Signal(), sinceFix: 0,

  get moving() { return !this.holds.size; },
  hold(why, on) { if (on) this.holds.add(why); else this.holds.delete(why); },

  start(at) {
    const from = Streets.nearest(at || STROLL[0]);
    this.leg = 1;
    this.go(Router.route([{ arc: from.arc, a: from.offset, b: from.offset }], STROLL[1], 0, false));
  },

  go(route) { this.route = route; this.s = 0; this.publish(this.v); },

  /* Le bout de route que la voiture parcourra quoi qu'il arrive : de quoi s'arrêter. */
  lead() {
    const from = this.s, to = Math.min(this.route.length, from + this.v ** 2 / 6 + 2), out = [];
    for (const st of this.route.steps) {
      if (st.to <= from || st.from > to) continue;
      out.push({ arc: st.arc, a: st.a + Math.max(0, from - st.from), b: st.a + Math.min(st.to, to) - st.from });
    }
    if (!out.length) { const st = this.route.stepAt(from), at = Math.min(st.a + st.to - st.from, st.arc.length); out.push({ arc: st.arc, a: at, b: at }); }
    return out;
  },

  /* Un nouvel itinéraire depuis la voiture, sans à-coup. */
  routeTo(place, stops = true) { return Router.route(this.lead(), place, this.v, stops); },

  /* Sans destination, on continue la promenade. */
  stroll() {
    for (let tries = 0; tries < STROLL.length; tries++) {
      const next = this.routeTo(STROLL[this.leg % STROLL.length], false);
      this.leg++;
      if (next && next.length > 260) { this.go(next); return; }
    }
  },

  /* dt : secondes réelles ; en avance rapide, la voiture vit plusieurs secondes d'un coup. */
  step(dt) {
    if (!this.route) return;
    let left = dt * this.rate;
    while (left > 1e-4) {
      const t = Math.min(left, 0.1);
      left -= t;
      const wish = this.moving ? this.route.speedAt(this.s) : 0;
      this.v = wish < this.v ? Math.max(wish, this.v - 3 * t) : Math.min(wish, this.v + PUSH * t);
      const step = Math.min(this.v * t, this.route.length - this.s);
      this.s += step;
      Trip.add(step, t, this.v);
      this.sinceFix += t;
      // Comme un vrai GPS : une position par seconde pour le guidage et les panneaux.
      if (this.sinceFix >= 1) { this.sinceFix = 0; this.publish(this.v); }
      if (!Nav.guiding && this.route.length - this.s < 90 && this.moving) this.stroll();
    }
  },

  get here() { return this.route.pointAt(this.s); },

  publish(speed) {
    const p = this.here, { arc } = this.route.stepAt(this.s);
    this.fix = { lat: p.lat, lon: p.lon, bearing: p.bearing, speed, street: { name: arc.name, ref: arc.ref, road: arc.road } };
    this.onFix.tell(this.fix);
  },
};

/* ---- Le guidage de Borne --------------------------------------------------------------------- */

const Nav = {
  state: { step: 'IDLE' }, onChange: new Signal(), announcer: null,

  get guiding() { return this.state.step === 'GUIDING' ? this.state : null; },
  set(state) { this.state = state; this.onChange.tell(state); },

  init() { Drive.onFix.listen(fix => this.update(fix)); },

  preview(to) {
    Speaker.hush(); // la phrase du trajet d'avant ne vaut plus
    Drive.hold('arrived', false);
    Drive.hold('panel', true); // on choisit sa route à l'arrêt
    const route = Drive.routeTo(to);
    if (!route) { this.set({ step: 'FAILED', to, reason: "Cette adresse est hors de la démo, qui ne connaît que le centre de Paris. L'appli, elle, va partout." }); return; }
    // La voiture finit de s'arrêter sur le nouveau tracé : ses premiers mètres sont les siens.
    Drive.go(route);
    this.set({ step: 'PREVIEW', to, route });
  },

  start() {
    const { step, to, route } = this.state;
    if (step !== 'PREVIEW') return;
    remember(to);
    Speaker.say(`En route vers ${to.name}. ${Units.spokenDistance(route.length)}.`);
    this.announcer = new Announcer(route);
    this.state = { step: 'GUIDING', to, route, progress: null };
    Drive.hold('panel', false);
    Drive.hold('user', false);
    this.update(Drive.fix);
  },

  stop() {
    const before = this.state.step;
    this.announcer = null;
    Speaker.hush();
    Drive.hold('panel', false);
    Drive.hold('arrived', false);
    this.set({ step: 'IDLE' });
    if (before !== 'IDLE') Drive.stroll();
  },

  update(fix) {
    const now = this.guiding;
    if (!now || !fix) return;
    const { route } = now, along = Drive.s, remaining = Math.max(0, route.length - along), list = route.maneuvers;
    let i = list.findIndex(m => m.kind !== 'DEPART' && m.along > along + 4);
    if (i < 0) i = list.length - 1;
    const next = list[i], progress = {
      along, remaining, seconds: route.secondsFrom(along), next, toNext: Math.max(0, next.along - along), then: list[i + 1] || null, arrived: remaining < 28,
    };
    if (progress.arrived) {
      const said = this.announcer.next(progress, fix.speed);
      if (said) Speaker.say(said, true);
      Drive.hold('arrived', true);
      this.set({ step: 'ARRIVED', to: now.to });
      return;
    }
    this.set({ ...now, progress });
    const said = this.announcer?.next(progress, fix.speed);
    if (said) Speaker.say(said, progress.toNext < 250 || Drive.rate > 1);
  },
};

/* ---- La voix --------------------------------------------------------------------------------- */

const Speaker = {
  onSay: new Signal(), // la démo écrit aussi ce que dit la voix : le son est souvent coupé
  talking: 0,

  get french() {
    try { return speechSynthesis.getVoices().find(v => /^fr(-|_|$)/i.test(v.lang)) || null; } catch { return null; }
  },

  say(text, interrupt = false) {
    if (!Prefs.voice) return;
    this.onSay.tell(text);
    const voice = this.french;
    if (!voice) { Music.chime(); return; }
    try {
      if (interrupt) speechSynthesis.cancel();
      const words = new SpeechSynthesisUtterance(text);
      words.voice = voice; words.lang = voice.lang; words.rate = Drive.rate > 1 ? 1.2 : 1;
      const mine = ++this.talking, done = () => { if (mine === this.talking) Music.duck(false); };
      words.onstart = () => Music.duck(true);
      words.onend = words.onerror = done;
      speechSynthesis.speak(words);
    } catch { Music.chime(); }
  },

  hush() {
    this.talking++;
    try { speechSynthesis.cancel(); } catch { /* pas de voix ici */ }
    Music.duck(false);
    this.onSay.tell('');
  },
};
try { speechSynthesis.getVoices(); } catch { /* la liste se remplit après un premier appel */ }
