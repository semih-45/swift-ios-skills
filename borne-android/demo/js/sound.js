'use strict';
/* La musique de la démo. Aucun enregistrement : ces morceaux inventés sont joués par la page, note par note. */

const SONGS = [
  { title: 'Départ de nuit', artist: 'Les Bornes', folder: 'Vacances', seconds: 180, bpm: 90, root: 45, minor: true, chords: [0, 5, 2, 6], beat: 'soft', arp: [0, 2, 1, 2, 3, 2, 1, 2] },
  { title: 'La route est à nous', artist: 'Les Bornes', folder: 'Vacances', seconds: 187, bpm: 108, root: 50, minor: false, chords: [0, 4, 5, 3], beat: 'road', arp: [0, 1, 2, 3, 2, 1, 2, 1] },
  { title: 'Nationale 7', artist: 'Route bleue', folder: 'Vacances', seconds: 194, bpm: 116, root: 52, minor: false, chords: [0, 5, 3, 4], beat: 'swing', arp: [0, 2, 3, 2, 1, 2, 3, 2] },
  { title: 'Aire de repos', artist: 'Route bleue', folder: 'Vacances', seconds: 201, bpm: 72, root: 53, minor: false, chords: [0, 2, 3, 0], beat: 'none', arp: [0, 1, 2, 3, 3, 2, 1, 0] },
  { title: 'Péage', artist: 'Barrière', folder: 'Autoradio', seconds: 208, bpm: 98, root: 48, minor: true, chords: [0, 3, 5, 4], beat: 'swing', arp: [0, 3, 1, 3, 2, 3, 1, 3] },
  { title: 'Sortie 14', artist: 'Barrière', folder: 'Autoradio', seconds: 215, bpm: 122, root: 43, minor: true, chords: [0, 6, 5, 6], beat: 'four', arp: [0, 1, 2, 3, 0, 1, 2, 3] },
  { title: 'Virages', artist: 'Col fermé', folder: 'Autoradio', seconds: 222, bpm: 128, root: 47, minor: true, chords: [0, 2, 6, 3], beat: 'road', arp: [3, 2, 1, 0, 1, 2, 3, 2] },
];

/* Les pochettes, dessinées elles aussi. */
const COVERS = {
  'Les Bornes': '<linearGradient id="g{}" x2="1" y2="1"><stop stop-color="#1B3A4B"/><stop offset="1" stop-color="#E07A3F"/></linearGradient><path fill="url(#g{})" d="M0 0h300v300H0z"/><circle cx="200" cy="110" r="46" fill="#F3E9D2"/>',
  'Route bleue': '<path fill="#6FA8C9" d="M0 0h300v300H0z"/><path fill="#1F4E6B" d="M0 170h300v130H0z"/><path fill="#2B2F31" d="M128 170h44l98 130H30z"/><path fill="#F3E9D2" d="M147 184h6l2 22h-10zM144 220h12l3 30h-18zM140 266h20l4 34h-28z"/>',
  'Barrière': '<path fill="#F3E9D2" d="M0 0h300v300H0z"/><path fill="#B5252B" d="M0 0h70L0 70zM160 0h90L0 250V160zM300 40v90L130 300H40zM300 220v80h-80z"/>',
  'Col fermé': '<path fill="#D9DEDB" d="M0 0h300v300H0z"/><path fill="#8FA39B" d="M0 230L90 96l70 92 44-52 96 120v44H0z"/><path fill="#F7F7F3" d="M90 96l30 40-22 10-14-8-20 6zM204 136l28 35-24 4-26-12z"/><path fill="#3C5A4E" d="M0 262l120-40 180 52v26H0z"/>',
};
let coverId = 0;
/* Chaque dessin a son propre dégradé : deux fois le même nom dans la page, et l'un des deux disparaît. */
const coverArt = artist => `<svg viewBox="0 0 300 300" aria-hidden="true">${COVERS[artist].replaceAll('{}', ++coverId)}</svg>`;

/* Fabrique les sons d'un morceau dans n'importe quel contexte audio, en direct ou pour un contrôle. */
class Band {
  constructor(ctx, out, song) {
    this.ctx = ctx; this.song = song; this.tick = 15 / song.bpm; // une double croche
    const gain = v => { const g = ctx.createGain(); g.gain.value = v; return g; };
    const low = hz => { const f = ctx.createBiquadFilter(); f.type = 'lowpass'; f.frequency.value = hz; return f; };
    this.bus = gain(1); this.bus.connect(out);
    this.pads = low(950); this.pads.connect(this.bus);
    this.bass = low(460); this.bass.connect(this.bus);
    this.keys = low(2700); this.keys.connect(this.bus);
    this.drums = gain(1); this.drums.connect(this.bus);
    const echo = ctx.createDelay(1), again = gain(0.32), wet = gain(0.26);
    echo.delayTime.value = Math.min(0.9, this.tick * 3);
    this.keys.connect(echo); echo.connect(again); again.connect(echo); echo.connect(wet); wet.connect(this.bus);
    this.noise = ctx.createBuffer(1, ctx.sampleRate * 0.4, ctx.sampleRate);
    const d = this.noise.getChannelData(0);
    let seed = 99;
    for (let i = 0; i < d.length; i++) { seed = (seed * 16807) % 2147483647; d[i] = seed / 1073741823.5 - 1; }
  }

  /* Le degré d'une gamme, en demi-tons ; 7 et plus montent à l'octave. */
  degree(n) { const scale = this.song.minor ? [0, 2, 3, 5, 7, 8, 10] : [0, 2, 4, 5, 7, 9, 11]; return scale[((n % 7) + 7) % 7] + 12 * Math.floor(n / 7); }
  hertz(n) { return 440 * 2 ** ((this.song.root + n - 69) / 12); }

  note(out, type, hz, at, length, level, attack = 0.005, slide = 0) {
    const o = this.ctx.createOscillator(), g = this.ctx.createGain();
    o.type = type; o.frequency.setValueAtTime(hz, at);
    if (slide) o.frequency.exponentialRampToValueAtTime(slide, at + length);
    g.gain.setValueAtTime(0.0001, at);
    g.gain.linearRampToValueAtTime(level, at + attack);
    g.gain.exponentialRampToValueAtTime(0.0008, at + Math.max(length, attack + 0.02));
    o.connect(g); g.connect(out);
    o.start(at); o.stop(at + length + 0.05);
  }

  hit(at, length, level, hz, kind) {
    const s = this.ctx.createBufferSource(), f = this.ctx.createBiquadFilter(), g = this.ctx.createGain();
    s.buffer = this.noise; f.type = kind; f.frequency.value = hz;
    g.gain.setValueAtTime(level, at); g.gain.exponentialRampToValueAtTime(0.0008, at + length);
    s.connect(f); f.connect(g); g.connect(this.drums);
    s.start(at); s.stop(at + length + 0.02);
  }

  /* Tout ce qui sonne sur la n-ième double croche. */
  play(n, at) {
    const { song, tick } = this, bar = n >> 4, pos = n & 15, part = bar % 24, chord = song.chords[bar % 4];
    const tones = [0, 2, 4, 7].map(d => this.degree(chord + d)), full = part >= 2 && part < 20, tune = part >= 8 && part < 16;
    if (pos === 0) for (const t of tones.slice(0, 3)) for (const off of [0.997, 1.003]) this.note(this.pads, 'sawtooth', this.hertz(t + 12) * off, at, tick * 17, 0.045, 0.25);
    if (pos % 2 === 0) {
      this.note(this.keys, 'triangle', this.hertz(tones[song.arp[(pos / 2) % 8]] + 24), at, tick * 3.2, 0.075);
      if (song.beat !== 'none' ? pos !== 14 : pos % 8 === 0) this.note(this.bass, 'sawtooth', this.hertz(tones[0] - (pos % 8 === 6 ? 0 : 12)), at, tick * (song.beat === 'none' ? 7 : 1.9), 0.2, 0.008);
    }
    // La mélodie : des notes de l'accord, plus une de passage, toujours les mêmes d'un tour à l'autre.
    if (tune && [0, 3, 6, 8, 11, 14].includes(pos) && (bar * 5 + pos * 3) % 7 !== 1) {
      const step = [4, 2, 7, 4, 5, 2][(bar * 3 + pos) % 6];
      this.note(this.keys, 'square', this.hertz(this.degree(chord + step) + 24), at, tick * 3.4, 0.034, 0.012);
    }
    if (!full || song.beat === 'none') return;
    const kick = { soft: [0, 10], road: [0, 7, 8], swing: [0, 6, 8], four: [0, 4, 8, 12] }[song.beat];
    if (kick.includes(pos)) this.note(this.drums, 'sine', 128, at, 0.24, 0.5, 0.002, 44);
    if (pos === 4 || pos === 12) { this.hit(at, 0.16, song.beat === 'soft' ? 0.09 : 0.17, 1900, 'bandpass'); this.note(this.drums, 'triangle', 196, at, 0.1, 0.1, 0.002, 120); }
    if (pos % 2 === 0) this.hit(at, pos % 4 === 2 ? 0.07 : 0.035, 0.055, 7800, 'highpass');
  }

  /* Un chariot coupe net tout ce qui était déjà prévu. */
  stop() {
    const { bus, ctx } = this;
    bus.gain.setTargetAtTime(0, ctx.currentTime, 0.02);
    setTimeout(() => bus.disconnect(), 250);
  }
}

const Music = {
  onChange: new Signal(),
  songs: SONGS, queue: SONGS.slice(), at: 1, base: 0, playing: false,
  ctx: null, band: null,

  get song() { return this.queue[this.at]; },
  get position() { return this.playing && this.ctx ? Math.min(this.song.seconds, this.base + Math.max(0, this.ctx.currentTime - this.startedAt)) : this.base; },

  /* Le navigateur n'accepte le son qu'après un geste : tout part d'un bouton. */
  wake() {
    if (!this.ctx) {
      const Audio = window.AudioContext || window.webkitAudioContext;
      if (!Audio) return false;
      this.ctx = new Audio();
      this.master = this.ctx.createGain(); this.master.gain.value = 0.85;
      const press = this.ctx.createDynamicsCompressor();
      press.threshold.value = -14; press.ratio.value = 4;
      this.master.connect(press); press.connect(this.ctx.destination);
    }
    if (this.ctx.state !== 'running') this.ctx.resume().catch(() => {});
    return true;
  },

  begin() {
    this.halt();
    if (!this.wake()) return;
    this.band = new Band(this.ctx, this.master, this.song);
    this.playing = true;
    this.startedAt = this.ctx.currentTime + 0.08;
    this.n = Math.ceil(this.base / this.band.tick);
    this.nextAt = this.startedAt + this.n * this.band.tick - this.base;
    this.pump();
    this.timer = setInterval(() => this.pump(), 110);
  },

  /* Prépare les notes un peu en avance ; bien plus quand l'onglet est caché, où l'horloge ralentit. */
  pump() {
    if (this.position >= this.song.seconds) { this.next(); return; }
    const until = this.ctx.currentTime + (document.hidden ? 2.4 : 0.4);
    while (this.nextAt < until) {
      if (this.nextAt >= this.ctx.currentTime - 0.02) this.band.play(this.n, Math.max(this.nextAt, this.ctx.currentTime));
      this.n++; this.nextAt += this.band.tick;
    }
  },

  halt() { clearInterval(this.timer); this.band?.stop(); this.band = null; this.playing = false; },

  toggle() {
    if (this.playing) { this.base = this.position; this.halt(); } else this.begin();
    this.onChange.tell();
  },
  jump(i, play = this.playing) {
    this.at = ((i % this.queue.length) + this.queue.length) % this.queue.length;
    this.base = 0;
    if (play) this.begin(); else this.halt();
    this.onChange.tell();
  },
  next() { this.jump(this.at + 1); },
  previous() { if (this.position > 4) this.seek(0); else this.jump(this.at - 1); },
  seek(seconds) {
    this.base = clamp(seconds, 0, this.song.seconds - 1);
    if (this.playing) this.begin();
    this.onChange.tell();
  },
  play(songs, i) {
    const wanted = songs[i];
    this.queue = Prefs.shuffle ? [wanted, ...mixed(songs.filter(s => s !== wanted))] : songs.slice();
    this.jump(this.queue.indexOf(wanted), true);
  },
  shuffle(on) {
    const now = this.song, same = SONGS.filter(s => this.queue.includes(s));
    this.queue = on ? [now, ...mixed(same.filter(s => s !== now))] : same;
    this.at = this.queue.indexOf(now);
  },

  /* La musique s'efface pendant que la voix parle. */
  duck(on) { if (this.ctx) this.master.gain.setTargetAtTime(on ? 0.22 : 0.85, this.ctx.currentTime, 0.12); },

  /* Deux notes, quand l'appareil n'a pas de voix française. */
  chime() {
    if (!this.wake()) return;
    const t = this.ctx.currentTime + 0.03;
    [[880, 0], [1174.7, 0.16]].forEach(([hz, late]) => {
      const o = this.ctx.createOscillator(), g = this.ctx.createGain();
      o.frequency.value = hz;
      g.gain.setValueAtTime(0.0001, t + late); g.gain.linearRampToValueAtTime(0.22, t + late + 0.015); g.gain.exponentialRampToValueAtTime(0.0008, t + late + 0.42);
      o.connect(g); g.connect(this.ctx.destination);
      o.start(t + late); o.stop(t + late + 0.5);
    });
  },
};

function mixed(list) {
  const out = list.slice();
  for (let i = out.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [out[i], out[j]] = [out[j], out[i]]; }
  return out;
}
