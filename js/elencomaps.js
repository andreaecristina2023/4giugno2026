/* A&C — legge un elenco salvato e condiviso di Google Maps (nome, nota, indirizzo e coordinate di ogni punto).
   Nell'app la richiesta parte dal telefono; dal sito, o se dal telefono non va, passa dallo script del foglio.
   Non usa chiavi: le ricerche SerpApi dei prezzi dei voli non c'entrano e non si consumano. */
var ElencoMaps = (function () {
  'use strict';
  var HOST = /^(?:maps\.app\.goo\.gl|goo\.gl|(?:www\.|maps\.)?google\.(?:com?\.)?[a-z]{2,3})$/i;
  var MASSIMO = 500; // punti per richiesta
  var Http = null;

  // primo link di Google Maps nel testo (va bene anche tutto il messaggio di «Condividi»)
  function trovaLink(testo) {
    var l = String(testo || '').match(/https?:\/\/[^\s<>"]+/gi) || [];
    for (var i = 0; i < l.length; i++) {
      var u; try { u = new URL(l[i].replace(/[).,;]+$/, '')); } catch (e) { continue; }
      if (HOST.test(u.hostname) && (u.hostname !== 'goo.gl' || /^\/maps\//.test(u.pathname))) { u.protocol = 'https:'; return u.href; }
    }
    return '';
  }
  // codice dell'elenco dentro un indirizzo di Maps (anche dentro la pagina dei cookie, dove è codificato)
  function codiceElenco(url) {
    var s = String(url || '');
    for (var i = 0; i < 3; i++) {
      var m = s.match(/!11m\d+!2s([A-Za-z0-9_-]{10,})/) || s.match(/\/placelists\/list\/([A-Za-z0-9_-]{10,})/);
      if (m) return m[1];
      try { var d = decodeURIComponent(s); if (d === s) break; s = d; } catch (e) { break; }
    }
    return '';
  }
  function urlElenco(id) {
    return 'https://www.google.com/maps/preview/entitylist/getlist?authuser=0&hl=it&gl=it&pb=' + encodeURIComponent('!1m1!1s' + id + '!2e2!3e2!4i' + MASSIMO + '!16b1');
  }
  function pulito(t, max) { return typeof t === 'string' ? t.replace(/\s+/g, ' ').trim().slice(0, max) : ''; }
  // impronta corta del punto: serve a ricordare quelli già visti, anche se poi tolti dal viaggio
  function impronta(t) { var h = 5381, g = 52711; for (var i = 0; i < t.length; i++) { h = (h * 33 ^ t.charCodeAt(i)) >>> 0; g = (g * 31 + t.charCodeAt(i)) >>> 0; } return h.toString(36) + (g % 46656).toString(36); }
  function interpreta(testo) {
    var d;
    try { d = JSON.parse(String(testo || '').replace(/^\)\]\}'\s*/, '')); } catch (e) { throw new Error('Google Maps non ha restituito l\'elenco'); }
    var r = Array.isArray(d) ? (Array.isArray(d[0]) && Array.isArray(d[0][8]) ? d[0] : d) : [];
    if (!Array.isArray(r[8])) throw new Error('Elenco vuoto o non condiviso: in Google Maps apri l\'elenco → Condividi, e usa quel link');
    var punti = [], senza = 0;
    r[8].forEach(function (x) {
      var luogo = x && x[1] || [], c = luogo[5] || [], lat = c[2], lon = c[3];
      if (typeof lat !== 'number' || typeof lon !== 'number' || (lat === 0 && lon === 0)) { senza++; return; }
      var ind = pulito(luogo[4], 160) || pulito(luogo[2], 160);
      var cod = Array.isArray(luogo[6]) && luogo[6].length ? luogo[6].join(':') : lat.toFixed(4) + ',' + lon.toFixed(4);
      punti.push({ k: impronta(cod), nome: pulito(x[2], 100) || ind || 'Punto', nota: pulito(x[3], 200), indirizzo: ind, lat: +lat.toFixed(6), lon: +lon.toFixed(6) });
    });
    return { nome: pulito(r[4], 80), punti: punti, senza: senza, troncato: r[8].length >= MASSIMO };
  }

  // ---------- rete: telefono (solo app) ----------
  function daTelefono(url, agente) {
    if (!Http) Http = window.Capacitor.registerPlugin('CapacitorHttp');
    return Http.get({ url: url, headers: { 'User-Agent': agente, 'Accept-Language': 'it' }, responseType: 'text', disableRedirects: true, connectTimeout: 12000, readTimeout: 15000 });
  }
  function intestazione(h, nome) { var k = Object.keys(h || {}).filter(function (x) { return x.toLowerCase() === nome; })[0]; return k ? String(h[k]) : ''; }
  // con un link corto Google risponde con il rinvio solo a chi non si presenta come browser
  function seguiDaTelefono(url, giri) {
    return daTelefono(url, 'AeC-Casa').then(function (r) {
      var dove = intestazione(r.headers, 'location') || trovaLink(String(r.data || '').replace(/\\u003d/g, '=').replace(/&amp;/g, '&'));
      if (!dove || codiceElenco(dove) || giri <= 1 || !trovaLink(dove)) return dove;
      return seguiDaTelefono(dove, giri - 1);
    });
  }
  function leggiDaTelefono(link) {
    var id = codiceElenco(link);
    return (id ? Promise.resolve(link) : seguiDaTelefono(link, 3)).then(function (u) {
      var cod = codiceElenco(u); if (!cod) return { altro: u };
      return daTelefono(urlElenco(cod), 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36').then(function (r) {
        if (r.status !== 200) throw new Error('Google Maps ha risposto ' + r.status);
        return Object.assign(interpreta(typeof r.data === 'string' ? r.data : JSON.stringify(r.data)), { codice: cod });
      });
    });
  }
  // ---------- rete: script del foglio ----------
  function leggiDaScript(link) {
    var id = codiceElenco(link);
    return (id ? Promise.resolve(link) : Store.chiama('maps_link', { url: link }).then(function (r) { return r.url; })).then(function (u) {
      var cod = codiceElenco(u); if (!cod) return { altro: u };
      return Store.chiama('maps_elenco', { id: cod }).then(function (r) { return Object.assign(interpreta(r.testo), { codice: cod }); });
    }).catch(function (e) {
      if (/Aggiorna lo script/.test(e.message)) throw new Error('Serve lo script nuovo: Altro → ⟳ Aggiorna lo script, poi riprova');
      throw new Error(e.message === 'Failed to fetch' ? 'Nessuna connessione' : e.message);
    });
  }

  function leggi(testo) {
    var link = trovaLink(testo);
    if (!link) return Promise.reject(new Error('Incolla il link di un elenco di Google Maps'));
    var app = window.Native && Native.isApp, p = app ? leggiDaTelefono(link).catch(function (e) {
      return Store.configurato() ? leggiDaScript(link) : Promise.reject(e);
    }) : leggiDaScript(link);
    return p.then(function (r) {
      if (!r.punti) throw new Error('Questo link non è di un elenco: in Google Maps apri Salvati → l\'elenco → Condividi');
      if (!r.punti.length) throw new Error('L\'elenco non ha punti con la posizione');
      return r;
    });
  }
  function leggiCodice(cod) { return leggi('https://www.google.com/maps/placelists/list/' + cod); }
  return { leggi: leggi, leggiCodice: leggiCodice, trovaLink: trovaLink, codiceElenco: codiceElenco, interpreta: interpreta };
})();
