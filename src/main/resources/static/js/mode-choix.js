// Choix du mode d'affichage (automatique, clair, sombre) depuis la barre.
// Le cookie suffit pour tous les visiteurs ; la preference du compte n'est enregistree que si la page publie
// le jeton CSRF (personne connectee). Le rechargement a lieu dans tous les cas.
(function () {
  'use strict';

  function ecrireCookie(valeur) {
    var c = 'mode-affichage=' + valeur + '; Path=/; Max-Age=31536000; SameSite=Lax';
    if (window.location.protocol === 'https:') { c += '; Secure'; }
    document.cookie = c;
  }

  function recharger() { window.location.reload(); }

  function choisir(valeur) {
    ecrireCookie(valeur);
    if (!document.querySelector('meta[name="_csrf"]') || !window.fetch) {
      recharger();
      return;
    }
    var entetes = { 'Content-Type': 'application/x-www-form-urlencoded' };
    var jeton = typeof window.socleEntetesJeton === 'function' ? window.socleEntetesJeton() : {};
    Object.keys(jeton).forEach(function (k) { entetes[k] = jeton[k]; });
    fetch('/mon-compte/mode', {
      method: 'POST',
      headers: entetes,
      credentials: 'same-origin',
      body: 'valeur=' + encodeURIComponent(valeur)
    }).then(recharger, recharger);
  }

  document.addEventListener('click', function (evt) {
    var cible = evt.target && evt.target.closest ? evt.target.closest('[data-mode-choix]') : null;
    var valeur = cible ? cible.getAttribute('data-mode-choix') : null;
    if (valeur === 'auto' || valeur === 'clair' || valeur === 'sombre') {
      evt.preventDefault();
      choisir(valeur);
    }
  });
})();
