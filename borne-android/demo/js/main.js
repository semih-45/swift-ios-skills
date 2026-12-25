'use strict';
/* La page autour de la tablette : sa taille, les commandes de la démo, la boucle d'images. */
{
  const $ = id => document.getElementById(id), body = document.body, root = document.documentElement;
  const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const HINT = "Touchez l'écran\u00A0: tout répond. La voiture roule toute seule.";
  let app = null, sizedFor = [0, 0], waiting = false;

  // ---- Taille de la tablette ----

  function layout(force) {
    if (!app) return;
    // Le clavier du téléphone réduit la page : on attend qu'il se referme.
    if (document.activeElement?.id === 'adresse' && !force) { waiting = true; return; }
    const full = body.classList.contains('plein'), glass = $('verre'), frame = $('tablette');
    // Les barres d'un navigateur de téléphone vont et viennent : elles ne changent pas la tablette.
    if (!force && !full && sizedFor[0] === innerWidth && Math.abs(sizedFor[1] - innerHeight) < 120) return;
    sizedFor = [innerWidth, innerHeight];
    const wide = 1024 / 600, tall = 0.6;
    let w, h;
    if (full) {
      const room = { w: innerWidth, h: innerHeight - $('reduire').offsetHeight }, portrait = Prefs.turned === 'auto' ? room.h > room.w : Prefs.turned === 'portrait';
      if (portrait === room.h > room.w) ({ w, h } = room);
      else if (portrait) { h = room.h; w = h * tall; } else { w = room.w; h = w / wide; }
    } else {
      const edge = frame.offsetWidth - frame.clientWidth + 2 * parseFloat(getComputedStyle(frame).paddingLeft), most = $('scene').clientWidth - 2 * parseFloat(getComputedStyle($('scene')).paddingLeft) - edge;
      const top = frame.getBoundingClientRect().top + scrollY, below = $('parole').offsetHeight + $('outils').offsetHeight + edge + 36;
      const room = Math.max(innerHeight - top - below, Math.min(innerHeight - 40, 460));
      const portrait = Prefs.turned === 'auto' ? most < 600 : Prefs.turned === 'portrait';
      // Sur un téléphone, la tablette entière tient à l'écran, quitte à rogner un peu sa largeur.
      if (portrait) { h = most < 600 ? clamp(innerHeight - top - edge - 8, most / tall * 0.88, most / tall) : Math.min(most / tall, Math.max(room, 640)); w = h * tall; }
      else { w = Math.min(most, room * wide); h = w / wide; }
    }
    w = Math.floor(w); h = Math.floor(h);
    glass.style.width = `${w}px`;
    glass.style.height = `${h}px`;
    app.fit(w, h);
    // Le titre et les textes s'alignent sur la tablette, sauf quand elle est trop étroite pour eux.
    root.style.setProperty('--col', frame.offsetWidth >= 880 ? `${frame.offsetWidth}px` : '1000px');
    // La page est une borne : calotte derrière le haut de la tablette, pierre dessous.
    root.style.setProperty('--split', `${Math.round(frame.offsetTop + frame.offsetHeight * 0.56)}px`);
    paint();
  }

  // ---- Commandes ----

  const label = (id, glyph, text, pressed) => {
    const b = $(id), svg = b.querySelector('svg');
    if (b.dataset.glyph !== glyph) { b.dataset.glyph = glyph; svg.outerHTML = icon(glyph); }
    setText(b.querySelector('span'), text);
    if (pressed !== undefined) b.setAttribute('aria-pressed', `${pressed}`);
  };

  function paint() {
    const stopped = Drive.holds.has('user'), c = CAPS[Prefs.cap];
    label('rouler', stopped ? 'play' : 'pause', stopped ? 'Rouler' : "S'arrêter");
    label('nuit', Theme.night ? 'sun' : 'moon', Theme.night ? 'Jour' : 'Nuit');
    label('tourner', 'turn', app.portrait ? 'Paysage' : 'Portrait');
    label('vite', 'fast', 'Avance rapide', Drive.rate > 1);
    for (const [k, v] of [['--cap-day', c.day], ['--cap-night', c.night], ['--on-cap', c.ink]]) root.style.setProperty(k, v);
  }

  function full(on) {
    body.classList.toggle('plein', on);
    if (on) root.requestFullscreen?.({ navigationUI: 'hide' })?.catch(() => {}); // refusé sur certains téléphones : la page suffit
    else if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    layout(true);
    (on ? $('reduire') : $('plein')).focus({ preventScroll: true });
  }

  const tools = {
    rouler() { Drive.hold('user', !Drive.holds.has('user')); },
    nuit() { Prefs.theme = Theme.night ? 'DAY' : 'NIGHT'; savePrefs(); app.restyle(); },
    tourner() { Prefs.turned = app.portrait ? 'landscape' : 'portrait'; savePrefs(); layout(true); },
    plein() { full(true); },
    vite() { Drive.rate = Drive.rate > 1 ? 1 : 4; },
    neuf() {
      app.closeSheet(); app.comeBack();
      Music.halt(); Object.assign(Music, { queue: SONGS.slice(), at: 1, base: 0 });
      Nav.stop(); resetPrefs(); Trip.reset();
      Drive.rate = 1; Drive.v = 0; Drive.holds.clear(); Drive.start();
      app.map.car = null;
      app.current = 'HOME'; app.rebuild(); layout(true); app.tick();
    },
  };

  /* Un exemple de chaque chose à voir, jouable d'un seul geste. */
  const TRIALS = [
    ['house', 'Rentrer à la maison', 'Un seul geste sur le panneau. Waze prend la main\u00A0; ici, la carte de Borne peut continuer.', () => { Prefs.gps = 'waze'; savePrefs(); app.go('HOME'); app.guide(Prefs.home || HOME); }],
    ['recenter', 'Se laisser guider par Borne', 'La voiture part, les panneaux changent, la voix annonce les rues.', () => { Prefs.gps = 'borne'; savePrefs(); Nav.stop(); Nav.preview(Prefs.home || HOME); app.go('MAP'); Nav.start(); }],
    ['search', 'Chercher une adresse', 'Une rue, une gare, un musée du centre de Paris.', () => { Nav.stop(); app.openSearch('go'); }],
    ['music', 'Écouter la musique', 'Des morceaux joués par la page. Dans la voiture, ceux de la clé USB.', () => { app.go('MUSIC'); if (!Music.playing) Music.toggle(); }],
    ['apps', "Choisir les applis de l'accueil", "Touchez celle que vous voulez voir au premier écran.", () => app.pickShortcut()],
    ['borne', 'Changer la couleur de la borne', 'Rouge, jaune, verte ou bleue, comme au bord des routes.', () => app.go('SETTINGS')],
  ];

  function dress() {
    for (const [id, act] of Object.entries(tools)) $(id).addEventListener('click', () => { act(); paint(); });
    $('reduire').addEventListener('click', () => full(false));
    // Le navigateur a pu quitter le plein écran de lui-même, ou l'accorder après qu'on y a renoncé.
    document.addEventListener('fullscreenchange', () => {
      const shown = !!document.fullscreenElement;
      if (shown === body.classList.contains('plein')) return;
      if (shown) document.exitFullscreen().catch(() => {}); else full(false);
    });
    $('essais').append(...TRIALS.map(([glyph, title, detail, act]) => el('button', { type: 'button', onclick: () => {
      app.closeSheet(); app.comeBack(); act(); paint();
      $('tablette').scrollIntoView({ block: 'nearest', behavior: calm ? 'auto' : 'smooth' });
    } }, el('span', { html: icon(glyph) }), el('b', {}, title), el('small', {}, detail))));
    addEventListener('resize', () => layout());
    addEventListener('focusout', () => { if (waiting) { waiting = false; setTimeout(layout, 300); } });
    addEventListener('keydown', e => {
      if (e.key !== 'Escape') return;
      const at = document.activeElement, inside = app.panel || app.other || !at || at === body || $('verre').contains(at);
      if (inside && app.close()) return;
      if (body.classList.contains('plein')) full(false); else if (inside) app.back();
    });
    // Comme sur une tablette : pas de menu du navigateur, sauf pour coller une adresse.
    $('verre').addEventListener('contextmenu', e => { if (!e.target.closest('input')) e.preventDefault(); });
    let said = 0;
    Speaker.onSay.listen(text => {
      clearTimeout(said);
      setText($('parole'), text ? `La voix dit\u00A0: «\u00A0${text}\u00A0»` : HINT);
      if (text && Nav.state.step === 'IDLE') said = setTimeout(() => setText($('parole'), HINT), 7000); // un essai de voix, sans trajet
    });
    app.onStyle.listen(paint);
  }

  // ---- Démarrage ----

  function run() {
    let last = performance.now(), seen = true, minutes = 0;
    const eye = new IntersectionObserver(e => { seen = e[e.length - 1].isIntersecting; });
    eye.observe($('verre'));
    const frame = now => {
      const dt = clamp((now - last) / 1000, 0, 0.25);
      last = now;
      Drive.step(dt);
      if (seen) app.draw(now);
      requestAnimationFrame(frame);
    };
    requestAnimationFrame(frame);
    setInterval(() => {
      app.tick();
      // Le soleil se couche pendant le trajet : on passe en nuit sans rien demander.
      if (++minutes % 60 === 0) { const before = Theme.night; if (Theme.refresh() !== before) app.restyle(); }
    }, 1000);
  }

  async function start(kept) {
    loadPrefs(kept?.prefs);
    Theme.refresh();
    try {
      const face = weight => document.fonts.load(`${weight} 24px B612`, 'é').catch(() => {});
      await Promise.all([Streets.load(), face(400), face(700)]);
    } catch {
      $('verre').replaceChildren(el('div', { cls: 'attente' }, el('p', {}, "La carte n'a pas pu se charger."), press('', null, () => location.reload(), 'Réessayer')));
      return;
    }
    Drive.start();
    if (calm) Drive.hold('user', true);
    Nav.init();
    app = new App($('verre'));
    if (kept?.page && kept.page !== 'PHONE') app.current = kept.page;
    dress();
    setText($('parole'), HINT);
    layout(true);
    run();
    root.dataset.pret = 'oui';
  }

  // Une nouvelle version de la page garde les réglages et l'écran affiché.
  const hot = window.claude?.hot;
  hot?.snapshot(() => ({ prefs: { ...Prefs }, page: app?.current }));
  if (hot?.ready) hot.ready(start); else start(hot?.data);
}
