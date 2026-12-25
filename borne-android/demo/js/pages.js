'use strict';
/* Les écrans de Borne, portés de pages/*.kt, avec les mêmes mots et les mêmes tailles. */

class Page {
  constructor(app) { this.app = app; this.ears = []; }
  listen(signal, f) { this.ears.push(signal.listen(f)); }
  onShow() {}
  /* keep : l'écran est seulement reconstruit, on n'abandonne rien. */
  onHide() { this.ears.forEach(stop => stop()); this.ears = []; }
  onTick() {}
  onBack() { return false; }
}

/* ---- Accueil --------------------------------------------------------------------------------- */

class HomePage extends Page {
  constructor(app) {
    super(app);
    this.guide = new GuidePlate();
    this.speed = new SpeedPlate();
    this.plaque = new StreetPlaque();
    this.eta = new EtaStrip();
    this.outside = el('div', { cls: 'outside float' });
    this.door = press('door', 'Ouvrir la carte', () => app.openMap());
    this.plan = el('section', { cls: 'plan', 'aria-label': 'Carte' }, this.door, this.guide.view, this.outside, this.speed.view, this.plaque.view);
    this.music = new MusicCard(() => app.go('MUSIC'));
    this.lower = el('div', { cls: 'lower' });
    this.shortcuts = el('div', { cls: 'shortcuts' });
    this.view = el('div', { cls: 'home' }, this.plan, el('div', { cls: 'side' }, this.music.view, this.lower, this.shortcuts));
    this.signs = [];
  }

  onShow() {
    const { app } = this;
    app.mount(this.plan, false, [this.speed.view, this.plaque.view, this.outside]);
    app.map.follow();
    this.guiding = null;
    this.listen(Drive.onFix, fix => this.fix(fix));
    this.listen(Nav.onChange, state => this.nav(state));
    this.listen(Music.onChange, () => this.music.update());
    this.listen(app.onApps, () => this.apps());
    this.nav(Nav.state);
    this.music.update();
    this.apps();
    this.fix(Drive.fix);
  }

  onTick() { this.music.tick(); }

  fix(fix) {
    this.speed.update(fix);
    this.plaque.update(fix);
    this.signs.forEach(s => s.update(fix));
  }

  nav(state) {
    const now = state.step === 'GUIDING' ? state : null, { map } = this.app;
    show(this.guide.view, !!now);
    if (now) { this.guide.update(now); this.eta.update(now); }
    map.setPins(now ? [now.to] : []);
    map.setCover(0, now ? 144 : 0, 0, now ? 60 : 0);
    if (this.guiding === !!now) return;
    this.guiding = !!now;
    this.fill(now);
    // Le plan n'est qu'un aperçu : la plaque dit quelle appli s'ouvre quand on le touche.
    const waze = !now && Prefs.gps === 'waze' && appOf('waze');
    this.outside.replaceChildren(...(waze ? [appIcon(waze), el('b', {}, waze.name)] : []));
    show(this.outside, !!waze);
    this.door.setAttribute('aria-label', waze ? 'Ouvrir Waze' : 'Ouvrir la carte');
  }

  /* Sous la musique : le trajet en cours, ou les panneaux de destination. */
  fill(now) {
    const { app } = this;
    this.signs = [];
    this.lower.replaceChildren();
    this.music.view.classList.toggle('compact', !!now && !app.portrait);
    if (now) {
      this.lower.append(press('card trip-card', `Vers ${now.to.name} : ouvrir la carte`, () => app.go('MAP'), el('b', { cls: 'cut' }, now.to.name), this.eta.view),
        app.portrait ? iconButton('close', 'Arrêter le guidage', 'red stop', () => Nav.stop()) : wordButton('Arrêter le guidage', 'red stop', () => Nav.stop(), 'close', 23));
      return;
    }
    this.sign('Maison', 'house', 'home');
    this.sign('Travail', 'work', 'work');
    this.signs.forEach(s => s.update(Drive.fix));
  }

  sign(name, glyph, slot) {
    const { app } = this, place = Prefs[slot];
    const sign = place ? new Sign(name, glyph, () => app.guide(place), { place })
      : new Sign(slot === 'home' ? 'Ajouter la maison' : 'Ajouter le travail', glyph, () => app.openSearch(slot));
    if (place) onHold(sign.view, () => app.sheet(name, s => {
      if (place.address) s.note(place.address);
      s.option("Changer l'adresse", { glyph: 'search', act: () => app.openSearch(slot) });
      s.option('Supprimer', { glyph: 'trash', act: () => { Prefs[slot] = null; savePrefs(); if (!this.guiding) this.fill(null); } });
    }));
    this.lower.append(sign.view);
    this.signs.push(sign);
  }

  apps() {
    const { app } = this, pinned = Prefs.pinned.map(appOf);
    this.shortcuts.replaceChildren(...[0, 1, 2, 3].map(i => {
      const a = pinned[i];
      if (!a) return press('cell add', 'Ajouter une appli', () => app.pickShortcut(), pic('plus'));
      return onHold(press('cell', a.name, () => app.launch(a), appIcon(a), el('span', { cls: 'cut' }, a.name)), () => app.appMenu(a));
    }));
  }
}

/* ---- La carte plein écran : recherche, aperçu du trajet, guidage ------------------------------ */

const SIDE = 430, BAR = 104;

class MapPage extends Page {
  constructor(app) {
    super(app);
    this.find = wordButton('Où aller\u00A0?', 'float find', () => this.openSearch('go'), 'search', 26);
    this.recenter = iconButton('recenter', 'Recentrer', 'ink', () => app.map.follow());
    this.zoom = el('div', { cls: 'zoom' }, this.recenter, iconButton('plus', 'Zoomer', 'float', () => app.map.zoomBy(0.8)), iconButton('minus', 'Dézoomer', 'float', () => app.map.zoomBy(-0.8)));
    this.guide = new GuidePlate();
    this.eta = new EtaStrip();
    this.voice = iconButton('volume', 'Voix', 'well', () => this.toggleVoice());
    this.trip = el('div', { cls: 'bar float', hidden: true }, this.eta.view, this.voice, iconButton('close', 'Arrêter le guidage', 'red', () => Nav.stop()));
    this.speed = new SpeedPlate();
    this.plaque = new StreetPlaque();
    this.spot = el('div', { cls: 'spot' }, this.plaque.view);
    this.panel = el('section', { cls: 'panel float', 'aria-label': 'Destination', hidden: true });
    this.results = el('div', { cls: 'results' });
    this.field = el('input', { id: 'adresse', type: 'text', enterkeyhint: 'search', autocomplete: 'off', autocapitalize: 'off', spellcheck: 'false' });
    this.field.addEventListener('input', () => { clearTimeout(this.typing); this.typing = setTimeout(() => this.suggest(), 140); });
    this.view = el('div', { cls: 'plan full' }, this.guide.view, this.find, this.speed.view, this.trip, this.spot, this.zoom, this.panel);
    this.searching = false;
  }

  onShow() {
    const { map } = this.app;
    this.app.mount(this.view, true, [this.zoom, this.find, this.speed.view, this.plaque.view]);
    map.onFollow = following => show(this.recenter, !following && this.panel.hidden);
    map.onLongPress = at => this.goTo(at);
    this.listen(Drive.onFix, fix => this.fix(fix));
    this.listen(Nav.onChange, state => this.nav(state));
    this.shown = null;
    this.nav(Nav.state);
    this.fix(Drive.fix);
    if (this.app.resume) { const { target, text } = this.app.resume; this.app.resume = null; this.openSearch(target); this.field.value = text; this.suggest(); }
  }

  onHide(keep) {
    super.onHide();
    this.app.map.onFollow = this.app.map.onLongPress = () => {};
    clearTimeout(this.typing);
    if (keep) { if (this.searching) this.app.resume = { target: this.target, text: this.field.value }; return; }
    if (this.searching) this.closeSearch();
    // Quitter un aperçu sans démarrer, c'est y renoncer.
    if (['PREVIEW', 'FAILED', 'ARRIVED'].includes(Nav.state.step)) Nav.stop();
  }

  onTick() { if (Nav.guiding && !this.app.map.following && this.app.map.idleMs > 15000) this.app.map.follow(); }

  onBack() {
    if (this.searching) { this.closeSearch(); return true; }
    if (['PREVIEW', 'FAILED'].includes(Nav.state.step)) { Nav.stop(); return true; }
    return false;
  }

  fix(fix) { this.speed.update(fix); this.plaque.update(fix); }

  nav(state) {
    const now = state.step === 'GUIDING' ? state : null;
    if (now) { this.guide.update(now); this.eta.update(now); }
    // Le guidage change d'état à chaque seconde ; on ne reconstruit l'écran qu'aux vraies étapes.
    const step = now ? now.route : state;
    if (step === this.shown) return;
    this.shown = step;
    this.present(state);
  }

  present(state) {
    const { map } = this.app, { step, to } = state, guiding = step === 'GUIDING';
    show(this.guide.view, guiding);
    show(this.trip, guiding);
    this.paintVoice();
    map.setPins(to && step !== 'ARRIVED' ? [to] : []);
    if (step !== 'IDLE') this.searching = false;
    if (!this.searching) {
      if (step === 'PREVIEW' || step === 'FAILED') this.showPreview(state);
      else if (step === 'ARRIVED') this.showArrived(to);
      else show(this.panel, false);
    }
    this.cover();
    if (step === 'PREVIEW') map.fit(state.route);
    else if (step === 'FAILED') map.flyTo(to, 13);
    else map.follow();
  }

  /* La carte se cadre dans ce que les panneaux laissent libre. */
  cover() {
    const { app, panel } = this, asking = !panel.hidden, guiding = !this.guide.view.hidden, bar = !this.trip.hidden;
    const side = !app.portrait && (asking || guiding), low = app.narrow && bar ? BAR + 116 : 0;
    show(this.find, !asking && !guiding);
    show(this.spot, !asking);
    show(this.speed.view, !asking || !app.portrait);
    app.map.setCover(side ? SIDE + 20 : 0, !app.portrait ? 0 : asking ? Math.max(panel.offsetTop + panel.offsetHeight, 300) : guiding ? 160 : 0, side ? 92 : 0, bar ? BAR + 24 : 0);
    // La plaque de rue reste sous la voiture, au milieu de ce qui est dégagé.
    this.spot.classList.toggle('low', !!low);
    Object.assign(this.spot.style, { left: `${side ? SIDE + 20 : low ? 12 : 150}px`, right: `${side ? 92 : low ? 12 : 150}px`, bottom: `${bar ? BAR + 36 : 28}px` });
    show(this.recenter, !app.map.following && !asking);
  }

  paintVoice() { swapIcon(this.voice, Prefs.voice ? 'volume' : 'mute'); this.voice.setAttribute('aria-pressed', `${Prefs.voice}`); }
  toggleVoice() {
    Prefs.voice = !Prefs.voice;
    savePrefs();
    if (!Prefs.voice) Speaker.hush();
    this.paintVoice();
    this.app.toast(Prefs.voice ? 'Voix activée' : 'Voix coupée');
  }

  fillPanel(kind, ...children) {
    this.panel.className = `panel float ${kind}`;
    this.panel.replaceChildren(...children.flat().filter(Boolean));
    show(this.panel, true);
  }

  // ---- Recherche ----

  openSearch(target) {
    if (['PREVIEW', 'FAILED', 'ARRIVED'].includes(Nav.state.step)) Nav.stop();
    this.target = target;
    this.searching = true;
    Drive.hold('panel', true);
    this.field.value = '';
    this.field.placeholder = { go: 'Adresse, lieu, ville', home: 'Adresse de la maison', work: 'Adresse du travail' }[target];
    this.field.setAttribute('aria-label', this.field.placeholder);
    this.fillPanel('search', el('form', { cls: 'ask', onsubmit: e => { e.preventDefault(); this.search(); } },
      iconButton('back', 'Fermer la recherche', 'clear', () => this.closeSearch()), this.field), this.results);
    this.suggestions();
    this.cover();
    this.field.focus({ preventScroll: true });
  }

  closeSearch() {
    clearTimeout(this.typing);
    this.searching = false;
    this.field.blur();
    show(this.panel, false);
    Drive.hold('panel', false);
    this.shown = null;
    this.nav(Nav.state);
  }

  suggestions() {
    this.results.replaceChildren();
    if (this.target !== 'go') {
      this.line('recenter', 'Ici, où je suis garé', 'Enregistrer la position actuelle', () => this.pickPoint(Drive.fix));
      return;
    }
    if (Prefs.home) this.place('house', Prefs.home);
    if (Prefs.work) this.place('work', Prefs.work);
    Prefs.recents.filter(p => ![Prefs.home, Prefs.work].some(o => o && near(o, p))).forEach(p => this.place('recent', p));
    if (!this.results.childElementCount) this.message("Vos dernières destinations s'afficheront ici. Un appui long sur la carte choisit un point.");
  }

  suggest() {
    if (!this.searching) return;
    const text = this.field.value.trim();
    if (text.length < 3) { this.suggestions(); return; }
    const found = Streets.find(text, Drive.fix, 10), same = plain(text);
    this.results.replaceChildren();
    const known = this.target === 'go' ? Prefs.recents.filter(r => plain(r.name).includes(same)).slice(0, 2) : [];
    known.forEach(p => this.place('recent', p));
    found.filter(p => !known.some(k => k.name === p.name && Geo.distance(k, p) < 250)).forEach(p => this.place('pin', p));
    if (!this.results.childElementCount) this.nothing(text);
    this.results.scrollTop = 0;
  }

  /* La touche « Rechercher » du clavier. */
  search() {
    const text = this.field.value.trim();
    clearTimeout(this.typing);
    this.field.blur();
    if (!text) { this.suggestions(); return; }
    this.results.replaceChildren();
    const found = Streets.find(text, Drive.fix);
    found.forEach(p => this.place('pin', p));
    if (!found.length) this.nothing(text);
  }

  nothing(text) { this.message(`Aucun résultat pour «\u00A0${text}\u00A0». La démo ne connaît que le centre de Paris\u00A0; sur la tablette, Borne cherche partout.`); }
  message(text) { this.results.append(el('p', { cls: 'soft' }, text)); }
  place(glyph, p) { this.line(glyph, p.name, [Units.distanceText(Geo.distance(Drive.fix, p)), p.address].filter(Boolean).join(' · '), () => this.pick(p)); }
  line(glyph, title, detail, act) { this.results.append(el('button', { type: 'button', cls: 'line', onclick: act }, pic(glyph), words(title, detail))); }

  pick(place) {
    if (this.target !== 'go') { this.save(place, this.target); return; }
    this.closeSearch();
    this.app.guide(place);
  }

  save(place, slot) {
    keepPlace(place, slot);
    this.app.toast(slot === 'home' ? 'Maison enregistrée' : 'Travail enregistré');
    this.closeSearch();
    this.app.go('HOME');
  }

  pointAt(at) {
    const found = Streets.address(at);
    return { name: found ? found.street : 'Point sur la carte', address: found ? found.city : '', lat: at.lat, lon: at.lon };
  }
  pickPoint(at) { this.save(this.pointAt(at), this.target); }

  goTo(at) {
    if (Nav.guiding) return;
    if (this.searching && this.target !== 'go') { this.pickPoint(at); return; }
    if (this.searching) this.closeSearch();
    this.app.guide(this.pointAt(at));
  }

  // ---- Aperçu et arrivée ----

  showPreview({ to, route, reason }) {
    const { app } = this, other = appOf('waze');
    this.fillPanel('preview',
      el('div', { cls: 'top' }, iconButton('back', 'Annuler', 'clear', () => Nav.stop()), el('h2', {}, to.name)),
      to.address && el('p', { cls: 'soft where' }, to.address),
      reason ? el('p', { cls: 'why' }, reason) : [
        el('b', { cls: 'time' }, Units.duration(route.duration)),
        el('p', { cls: 'sum' }, `${Units.distanceText(route.length)} · arrivée à ${Units.clock(Date.now() + route.duration * 1000)}`),
        el('p', { cls: 'soft traffic' }, 'Sans info trafic'),
      ],
      el('i', { cls: 'grow' }),
      reason ? wordButton('Réessayer', 'ink act', () => Nav.preview(to), 'refresh') : wordButton('Démarrer', 'green act', () => Nav.start(), 'recenter', 30),
      el('div', { cls: 'foot' }, wordButton(other.name, 'well', () => app.leaveFor(other, to), null, 22), wordButton('Enregistrer', 'well', () => this.saveAs(to), 'star', 22)));
  }

  saveAs(place) {
    const { app } = this;
    app.sheet('Enregistrer ce lieu', s => s.note([place.name, place.address].filter(Boolean).join(', '))
      .option('Maison', { glyph: 'house', act: () => { keepPlace(place, 'home'); app.toast('Maison enregistrée'); } })
      .option('Travail', { glyph: 'work', act: () => { keepPlace(place, 'work'); app.toast('Travail enregistré'); } }));
  }

  showArrived(to) {
    this.fillPanel('arrived', pic('flag'), el('h2', {}, 'Vous êtes à destination'), el('p', {}, to.name), wordButton('Terminer', 'ink act', () => Nav.stop()));
  }
}

/* Maison et Travail gardent l'adresse complète sous leur nom court. */
function keepPlace(place, slot) {
  const name = slot === 'home' ? 'Maison' : 'Travail', own = place.name === name;
  Prefs[slot] = { name, address: own ? place.address : [place.name, place.address].filter(Boolean).join(', '), lat: place.lat, lon: place.lon };
  savePrefs();
}

/* ---- Musique : à gauche ce qui joue, à droite les morceaux ------------------------------------ */

class MusicPage extends Page {
  constructor(app) {
    super(app);
    this.cover = el('span', { cls: 'cover' }); this.title = el('b'); this.artist = el('span', { cls: 'soft cut' });
    this.source = el('span', { cls: 'source' });
    this.bar = new RoadBar(f => Music.seek(f * Music.song.seconds));
    this.elapsed = el('span'); this.total = el('span');
    this.play = iconButton('play', 'Lecture', 'ink main', () => Music.toggle());
    const now = el('section', { cls: 'card playing', 'aria-label': "À l'écoute" },
      el('div', { cls: 'head' }, this.cover, el('div', { cls: 'words' }, this.title, this.artist, this.source)), el('i', { cls: 'grow' }), this.bar.view,
      el('div', { cls: 'times soft' }, this.elapsed, this.total),
      el('div', { cls: 'keys' }, iconButton('prev', 'Précédent', 'well', () => Music.previous()), this.play, iconButton('next', 'Suivant', 'well', () => Music.next())));
    this.tab = 'folder';
    this.opened = null;
    this.tabs = segments('Classer la musique', [['folder', 'Dossiers'], ['artist', 'Artistes'], ['title', 'Titres']], this.tab, v => { this.tab = v; this.fill(); });
    this.name = el('b', { cls: 'cut' });
    this.back = el('div', { cls: 'group' }, iconButton('back', 'Retour', 'clear', () => { this.opened = null; this.fill(); }), this.name);
    this.mix = iconButton('shuffle', 'Lecture aléatoire', 'clear mix', () => this.shuffle());
    this.list = el('div', { cls: 'list' });
    this.view = el('div', { cls: 'music-page' }, now, el('section', { cls: 'card library', 'aria-label': 'Morceaux' }, el('div', { cls: 'head' }, this.tabs, this.back, this.mix), this.list));
  }

  onShow() {
    this.listen(Music.onChange, () => this.update());
    this.fill();
    this.update();
  }
  onBack() { if (!this.opened) return false; this.opened = null; this.fill(); return true; }
  onTick() {
    this.bar.set(Music.position / Music.song.seconds);
    setText(this.elapsed, Units.track(Music.position));
    setText(this.total, Units.track(Music.song.seconds));
  }

  update() {
    const { song } = Music;
    if (this.shown !== song) { this.shown = song; this.cover.innerHTML = coverArt(song.artist); setText(this.title, song.title); setText(this.artist, song.artist); }
    paintPlay(this.play);
    this.source.replaceChildren(...(Prefs.mediaAccess ? [] : [wordButton('Contrôler Spotify, Deezer…', 'well little', () => this.app.askAndroid('mediaAccess', () => this.update()))]));
    this.mix.classList.toggle('ink', Prefs.shuffle);
    this.mix.classList.toggle('clear', !Prefs.shuffle);
    this.mix.setAttribute('aria-pressed', `${Prefs.shuffle}`);
    for (const row of this.list.children) if (row.song) row.setAttribute('aria-current', `${row.song === song}`);
    this.onTick();
  }

  shuffle() {
    Prefs.shuffle = !Prefs.shuffle;
    savePrefs();
    Music.shuffle(Prefs.shuffle);
    this.update();
    this.app.toast(Prefs.shuffle ? 'Lecture aléatoire' : "Lecture dans l'ordre");
  }

  fill() {
    const { tab, opened } = this;
    show(this.tabs, !opened);
    show(this.back, !!opened);
    setText(this.name, opened || '');
    const songs = opened ? SONGS.filter(s => s[tab] === opened) : SONGS;
    this.list.replaceChildren(...(opened || tab === 'title'
      ? songs.map((s, i) => { const row = el('button', { type: 'button', cls: 'row', onclick: () => Music.play(songs, i) }, el('i'), words(s.title, s.artist)); row.song = s; return row; })
      : [...new Set(SONGS.map(s => s[tab]))].sort((a, b) => a.localeCompare(b, 'fr', { numeric: true })).map(name => {
        const n = SONGS.filter(s => s[tab] === name).length;
        return el('button', { type: 'button', cls: 'row', onclick: () => { this.opened = name; this.fill(); } }, el('i'), words(name, n === 1 ? '1 titre' : `${n} titres`), pic('forward'));
      })));
    this.list.scrollTop = 0;
    this.update();
  }
}

/* ---- Toutes les applis, en grand -------------------------------------------------------------- */

class AppsPage extends Page {
  constructor(app) {
    super(app);
    this.hint = el('p', {});
    this.grid = el('div', { cls: 'grid' }, APPS.map(a => onHold(press('cell', a.name, () => this.choose(a), appIcon(a), el('span', { cls: 'cut' }, a.name)), () => app.appMenu(a))));
    this.grid.style.gridTemplateColumns = `repeat(${clamp(Math.floor(app.stageWidth / 148), 3, 9)}, minmax(0, 1fr))`;
    this.view = el('div', { cls: 'sheet-page' }, el('header', {}, el('h2', {}, 'Applis'), this.hint, wordButton('Réglages', 'plate', () => app.go('SETTINGS'), 'settings', 23)), el('div', { cls: 'scroll' }, this.grid));
    this.pick(false);
  }
  /* La grille sert aussi à choisir un raccourci d'accueil. */
  pick(on) { this.picking = on; setText(this.hint, on ? "Touchez l'appli à mettre sur l'accueil" : "Appui long\u00A0: mettre sur l'accueil"); }
  choose(a) { if (this.picking) { this.app.togglePin(a); this.app.go('HOME'); } else this.app.launch(a); }
  onHide(keep) { super.onHide(); if (!keep) this.pick(false); }
  onBack() { if (!this.picking) return false; this.app.go('HOME'); return true; }
}

/* ---- Réglages --------------------------------------------------------------------------------- */

const settingLine = (name, detail, control) => el('div', { cls: 'setting' }, words(name, detail), control);

class SettingsPage extends Page {
  constructor(app) {
    super(app);
    const waze = Prefs.gps === 'waze' && appOf('waze');
    const flip = (name, key, after = () => {}) => toggle(name, Prefs[key], on => { Prefs[key] = on; savePrefs(); after(on); });
    const choose = act => wordButton('Choisir', 'well', act, null, 22);
    const section = (title, ...lines) => [el('h3', {}, title), el('div', { cls: 'card' }, lines.flat().filter(Boolean))];
    const store = el('span', { cls: 'soft' }, '2 Mo, utilisable sans connexion');
    this.body = el('div', { cls: 'scroll settings' },
      section('Affichage',
        settingLine('Couleurs', 'Auto suit le lever et le coucher du soleil', segments('Couleurs', [['AUTO', 'Auto'], ['DAY', 'Jour'], ['NIGHT', 'Nuit']], Prefs.theme, v => { Prefs.theme = v; savePrefs(); app.restyle(); })),
        settingLine('Couleur de la borne', null, this.caps()),
        settingLine('Borne à droite', 'Pour une conduite à droite', flip('Borne à droite', 'dockRight', () => app.rebuild())),
        settingLine('Plein écran', "Cache les barres d'Android\u00A0; un glissement depuis le bord les fait revenir", flip('Plein écran', 'fullscreen', () => app.rebuild())),
        settingLine('Écran toujours allumé', null, flip('Écran toujours allumé', 'keepAwake'))),
      section('Conduite',
        settingLine('Carte et guidage', waze ? waze.name : 'Carte de Borne', choose(() => app.chooseGps(() => app.go('SETTINGS', true)))),
        // Quand Waze guide, les péages et la voix se règlent dans Waze.
        waze ? settingLine('Petite borne', `Posée sur ${waze.name}, pour revenir ici et commander la musique`, flip('Petite borne', 'miniBorne')) : [
          settingLine('Éviter les péages', null, flip('Éviter les péages', 'avoidTolls')),
          settingLine('Éviter les autoroutes', null, flip('Éviter les autoroutes', 'avoidMotorways')),
          settingLine('Voix du guidage', Speaker.french ? 'Voix française prête' : 'Aucune voix française ici\u00A0: un signal sonore la remplace', flip('Voix du guidage', 'voice', on => { if (!on) Speaker.hush(); })),
          settingLine('Essayer la voix', null, wordButton('Écouter', 'well', () => {
            if (!Prefs.voice) app.toast('La voix est coupée');
            Speaker.say("Dans 300 mètres, tournez à droite sur l'avenue de la République.", true);
          }, null, 22)),
        ],
        settingLine('Carte dans le sens de la marche', 'Sinon, le nord reste en haut', flip('Carte dans le sens de la marche', 'headingUp')),
        settingLine('Unités', null, segments('Unités', [[false, 'km/h'], [true, 'mph']], Prefs.miles, v => { Prefs.miles = v; savePrefs(); app.dock.tick(); }))),
      section('Tablette',
        settingLine('Appli de téléphone', appOf(Prefs.phoneApp)?.name || 'Pas encore choisie', choose(() => app.choosePhone(() => app.go('SETTINGS', true)))),
        el('div', { cls: 'setting' }, el('span', { cls: 'words' }, el('b', {}, 'Carte enregistrée'), store), wordButton('Vider', 'well', () => setText(store, '0 Mo'), null, 22))),
      section('À propos', el('p', { cls: 'about soft' }, [
        'Borne 1.1. Application personnelle, indépendante de tout constructeur.',
        'Carte\u00A0: OpenFreeMap, © OpenMapTiles, données © contributeurs OpenStreetMap (ODbL).',
        'Adresses\u00A0: Base Adresse Nationale, Nominatim. Itinéraires\u00A0: OSRM, Valhalla, FOSSGIS.',
        'Police B612\u00A0: Airbus, licence SIL OFL 1.1.',
      ].flatMap((t, i) => i ? [el('br'), t] : [t]))));
    this.view = el('div', { cls: 'sheet-page' }, el('header', {}, iconButton('back', 'Retour', 'plate', () => app.go('APPS')), el('h2', {}, 'Réglages'), wordButton('Mise en route', 'plate', () => app.go('SETUP'), 'check', 23)), this.body);
  }

  caps() {
    const { app } = this;
    return el('div', { cls: 'caps', role: 'group', 'aria-label': 'Couleur de la borne' }, Object.entries(CAPS).map(([id, c]) => {
      const b = press('chip', c.label, () => { Prefs.cap = id; savePrefs(); app.restyle(); }, app.portrait ? c.code : c.label);
      b.style.cssText = `background:${Theme.night ? c.night : c.day};color:${c.ink}`;
      b.setAttribute('aria-pressed', `${id === Prefs.cap}`);
      return b;
    }));
  }
  onBack() { this.app.go('APPS'); return true; }
}

/* ---- Mise en route : ce que Borne demande à la première ouverture, et pourquoi ------------------ */

class SetupPage extends Page {
  constructor(app) {
    super(app);
    this.steps = el('div', { cls: 'scroll steps' });
    this.view = el('div', { cls: 'sheet-page' }, el('header', {}, el('h2', {}, 'Mise en route'), wordButton('Terminer', 'green', () => app.go('HOME'), null, 25)), el('p', {}, "À faire une fois, voiture à l'arrêt."), this.steps);
  }
  onShow() { this.fill(); }

  fill() {
    const { app } = this;
    const step = (glyph, title, why, done, action, act) => el('div', { cls: 'card step' }, pic(glyph), words(title, why),
      done ? el('span', { cls: 'done' }, pic('check'), 'Fait') : wordButton(action, 'ink', act, null, 23));
    this.steps.replaceChildren(...[
      step('recenter', 'Position', 'Pour la carte, le guidage et la vitesse', true),
      Prefs.gps === 'waze' && step('map', 'Waze', 'Guide avec le trafic et les alertes', true),
      Prefs.gps === 'waze' && Prefs.miniBorne && step('pin', 'Petite borne', 'Reste posée sur Waze pour revenir ici et commander la musique. Dans la liste, activez Borne.', true),
      step('music', 'Musique', 'Pour lire la tablette et les clés USB', true),
      step('album', 'Autres applis musicales', "Pour piloter Spotify, Deezer ou la radio depuis l'accueil. Dans la liste, activez Borne.", Prefs.mediaAccess, 'Autoriser', () => app.askAndroid('mediaAccess', () => this.fill())),
      step('borne', 'Ouvrir au démarrage', "Choisissez Borne comme écran d'accueil\u00A0: elle s'affichera dès que la tablette s'allume.", Prefs.homeRole, 'Choisir', () => app.askAndroid('homeRole', () => this.fill())),
      step('house', 'Maison', 'Pour rentrer en deux touches', !!Prefs.home, 'Ajouter', () => app.openSearch('home')),
    ].filter(Boolean));
  }
}
