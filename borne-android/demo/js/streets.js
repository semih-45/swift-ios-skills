'use strict';
/* Les rues, la recherche et le calcul d'itinéraire. Sur la tablette, des services en ligne s'en chargent ;
   ici tout se passe dans la page, avec les vraies rues du centre de Paris (OpenStreetMap). */

/* Vitesse roulée par classe de voie, en m/s : zone de rencontre, rue, tertiaire, secondaire, primaire, nationale. */
const PACE = [0, 4, 7.2, 8, 9, 11, 14];

const Streets = {
  arcs: [],     // les tronçons, un par sens de circulation
  exits: [],    // par carrefour, les tronçons qui en partent
  places: [],   // gares, musées, parkings…

  async load() {
    const read = f => fetch(`carte/${f}.json`).then(r => { if (!r.ok) throw new Error(`${f} : ${r.status}`); return r.json(); });
    const [rues, lieux] = await Promise.all([read('rues'), read('lieux')]);
    const nodes = new Map(), names = [];
    const node = (x, y) => {
      const key = x * 1e5 + y;
      if (!nodes.has(key)) { nodes.set(key, nodes.size); this.exits.push([]); }
      return nodes.get(key);
    };
    let origin;
    for (const r of rues) {
      if (r[0] === 'o') origin = r;
      else if (r[0] === 'n') names.push({ name: r[1], cp: r[2], ref: r[3] });
      else {
        const [, , , unit] = origin, p = TileData.points(r[4]), pts = [], n = p.length;
        for (let i = 0; i < n; i += 2) pts.push({ lat: origin[1] + p[i + 1] / unit, lon: origin[2] + p[i] / unit });
        const from = node(p[0], p[1]), to = node(p[n - 2], p[n - 1]), way = names[r[1]], flags = r[3];
        const go = this.arc(from, to, way, r[2], flags, pts);
        if (flags & 1) continue; // sens unique
        const back = this.arc(to, from, way, r[2], flags, pts.slice().reverse());
        go.twin = back; back.twin = go;
      }
    }
    this.places = lieux.map(([, name, type, lat, lon]) => ({ name, type, lat, lon, key: plain(name), short: bare(plain(name)) }));
    this.index = this.streetIndex();
  },

  arc(from, to, way, road, flags, pts) {
    const along = [0];
    for (let i = 1; i < pts.length; i++) along.push(along[i - 1] + Geo.distance(pts[i - 1], pts[i]));
    const a = {
      id: this.arcs.length, from, to, road, pts, along, length: along[along.length - 1], twin: null,
      name: way.name, cp: way.cp, ref: way.ref || null, round: !!(flags & 2), local: !!(flags & 4), link: !!(flags & 8),
    };
    // Le cap à l'entrée et à la sortie, pris sur une quinzaine de mètres : les premiers sont souvent de travers.
    a.out = Geo.bearing(pts[0], pointOn(a, Math.min(15, a.length)));
    a.in = Geo.bearing(pointOn(a, Math.max(0, a.length - 15)), pts[pts.length - 1]);
    this.arcs.push(a);
    this.exits[from].push(a);
    return a;
  },

  /* Le tronçon le plus proche d'un point, et l'endroit où l'on s'y trouve. */
  nearest(at, named = false) {
    const ky = 111195, kx = ky * Math.cos(at.lat * RAD);
    let best = { gap: Infinity };
    for (const a of this.arcs) {
      if (a.link || (a.twin && a.twin.id < a.id) || (named && !a.name)) continue;
      for (let i = 1; i < a.pts.length; i++) {
        const p = a.pts[i - 1], q = a.pts[i];
        const px = (p.lon - at.lon) * kx, py = (p.lat - at.lat) * ky, dx = (q.lon - p.lon) * kx, dy = (q.lat - p.lat) * ky;
        const len = dx * dx + dy * dy, t = len ? clamp(-(px * dx + py * dy) / len, 0, 1) : 0, gap = Math.hypot(px + dx * t, py + dy * t);
        if (gap < best.gap) best = { gap, arc: a, offset: a.along[i - 1] + (a.along[i] - a.along[i - 1]) * t };
      }
    }
    return best;
  },

  /* L'adresse d'un point : la rue la plus proche et son arrondissement. */
  address(at) {
    const { arc, gap } = this.nearest(at, true);
    return gap < 250 ? { street: arc.name, city: `${arc.cp} Paris`, gap } : null;
  },

  /* Une entrée par rue et par arrondissement, posée au milieu de son plus long tronçon. */
  streetIndex() {
    const all = new Map();
    for (const a of this.arcs) {
      if (!a.name || (a.twin && a.twin.id < a.id)) continue;
      const id = `${a.name}|${a.cp}`, known = all.get(id);
      if (!known) all.set(id, { name: a.name, cp: a.cp, total: a.length, best: a, key: plain(a.name) });
      else { known.total += a.length; if (a.length > known.best.length) known.best = a; }
    }
    return [...all.values()].map(s => ({ ...s, short: bare(s.key), ...pointOn(s.best, s.best.length / 2) }));
  },

  /* Les réponses à ce que l'on tape, les plus probables d'abord. */
  find(text, near, limit = 14) {
    const { words, cp } = question(text);
    if (!words.length) return [];
    const first = words.join(' '), out = [];
    const weigh = (entry, base) => {
      const { key, short } = entry, parts = key.split(' ');
      if (!words.every(w => parts.some(p => p.startsWith(w)))) return;
      if (cp && entry.cp && entry.cp !== cp) return;
      const start = key.startsWith(first) || short.startsWith(first) ? 0 : key.includes(` ${first}`) ? 1 : 3;
      out.push({ entry, score: base + start - (key === first || short === first ? 1 : 0) + Geo.distance(near, entry) / 4000 });
    };
    const known = { Monument: -1.6, Gare: -1.6, Hôtel: 1.4 };
    for (const p of this.places) weigh(p, known[p.type] ?? 0.4);
    for (const s of this.index) weigh(s, (s.key.startsWith('place ') ? 0 : 0.6) - Math.min(s.total, 2000) / 1500);
    out.sort((a, b) => a.score - b.score);
    // Une place partagée entre trois arrondissements ne s'affiche qu'une fois.
    const kept = [];
    for (const { entry } of out) if (kept.length < limit && !kept.some(k => k.name === entry.name && Geo.distance(k, entry) < 250)) kept.push(entry);
    return kept.map(entry => entry.type ? this.place(entry) : { name: entry.name, address: `${entry.cp} Paris`, lat: entry.lat, lon: entry.lon });
  },

  place(p) {
    const at = this.address(p);
    return { name: p.name, address: [p.type === 'Monument' ? '' : p.type, at && `${at.street}, ${at.city}`].filter(Boolean).join(', '), lat: p.lat, lon: p.lon };
  },
};

/* Un point du tronçon, à « d » mètres de son début. */
function pointOn(a, d) {
  let i = 1;
  while (i < a.along.length - 1 && a.along[i] < d) i++;
  const span = a.along[i] - a.along[i - 1], t = span ? clamp((d - a.along[i - 1]) / span, 0, 1) : 0, p = a.pts[i - 1], q = a.pts[i];
  return { lat: p.lat + (q.lat - p.lat) * t, lon: p.lon + (q.lon - p.lon) * t };
}

const plain = s => s.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/œ/g, 'oe').replace(/[^a-z0-9]+/g, ' ').trim();
/* « rivoli » suffit à trouver la rue de Rivoli, « louvre » le musée du Louvre. */
const bare = key => key.replace(/^(rue|boulevard|avenue|place|quai|pont|square|passage|impasse|allee|villa|cite|port|voie|musee|jardin|cathedrale|eglise|hopital|gare|gare rer|metro|parking|theatre|cinema|tour)( de la| de l| des| du| de| d)? /, '');
const SHORT = { bd: 'boulevard', bld: 'boulevard', boul: 'boulevard', av: 'avenue', ave: 'avenue', st: 'saint', ste: 'sainte', pl: 'place', fg: 'faubourg', fbg: 'faubourg', gal: 'general', imp: 'impasse', pass: 'passage' };

/* Ce qui compte dans la question : sans le numéro, la ville ni le pays ; l'arrondissement mis à part. */
function question(text) {
  let words = plain(text).split(' ').filter(Boolean), cp = null;
  if (words.length > 1 && /^\d+$/.test(words[0]) && !/^750\d\d$/.test(words[0])) words.shift();
  if (words.length > 1 && /^(bis|ter|quater)$/.test(words[0])) words.shift();
  words = words.filter(w => {
    if (/^750\d\d$/.test(w)) { cp = w; return false; }
    return !(words.length > 1 && (w === 'paris' || w === 'france'));
  });
  return { words: words.map(w => SHORT[w] || w), cp };
}

/* ---- L'itinéraire calculé ------------------------------------------------------------------- */

const BRAKE = 1.6, PUSH = 1.4; // freinage et reprise en douceur, en m/s²

class Route {
  /* parts : les tronçons parcourus, chacun de a à b mètres ; v0 : vitesse au départ ; stops : la voiture s'arrête au bout. */
  constructor(parts, v0, stops) {
    this.lats = []; this.lons = []; this.along = []; this.steps = []; this.limits = [];
    let d = 0;
    for (const { arc, a, b } of parts) {
      if (b - a < 0.05 && parts.length > 1) continue;
      const from = d, pts = [pointOn(arc, a)];
      arc.along.forEach((s, i) => { if (s > a + 0.05 && s < b - 0.05) pts.push(arc.pts[i]); });
      pts.push(pointOn(arc, b));
      for (const p of pts) {
        const n = this.lats.length, step = n ? Geo.distance({ lat: this.lats[n - 1], lon: this.lons[n - 1] }, p) : 0;
        if (n && step < 0.05) continue;
        d += step;
        this.lats.push(p.lat); this.lons.push(p.lon); this.along.push(d);
        if (n) this.limits.push(PACE[arc.road]);
      }
      this.steps.push({ arc, a, from, to: d });
    }
    if (this.lats.length < 2) { // déjà sur place : un trajet d'un mètre évite tous les cas particuliers
      this.lats.push(this.lats[0] + 1e-5); this.lons.push(this.lons[0]); this.along.push(1.1); this.limits.push(4);
      if (!this.steps.length) this.steps.push({ arc: parts[0].arc, a: parts[0].a, from: 0, to: 1.1 });
    }
    this.size = this.lats.length;
    this.length = this.along[this.size - 1];
    this.mx = this.lons.map(Geo.mx); this.my = this.lats.map(Geo.my);
    this.profile(v0, stops);
    this.maneuvers = Maneuvers.of(this);
  }

  indexAt(d) {
    let lo = 0, hi = this.size - 1;
    while (hi - lo > 1) { const mid = (lo + hi) >> 1; if (this.along[mid] <= d) lo = mid; else hi = mid; }
    return lo;
  }
  pointAt(d) {
    const i = this.indexAt(clamp(d, 0, this.length)), span = this.along[i + 1] - this.along[i], t = span ? clamp((d - this.along[i]) / span, 0, 1) : 0;
    const a = { lat: this.lats[i], lon: this.lons[i] }, b = { lat: this.lats[i + 1], lon: this.lons[i + 1] };
    return { lat: a.lat + (b.lat - a.lat) * t, lon: a.lon + (b.lon - a.lon) * t, bearing: Geo.bearing(a, b) };
  }
  stepAt(d) { return this.steps.find(s => d < s.to) || this.steps[this.steps.length - 1]; }

  /* La vitesse à chaque point : on ralentit dans les virages, assez tôt, et l'on reprend sans brusquer. */
  profile(v0, stops) {
    const n = this.size, v = this.v = new Array(n);
    let before = null;
    for (let i = 0; i < n; i++) {
      v[i] = Math.min(this.limits[Math.max(0, i - 1)], this.limits[Math.min(n - 2, i)]);
      if (i === n - 1) break;
      const heading = Geo.bearing({ lat: this.lats[i], lon: this.lons[i] }, { lat: this.lats[i + 1], lon: this.lons[i + 1] });
      if (before !== null) {
        const bend = Math.abs(Geo.norm180(heading - before)) * RAD, reach = Math.min(this.along[i] - this.along[i - 1], this.along[i + 1] - this.along[i], 14);
        if (bend > 0.06) v[i] = Math.min(v[i], Math.max(2.6, Math.sqrt(2.2 * Math.max(reach, 3) / bend)));
      }
      before = heading;
    }
    v[0] = Math.min(v[0], Math.max(v0, 0.8));
    if (stops) v[n - 1] = 0.8;
    for (let i = n - 2; i >= 0; i--) v[i] = Math.min(v[i], Math.sqrt(v[i + 1] ** 2 + 2 * BRAKE * (this.along[i + 1] - this.along[i])));
    for (let i = 1; i < n; i++) v[i] = Math.min(v[i], Math.sqrt(v[i - 1] ** 2 + 2 * PUSH * (this.along[i] - this.along[i - 1])));
    // Le temps de chaque portion, pour l'heure d'arrivée.
    this.time = [0];
    for (let i = 1; i < n; i++) {
      const from = this.along[i - 1], span = this.along[i] - from, cuts = Math.max(1, Math.ceil(span / 4));
      let t = 0;
      for (let c = 0; c < cuts; c++) t += span / cuts / this.speedAt(from + span * (c + 0.5) / cuts);
      this.time.push(this.time[i - 1] + t);
    }
    this.duration = this.time[n - 1];
  }
  speedAt(d) {
    const i = this.indexAt(clamp(d, 0, this.length)), done = d - this.along[i], left = this.along[i + 1] - d;
    return Math.max(0.8, Math.min(this.limits[i], Math.sqrt(this.v[i] ** 2 + 2 * PUSH * Math.max(0, done)), Math.sqrt(this.v[i + 1] ** 2 + 2 * BRAKE * Math.max(0, left))));
  }
  secondsFrom(d) {
    const i = this.indexAt(clamp(d, 0, this.length)), span = this.along[i + 1] - this.along[i];
    return this.duration - this.time[i] - (this.time[i + 1] - this.time[i]) * (span ? clamp((d - this.along[i]) / span, 0, 1) : 0);
  }
}

/* ---- Le plus court en temps ------------------------------------------------------------------ */

const Router = {
  /* lead : le bout de route déjà engagé (la voiture ne s'arrête pas sur place) ; to : où aller. */
  route(lead, to, v0, stops) {
    const goal = Streets.nearest(to);
    if (goal.gap > 400) return null;
    const goals = [goal];
    if (goal.arc.twin) goals.push({ arc: goal.arc.twin, offset: goal.arc.length - goal.offset });
    const last = lead[lead.length - 1], rest = this.search(last.arc, last.b, goals);
    if (!rest) return null;
    // Le dernier morceau engagé et le premier du calcul sont sur le même tronçon : on les réunit.
    const route = new Route([...lead.slice(0, -1), { arc: last.arc, a: last.a, b: rest[0].b }, ...rest.slice(1)], v0, stops);
    // De quel côté se trouve l'adresse, vue de la voiture qui arrive ?
    const end = route.pointAt(route.length), side = Geo.norm180(Geo.bearing(end, to) - end.bearing);
    if (goal.gap > 6 && Math.abs(side) > 25 && Math.abs(side) < 155) route.maneuvers[route.maneuvers.length - 1].turn = Math.sign(side) * 90;
    return route;
  },

  turn(a, b) {
    if (b === a.twin) return 90;
    const t = Geo.norm180(b.out - a.in), busy = Streets.exits[a.to].length > 1 ? 2.5 : 0;
    return busy + (Math.abs(t) < 30 ? 0 : t < 0 ? 7 : 4) + (Math.abs(t) > 120 ? 6 : 0);
  },

  search(start, offset, goals) {
    const { arcs, exits } = Streets, pace = a => PACE[a.road] / (a.local ? 1.5 : 1);
    const cost = new Float64Array(arcs.length).fill(Infinity), via = new Int32Array(arcs.length).fill(-1), queue = new Heap();
    let best = Infinity, end = null;
    for (const g of goals) if (g.arc === start && g.offset >= offset) { best = (g.offset - offset) / pace(start); end = { goal: g, via: -1 }; }
    cost[start.id] = (start.length - offset) / pace(start);
    queue.push(cost[start.id], start.id);
    while (queue.size) {
      const [c, id] = queue.pop();
      if (c >= best) break;
      if (c > cost[id]) continue;
      for (const b of exits[arcs[id].to]) {
        const at = c + this.turn(arcs[id], b);
        for (const g of goals) if (g.arc === b && at + g.offset / pace(b) < best) { best = at + g.offset / pace(b); end = { goal: g, via: id }; }
        const total = at + b.length / pace(b);
        if (total < cost[b.id]) { cost[b.id] = total; via[b.id] = id; queue.push(total, b.id); }
      }
    }
    if (!end) return null;
    if (end.via < 0) return [{ arc: start, a: offset, b: end.goal.offset }];
    const parts = [{ arc: end.goal.arc, a: 0, b: end.goal.offset }];
    for (let id = end.via; id >= 0; id = via[id]) {
      if (id === start.id && via[id] < 0) { parts.unshift({ arc: start, a: offset, b: start.length }); return parts; }
      parts.unshift({ arc: arcs[id], a: 0, b: arcs[id].length });
    }
    return parts;
  },
};

/* Une file où le plus petit sort toujours en premier. */
class Heap {
  constructor() { this.items = []; }
  get size() { return this.items.length; }
  push(cost, id) {
    const h = this.items;
    let i = h.length;
    h.push([cost, id]);
    while (i) { const up = (i - 1) >> 1; if (h[up][0] <= h[i][0]) break; [h[up], h[i]] = [h[i], h[up]]; i = up; }
  }
  pop() {
    const h = this.items, top = h[0], last = h.pop();
    if (h.length) {
      h[0] = last;
      for (let i = 0; ;) {
        const l = 2 * i + 1, r = l + 1;
        let s = i;
        if (l < h.length && h[l][0] < h[s][0]) s = l;
        if (r < h.length && h[r][0] < h[s][0]) s = r;
        if (s === i) break;
        [h[s], h[i]] = [h[i], h[s]]; i = s;
      }
    }
    return top;
  }
}

/* ---- Ce qu'il y a à faire en route ------------------------------------------------------------ */

const Maneuvers = {
  of(route) {
    const { steps } = route, out = [{ kind: 'DEPART', turn: 0, exit: 0, name: steps[0].arc.name, ref: steps[0].arc.ref, along: 0 }];
    for (let i = 1; i < steps.length; i++) {
      const a = steps[i - 1].arc, b = steps[i].arc, along = steps[i].from;
      if (b.round && !a.round) {
        // Rond-point : on compte les sorties jusqu'à celle que l'on prend.
        let j = i, exit = 0;
        while (j < steps.length && steps[j].arc.round) { if (j + 1 < steps.length && Streets.exits[steps[j].arc.to].some(o => !o.round)) exit++; j++; }
        const leave = steps[j]?.arc;
        if (leave) out.push({ kind: 'ROUNDABOUT', turn: Math.round(Geo.norm180(leave.out - a.in)), exit, name: leave.name, ref: leave.ref, along, until: steps[j].from });
        i = j;
        continue;
      }
      const m = this.at(a, b, along);
      if (m) out.push(m);
    }
    const merged = this.merge(out, steps);
    merged.push({ kind: 'ARRIVE', turn: 0, exit: 0, name: '', ref: null, along: route.length });
    return merged;
  },

  at(a, b, along) {
    const angle = o => Geo.norm180(o.out - a.in), turn = angle(b), size = Math.abs(turn);
    const others = Streets.exits[a.to].filter(o => o !== b && o !== a.twin);
    const make = (kind, t, more) => ({ kind, turn: Math.round(t) || 1, exit: 0, name: b.name, ref: b.ref, along, from: a.name, ...more });
    if (b === a.twin) return make('TURN', 180);
    if (!others.length) return null; // la rue tourne, il n'y a rien à choisir
    const rival = others.find(o => Math.abs(angle(o)) < 32 && o.road >= b.road - 1);
    if (size < 24) return rival && Math.abs(angle(rival) - turn) > 8 ? make('FORK', turn < angle(rival) ? -40 : 40) : null;
    const straighter = others.some(o => Math.abs(angle(o)) < size - 12 && o.road >= b.road - 1);
    if (size < 52 && a.name && a.name === b.name && !straighter) return null; // la même rue, qui s'infléchit
    return make('TURN', turn, { endOfRoad: size > 45 && others.every(o => Math.abs(angle(o)) > 45) });
  },

  /* Traverser un boulevard à deux chaussées, c'est un seul virage pour le conducteur. */
  merge(list) {
    const out = [];
    for (const m of list) {
      const last = out[out.length - 1];
      // À peine sorti du rond-point, la vraie rue commence : c'est elle qu'on annonce.
      if (last?.kind === 'ROUNDABOUT' && m.kind !== 'ROUNDABOUT' && m.along - last.until < 60 && Math.abs(m.turn) < 70) {
        Object.assign(last, { name: m.name, ref: m.ref, turn: Math.round(Geo.norm180(last.turn + m.turn)) });
        continue;
      }
      if (last && last.kind !== 'DEPART' && last.kind !== 'ROUNDABOUT' && m.kind !== 'ROUNDABOUT' && m.along - last.along < 26) {
        const turn = Geo.norm180(last.turn + m.turn);
        out.pop();
        if (Math.abs(turn) >= 24) out.push({ ...m, kind: 'TURN', turn: Math.abs(last.turn + m.turn) > 165 ? 180 : turn, along: last.along, from: last.from, endOfRoad: last.endOfRoad });
        continue;
      }
      out.push(m);
    }
    return out;
  },
};

/* ---- Les instructions en français, à l'écran et à la voix ------------------------------------- */

const Phrases = {
  order(m) {
    const where = this.onto(m);
    switch (m.kind) {
      case 'DEPART': return "suivez l'itinéraire";
      case 'TURN': return (m.endOfRoad ? 'au bout de la route, ' : '') + this.turn(m.turn) + where;
      case 'FORK': return `restez à ${this.side(m.turn)}${where}`;
      case 'ROUNDABOUT': return `au rond-point, ${m.exit ? `prenez la ${this.ordinal(m.exit)} sortie` : this.around(m.turn)}${where}`;
      default: return 'vous arriverez à destination';
    }
  },
  /* Version brève, pour le dernier moment. */
  brief(m) {
    switch (m.kind) {
      case 'TURN': return this.turn(m.turn);
      case 'ROUNDABOUT': return m.exit ? `prenez la ${this.ordinal(m.exit)} sortie` : this.around(m.turn);
      case 'ARRIVE': return 'vous arrivez à destination';
      default: return this.order(m);
    }
  },
  /* Ce que l'on lit en gros sur le panneau : la voie à prendre. */
  title: m => m.kind === 'ARRIVE' ? 'Arrivée' : m.name || m.ref || Phrases.capital(Phrases.brief(m)),
  ahead: (m, meters) => `Dans ${Units.spokenDistance(meters)}, ${Phrases.order(m)}`,
  capital: s => s.charAt(0).toUpperCase() + s.slice(1),
  side: turn => turn < 0 ? 'gauche' : 'droite',
  turn(turn) {
    const side = this.side(turn), size = Math.abs(turn);
    return size <= 60 ? `tournez légèrement à ${side}` : size <= 112 ? `tournez à ${side}` : size <= 160 ? `tournez franchement à ${side}` : 'faites demi-tour';
  },
  around: turn => Math.abs(turn) < 35 ? 'continuez tout droit' : Math.abs(turn) > 160 ? 'faites demi-tour' : `sortez à ${Phrases.side(turn)}`,
  ordinal: n => n === 1 ? '1re' : `${n}e`,
  onto: m => m.kind === 'ARRIVE' ? '' : m.name ? ` ${Phrases.street(m.name)}` : m.ref ? ` ${/^[AE]/.test(m.ref) ? "sur l'" : /^[NDM]/.test(m.ref) ? 'sur la ' : 'sur '}${m.ref}` : '',

  /* « Rue de Rivoli » devient « dans la rue de Rivoli » ; la voix y gagne beaucoup. */
  street(name) {
    const first = name.split(' ')[0], low = first.toLowerCase(), rest = name.slice(first.length);
    for (const [words, before] of [
      ["rue ruelle montée venelle cité villa résidence grande grand'rue", 'dans la '], ['passage square faubourg chemin clos lotissement hameau', 'dans le '],
      ['allée impasse', "dans l'"], ['place route promenade rocade voie chaussée corniche bretelle placette pénétrante', 'sur la '],
      ['boulevard quai pont cours rond-point mail parvis sentier viaduc tunnel', 'sur le '], ['avenue autoroute esplanade', "sur l'"],
    ]) if (words.split(' ').includes(low)) return before + low + rest;
    return `sur ${name}`;
  },
};

/* Décide quand parler : une annonce de loin, un rappel, puis l'ordre au dernier moment. */
class Announcer {
  constructor(route) { this.route = route; this.target = null; this.stage = 0; this.started = false; this.arrived = false; }

  next(p, speed) {
    if (p.arrived) {
      if (this.arrived) return null;
      this.arrived = true;
      const side = this.route.maneuvers[this.route.maneuvers.length - 1].turn;
      return `Vous êtes à destination.${side < 0 ? ' Elle se trouve sur la gauche.' : side > 0 ? ' Elle se trouve sur la droite.' : ''}`;
    }
    const m = p.next, left = p.toNext;
    if (!m) return null;
    if (m !== this.target) {
      const passed = this.target !== null;
      this.target = m; this.stage = 0;
      if (passed && left > 5000) return `Continuez pendant ${Units.spokenDistance(left)}.`;
    }
    const [far, near] = speed >= 25 ? [2000, 700] : speed >= 15 ? [1000, 350] : [400, 150];
    const now = Math.max(speed, 4) * 4 + 12, first = !this.started;
    let said = null;
    if (this.stage < 3 && left <= now) { this.stage = 3; said = Phrases.capital(Phrases.brief(m)) + this.then(p); }
    else if (this.stage < 2 && left <= near && left > now * 1.3) { this.stage = 2; said = Phrases.ahead(m, left) + this.then(p); }
    else if (this.stage < 1 && left <= far && left > near * 1.4) { this.stage = 1; said = `${Phrases.ahead(m, left)}.`; }
    else if (first && left > far) said = `Suivez la route pendant ${Units.spokenDistance(left)}.`;
    if (said) this.started = true;
    return said;
  }

  /* Deux manœuvres coup sur coup s'annoncent ensemble. */
  then(p) {
    if (!p.then || p.next.kind === 'ARRIVE' || p.then.along - p.next.along > 130) return '.';
    return p.then.kind === 'ARRIVE' ? ', puis vous serez à destination.' : `, puis ${Phrases.brief(p.then)}.`;
  }
}
