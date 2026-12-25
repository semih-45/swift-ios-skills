'use strict';
/* L'activité principale : la borne, l'écran affiché, les panneaux posés par-dessus et les applis voisines. */

class App {
  constructor(glass) {
    this.glass = glass;
    this.map = new MapView();
    this.onApps = new Signal();
    this.onStyle = new Signal();
    this.current = 'HOME';
    this.page = this.other = this.panel = this.resume = null;
    this.pages = {};
    this.w = this.h = 0;
    this.finesse = 1; this.pace = 16; this.paced = 0;
    // La carte suit la taille de l'écran qui la porte.
    this.watch = new ResizeObserver(() => this.measureMap());
  }

  // ---- Construction ----

  /* Donne à l'écran sa taille réelle, en pixels de la page. L'unité vaut 1/600 de la hauteur (de la largeur en portrait). */
  fit(width, height) {
    if (width < 40 || height < 40) return;
    const short = Math.min(width, height), top = Prefs.fullscreen ? 0 : Math.round(short * 0.045), bottom = Prefs.fullscreen ? 0 : Math.round(short * 0.085);
    const inner = height - top - bottom, portrait = inner > width, k = portrait ? Math.min(width / 600, inner / 1000) : Math.min(inner / 600, width / 960);
    const w = width / k, h = inner / k, same = this.layer && portrait === this.portrait && Math.abs(w - this.w) < 1 && Math.abs(h - this.h) < 1 && !!top === !!this.bars;
    Object.assign(this, { width, height, k, w, h, portrait, bars: top ? { top: top / k, bottom: bottom / k } : null, nav: short * 0.085 / k, narrow: portrait && w < 700 });
    if (!same) { this.build(); return; }
    this.scale();
  }

  scale() {
    Object.assign(this.layer.style, { width: `${this.w}px`, height: `${this.height / this.k}px`, transform: `scale(${this.k})` });
    this.measureMap();
  }

  build() {
    this.page?.onHide(true);
    const scroll = this.page?.view.querySelector('.scroll')?.scrollTop, { other } = this;
    this.closeSheet();
    this.page = null;
    this.pages = {};
    Theme.refresh();
    this.stageWidth = this.portrait ? this.w - 24 : this.w - 140;
    this.dock = new Dock(this);
    this.stage = el('main', { cls: 'stage' });
    this.frame = el('div', { cls: `frame ${this.portrait ? 'portrait' : 'landscape'} ${this.narrow ? 'narrow' : ''} ${Prefs.dockRight ? 'right' : ''}` }, this.dock.view, this.stage);
    this.toasts = el('div', { cls: 'toasts', role: 'status' });
    this.layer = el('div', { cls: 'layer' }, this.bars && this.statusBar(this.bars.top), this.frame, this.bars && this.navBar(this.bars.bottom), this.toasts);
    this.glass.replaceChildren(this.layer);
    this.scale();
    this.go(this.current, true);
    const body = this.page.view.querySelector('.scroll');
    if (body && scroll) body.scrollTop = scroll;
    if (other) { this.other = null; other.close(); this.cross(other.entry, other.to); }
    this.onStyle.tell();
  }

  rebuild() { this.layer = null; this.fit(this.width, this.height); }

  /* Jour, nuit ou couleur de la borne : les teintes sont des variables, seuls les écrans déjà bâtis se refont. */
  restyle() { this.rebuild(); }

  make(id) { return new { HOME: HomePage, MAP: MapPage, MUSIC: MusicPage, APPS: AppsPage, SETTINGS: SettingsPage, SETUP: SetupPage }[id](this); }

  go(id, fresh = false) {
    this.closeSheet();
    if (id === this.current && this.page && !fresh) return;
    this.page?.onHide();
    this.current = id;
    // Les réglages et la mise en route reflètent un état : on les refait à chaque visite.
    if (fresh || id === 'SETTINGS' || id === 'SETUP') delete this.pages[id];
    this.page = this.pages[id] ??= this.make(id);
    this.page.view.classList.toggle('fade', !fresh);
    this.stage.replaceChildren(this.page.view);
    this.dock.select(id === 'SETTINGS' || id === 'SETUP' ? 'APPS' : id);
    if (!this.other) this.page.onShow();
    this.page.onTick();
  }

  select(id) { if (id === 'PHONE') this.phone(); else if (id === 'MAP') this.openMap(); else this.go(id); }
  openSearch(target) { this.go('MAP'); this.page.openSearch(target); }
  pickShortcut() { this.go('APPS'); this.page.pick(true); }

  // ---- La carte, une seule pour l'accueil et le plein écran ----

  mount(box, interactive, overlays) {
    const { map } = this;
    map.interactive = interactive;
    map.overlays = overlays;
    box.prepend(map.canvas);
    this.watch.disconnect();
    this.watch.observe(box);
    this.measureMap();
  }

  measureMap() {
    const box = this.map.canvas.parentElement;
    if (!box?.isConnected || !box.clientWidth) return;
    // Net sur un bon écran, sans dépasser ce qu'un téléphone dessine à l'aise.
    const w = box.clientWidth, h = box.clientHeight, most = Math.sqrt(2.2e6 / (w * h));
    this.map.resize(w, h, Math.min(this.k * Math.min(self.devicePixelRatio || 1, 2), most) * this.finesse);
  }

  /* À chaque image : la voiture et le trajet, puis le dessin. */
  draw(now) {
    if (this.other || !Drive.route) return;
    const { map } = this, { step, route, progress } = Nav.state, shown = step === 'GUIDING' || step === 'PREVIEW' ? route : null;
    const along = step === 'GUIDING' ? Drive.s : 0, next = step === 'GUIDING' ? progress?.next || null : null;
    if (this.seen !== Drive.s || this.seenRoute !== Drive.route || !map.car) { this.seen = Drive.s; this.seenRoute = Drive.route; map.setCar({ ...Drive.here, speed: Drive.v }); }
    if (map.route !== shown || map.nextManeuver !== next) map.dirty = true;
    Object.assign(map, { route: shown, routeAlong: along, nextManeuver: next });
    const painted = map.draw(now), gap = now - this.drawnAt;
    this.drawnAt = now;
    if (painted && gap < 250) this.keepUp(gap);
  }

  /* Sur un appareil lent, une carte un peu moins fine plutôt que des saccades. */
  keepUp(gap) {
    this.pace += (gap - this.pace) * 0.05;
    if (++this.paced < 60 || this.pace < 42 || this.finesse < 0.6) return;
    this.finesse *= 0.75;
    this.pace = 16; this.paced = 0;
    this.measureMap();
  }

  tick() { this.dock?.tick(); if (!this.other) this.page?.onTick(); }

  // ---- Panneaux ----

  sheet(title, fill) {
    this.closeSheet();
    const before = document.activeElement, sheet = new Sheet(title, () => this.closeSheet());
    fill(sheet);
    this.frame.inert = true;
    this.layer.insertBefore(sheet.view, this.toasts);
    this.panel = { view: sheet.view, before };
    sheet.view.querySelector('header .key').focus({ preventScroll: true });
  }

  closeSheet() {
    if (!this.panel) return;
    const { view, before } = this.panel;
    this.panel = null;
    view.remove();
    this.frame.inert = !!this.other;
    if (before?.isConnected) before.focus({ preventScroll: true });
  }

  toast(text) {
    clearTimeout(this.toasting);
    this.toasts.replaceChildren(el('p', {}, text));
    this.toasting = setTimeout(() => this.toasts.replaceChildren(), 3200);
  }

  showTrip() {
    this.sheet('Compteur du trajet', s => s.figures(
      [Trip.meters < 50 ? `0\u00A0${Prefs.miles ? 'mi' : 'km'}` : Units.distanceText(Trip.meters), 'parcourus'],
      [Trip.seconds < 1 ? '0\u00A0min' : Units.duration(Trip.seconds), 'de route'],
      [`${Units.speed(Trip.average)}\u00A0${Units.speedUnit}`, 'de moyenne'],
    ).option('Remettre à zéro', { glyph: 'refresh', act: () => { Trip.reset(); this.dock.tick(); } }));
  }

  // ---- Guidage ----

  /* La carte de l'appli qui guide ; celle de Borne sans elle, ou si un trajet y est déjà en cours. */
  openMap() { if (Prefs.gps !== 'waze' || Nav.state.step !== 'IDLE') this.go('MAP'); else this.leaveFor(appOf('waze')); }

  guide(to) {
    if (Prefs.gps === 'waze') { this.leaveFor(appOf('waze'), to); return; }
    Nav.preview(to);
    this.go('MAP');
  }

  leaveFor(gps, to = null) {
    if (to) { remember(to); Nav.stop(); } // deux voix qui guident, c'est une de trop
    this.cross(gps, to);
  }

  chooseGps(then) {
    const waze = appOf('waze'), mine = Prefs.gps === 'borne', pick = v => () => { Prefs.gps = v; savePrefs(); then(); };
    this.sheet('Carte et guidage', s => s
      .option(waze.name, { app: waze, detail: mine ? '' : 'Utilisée en ce moment', act: pick('waze') })
      .option('Carte de Borne', { glyph: 'borne', detail: mine ? 'Utilisée en ce moment' : 'Sans info trafic', act: pick('borne') }));
  }

  // ---- Applis ----

  launch(app) { if (app.id === 'waze') this.leaveFor(app); else this.cross(app, null); }

  togglePin(app) {
    const now = Prefs.pinned;
    Prefs.pinned = now.includes(app.id) ? now.filter(id => id !== app.id) : [...now, app.id].slice(-4);
    savePrefs();
    this.onApps.tell();
  }

  appMenu(app) {
    this.sheet(app.name, s => s
      .option(Prefs.pinned.includes(app.id) ? "Retirer de l'accueil" : "Mettre sur l'accueil", { glyph: 'star', act: () => this.togglePin(app) })
      .option('Utiliser pour téléphoner', { glyph: 'phone', act: () => { Prefs.phoneApp = app.id; savePrefs(); this.toast(`Téléphone\u00A0: ${app.name}`); } })
      .option('Infos et désinstallation', { glyph: 'info', act: () => this.toast("Sur la tablette, Android ouvre ici la fiche de l'appli") }));
  }

  phone() { const chosen = appOf(Prefs.phoneApp); if (chosen) this.launch(chosen); else this.choosePhone(app => this.launch(app)); }

  choosePhone(then) {
    const likely = APPS.filter(a => /phone|bluetooth/i.test(a.name));
    this.sheet('Appli de téléphone', s => {
      s.note("Choisissez l'appli qui gère les appels sur votre tablette, souvent «\u00A0Bluetooth\u00A0» ou «\u00A0Téléphone\u00A0». Un appui long sur le combiné permet d'en changer.");
      [...likely, ...APPS.filter(a => !likely.includes(a))].forEach(a => s.option(a.name, { app: a, act: () => { Prefs.phoneApp = a.id; savePrefs(); then(a); } }));
    });
  }

  /* Sur la tablette, Android montre sa propre page à cet endroit. */
  askAndroid(key, then) { Prefs[key] = true; savePrefs(); then(); this.toast('Sur la tablette, Android demande ici votre accord'); }

  // ---- L'autre appli, que cette page ne peut pas lancer ----

  cross(entry, to) {
    this.closeSheet();
    this.other?.close();
    if (!this.other) this.page.onHide();
    this.other = new Outside(this, entry, to);
    this.frame.inert = true;
    this.layer.insertBefore(this.other.view, this.toasts);
    this.other.open();
  }

  comeBack(home = false) {
    if (!this.other) return;
    this.other.close();
    this.other = null;
    this.frame.inert = false;
    if (home && this.current !== 'HOME') this.go('HOME', true); else this.page.onShow();
    this.tick();
  }

  // ---- Les barres d'Android ----

  statusBar(height) {
    const bar = el('div', { cls: 'status', style: `height:${height}px;font-size:${height * 0.62}px`, 'aria-hidden': 'true' }, el('span', {}, Units.clock(Date.now())), el('span', { cls: 'signs' }, el('i', { cls: 'wave' }), el('i', { cls: 'battery' })));
    return bar;
  }
  navBar(height) {
    return el('div', { cls: 'nav', style: `height:${height}px` },
      press('', "Retour d'Android", () => this.back(), el('span', { cls: 'pic', html: '<svg viewBox="0 0 48 48" class="ic" fill="none" stroke="currentColor" stroke-width="4" stroke-linejoin="round" aria-hidden="true"><path d="M33 9L12 24l21 15z"/></svg>' })),
      press('', "Accueil d'Android", () => this.home(), el('span', { cls: 'pic', html: '<svg viewBox="0 0 48 48" class="ic" fill="none" stroke="currentColor" stroke-width="4" aria-hidden="true"><circle cx="24" cy="24" r="15"/></svg>' })));
  }

  /* Ferme ce qui est ouvert par-dessus ; répond « faux » s'il n'y a rien à fermer. */
  close() {
    if (this.panel) this.closeSheet();
    else if (this.other) this.comeBack();
    else return this.page.onBack();
    return true;
  }
  back() { if (!this.close() && this.current !== 'HOME') this.go('HOME'); }
  home() { this.closeSheet(); if (this.other) this.comeBack(true); else this.go('HOME'); }
}

/* Une autre appli à l'écran. Sans imiter la vraie : on dit ce qui se passe à ce moment-là. */
class Outside {
  constructor(app, entry, to) {
    Object.assign(this, { app, entry, to, gps: entry.id === 'waze' });
    const mini = this.gps && Prefs.miniBorne;
    this.room = el('div', { cls: 'room' }, el('div', { cls: 'tell' }, appIcon(entry), el('h2', {}, `${entry.name} s'ouvre ici`),
      el('p', {}, this.gps ? `Sur la tablette, ${entry.name} prend tout l'écran${to ? ` et vous guide vers «\u00A0${to.name}\u00A0»` : ''}. Cette page ne peut pas l'ouvrir.`
        : 'Une appli d\'exemple, qui ne se lance pas dans cette page. Sur la tablette, vous retrouvez les vôtres.'),
      el('p', {}, mini ? 'La petite borne reste posée dessus\u00A0: la calotte ramène à Borne, les touches commandent la musique. Faites-la glisser.' : "Le bouton Accueil d'Android, en bas, ramène à Borne."),
      el('div', { cls: 'doors' }, this.gps && wordButton('Continuer avec la carte de Borne', 'plate', () => this.stay(), null, 22), wordButton('Revenir à Borne', 'plate', () => app.comeBack(), null, 22))));
    this.view = el('div', { cls: 'other', role: 'region', 'aria-label': entry.name, style: `--app:${entry.color}` }, this.room, app.navBar(app.nav));
    if (mini) { this.mini = new MiniBorne(app); this.room.append(this.mini.view); }
  }
  open() { this.mini?.place(); this.view.querySelector('.doors button').focus({ preventScroll: true }); }
  close() { this.mini?.remove(); this.view.remove(); }

  /* La carte de Borne prend le relais, vers la même destination. */
  stay() {
    const { app, to } = this;
    Prefs.gps = 'borne';
    savePrefs();
    app.comeBack();
    if (to) Nav.preview(to);
    app.go('MAP');
    app.toast('Pour retrouver Waze\u00A0: appui long sur Carte');
  }
}
