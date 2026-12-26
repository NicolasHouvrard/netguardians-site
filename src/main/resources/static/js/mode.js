// Mode automatique : suit la preference du systeme. Charge en tete de <head>, sans defer, pour eviter tout clignotement.
(function () {
  var racine = document.documentElement;
  if (racine.dataset.mode !== 'auto' || !window.matchMedia) { return; }
  var requete = window.matchMedia('(prefers-color-scheme: dark)');
  var appliquer = function () { racine.setAttribute('data-bs-theme', requete.matches ? 'dark' : 'light'); };
  appliquer();
  if (requete.addEventListener) { requete.addEventListener('change', appliquer); }
  else if (requete.addListener) { requete.addListener(appliquer); }
})();
