'use strict';
// Tests du socle : node --test src/test/js/  (aucune dependance)
const test = require('node:test');
const assert = require('node:assert/strict');
const socle = require('../../main/resources/static/js/socle.js');

const BASE = 'https://site.example/page/accueil';
const ORIGINE = 'https://site.example';

function faussesBalises(metas) {
  return {
    querySelector(sel) {
      const m = /^meta\[name="([^"]+)"\]$/.exec(sel);
      if (!m || !(m[1] in metas)) return null;
      const contenu = metas[m[1]];
      return { getAttribute: (n) => (n === 'content' ? contenu : null) };
    },
  };
}

function fauxDocument() {
  return {
    createElement(tag) {
      const attrs = {};
      return {
        tagName: tag,
        className: '',
        textContent: '',
        children: [],
        setAttribute(n, v) { attrs[n] = v; },
        getAttribute(n) { return attrs[n]; },
        appendChild(c) { this.children.push(c); return c; },
      };
    },
  };
}

test('memeSite : meme site', () => {
  assert.equal(socle.memeSite('/x', BASE, ORIGINE), true);
  assert.equal(socle.memeSite('x/y?z=1', BASE, ORIGINE), true);
  assert.equal(socle.memeSite('https://site.example/x', BASE, ORIGINE), true);
});

test('memeSite : autres sites et pieges', () => {
  for (const c of [
    'https://autre.example/x',
    '//autre.example/x',
    'javascript:alert(1)',
    'https://site.example.evil.com/',
    'https://site.example@evil.com/',
    'http://site.example/x',
  ]) {
    assert.equal(socle.memeSite(c, BASE, ORIGINE), false, c);
  }
});

test('memeSite : entree illisible ou vide sans exception', () => {
  assert.equal(socle.memeSite('', 'pas une base', ORIGINE), false);
  assert.equal(socle.memeSite('http://', 'pas une base', ORIGINE), false);
  assert.equal(socle.memeSite(undefined, undefined, undefined), false);
  assert.equal(socle.memeSite(null, null, null), false);
  assert.equal(socle.memeSite({}, BASE, ORIGINE), false);
});

test('doitAjouterJeton : verbes modifiants sur le meme site', () => {
  for (const v of ['post', 'POST', 'put', 'patch', 'delete', 'Delete']) {
    assert.equal(socle.doitAjouterJeton(v, '/x', BASE, ORIGINE), true, v);
  }
});

test('doitAjouterJeton : verbes surs', () => {
  for (const v of ['get', 'GET', 'head', 'Head', 'options', 'trace', 'TRACE']) {
    assert.equal(socle.doitAjouterJeton(v, '/x', BASE, ORIGINE), false, v);
  }
});

test('doitAjouterJeton : autre site', () => {
  assert.equal(socle.doitAjouterJeton('post', 'https://autre.example/x', BASE, ORIGINE), false);
  assert.equal(socle.doitAjouterJeton('post', '//autre.example/x', BASE, ORIGINE), false);
});

test('lireJeton : deux balises presentes', () => {
  const d = faussesBalises({ _csrf_header: 'X-CSRF-TOKEN', _csrf: 'abc' });
  assert.deepEqual(socle.lireJeton(d), { entete: 'X-CSRF-TOKEN', valeur: 'abc' });
});

test('lireJeton : balise manquante ou vide', () => {
  assert.equal(socle.lireJeton(faussesBalises({ _csrf: 'abc' })), null);
  assert.equal(socle.lireJeton(faussesBalises({ _csrf_header: 'X' })), null);
  assert.equal(socle.lireJeton(faussesBalises({ _csrf_header: '', _csrf: 'abc' })), null);
  assert.equal(socle.lireJeton(faussesBalises({ _csrf_header: 'X', _csrf: '' })), null);
  assert.equal(socle.lireJeton(faussesBalises({})), null);
});

test('entetesJeton : en-tete pret pour fetch, vide sans jeton', () => {
  const d = faussesBalises({ _csrf_header: 'X-CSRF-TOKEN', _csrf: 'abc' });
  assert.deepEqual(socle.entetesJeton(d), { 'X-CSRF-TOKEN': 'abc' });
  assert.deepEqual(socle.entetesJeton(faussesBalises({ _csrf: 'abc' })), {});
  assert.deepEqual(socle.entetesJeton(faussesBalises({})), {});
});

test('creerMessage : le texte reste du texte', () => {
  const piege = '<img src=x onerror=alert(1)>';
  const el = socle.creerMessage(fauxDocument(), piege);
  const textes = [];
  (function parcourir(n) {
    if (typeof n.textContent === 'string' && n.textContent) textes.push(n.textContent);
    n.children.forEach(parcourir);
  })(el);
  assert.deepEqual(textes, [piege]);
  assert.equal(el.innerHTML, undefined);
  (function aucunImg(n) {
    assert.notEqual(n.tagName, 'img');
    n.children.forEach(aucunImg);
  })(el);
  assert.match(el.className, /toast/);
  assert.equal(el.getAttribute('role'), 'alert');
});

function fauxElement(attrs) {
  return {
    removed: false,
    textContent: 'Chargement',
    getAttribute(n) { return n in attrs ? attrs[n] : null; },
    remove() { this.removed = true; },
  };
}

function fauxDocumentParId(map) {
  return { getElementById(id) { return id in map ? map[id] : null; } };
}

test('traiterEchec : retirer supprime l element', () => {
  const elt = fauxElement({ 'data-ext-echec': 'retirer' });
  socle.traiterEchec(fauxDocumentParId({}), elt);
  assert.equal(elt.removed, true);
});

test('traiterEchec : indisponible pose le texte par textContent', () => {
  const elt = fauxElement({ 'data-ext-echec': 'indisponible' });
  socle.traiterEchec(fauxDocumentParId({}), elt);
  assert.equal(elt.textContent, 'Indisponible');
  assert.equal(elt.removed, false);
  assert.equal(elt.innerHTML, undefined);
});

test('traiterEchec : un onglet neutralise le panneau hx-target', () => {
  const panneau = fauxElement({});
  const elt = fauxElement({ 'data-ext-echec': 'indisponible', 'hx-target': '#panneau-demo-fiche-onglets-1' });
  elt.textContent = 'Onglet';
  socle.traiterEchec(fauxDocumentParId({ 'panneau-demo-fiche-onglets-1': panneau }), elt);
  assert.equal(panneau.textContent, 'Indisponible');
  assert.equal(elt.textContent, 'Onglet');
});

test('traiterEchec : selecteur douteux ou panneau absent, rien ne casse', () => {
  for (const sel of ['body > div', '#a b', '.x', '#', '#a,#b', 'javascript:1']) {
    const panneau = fauxElement({});
    const elt = fauxElement({ 'data-ext-echec': 'indisponible', 'hx-target': sel });
    elt.textContent = 'Onglet';
    socle.traiterEchec(fauxDocumentParId({ a: panneau, '': panneau }), elt);
    assert.equal(panneau.textContent, 'Chargement', sel);
  }
  const elt = fauxElement({ 'data-ext-echec': 'indisponible', 'hx-target': '#absent' });
  assert.doesNotThrow(() => socle.traiterEchec(fauxDocumentParId({}), elt));
});

test('traiterEchec : sans marque, valeur inconnue ou element nul, aucun effet', () => {
  const sans = fauxElement({});
  socle.traiterEchec(fauxDocumentParId({}), sans);
  assert.equal(sans.removed, false);
  assert.equal(sans.textContent, 'Chargement');
  const autre = fauxElement({ 'data-ext-echec': 'autre' });
  socle.traiterEchec(fauxDocumentParId({}), autre);
  assert.equal(autre.removed, false);
  assert.equal(autre.textContent, 'Chargement');
  assert.doesNotThrow(() => socle.traiterEchec(fauxDocumentParId({}), null));
  assert.doesNotThrow(() => socle.traiterEchec(fauxDocumentParId({}), {}));
});

test('doitAfficherToast : pas de toast pour une contribution marquee, toast sinon', () => {
  assert.equal(socle.doitAfficherToast(fauxElement({ 'data-ext-echec': 'retirer' })), false);
  assert.equal(socle.doitAfficherToast(fauxElement({ 'data-ext-echec': 'indisponible' })), false);
  assert.equal(socle.doitAfficherToast(fauxElement({})), true);
  assert.equal(socle.doitAfficherToast(null), true);
  assert.equal(socle.doitAfficherToast(undefined), true);
  assert.equal(socle.doitAfficherToast({}), true);
});

test('traiterEchec : les hx-target produits par le fragment onglets sont acceptes', () => {
  // Meme construction que slots.html : panneau-<emplacement avec points -> tirets>-<index>
  for (const empl of ['client.fiche.onglets', 'demo.fiche.onglets', 'autre.zone.onglets']) {
    for (const i of [0, 1, 12]) {
      const id = 'panneau-' + empl.replace(/\./g, '-') + '-' + i;
      const panneau = fauxElement({});
      const elt = fauxElement({ 'data-ext-echec': 'indisponible', 'hx-target': '#' + id });
      socle.traiterEchec(fauxDocumentParId({ [id]: panneau }), elt);
      assert.equal(panneau.textContent, 'Indisponible', id);
    }
  }
});
