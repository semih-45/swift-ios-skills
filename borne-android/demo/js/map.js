'use strict';
/* La carte : mêmes couleurs, mêmes largeurs et même ordre de dessin que l'appli (map/*.kt).
   Les données sont de vraies tuiles OpenStreetMap, réduites à ce que Borne dessine. */

const TileData = (() => {
  const RANK = new Uint8Array(128);
  [...'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'].forEach((c, i) => { RANK[c.charCodeAt(0)] = i; });

  /* Une suite de différences x, y en base 32 redevient une liste de points. */
  function points(text) {
    const out = [];
    let i = 0, x = 0, y = 0;
    const next = () => {
      let r = 0, shift = 0, c;
      do { c = RANK[text.charCodeAt(i++)]; r |= (c & 31) << shift; shift += 5; } while (c & 32);
      return r & 1 ? ~(r >> 1) : r >> 1;
    };
    while (i < text.length) { x += next(); y += next(); out.push(x, y); }
    return out;
  }

  function shape(text, close) {
    const path = new Path2D(), box = [1e9, 1e9, -1e9, -1e9];
    for (const part of text.split(' ')) {
      const p = points(part);
      for (let i = 0; i < p.length; i += 2) {
        if (i) path.lineTo(p[i], p[i + 1]); else path.moveTo(p[i], p[i + 1]);
        box[0] = Math.min(box[0], p[i]); box[1] = Math.min(box[1], p[i + 1]);
        box[2] = Math.max(box[2], p[i]); box[3] = Math.max(box[3], p[i + 1]);
      }
      if (close) path.closePath();
    }
    return { path, box };
  }

  function decode(z, x, y, records) {
    const t = { z, x, y, areas: [], streams: [], rails: [], roads: [], names: [], places: [] };
    for (const r of records) {
      switch (r[0]) {
        case 'a': t.areas.push({ kind: r[1], ...shape(r[2], true) }); break;
        case 'e': t.streams.push(shape(r[1])); break;
        case 'f': t.rails.push(shape(r[1])); break;
        case 'r': t.roads.push({ road: r[1], level: r[2], ramp: r[3], ...shape(r[4]) }); break;
        case 'n': t.names.push({ name: r[1], ref: r[2], road: r[3], pts: points(r[4]) }); break;
        case 'l': t.places.push({ name: r[1], kind: r[2], rank: r[3], x: r[4], y: r[5] }); break;
      }
    }
    return t;
  }

  const tiles = new Map(), waiting = new Set();
  /* Neuf tuiles détaillées au centre de Paris, neuf plus larges autour pour prendre du recul. */
  const exists = (z, x, y) => z === 14 ? x >= 8297 && x <= 8299 && y >= 5636 && y <= 5638
    : z === 12 && x >= 2073 && x <= 2075 && y >= 1408 && y <= 1410;

  /* La tuile si elle est là ; sinon on la demande et l'on prévient une fois arrivée. */
  function get(z, x, y) {
    if (!exists(z, x, y)) return null;
    const key = `${z}-${x}-${y}`, known = tiles.get(key);
    if (known !== undefined) return known;
    tiles.set(key, null);
    fetch(`carte/${key}.json`).then(r => { if (!r.ok) throw new Error(r.status); return r.json(); }).then(records => {
      tiles.set(key, decode(z, x, y, records));
      waiting.forEach(f => f());
    }).catch(() => setTimeout(() => tiles.delete(key), 4000));
    return null;
  }
  return { get, exists, points, onLoad: f => waiting.add(f) };
})();

const MapStyle = {
  day: {
    land: '#ECEDE6',
    //      habité     herbe      bois       sable      parc       civique    industrie  eau        quai       bâtiment
    areas: ['#E4E4DF', '#D8E4C7', '#C5D9B3', '#F0E6C8', '#D3E3C1', '#EAE3DC', '#E2DFE2', '#A8CCE3', '#E4E4DF', '#D6D5CE'],
    edge: '#C4C3BB', stream: '#9CC4DE',
    //      chemin     desserte   rue        tertiaire  secondaire primaire   nationale  autoroute
    fills: ['#B5AE9B', '#FFFFFF', '#FFFFFF', '#FFFFFF', '#FFE9A6', '#FBD24E', '#F08A5D', '#E0523F'],
    casings: ['', '#CDCFC9', '#BFC1BB', '#ABADA6', '#C9A94A', '#BD9114', '#B5532A', '#9C281B'],
    rail: '#9A9D98', placeInk: '#1F2122', roadInk: '#333736', halo: 'rgba(247,247,243,.95)',
    route: '#0A62C4', routeCasing: '#FFFFFF', routeDone: '#8FA0AE',
  },
  night: {
    land: '#15181A',
    areas: ['#1A1D1F', '#182019', '#17211A', '#211F19', '#182219', '#1E1D1F', '#1B1B1F', '#102A3D', '#1A1D1F', '#23282A'],
    edge: '#2D3335', stream: '#14354B',
    fills: ['#4A4A40', '#33393B', '#3D4446', '#495153', '#675D39', '#87722D', '#925237', '#A33C2F'],
    casings: ['', '#0D0F10', '#0D0F10', '#0D0F10', '#0D0F10', '#0D0F10', '#0D0F10', '#0D0F10'],
    rail: '#4A5052', placeInk: '#ECEBE4', roadInk: '#C3C8C5', halo: 'rgba(16,18,19,.9)',
    route: '#4C9DF5', routeCasing: '#0B1D30', routeDone: '#46525C',
  },
  /* Couples (zoom, largeur) pour une tuile de 512 unités. */
  widths: [
    [15, 0.9, 17, 2.2, 19, 5],
    [14, 1, 15, 2.4, 16, 5, 17, 9, 19, 24],
    [12, 0.7, 13, 1.5, 14, 3, 15, 6, 16, 11, 17, 19, 19, 48],
    [10, 0.7, 12, 1.9, 14, 5, 15, 8, 16, 14, 17, 23, 19, 56],
    [9, 0.8, 12, 2.6, 14, 6.4, 15, 9.5, 16, 16, 17, 26, 19, 60],
    [7, 0.8, 10, 1.9, 12, 3.4, 14, 7.5, 15, 11, 16, 18, 17, 29, 19, 66],
    [5, 0.8, 8, 1.7, 10, 2.6, 12, 4.2, 14, 8.5, 15, 12, 16, 19, 17, 30, 19, 68],
    [4, 0.8, 8, 2.1, 10, 3.2, 12, 5, 14, 9.5, 15, 13, 16, 20, 17, 32, 19, 70],
  ],
  minZoom: [16, 14, 12, 10, 9, 7, 5, 4],
  width(road, zoom) {
    const s = this.widths[road];
    if (zoom <= s[0]) return s[1];
    for (let i = 2; i < s.length; i += 2) {
      if (zoom <= s[i]) return s[i - 1] * (s[i + 1] / s[i - 1]) ** ((zoom - s[i - 2]) / (s[i] - s[i - 2]));
    }
    return s[s.length - 1];
  },
};

/* Peint une tuile dans une image ; l'affichage ne fait ensuite que poser et tourner les images. */
const TileRenderer = {
  GUTTER: 1,

  /* Les tuiles de données utiles : les détaillées si elles couvrent l'endroit, les larges sinon. */
  sources(z, x, y) {
    const out = [];
    const at = (dz) => {
      if (z >= dz) return [[dz, x >> (z - dz), y >> (z - dz)]];
      const n = 1 << (dz - z), list = [];
      for (let i = 0; i < n * n; i++) list.push([dz, x * n + i % n, y * n + (i / n | 0)]);
      return list;
    };
    const fine = z >= 13 ? at(14).filter(t => TileData.exists(...t)) : [];
    if (fine.length < (z >= 14 ? 1 : 4)) out.push(...at(12).filter(t => TileData.exists(...t)));
    return out.concat(fine);
  },

  render(canvas, z, x, y, size, night) {
    const style = night ? MapStyle.night : MapStyle.day, g = canvas.getContext('2d', { alpha: false });
    g.setTransform(1, 0, 0, 1, 0, 0);
    g.fillStyle = style.land;
    g.fillRect(0, 0, canvas.width, canvas.height);
    let whole = true;
    for (const [dz, dx, dy] of this.sources(z, x, y)) {
      const data = TileData.get(dz, dx, dy);
      if (data) this.paint(g, data, z, x, y, size, style, dz === 14 && z < 14 || dz === 12 && z < 12); else whole = false;
    }
    return whole;
  },

  paint(g, data, z, x, y, size, style, clip) {
    const f = 2 ** (z - data.z), scale = size * f / 4096;
    const ox = (data.x * f - x) * size + this.GUTTER, oy = (data.y * f - y) * size + this.GUTTER;
    const m = 40 / scale, x0 = -ox / scale - m, y0 = -oy / scale - m, x1 = x0 + (size + 2) / scale + 2 * m, y1 = y0 + (size + 2) / scale + 2 * m;
    const seen = s => s.box[2] >= x0 && s.box[0] <= x1 && s.box[3] >= y0 && s.box[1] <= y1;
    const unit = size / 512 / scale; // une unité de style, en unités de tuile
    g.save();
    g.setTransform(scale, 0, 0, scale, ox, oy);
    if (clip || data.z === 14) {
      const e = 0.6 / scale;
      g.beginPath(); g.rect(-e, -e, 4096 + 2 * e, 4096 + 2 * e); g.clip();
      g.fillStyle = style.land; g.fillRect(-e, -e, 4096 + 2 * e, 4096 + 2 * e);
    }
    g.lineJoin = 'round';
    for (const a of data.areas) {
      if (a.kind === 9 && z < 15 || !seen(a)) continue;
      g.fillStyle = style.areas[a.kind];
      g.fill(a.path);
      if (a.kind === 9 && z >= 16) { g.strokeStyle = style.edge; g.lineWidth = 1 / scale; g.stroke(a.path); }
    }
    g.lineCap = 'round';
    g.strokeStyle = style.stream; g.lineWidth = unit * (z >= 14 ? 3 : 1.4);
    for (const s of data.streams) if (seen(s)) g.stroke(s.path);
    if (z >= 11) {
      g.lineCap = 'butt';
      g.strokeStyle = style.rail; g.lineWidth = unit * (z >= 15 ? 2.4 : 1.2);
      for (const s of data.rails) if (seen(s)) g.stroke(s.path);
    }
    this.roads(g, data, z, unit, style, seen);
    g.restore();
  },

  /* Tunnels, puis sol, puis ponts ; à chaque étage, tous les bords avant tous les remplissages. */
  roads(g, data, z, unit, style, seen) {
    const width = r => MapStyle.width(r.road, z) * (r.ramp ? 0.62 : 1);
    for (let level = -1; level <= 1; level++) {
      const shown = data.roads.filter(r => r.level === level && z >= MapStyle.minZoom[r.road] && seen(r));
      for (const r of shown) {
        if (r.road === 0 || z < 12) continue;
        const w = width(r);
        if (w < 2 && level < 1) continue;
        g.setLineDash(level < 0 ? [5 * unit, 3 * unit] : []);
        g.lineCap = level === 0 ? 'round' : 'butt';
        g.strokeStyle = style.casings[r.road];
        g.lineWidth = (w + (z >= 15 ? 2.6 : 1.8)) * unit;
        g.stroke(r.path);
      }
      for (const r of shown) {
        const path = r.road === 0;
        g.lineCap = path ? 'butt' : 'round';
        g.setLineDash(path ? [5 * unit, 2.5 * unit] : []);
        g.strokeStyle = style.fills[r.road];
        g.globalAlpha = level < 0 ? 0.5 : 1;
        g.lineWidth = width(r) * unit;
        g.stroke(r.path);
      }
      g.globalAlpha = 1;
      g.setLineDash([]);
    }
  },
};

const FONT = 'B612, "Trebuchet MS", sans-serif';
const PROBE = document.createElement('canvas').getContext('2d');
const measure = (text, size, bold) => { PROBE.font = `${bold ? 700 : 400} ${size}px ${FONT}`; return PROBE.measureText(text).width; };

/* Choisit les noms à afficher : les plus utiles d'abord, jamais deux l'un sur l'autre. */
const LabelLayout = {
  place(c, tiles, reserved, K) {
    const out = [], taken = reserved.slice();
    const inside = (x, y) => x > 0 && y > 0 && x < c.width && y < c.height;
    const free = b => !taken.some(t => t[0] < b[2] && b[0] < t[2] && t[1] < b[3] && b[1] < t[3]);
    this.places(c, tiles, inside, out, taken, free, K);
    this.shields(c, tiles, inside, out, taken, free, K);
    if (c.zoom >= 13.5) this.roads(c, tiles, inside, out, taken, free, K);
    return out;
  },

  wanted(kind, rank, z) {
    switch (kind) {
      case 'city': return z < 14.5 && (z > 7 || rank <= 8) ? 26 : 0;
      case 'town': return z >= 8 && z <= 15 && (z > 9.5 || rank <= 11) ? 21 : 0;
      case 'village': return z >= 10.5 && z <= 16 ? 18 : 0;
      case 'suburb': case 'quarter': return z >= 12.5 && z <= 15.6 ? 16 : 0;
      case 'hamlet': case 'neighbourhood': case 'isolated_dwelling': return z >= 13.6 && z <= 17 ? 15 : 0;
      default: return 0;
    }
  },

  places(c, tiles, inside, out, taken, free, K) {
    const all = [];
    for (const t of tiles) {
      const n = 2 ** t.z;
      for (const p of t.places) {
        const size = this.wanted(p.kind, p.rank, c.zoom);
        if (size) all.push({ p, size, mx: (t.x + p.x / 4096) / n, my: (t.y + p.y / 4096) / n });
      }
    }
    all.sort((a, b) => b.size - a.size || a.p.rank - b.p.rank);
    const seen = new Set();
    for (const { p, size, mx, my } of all) {
      if (out.length >= 26) break;
      const [x, y] = c.screen(mx, my);
      if (!inside(x, y) || seen.has(p.name)) continue;
      seen.add(p.name);
      const bold = size >= 21, w = measure(p.name, size * K, bold) / 2 + 8 * K, h = size * K * 0.75;
      const box = [x - w, y - h, x + w, y + h];
      if (!free(box)) continue;
      taken.push(box);
      out.push({ text: p.name, mx, my, angle: 0, size: size * K, bold, kind: 'place' });
    }
  },

  shields(c, tiles, inside, out, taken, free, K) {
    const lowest = c.zoom < 9 ? 7 : c.zoom < 11 ? 6 : c.zoom < 13 ? 5 : 4, placed = [];
    for (const t of tiles) {
      const n = 2 ** t.z;
      for (const s of t.names) {
        if (s.road < lowest) break; // triées de la plus importante à la plus petite
        if (!s.ref) continue;
        if (placed.length >= 12) return;
        const i = (s.pts.length >> 2) * 2, mx = (t.x + s.pts[i] / 4096) / n, my = (t.y + s.pts[i + 1] / 4096) / n;
        const [x, y] = c.screen(mx, my);
        if (!inside(x, y) || placed.some(p => p[0] === s.ref && Math.hypot(p[1] - x, p[2] - y) < 330 * K)) continue;
        const w = measure(s.ref, 15 * K, true) / 2 + 10 * K, box = [x - w, y - 14 * K, x + w, y + 14 * K];
        if (!free(box)) continue;
        taken.push(box);
        placed.push([s.ref, x, y]);
        out.push({ text: s.ref, mx, my, angle: 0, size: 15 * K, bold: true, kind: 'shield', road: s.road });
      }
    }
  },

  roads(c, tiles, inside, out, taken, free, K) {
    const placed = [], lowest = c.zoom < 14.6 ? 3 : c.zoom < 15.6 ? 2 : 1;
    for (let road = 7; road >= lowest; road--) {
      const size = (road >= 3 ? 17 : 15) * K;
      for (const t of tiles) {
        for (const s of t.names) {
          if (s.road !== road || !s.name) continue;
          if (placed.length >= 22) return;
          const need = measure(s.name, size, false) + 10 * K, run = this.longestRun(s.pts, t, c, inside, need);
          if (!run || placed.some(p => p[0] === s.name && Math.hypot(p[1] - run.x, p[2] - run.y) < 380 * K)) continue;
          const a = run.angle * RAD;
          const hw = (Math.abs(Math.cos(a)) * need + Math.abs(Math.sin(a)) * size * 1.5) / 2;
          const hh = (Math.abs(Math.sin(a)) * need + Math.abs(Math.cos(a)) * size * 1.5) / 2;
          const box = [run.x - hw, run.y - hh, run.x + hw, run.y + hh];
          if (!free(box)) continue;
          taken.push(box);
          placed.push([s.name, run.x, run.y]);
          out.push({ text: s.name, mx: run.mx, my: run.my, angle: run.angle + c.bearing, size, bold: false, kind: 'road' });
        }
      }
    }
  },

  /* Le plus long tronçon presque droit et visible, s'il est assez long pour porter le nom. */
  longestRun(pts, t, c, inside, need) {
    const n = 2 ** t.z, count = pts.length / 2, X = [], Y = [];
    for (let i = 0; i < count; i++) { const [x, y] = c.screen((t.x + pts[2 * i] / 4096) / n, (t.y + pts[2 * i + 1] / 4096) / n); X.push(x); Y.push(y); }
    let start = -1, heading = 0, length = 0, from = -1, to = -1, best = need;
    for (let i = 1; i < count; i++) {
      const dx = X[i] - X[i - 1], dy = Y[i] - Y[i - 1], angle = Math.atan2(dy, dx) / RAD, step = Math.hypot(dx, dy);
      if (!inside((X[i] + X[i - 1]) / 2, (Y[i] + Y[i - 1]) / 2)) start = -1;
      else if (start < 0 || Math.abs(Geo.norm180(angle - heading)) > 14) { start = i - 1; heading = angle; length = step; } else length += step;
      if (start >= 0 && length >= best) { best = length; from = start; to = i; }
    }
    if (from < 0) return null;
    let left = best / 2;
    for (let i = from; i < to; i++) {
      const dx = X[i + 1] - X[i], dy = Y[i + 1] - Y[i], step = Math.hypot(dx, dy);
      if (step >= left || i === to - 1) {
        const f = step ? clamp(left / step, 0, 1) : 0, x = X[i] + dx * f, y = Y[i] + dy * f;
        if (!inside(x, y)) return null;
        const px = pts[2 * i] + (pts[2 * i + 2] - pts[2 * i]) * f, py = pts[2 * i + 1] + (pts[2 * i + 3] - pts[2 * i + 1]) * f;
        return { x, y, mx: (t.x + px / 4096) / n, my: (t.y + py / 4096) / n, angle: Math.atan2(dy, dx) / RAD };
      }
      left -= step;
    }
    return null;
  },
};

/* Pose les tuiles déjà peintes, puis l'itinéraire, les noms (toujours droits) et la voiture. */
class MapView {
  static MIN_ZOOM = 11;
  static MAX_ZOOM = 18.4;
  static CREDITS = 'OpenFreeMap © OpenMapTiles © OpenStreetMap';

  constructor() {
    this.canvas = el('canvas', { cls: 'map', 'aria-label': 'Carte', role: 'img' });
    this.g = this.canvas.getContext('2d', { alpha: false });
    this.K = 1;
    this.cx = this.goalX = Geo.mx(2.3435); this.cy = this.goalY = Geo.my(48.8466);
    this.zoom = this.goalZoom = 16.2; this.bearing = this.goalBearing = 0;
    this.focusX = this.focusY = 0;
    this.cover = [0, 0, 0, 0]; // gauche, haut, droite, bas, en unités de l'écran
    this.overlays = [];        // aucun nom ne se glisse sous ces éléments
    this.following = true; this.flying = false; this.zoomBias = 0; this.touchedAt = 0;
    this.car = null; this.route = null; this.routeAlong = 0; this.nextManeuver = null; this.pins = [];
    this.images = new Map(); this.labels = []; this.labelsAt = 0; this.labelCamera = null;
    this.interactive = false; this.onFollow = () => {}; this.onLongPress = () => {};
    this.fling = null; this.frameAt = 0; this.dirty = true;
    TileData.onLoad(() => { for (const i of this.images.values()) if (!i.whole) i.stale = true; this.labelsAt = 0; this.dirty = true; });
    this.gestures();
  }

  /* K : points de l'écran réel pour une unité de dessin. */
  resize(width, height, K) {
    const w = Math.max(1, Math.round(width * K)), h = Math.max(1, Math.round(height * K));
    if (this.canvas.width !== w || this.canvas.height !== h) { this.canvas.width = w; this.canvas.height = h; this.focusX = this.focusY = 0; }
    if (this.K !== K) this.flush();
    this.K = K; this.labelsAt = 0; this.dirty = true;
  }

  /* Libère les images : le navigateur ne le fait pas toujours à temps sur téléphone. */
  flush() { for (const i of this.images.values()) i.canvas.width = i.canvas.height = 0; this.images.clear(); this.labelsAt = 0; this.dirty = true; }

  get tilePx() { return 512 * clamp(this.K, 0.75, 2.2); }
  get worldPx() { return this.tilePx * 2 ** this.zoom; }

  camera() {
    const w = this.worldPx, cos = Math.cos(this.bearing * RAD), sin = Math.sin(this.bearing * RAD);
    const { cx, cy, focusX, focusY } = this;
    return {
      cx, cy, world: w, zoom: this.zoom, bearing: this.bearing, cos, sin, width: this.canvas.width, height: this.canvas.height,
      screen: (mx, my) => { const x = (mx - cx) * w, y = (my - cy) * w; return [focusX + x * cos + y * sin, focusY - x * sin + y * cos]; },
    };
  }

  // ---- Commandes ----

  setCover(...sides) { if (sides.some((v, i) => v !== this.cover[i])) { this.cover = sides; this.labelsAt = 0; this.dirty = true; } }
  setPins(pins) { this.pins = pins; this.dirty = true; }

  setCar(car) {
    const first = !this.car;
    this.car = { mx: Geo.mx(car.lon), my: Geo.my(car.lat), bearing: first ? car.bearing : this.car.bearing, to: car.bearing, speed: car.speed };
    if (first) {
      this.cx = this.car.mx; this.cy = this.car.my; this.zoom = this.driveZoom();
      this.bearing = Prefs.headingUp ? car.bearing : 0;
    }
    this.dirty = true;
  }

  follow() { this.following = true; this.flying = false; this.zoomBias = 0; this.dirty = true; this.onFollow(true); }

  zoomBy(d) {
    this.touchedAt = performance.now();
    if (this.following) this.zoomBias = clamp(this.zoomBias + d, -8, 4);
    else { this.goalZoom = clamp(this.goalZoom + d, MapView.MIN_ZOOM, MapView.MAX_ZOOM); this.flying = true; }
    this.dirty = true;
  }

  flyTo(at, z) {
    this.release();
    this.goalX = Geo.mx(at.lon); this.goalY = Geo.my(at.lat); this.goalZoom = z; this.goalBearing = 0;
    this.flying = this.dirty = true;
  }

  /* Montre tout l'itinéraire dans la partie dégagée de l'écran. */
  fit(route) {
    this.release();
    const x0 = Math.min(...route.mx), x1 = Math.max(...route.mx), y0 = Math.min(...route.my), y1 = Math.max(...route.my);
    const [l, t, r, b] = this.cover, K = this.K;
    const w = Math.max(80, this.canvas.width / K - l - r - 90) * K, h = Math.max(80, this.canvas.height / K - t - b - 110) * K;
    const world = Math.min(w / Math.max(x1 - x0, 1e-9), h / Math.max(y1 - y0, 1e-9));
    this.goalX = (x0 + x1) / 2; this.goalY = (y0 + y1) / 2 - 14 * K / world;
    this.goalZoom = clamp(Math.log2(world / this.tilePx), MapView.MIN_ZOOM, 16.5);
    this.goalBearing = 0;
    this.flying = this.dirty = true;
  }

  release() { if (this.following) { this.following = false; this.onFollow(false); } }
  get idleMs() { return performance.now() - this.touchedAt; }

  /* Plus on roule vite, plus on voit loin ; on se rapproche avant une manœuvre. */
  driveZoom() {
    const kmh = this.car.speed * 3.6;
    let z = kmh < 35 ? 16.6 : kmh < 60 ? 16.6 - (kmh - 35) / 25 * 0.6 : kmh < 100 ? 16 - (kmh - 60) / 40 : 15 - Math.min((kmh - 100) / 30, 1) * 0.6;
    if (this.route && this.nextManeuver) {
      const gap = this.nextManeuver.along - this.routeAlong;
      if (gap < 350) z = Math.max(z, 16.7 - Math.max(gap / 350, 0) * 0.5);
    }
    return clamp(z + this.zoomBias, MapView.MIN_ZOOM, MapView.MAX_ZOOM);
  }

  /* Avance d'une image. Renvoie vrai s'il faut en redemander une. */
  step(now) {
    const dt = this.frameAt ? clamp((now - this.frameAt) / 1000, 0, 0.2) : 0.016;
    this.frameAt = now;
    const ease = tau => 1 - Math.exp(-dt / tau);
    let moving = false;
    if (this.car) this.car.bearing = Geo.norm360(this.car.bearing + Geo.norm180(this.car.to - this.car.bearing) * ease(0.25));
    const [l, t, r, b] = this.cover.map(v => v * this.K), right = this.canvas.width - r, bottom = this.canvas.height - b;
    const driving = this.following && this.car;
    const fx = (l + right) / 2, fy = driving && Prefs.headingUp ? t + (bottom - t) * 0.66 : (t + bottom) / 2;
    if (!this.focusX && !this.focusY) { this.focusX = fx; this.focusY = fy; }
    this.focusX += (fx - this.focusX) * ease(0.25);
    this.focusY += (fy - this.focusY) * ease(0.25);
    if (Math.abs(fx - this.focusX) + Math.abs(fy - this.focusY) > 0.5) moving = true;
    if (driving) {
      this.goalX = this.car.mx; this.goalY = this.car.my;
      this.goalZoom = this.driveZoom();
      this.goalBearing = Prefs.headingUp ? this.car.bearing : 0;
    }
    if (driving || this.flying) {
      const soft = driving ? 0.18 : 0.3;
      this.cx += (this.goalX - this.cx) * ease(soft);
      this.cy += (this.goalY - this.cy) * ease(soft);
      this.zoom += (this.goalZoom - this.zoom) * ease(driving ? 0.7 : 0.35);
      const turn = Geo.norm180(this.goalBearing - this.bearing);
      this.bearing = Geo.norm360(this.bearing + turn * ease(0.4));
      const rest = Math.hypot(this.goalX - this.cx, this.goalY - this.cy) * this.worldPx;
      if (rest > 0.4 || Math.abs(this.goalZoom - this.zoom) > 0.004 || Math.abs(turn) > 0.15) moving = true; else this.flying = false;
    }
    if (this.fling) {
      this.pan(this.fling.x * dt, this.fling.y * dt);
      const decay = Math.exp(-dt / 0.28);
      this.fling.x *= decay; this.fling.y *= decay;
      if (Math.hypot(this.fling.x, this.fling.y) < 25 * this.K) this.fling = null; else moving = true;
    }
    return moving;
  }

  // ---- Dessin ----

  /* Répond « vrai » si l'image a changé. */
  draw(now) {
    if (this.canvas.width < 8 || this.canvas.height < 8 || !this.canvas.isConnected) return false;
    const moving = this.step(now);
    if (!moving && !this.dirty) return false;
    this.dirty = moving;
    const g = this.g, style = Theme.night ? MapStyle.night : MapStyle.day, c = this.camera();
    g.setTransform(1, 0, 0, 1, 0, 0);
    g.fillStyle = style.land;
    g.fillRect(0, 0, c.width, c.height);
    g.save();
    g.translate(this.focusX, this.focusY);
    g.rotate(-this.bearing * RAD);
    this.drawTiles(g, c);
    if (this.route) this.drawRoute(g, c, style);
    g.restore();
    this.layoutLabels(c, now);
    // Après un saut de zoom, les noms de l'ancienne échelle s'empileraient : on attend les nouveaux.
    if (this.labelCamera && Math.abs(this.labelCamera.zoom - this.zoom) < 1) for (const label of this.labels) this.drawLabel(g, c, label, style);
    for (const pin of this.pins) this.drawPin(g, c, pin);
    if (this.car) this.drawCar(g, c);
    this.drawCredits(g, style);
    return true;
  }

  drawTiles(g, c) {
    const z = clamp(Math.floor(this.zoom + 0.4), 11, 18), n = 2 ** z, edge = c.world / n, size = Math.round(this.tilePx), night = Theme.night;
    const reach = Math.hypot(Math.max(this.focusX, c.width - this.focusX), Math.max(this.focusY, c.height - this.focusY)) + edge * 0.72;
    const span = Math.floor(reach / edge) + 1, tx = Math.floor(this.cx * n), ty = Math.floor(this.cy * n), todo = [];
    this.visible = [];
    for (let y = ty - span; y <= ty + span; y++) {
      for (let x = tx - span; x <= tx + span; x++) {
        const left = (x / n - this.cx) * c.world, top = (y / n - this.cy) * c.world, half = edge / 2, r = half * 1.42;
        const sx = this.focusX + (left + half) * c.cos + (top + half) * c.sin, sy = this.focusY - (left + half) * c.sin + (top + half) * c.cos;
        if (sx < -r || sx > c.width + r || sy < -r || sy > c.height + r) continue;
        this.visible.push([z, x, y]);
        const key = `${z}/${x}/${y}/${night}`, image = this.images.get(key);
        if (!image || image.stale) todo.push({ key, x, y, far: Math.hypot(x + 0.5 - this.cx * n, y + 0.5 - this.cy * n) });
        if (image) {
          this.images.delete(key); this.images.set(key, image); // la plus récente en dernier
          const m = TileRenderer.GUTTER * edge / size;
          g.drawImage(image.canvas, left - m, top - m, edge + 2 * m, edge + 2 * m);
        } else this.drawParent(g, z, x, y, night, size, left, top, edge);
      }
    }
    // Les plus proches du centre d'abord, sans dépasser le temps d'une image.
    todo.sort((a, b) => a.far - b.far);
    const until = performance.now() + 9;
    for (const t of todo) {
      const old = this.images.get(t.key), canvas = old ? old.canvas : this.spare(size);
      this.images.set(t.key, { canvas, size, whole: TileRenderer.render(canvas, z, t.x, t.y, size, night) });
      this.dirty = true;
      if (performance.now() > until) break;
    }
  }

  /* Une image neuve, ou la plus ancienne remise à blanc quand il y en a assez. */
  spare(size) {
    const most = Math.max(30, Math.ceil(this.canvas.width * this.canvas.height / size / size * 5));
    if (this.images.size >= most) {
      const [key, old] = this.images.entries().next().value;
      this.images.delete(key);
      if (old.canvas.width === size + 2) return old.canvas;
      old.canvas.width = old.canvas.height = 0;
    }
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = size + 2 * TileRenderer.GUTTER;
    return canvas;
  }

  /* En attendant la bonne tuile, l'agrandissement d'une plus large déjà en mémoire. */
  drawParent(g, z, x, y, night, size, left, top, edge) {
    for (let up = 1; up <= 4; up++) {
      const image = this.images.get(`${z - up}/${x >> up}/${y >> up}/${night}`);
      if (!image) continue;
      const cell = size / 2 ** up, mask = 2 ** up - 1;
      g.drawImage(image.canvas, 1 + (x & mask) * cell, 1 + (y & mask) * cell, cell, cell, left, top, edge, edge);
      return;
    }
  }

  drawRoute(g, c, style) {
    const route = this.route, K = this.K, width = clamp(MapStyle.width(5, this.zoom) * 0.72, 8, 22) * K, done = this.routeAlong;
    g.lineJoin = g.lineCap = 'round';
    const line = (from, to, color, w) => { g.strokeStyle = color; g.lineWidth = w; g.stroke(this.trace(c, from, to)); };
    if (done > 5) line(Math.max(0, done - 1500), done, style.routeDone, width * 0.8);
    line(done, route.length, style.routeCasing, width + 5 * K);
    line(done, route.length, style.route, width);
    // Une flèche blanche sur la prochaine manœuvre.
    const next = this.nextManeuver;
    if (!next || this.zoom < 14.6 || next.kind === 'ARRIVE') return;
    const reach = 34 * K * Geo.metersPerUnit(Geo.lat(this.cy)) / c.world, to = Math.min(next.along + reach, route.length);
    line(Math.max(done, next.along - reach), to, '#FFFFFF', width * 0.5);
    const p = route.pointAt(to), s = width * 0.85;
    g.save();
    g.translate((Geo.mx(p.lon) - this.cx) * c.world, (Geo.my(p.lat) - this.cy) * c.world);
    g.rotate(p.bearing * RAD);
    g.beginPath(); g.moveTo(0, -s * 1.1); g.lineTo(s, s * 0.5); g.lineTo(-s, s * 0.5); g.closePath();
    g.fillStyle = '#FFFFFF'; g.fill();
    g.restore();
  }

  /* Le tracé entre deux distances, sans les points hors de l'écran ni les détails invisibles. */
  trace(c, from, to) {
    const r = this.route, path = new Path2D(), limit = (Math.hypot(c.width, c.height) + 40 * this.K) / c.world;
    const start = r.pointAt(from), end = r.pointAt(to);
    let px = Geo.mx(start.lon) - this.cx, py = Geo.my(start.lat) - this.cy, pen = false, lx = 0, ly = 0;
    for (let i = r.indexAt(from) + 1; ; i++) {
      const last = i >= r.size || r.along[i] >= to;
      const x = (last ? Geo.mx(end.lon) : r.mx[i]) - this.cx, y = (last ? Geo.my(end.lat) : r.my[i]) - this.cy;
      if (Math.max(px, x) < -limit || Math.min(px, x) > limit || Math.max(py, y) < -limit || Math.min(py, y) > limit) pen = false;
      else {
        if (!pen) { lx = px * c.world; ly = py * c.world; path.moveTo(lx, ly); pen = true; }
        const sx = x * c.world, sy = y * c.world;
        if (last || Math.abs(sx - lx) + Math.abs(sy - ly) > 1.5) { path.lineTo(sx, sy); lx = sx; ly = sy; }
      }
      px = x; py = y;
      if (last) return path;
    }
  }

  // ---- Noms ----

  layoutLabels(c, now) {
    const o = this.labelCamera, K = this.K;
    const stale = !o || !this.labelsAt || Math.abs(o.zoom - c.zoom) > 0.05 || Math.abs(Geo.norm180(o.bearing - c.bearing)) > 4 ||
      Math.hypot(o.cx - c.cx, o.cy - c.cy) * c.world > 40 * K;
    if (!stale) return;
    if (this.labelsAt && now - this.labelsAt < 280) { this.dirty = true; return; }
    const tiles = new Map();
    for (const [z, x, y] of this.visible) {
      const fine = z >= 14 && TileData.exists(14, x >> (z - 14), y >> (z - 14)), dz = fine ? 14 : 12;
      const list = z >= dz ? [[x >> (z - dz), y >> (z - dz)]] : [[2 * x, 2 * y], [2 * x + 1, 2 * y], [2 * x, 2 * y + 1], [2 * x + 1, 2 * y + 1]];
      for (const [dx, dy] of list) { const d = TileData.get(dz, dx, dy); if (d) tiles.set(`${dz}/${dx}/${dy}`, d); }
    }
    if (!tiles.size) return;
    const [l, t, r, b] = this.cover.map(v => v * K), W = c.width, H = c.height, reserved = [];
    if (l) reserved.push([0, 0, l, H]);
    if (r) reserved.push([W - r, 0, W, H]);
    if (t) reserved.push([0, 0, W, t]);
    if (b) reserved.push([0, H - b, W, H]);
    const own = this.canvas.getBoundingClientRect(), ratio = W / (own.width || 1);
    for (const node of this.overlays) {
      const q = node.getBoundingClientRect();
      if (q.width) reserved.push([(q.left - own.left) * ratio - 4 * K, (q.top - own.top) * ratio - 4 * K, (q.right - own.left) * ratio + 4 * K, (q.bottom - own.top) * ratio + 4 * K]);
    }
    for (const p of this.pins) { const [x, y] = c.screen(Geo.mx(p.lon), Geo.my(p.lat)); reserved.push([x - 24 * K, y - 58 * K, x + 24 * K, y]); }
    reserved.push([W - r - measure(MapView.CREDITS, this.creditSize, false) - 16 * K, H - 24 * K, W - r, H]);
    if (this.car) { const [x, y] = c.screen(this.car.mx, this.car.my); reserved.push([x - 34 * K, y - 34 * K, x + 34 * K, y + 34 * K]); }
    this.labels = LabelLayout.place(c, [...tiles.values()], reserved, K);
    this.labelCamera = c;
    this.labelsAt = now;
  }

  drawLabel(g, c, label, style) {
    const [x, y] = c.screen(label.mx, label.my), K = this.K;
    if (x < -80 * K || y < -40 * K || x > c.width + 80 * K || y > c.height + 40 * K) return;
    g.font = `${label.bold ? 700 : 400} ${label.size}px ${FONT}`;
    g.textAlign = 'center';
    if (label.kind === 'shield') {
      const [back, front] = Shield.colors(label.text, label.road), w = g.measureText(label.text).width / 2 + 7 * K;
      g.fillStyle = front; g.beginPath(); g.roundRect(x - w, y - 11.5 * K, 2 * w, 23 * K, 4 * K); g.fill();
      g.fillStyle = back; g.beginPath(); g.roundRect(x - w + 1.6 * K, y - 9.9 * K, 2 * w - 3.2 * K, 19.8 * K, 3 * K); g.fill();
      g.fillStyle = front; g.fillText(label.text, x, y + label.size * 0.36);
      return;
    }
    let angle = 0;
    if (label.kind === 'road') {
      angle = Geo.norm180(label.angle - this.bearing);
      if (angle > 90) angle -= 180; else if (angle < -90) angle += 180;
    }
    g.save();
    g.translate(x, y);
    g.rotate(angle * RAD);
    this.halo(g, label.text, 0, label.size * 0.36, 4 * K, style.halo, label.kind === 'place' ? style.placeInk : style.roadInk);
    g.restore();
  }

  halo(g, text, x, y, width, back, ink) {
    g.lineJoin = 'round'; g.lineWidth = width; g.strokeStyle = back; g.strokeText(text, x, y);
    g.fillStyle = ink; g.fillText(text, x, y);
  }

  /* 11,5 unités comme dans l'appli, mais jamais illisible sur un téléphone. */
  get creditSize() { return Math.max(11.5 * this.K, 9.5 * (self.devicePixelRatio || 1)); }
  drawCredits(g, style) {
    g.font = `400 ${this.creditSize}px ${FONT}`;
    g.textAlign = 'right';
    this.halo(g, MapView.CREDITS, this.canvas.width - (this.cover[2] + 10) * this.K, this.canvas.height - 9 * this.K, 3 * this.K, style.halo, Theme.get('ink-soft'));
  }

  // ---- Repères ----

  drawCar(g, c) {
    const [x, y] = c.screen(this.car.mx, this.car.my), K = this.K, r = 25 * K;
    const disc = (cy, radius, color) => { g.fillStyle = color; g.beginPath(); g.arc(x, cy, radius, 0, 7); g.fill(); };
    disc(y + 2 * K, r + 2 * K, 'rgba(0,0,0,.2)');
    disc(y, r, '#FFFFFF');
    g.save();
    g.translate(x, y);
    g.rotate((this.car.bearing - this.bearing) * RAD);
    g.beginPath(); g.moveTo(0, -r * 0.72); g.lineTo(r * 0.55, r * 0.56); g.lineTo(0, r * 0.28); g.lineTo(-r * 0.55, r * 0.56); g.closePath();
    g.fillStyle = Theme.cap; g.fill();
    g.restore();
  }

  drawPin(g, c, at) {
    const [x, y] = c.screen(Geo.mx(at.lon), Geo.my(at.lat)), K = this.K, r = 17 * K;
    const disc = (radius, color) => { g.fillStyle = color; g.beginPath(); g.arc(x, y - r * 2, radius, 0, 7); g.fill(); };
    disc(r + 3 * K, '#FFFFFF');
    g.beginPath(); g.moveTo(x, y); g.lineTo(x - r * 0.72, y - r * 1.5); g.lineTo(x + r * 0.72, y - r * 1.5); g.closePath();
    g.fillStyle = Theme.get('red'); g.fill();
    disc(r, Theme.get('red'));
    disc(r * 0.38, '#FFFFFF');
  }

  // ---- Gestes ----

  pan(dx, dy) {
    const c = this.camera();
    this.cx = clamp(this.cx - (dx * c.cos - dy * c.sin) / c.world, Geo.mx(2.12), Geo.mx(2.54));
    this.cy = clamp(this.cy - (dx * c.sin + dy * c.cos) / c.world, Geo.my(48.985), Geo.my(48.72));
    this.goalX = this.cx; this.goalY = this.cy; this.dirty = true;
  }

  free() {
    this.touchedAt = performance.now();
    this.flying = false; this.fling = null;
    if (this.following) { this.goalZoom = this.zoom; this.goalBearing = this.bearing; this.release(); }
  }

  /* Le point sous les doigts reste sous les doigts. */
  zoomAt(x, y, delta) {
    this.free();
    this.pan(this.focusX - x, this.focusY - y);
    this.zoom = this.goalZoom = clamp(this.zoom + delta, MapView.MIN_ZOOM, MapView.MAX_ZOOM);
    this.pan(x - this.focusX, y - this.focusY);
  }

  gestures() {
    const fingers = new Map(), node = this.canvas;
    let hold = 0, moved = false, tapAt = 0, last = null;
    const at = e => { const r = node.getBoundingClientRect(), k = node.width / (r.width || 1); return { x: (e.clientX - r.left) * k, y: (e.clientY - r.top) * k, t: e.timeStamp }; };
    const spread = () => { const [a, b] = [...fingers.values()]; return { d: Math.hypot(a.x - b.x, a.y - b.y) || 1, x: (a.x + b.x) / 2, y: (a.y + b.y) / 2 }; };
    node.addEventListener('pointerdown', e => {
      if (!this.interactive || e.button) return;
      try { node.setPointerCapture(e.pointerId); } catch { /* doigt déjà levé */ }
      const p = at(e);
      fingers.set(e.pointerId, p);
      this.fling = null; moved = false; last = { ...p, vx: 0, vy: 0 };
      clearTimeout(hold);
      if (fingers.size === 1) hold = setTimeout(() => {
        if (moved || fingers.size !== 1) return;
        const c = this.camera(), rx = p.x - this.focusX, ry = p.y - this.focusY;
        moved = Held.on = true;
        this.onLongPress({ lat: Geo.lat(this.cy + (rx * c.sin + ry * c.cos) / c.world), lon: Geo.lon(this.cx + (rx * c.cos - ry * c.sin) / c.world) });
      }, 550);
    });
    node.addEventListener('pointermove', e => {
      const old = fingers.get(e.pointerId);
      if (!old) return;
      const p = at(e);
      if (fingers.size === 2) {
        const before = spread();
        fingers.set(e.pointerId, p);
        const now = spread();
        moved = true; clearTimeout(hold);
        this.zoomAt(now.x, now.y, Math.log2(now.d / before.d));
        this.pan(now.x - before.x, now.y - before.y);
        return;
      }
      if (!moved && Math.hypot(p.x - last.x, p.y - last.y) < 8 * this.K) return;
      if (!moved) { moved = true; clearTimeout(hold); }
      fingers.set(e.pointerId, p);
      this.free();
      const dt = Math.max(1, p.t - last.t) / 1000;
      last = { ...p, vx: 0.6 * (p.x - old.x) / dt + 0.4 * last.vx, vy: 0.6 * (p.y - old.y) / dt + 0.4 * last.vy };
      this.pan(p.x - old.x, p.y - old.y);
    });
    const up = e => {
      if (!fingers.delete(e.pointerId)) return;
      clearTimeout(hold);
      if (moved) {
        if (!fingers.size && last && e.timeStamp - last.t < 60 && Math.hypot(last.vx, last.vy) > 60 * this.K) {
          const most = 2600 * this.K, f = Math.min(1, most / Math.hypot(last.vx, last.vy));
          this.fling = { x: last.vx * f, y: last.vy * f };
          this.dirty = true;
        }
        return;
      }
      if (e.type === 'pointerup' && e.timeStamp - tapAt < 320) { this.zoomBy(1); tapAt = 0; } else tapAt = e.timeStamp;
    };
    node.addEventListener('pointerup', up);
    node.addEventListener('pointercancel', up);
    node.addEventListener('wheel', e => {
      if (!this.interactive) return;
      e.preventDefault();
      const p = at(e);
      this.zoomAt(p.x, p.y, clamp(-e.deltaY * (e.deltaMode ? 0.05 : 0.0025), -0.6, 0.6));
    }, { passive: false });
  }
}
