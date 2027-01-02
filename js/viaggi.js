/* A&C — sezioni Viaggi e Concerti, con allegati (biglietti, eVisa, conferme) salvati su Google Drive
   tramite lo script e tenuti anche sul telefono per vederli senza rete. */
var Viaggi = (function () {
  'use strict';
  var C = Casa;
  var ui = null; // { esc, toast, foglio, ridisegna, colore }
  var MAX_MB = 15;

  // ---------- cache allegati (IndexedDB) ----------
  var dbP = null;
  function db() {
    if (dbP) return dbP;
    dbP = new Promise(function (ok, ko) {
      if (!window.indexedDB) return ko(new Error('no idb'));
      var r = indexedDB.open('aec-allegati', 1);
      r.onupgradeneeded = function () { r.result.createObjectStore('file'); };
      r.onsuccess = function () { ok(r.result); };
      r.onerror = function () { ko(r.error); };
    });
    return dbP;
  }
  function leggiCache(id) {
    return db().then(function (d) { return new Promise(function (ok) { var q = d.transaction('file').objectStore('file').get(id); q.onsuccess = function () { ok(q.result || null); }; q.onerror = function () { ok(null); }; }); }).catch(function () { return null; });
  }
  function scriviCache(id, blob) {
    return db().then(function (d) { return new Promise(function (ok) { var t = d.transaction('file', 'readwrite'); t.objectStore('file').put(blob, id); t.oncomplete = ok; t.onerror = ok; }); }).catch(function () {});
  }
  function b64aBlob(b64, mime) {
    var bin = atob(b64), arr = new Uint8Array(bin.length);
    for (var i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
    return new Blob([arr], { type: mime || 'application/octet-stream' });
  }
  function fileAB64(file) {
    return new Promise(function (ok, ko) { var r = new FileReader(); r.onload = function () { ok(String(r.result).split(',')[1]); }; r.onerror = function () { ko(r.error); }; r.readAsDataURL(file); });
  }
  // rimpicciolisce le foto grandi prima dell'invio (il codice resta leggibile); se non riesce usa il file originale
  function riduciFoto(file) {
    if (!/^image\//.test(file.type) || /svg|gif/.test(file.type) || file.size < 600 * 1024 || !window.createImageBitmap) return Promise.resolve(file);
    return createImageBitmap(file, { imageOrientation: 'from-image' }).then(function (im) {
      var k = Math.min(1, 2000 / Math.max(im.width, im.height)), c = document.createElement('canvas');
      c.width = Math.round(im.width * k); c.height = Math.round(im.height * k);
      var g = c.getContext('2d'); g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height); g.drawImage(im, 0, 0, c.width, c.height);
      if (im.close) im.close();
      return new Promise(function (ok) { c.toBlob(function (b) { ok(b && b.size < file.size ? new File([b], file.name.replace(/\.[^.]+$/, '') + '.jpg', { type: 'image/jpeg' }) : file); }, 'image/jpeg', 0.88); });
    }).catch(function () { return file; });
  }
  function peso(n) { n = +n || 0; return n > 1048576 ? (n / 1048576).toFixed(1).replace('.', ',') + ' MB' : Math.max(1, Math.round(n / 1024)) + ' KB'; }

  // ---------- allegati: elenco, caricamento, apertura ----------
  // ctx = "id voce|sezione|id sottovoce" (sezione '' = allegati della voce stessa, es. biglietti del concerto)
  function trovaLista(item, ctx, crea) {
    var p = ctx.split('|'), sez = p[1], sub = p[2];
    if (!sez) { if (!item.biglietti && crea) item.biglietti = []; return item.biglietti || []; }
    var s = (item[sez] || []).filter(function (x) { return x.id === sub; })[0];
    if (!s) return [];
    if (!s.allegati && crea) s.allegati = [];
    return s.allegati || [];
  }
  function htmlAllegati(lista, ctx, etichetta) {
    var esc = ui.esc;
    return '<div class="allegati">' + (lista || []).map(function (a) {
      var icona = /^image\//.test(a.mime) ? '🖼' : /pdf/.test(a.mime) ? '📄' : '📎';
      var anteprima = /^image\//.test(a.mime) ? '<img class="anteprima" data-anteprima="' + esc(a.id) + '" data-mime="' + esc(a.mime || '') + '" alt="" src="">' : icona + ' ';
      return '<span class="allegato"><button type="button" data-apri-allegato="' + esc(a.id) + '" data-nome="' + esc(a.nome) + '" data-mime="' + esc(a.mime || '') + '">' + anteprima + esc(a.nome) + ' <small>' + peso(a.dimensione) + '</small></button>' +
        ((window.Native && (Native.isApp || navigator.canShare)) ? '<button type="button" class="togli condividi" data-condividi-allegato="' + esc(a.id) + '" data-nome="' + esc(a.nome) + '" data-mime="' + esc(a.mime || '') + '" aria-label="Condividi ' + esc(a.nome) + '">⤴</button>' : '') +
        '<button type="button" class="togli" data-togli-allegato="' + esc(ctx) + '|' + esc(a.id) + '" aria-label="Togli ' + esc(a.nome) + '">✕</button></span>';
    }).join('') +
      '<label class="allega">+ ' + esc(etichetta || 'Allega') + '<input type="file" accept="image/*,application/pdf" multiple data-allega="' + esc(ctx) + '" class="sr"></label></div>';
  }
  // mostra le miniature delle immagini dentro root (chiamare dopo aver inserito l'HTML)
  function anteprime(root) {
    if (!root) return;
    root.querySelectorAll('[data-anteprima]').forEach(function (img) {
      blobAllegato(img.dataset.anteprima, img.dataset.mime).then(function (b) { img.src = URL.createObjectURL(b); }).catch(function () {});
    });
  }
  // carica i file e li aggiunge alla lista; item già in memoria (non ancora salvato se 'salva' è false)
  function allega(item, ctx, files, salva, opz) {
    var avvisa = function (t, errore) { ui.toast(t); if (opz && opz.stato) opz.stato(t, !!errore); };
    files = Array.prototype.slice.call(files || []);
    if (!files.length) return Promise.resolve();
    if (!Store.configurato()) { avvisa('Per gli allegati serve il collegamento al foglio (Impostazioni)', true); return Promise.resolve(); }
    if (opz && opz.riduci) return Promise.all(files.map(riduciFoto)).then(function (l) { return allega(item, ctx, l, salva, Object.assign({}, opz, { riduci: false })); });
    var troppo = files.filter(function (f) { return f.size > MAX_MB * 1048576; });
    if (troppo.length) { avvisa('File troppo grande (massimo ' + MAX_MB + ' MB): ' + troppo[0].name, true); files = files.filter(function (f) { return troppo.indexOf(f) < 0; }); if (!files.length) return Promise.resolve(); }
    if (String(ctx).split('|')[1]) {
      var presenti = trovaLista(item, ctx, false) || [], visti = {};
      var chiaveFile = function (nome, peso) { return String(nome || '').replace(/[\\/:*?"<>|]/g, '_').slice(0, 120) + '|' + peso; };
      presenti.forEach(function (a) { visti[chiaveFile(a.nome, a.dimensione)] = true; });
      var nuovi = files.filter(function (f) { var k = chiaveFile(f.name, f.size); if (visti[k]) return false; visti[k] = true; return true; });
      if (nuovi.length < files.length) avvisa(nuovi.length ? 'Salto i file già allegati' : 'File già allegato: non lo ricarico');
      files = nuovi; if (!files.length) return Promise.resolve();
    }
    avvisa('Carico ' + (files.length === 1 ? 'l\'allegato' : files.length + ' allegati') + '…');
    return files.reduce(function (p, f) {
      return p.then(function () {
        return fileAB64(f).then(function (b64) {
          return Store.chiama('allegato_carica', { nome: opz && opz.nome ? opz.nome(f) : f.name, mime: f.type || 'application/octet-stream', dati: b64 });
        }).then(function (r) {
          scriviCache(r.allegato.id, f);
          if (opz && opz.extra) Object.assign(r.allegato, opz.extra(f));
          trovaLista(item, ctx, true).push(r.allegato);
        });
      });
    }, Promise.resolve()).then(function () {
      if (salva) Store.upsert(item);
      ui.toast('Allegato salvato');
    }).catch(function (e) {
      avvisa('Allegato non caricato: ' + (e.message === 'Failed to fetch' ? 'nessuna connessione' : e.message), true);
    });
  }
  function togli(item, ctx, id, salva) {
    var lista = trovaLista(item, ctx, false), i = lista.findIndex(function (a) { return a.id === id; });
    if (i < 0) return;
    lista.splice(i, 1);
    if (salva) Store.upsert(item);
    Store.chiama('allegato_elimina', { id: id }).catch(function () {});
  }
  function blobAllegato(id, mime) {
    return leggiCache(id).then(function (b) {
      if (b) return b;
      return Store.chiama('allegato_scarica', { id: id }).then(function (r) { var bl = b64aBlob(r.dati, r.mime || mime); scriviCache(id, bl); return bl; });
    });
  }

  // visualizzatore a schermo intero: immagini e PDF (con pdf.js, anche offline)
  var pdfjs = null;
  function caricaPdfjs() {
    if (pdfjs) return pdfjs;
    var base = new URL('js/vendor/pdfjs/', location.href).href;
    pdfjs = import(base + 'pdf.min.mjs').then(function (m) { m.GlobalWorkerOptions.workerSrc = base + 'pdf.worker.min.mjs'; return m; });
    return pdfjs;
  }
  function nomeConEstensione(nome, tipo) {
    return /\.[a-z0-9]{2,5}$/i.test(nome) ? nome : nome + (/pdf/.test(tipo) ? '.pdf' : /png/.test(tipo) ? '.png' : /^image\//.test(tipo) ? '.jpg' : '');
  }
  function condividiAllegati(l) {
    if (!l.length) { ui.toast('Nessun file da condividere'); return Promise.resolve(); }
    ui.toast(l.length === 1 ? 'Preparo il file…' : 'Preparo ' + l.length + ' file…');
    return Promise.all(l.map(function (a) { return blobAllegato(a.id, a.mime).then(function (b) { return { blob: b, nome: nomeConEstensione(a.nome, b.type || a.mime || '') }; }); }))
      .then(function (files) { return Native.condividiFile(files); })
      .catch(function (e) { ui.toast(e.message === 'Failed to fetch' ? 'Serve la connessione la prima volta' : e.message); });
  }
  function bottoneCondividi(allegati) {
    if (!allegati || !allegati.length || !(window.Native && (Native.isApp || navigator.canShare))) return '';
    var l = allegati.map(function (a) { return { id: a.id, nome: a.nome, mime: a.mime || '' }; });
    return '<button type="button" class="doc-condividi" data-condividi-lista="' + ui.esc(JSON.stringify(l)) + '" aria-label="Condividi ' + (l.length === 1 ? 'il file' : 'i ' + l.length + ' file') + '">⤴</button>';
  }
  function condividiAllegato(id, nome, mime) {
    ui.toast('Preparo il file…');
    return blobAllegato(id, mime).then(function (b) { return Native.condividiFile(b, nomeConEstensione(nome, b.type || mime || '')); })
      .catch(function (e) { ui.toast(e.message === 'Failed to fetch' ? 'Serve la connessione la prima volta' : e.message); });
  }
  function apriAllegato(id, nome, mime) {
    var esc = ui.esc, fg = ui.foglio;
    fg.classList.add('visore');
    fg.innerHTML = '<div class="visore-corpo"><div class="visore-barra"><button class="btn icona chiaro" type="button" data-chiudi-allegato aria-label="Chiudi">✕</button>' +
      '<span class="titolo-allegato">' + esc(nome) + '</span><button class="btn icona chiaro" type="button" id="condividi-allegato" aria-label="Condividi" style="visibility:hidden">⤴</button><a class="btn icona chiaro" id="scarica-allegato" aria-label="Scarica" download="' + esc(nome) + '" style="visibility:hidden">⤓</a></div>' +
      '<div class="visore-doc" id="doc-allegato"><p class="testo-muto" style="color:#cfd6cc">Apro ' + esc(nome) + '…</p></div></div>';
    if (!fg.open) fg.showModal();
    fg.querySelector('[data-chiudi-allegato]').onclick = function () { fg.close(); fg.classList.remove('visore'); };
    var box = fg.querySelector('#doc-allegato');
    blobAllegato(id, mime).then(function (b) {
      if (!fg.open) return;
      var url = URL.createObjectURL(b), tipo = b.type || mime || '';
      var dl = fg.querySelector('#scarica-allegato'); if (dl && !(window.Native && Native.isApp)) { dl.href = url; dl.style.visibility = 'visible'; }
      var cd = fg.querySelector('#condividi-allegato');
      if (cd && window.Native && (Native.isApp || navigator.canShare)) {
        var nomeFile = nomeConEstensione(nome, tipo);
        cd.style.visibility = 'visible';
        cd.onclick = function () { Native.condividiFile(b, nomeFile).catch(function (e) { if (ui.toast) ui.toast(e.message); }); };
      }
      if (/^image\//.test(tipo)) { box.innerHTML = '<img src="' + url + '" alt="' + esc(nome) + '">'; return; }
      if (/pdf/.test(tipo) || /\.pdf$/i.test(nome)) {
        return caricaPdfjs().then(function (lib) { return b.arrayBuffer().then(function (buf) { return lib.getDocument({ data: buf }).promise; }); }).then(function (doc) {
          box.innerHTML = '';
          var largo = Math.min(1600, (box.clientWidth || 360) * (window.devicePixelRatio || 1));
          var catena = Promise.resolve();
          for (var n = 1; n <= Math.min(doc.numPages, 20); n++) (function (n) {
            catena = catena.then(function () { return doc.getPage(n); }).then(function (pag) {
              var v1 = pag.getViewport({ scale: 1 }), vp = pag.getViewport({ scale: largo / v1.width });
              var cv = document.createElement('canvas'); cv.width = vp.width; cv.height = vp.height; box.appendChild(cv);
              return pag.render({ canvasContext: cv.getContext('2d'), viewport: vp }).promise;
            });
          })(n);
          return catena;
        });
      }
      box.innerHTML = '<p style="color:#cfd6cc">Questo tipo di file non si può mostrare qui.</p>';
    }).catch(function (e) {
      box.innerHTML = '<p style="color:#f0b4b4">Non riesco ad aprire l\'allegato: ' + esc(e.message === 'Failed to fetch' ? 'serve la connessione la prima volta' : e.message) + '</p>';
    });
  }

  // ---------- utilità date ----------
  function intervallo(da, a) {
    if (!da) return '';
    if (!a || a === da) return C.dataBreve(da);
    return C.dataBreve(da) + ' – ' + C.dataBreve(a) + ' ' + a.slice(0, 4);
  }
  function quanto(da, a) {
    var oggi = C.oggi();
    if (a && oggi > a) return { testo: 'Concluso', classe: 'passato' };
    if (da <= oggi) return { testo: 'In corso', classe: 'ora' };
    var n = C.diffGiorni(oggi, da);
    return { testo: n === 1 ? 'Domani' : 'Tra ' + n + ' giorni', classe: 'futuro' };
  }
  function viaggi() { return Store.lista().filter(function (v) { return v.tipo === 'viaggio'; }); }
  function concerti() { return Store.lista().filter(function (v) { return v.tipo === 'concerto'; }); }

  // documenti in scadenza: passaporto valido almeno 6 mesi dopo il rientro, gli altri almeno fino al rientro
  function avvisoDocumento(v, d) {
    if (!d.scadenza) return '';
    var fine = v.fine || v.data;
    if (d.scadenza < fine) return 'Scade prima del rientro';
    if (d.tipo === 'Passaporto' && d.scadenza < C.addMesi(fine, 6)) return 'Meno di 6 mesi di validità dopo il rientro';
    return '';
  }

  // ---------- VIAGGI: elenco ----------
  // card di un viaggio (usata in lista e in archivio)
  function cardViaggio(v) {
    var esc = ui.esc, q = quanto(v.data, v.fine), avvisi = (v.documenti || []).filter(function (d) { return avvisoDocumento(v, d); }).length;
    var conta = [(v.voli || []).length + ' vol' + ((v.voli || []).length === 1 ? 'o' : 'i'), (v.hotel || []).length + ' hotel', (v.documenti || []).length + ' document' + ((v.documenti || []).length === 1 ? 'o' : 'i')];
    return '<a class="card-viaggio" href="#viaggio/' + encodeURIComponent(v.id) + '"><span class="cv-alto"><span class="cv-titolo">' + esc(v.titolo) + '</span><span class="cv-quando ' + q.classe + '">' + q.testo + '</span></span>' +
      '<span class="cv-date">' + esc(intervallo(v.data, v.fine)) + (v.fine && v.fine !== v.data ? ' · ' + (C.diffGiorni(v.data, v.fine) + 1) + ' giorni' : '') + '</span>' +
      '<span class="cv-conta">' + conta.join(' · ') + (avvisi ? ' · <b class="cv-avviso">⚠ ' + avvisi + ' documento da controllare</b>' : '') + '</span></a>';
  }
  // viaggi e concerti conclusi: passano in archivio da soli dopo la data di fine
  function archivioVoci() {
    var oggi = C.oggi();
    return {
      viaggi: viaggi().filter(function (v) { return (v.fine || v.data) < oggi; }).sort(function (a, b) { return a.data < b.data ? 1 : -1; }),
      concerti: concerti().filter(function (c) { return c.data < oggi; }).sort(function (a, b) { return a.data < b.data ? 1 : -1; })
    };
  }
  function htmlLinkArchivio() {
    var a = archivioVoci(), n = a.viaggi.length + a.concerti.length;
    return n ? '<p class="archivio-link"><a class="btn secondario piccolo" href="#archivio">Archivio · ' + n + '</a></p>' : '';
  }
  function htmlElenco() {
    var oggi = C.oggi(), tutti = viaggi();
    var inCorso = tutti.filter(function (v) { return v.data <= oggi && (v.fine || v.data) >= oggi; });
    var futuri = tutti.filter(function (v) { return v.data > oggi; }).sort(function (a, b) { return a.data < b.data ? -1 : 1; });
    if (!tutti.length) return '<div class="vuoto">Nessun viaggio salvato. Aggiungi il primo: poi dentro metti voli, hotel e documenti (eVisa, passaporto) con i file allegati.<br><button class="btn piccolo" type="button" data-nuovo-viaggio>Nuovo viaggio</button></div>';
    var h = '';
    if (inCorso.length) h += '<h2>In corso</h2>' + inCorso.map(cardViaggio).join('');
    if (futuri.length) h += '<h2>In programma</h2>' + futuri.map(cardViaggio).join('');
    if (!inCorso.length && !futuri.length) h += '<p class="testo-muto">Nessun viaggio in programma.</p>';
    return h + htmlLinkArchivio();
  }
  function htmlArchivio() {
    var a = archivioVoci(), h = '';
    if (!a.viaggi.length && !a.concerti.length) return '<div class="vuoto">Nessun elemento archiviato. Viaggi e concerti passano qui da soli dopo la data di fine.</div>';
    if (a.viaggi.length) h += '<h2>Viaggi <small>' + a.viaggi.length + '</small></h2>' + a.viaggi.map(cardViaggio).join('');
    if (a.concerti.length) h += '<h2>Concerti <small>' + a.concerti.length + '</small></h2>' + a.concerti.map(cardConcerto).join('');
    return h;
  }

  // ---------- VIAGGI: dettaglio ----------
  var SEZIONI = {
    voli: { titolo: 'Voli', uno: 'volo', campi: [
      ['da', 'Da', 'text', 'Città o codice (es. Bologna, BLQ)'], ['a', 'A', 'text', 'Città o codice (es. Tokyo, NRT)'],
      ['data', 'Data partenza', 'date', true], ['ora', 'Ora partenza', 'time'], ['dataArrivo', 'Data arrivo', 'date'], ['arrivo', 'Ora arrivo', 'time'],
      ['compagnia', 'Compagnia', 'compagnia'], ['numero', 'Numero volo', 'text', 'Es. LH291'],
      ['pnr', 'Codice prenotazione (PNR)', 'text'], ['posto', 'Posti', 'text', 'Es. 23A, 23B'], ['note', 'Note', 'textarea']] },
    hotel: { titolo: 'Hotel', uno: 'hotel', campi: [
      ['nome', 'Nome', 'text', true], ['indirizzo', 'Indirizzo', 'text'], ['checkin', 'Check-in', 'date'], ['checkout', 'Check-out', 'date'],
      ['conferma', 'Numero di conferma', 'text'], ['prefisso', 'Prefisso', 'prefisso'], ['telefono', 'Telefono', 'tel'], ['note', 'Note', 'textarea']] },
    documenti: { titolo: 'Documenti', uno: 'documento', campi: [
      ['tipo', 'Tipo', 'select', ['eVisa', 'Passaporto', 'Carta d\'identità', 'Assicurazione viaggio', 'Patente internazionale', 'Vaccinazioni', 'ESTA / ETA', 'Altro']],
      ['persona', 'Di chi', 'persone'], ['numero', 'Numero', 'text'], ['scadenza', 'Scadenza', 'date'], ['note', 'Note', 'textarea']] }
  };
  // destinazione per la navigazione: coordinate se segnate, altrimenti l'indirizzo scritto
  function destinazione(x, nomeInIndirizzo) {
    if (x && x.lat != null && x.lon != null) return { lat: x.lat, lon: x.lon };
    if (x && x.indirizzo) return { q: (nomeInIndirizzo && x.nome ? x.nome + ', ' : '') + x.indirizzo };
    return null;
  }
  function numeroTel(s) { return C.numeroTel(s.telefono, s.prefisso || PREFISSO_PREDEF); }
  // documenti salvati in «I miei dati» (riferiti dai viaggi, non copiati)
  function docPersonale(id) {
    var l = ((Store.settings().anagrafica || {}).documenti); if (!Array.isArray(l)) return null;
    return l.filter(function (x) { return x.id === id; })[0] || null;
  }
  function fotoPersonali(id) {
    var pd = docPersonale(id), ui_esc = ui.esc;
    if (!pd || !(pd.allegati || []).length) return '';
    return '<div class="allegati">' + pd.allegati.map(function (a) {
      var anteprima = /^image\//.test(a.mime || '') ? '<img class="anteprima" data-anteprima="' + ui_esc(a.id) + '" data-mime="' + ui_esc(a.mime || '') + '" alt="" src="">' : (/pdf/.test(a.mime || '') ? '📄 ' : '📎 ');
      return '<span class="allegato"><button type="button" data-apri-allegato="' + ui_esc(a.id) + '" data-nome="' + ui_esc(a.nome) + '" data-mime="' + ui_esc(a.mime || '') + '">' + anteprima + ui_esc(a.nome) + '</button></span>';
    }).join('') + '</div>';
  }
  // i documenti di «I miei dati» raggruppati per persona (Andrea, Cristina, poi gli altri), ordinati per tipo
  function docsPerPersona(lista) {
    var ordine = ['Andrea', 'Cristina'], gruppi = {};
    (lista || []).forEach(function (d) { var p = d.persona || 'Altro'; (gruppi[p] = gruppi[p] || []).push(d); });
    var chiavi = ordine.filter(function (p) { return gruppi[p]; }).concat(Object.keys(gruppi).filter(function (p) { return ordine.indexOf(p) < 0; }));
    return chiavi.map(function (p) {
      return { persona: p, docs: gruppi[p].slice().sort(function (a, b) { return String(a.tipo || '').localeCompare(String(b.tipo || '')); }) };
    });
  }
  // stesso documento già nel viaggio? Conta il documento di «I miei dati», oppure tipo + persona + numero.
  // Senza numero: passaporto e carta d'identità sono uno a testa, gli altri sono doppi solo se identici.
  function docEffettivo(d) {
    var p = d.docRif ? docPersonale(d.docRif) : null;
    return p ? { docRif: d.docRif, tipo: p.tipo, persona: p.persona, numero: p.numero, scadenza: p.scadenza, note: d.note } : d;
  }
  function documentoDoppio(v, nuovo, escludi) {
    var norm = function (s) { return String(s || '').toLowerCase().replace(/[^a-z0-9]/g, ''); }, testo = function (s) { return String(s || '').trim().toLowerCase(); };
    var n = docEffettivo(nuovo);
    return (v.documenti || []).filter(function (x) {
      if (x.id === escludi) return false;
      if (n.docRif && x.docRif) return n.docRif === x.docRif;
      var d = docEffettivo(x);
      if (testo(d.tipo) !== testo(n.tipo)) return false;
      var nd = norm(d.numero), nn = norm(n.numero);
      if (nd && nn) return nd === nn && (!d.persona || !n.persona || d.persona === n.persona);
      if ((d.persona || '') !== (n.persona || '')) return false;
      if (/^(passaporto|carta d.identit)/i.test(n.tipo || '')) return true;
      return !nd && !nn && (d.scadenza || '') === (n.scadenza || '') && testo(d.note) === testo(n.note);
    })[0] || null;
  }
  function avvisaDoppio(d) { var e = docEffettivo(d); ui.toast('C\'è già nel viaggio: ' + (e.tipo || 'Documento') + (e.persona ? ' di ' + e.persona : '') + (e.numero ? ' n. ' + e.numero : '')); }
  // opzioni per un menu a tendina di documenti, con un gruppo per persona; «gia»(d) = già presente, non si può scegliere
  function opzioniDocumenti(selezionato, etichettaVuota, gia) {
    var esc = ui.esc, lista = (Store.settings().anagrafica || {}).documenti, opz = etichettaVuota ? '<option value="">' + esc(etichettaVuota) + '</option>' : '';
    docsPerPersona(Array.isArray(lista) ? lista : []).forEach(function (g) {
      opz += '<optgroup label="' + esc(g.persona) + '">' + g.docs.map(function (d) {
        var c = gia && gia(d);
        return '<option value="' + esc(d.id) + '"' + (d.id === selezionato ? ' selected' : '') + (c ? ' disabled' : '') + '>' + (c ? '✓ ' : '') + esc((d.tipo || 'Documento') + (d.numero ? ' · ' + d.numero : '')) + (c ? ' (già nel viaggio)' : '') + '</option>';
      }).join('') + '</optgroup>';
    });
    return opz;
  }
  // elenco a tendina dei documenti dei miei dati, con + per aggiungerne uno al viaggio
  function scegliDocumenti(idViaggio) {
    var l = ((Store.settings().anagrafica || {}).documenti); if (!Array.isArray(l) || !l.length) return '';
    var v = Store.get(idViaggio) || {}, gia = function (d) { return !!documentoDoppio(v, { docRif: d.id }); };
    var libero = docsPerPersona(l).reduce(function (t, g) { return t.concat(g.docs); }, []).filter(function (d) { return !gia(d); })[0];
    if (!libero) return '<p class="testo-muto">I documenti di «I miei dati» sono già tutti nel viaggio.</p>';
    return '<div class="doc-da-personali"><select data-doc-pers aria-label="Documento da I miei dati">' + opzioniDocumenti(libero.id, null, gia) +
      '</select><button type="button" class="btn piccolo" data-doc-pers-add="' + ui.esc(idViaggio) + '" aria-label="Aggiungi il documento selezionato">+</button></div>';
  }
  function rigaSotto(v, sez, s) {
    var esc = ui.esc, ctx = v.id + '|' + sez + '|' + s.id, titolo = '', righe = [];
    if (sez === 'voli') {
      titolo = [s.compagnia, s.numero].filter(Boolean).join(' ') || 'Volo';
      var tappe = s.tappe || [];
      var percorso = [s.da, s.a].concat(tappe.map(function (t) { return t.a; })).filter(Boolean);
      if (percorso.length) titolo += ' · ' + percorso.join(' → ');
      var arrivoTesto = (s.dataArrivo && s.dataArrivo !== s.data ? C.etichettaGiorno(s.dataArrivo) + (s.arrivo ? ' ' : '') : '') + (s.arrivo || '');
      righe.push(C.etichettaGiorno(s.data) + (s.ora ? ', ' + s.ora : '') + (arrivoTesto ? ' → ' + arrivoTesto : ''));
      if (tappe.length) righe.push(tappe.length + (tappe.length === 1 ? ' tappa successiva' : ' tappe successive') + ': ' + tappe.map(function (t) { return [t.numero, t.da, t.a, t.data ? C.dataBreve(t.data) + (t.ora ? ' ' + t.ora : '') : ''].filter(Boolean).join(' '); }).join(', '));
      if (s.pnr) righe.push('PNR ' + s.pnr); if (s.posto) righe.push('Posti ' + s.posto);
    } else if (sez === 'hotel') {
      titolo = s.nome || 'Hotel';
      if (s.checkin) righe.push(intervallo(s.checkin, s.checkout) + (s.checkout && s.checkin ? ' · ' + C.diffGiorni(s.checkin, s.checkout) + ' notti' : ''));
      if (s.conferma) righe.push('Conferma ' + s.conferma);
      if (s.telefono) righe.push('Tel ' + numeroTel(s));
    } else {
      var pdr = s.docRif ? docPersonale(s.docRif) : null;
      if (pdr) s = Object.assign({}, s, { tipo: pdr.tipo, persona: pdr.persona, numero: pdr.numero, scadenza: pdr.scadenza });
      titolo = (s.tipo || 'Documento') + (s.persona ? ' · ' + s.persona : '');
      if (s.numero) righe.push('N. ' + s.numero);
      if (s.scadenza) righe.push('Scade ' + C.dataBreve(s.scadenza) + ' ' + s.scadenza.slice(0, 4));
    }
    var avv = sez === 'documenti' ? avvisoDocumento(v, s) : '';
    return '<div class="sotto-card"><button type="button" class="sc-corpo" data-modifica-sotto="' + esc(sez) + '|' + esc(s.id) + '"><span class="sc-titolo">' + esc(titolo) + '</span>' +
      righe.map(function (r) { return '<span class="sc-riga">' + esc(r) + '</span>'; }).join('') +
      (avv ? '<span class="sc-avviso">⚠ ' + esc(avv) + '</span>' : '') + (s.note ? '<span class="sc-riga testo-muto">' + esc(s.note) + '</span>' : '') + '</button>' +
      (sez === 'documenti' ? '<button type="button" class="sc-togli" data-togli-documento="' + esc(v.id + '|' + s.id) + '" aria-label="Togli ' + esc(titolo) + ' dal viaggio">✕ Togli</button>' : '') +
      (sez === 'voli' ? bottoneSveglia(v, s) : '') +
      (sez === 'hotel' && s.telefono ? '<a class="sc-chiama" href="tel:' + esc(numeroTel(s)) + '" aria-label="Chiama ' + esc(s.nome || 'hotel') + '">☎️ Chiama</a>' : '') +
      (sez === 'hotel' ? Native.linkNaviga(destinazione(s, true), '🧭 Naviga', 'sc-mappa', 'Naviga a ' + (s.nome || 'hotel')) : '') +
      (sez === 'documenti' && s.docRif ? fotoPersonali(s.docRif) : '') + htmlAllegati(s.allegati, ctx, sez === 'documenti' ? 'Allega documento' : sez === 'voli' ? 'Allega carta d\'imbarco' : 'Allega conferma') + '</div>';
  }
  // ---------- punti del viaggio: uguali per tutti, da elenco, inseriti in app e hotel ----------
  function puntiDi(v) {
    return (v.luoghi || []).map(function (x) { return { tipo: 'luogo', id: x.id, cat: catDi(x), nome: x.nome, sub: x.note || '', lat: x.lat, lon: x.lon, elenco: x.elenco }; })
      .concat((v.hotel || []).map(function (x) { return { tipo: 'hotel', id: x.id, cat: CAT_HOTEL, nome: x.nome || 'Hotel', indirizzo: x.indirizzo ? (x.nome ? x.nome + ', ' : '') + x.indirizzo : '', sub: [x.indirizzo, x.lat != null ? '' : 'posizione non segnata'].filter(Boolean).join(' · '), tel: x.telefono ? numeroTel(x) : '', lat: x.lat, lon: x.lon }; }));
  }
  var filtroCat = {}, gruppiAperti = {}; // per viaggio, finché l'app resta aperta
  function filtroDi(v) { var f = filtroCat[v.id]; return f && puntiDi(v).some(function (x) { return x.cat === f; }) ? f : ''; }
  function gruppi(punti) {
    var g = {}; punti.forEach(function (x) { (g[x.cat] = g[x.cat] || []).push(x); });
    var ord = [CAT_HOTEL].concat(categorie());
    return Object.keys(g).sort(function (a, b) { return ord.indexOf(a) - ord.indexOf(b); }).map(function (c) { return { cat: c, punti: g[c].sort(function (a, b) { return a.nome.localeCompare(b.nome, 'it', { numeric: true }); }) }; });
  }
  function tastiPunto(v, x) {
    var esc = ui.esc;
    return Native.linkNaviga(x.lat != null && x.lon != null ? { lat: x.lat, lon: x.lon } : (x.indirizzo ? { q: x.indirizzo } : null), '🧭 Naviga', 'sc-chiama', 'Naviga a ' + x.nome) +
      (x.tel ? '<a class="sc-chiama" href="tel:' + esc(x.tel) + '" aria-label="Chiama ' + esc(x.nome) + '">☎️ Chiama</a>' : '') +
      (x.lat != null && x.tipo === 'luogo' && !x.elenco && (v.elenchiMaps || []).length ? '<a class="sc-chiama" href="https://www.google.com/maps/search/?api=1&query=' + (+x.lat) + ',' + (+x.lon) + '" target="_blank" rel="noopener" data-verso-maps="' + esc(v.id + '|' + x.id) + '" aria-label="Salva ' + esc(x.nome) + ' in Google Maps">➕ In Maps</a>' : '');
  }
  function htmlPunti(v) {
    var esc = ui.esc, tutti = puntiDi(v); if (!tutti.length) return '';
    var f = filtroDi(v), gg = gruppi(tutti), ap = gruppiAperti[v.id] || {};
    return '<h2>Punti <small>' + tutti.length + '</small></h2>' +
      (gg.length > 1 ? '<div class="filtro-cat" role="group" aria-label="Filtra per categoria"><button type="button" data-filtro-cat="" aria-pressed="' + !f + '">Tutti ' + tutti.length + '</button>' + gg.map(function (g) { return '<button type="button" data-filtro-cat="' + esc(g.cat) + '" aria-pressed="' + (f === g.cat) + '">' + esc(emojiDi(g.cat) + ' ' + nomeCat(g.cat)) + ' ' + g.punti.length + '</button>'; }).join('') + '</div>' : '') +
      gg.filter(function (g) { return !f || g.cat === f; }).map(function (g) {
        var aperto = f || (ap[g.cat] !== undefined ? ap[g.cat] : tutti.length <= 12);
        return '<details class="gruppo-cat" data-gruppo="' + esc(g.cat) + '"' + (aperto ? ' open' : '') + '><summary>' + esc(emojiDi(g.cat) + ' ' + nomeCat(g.cat)) + ' <small>' + g.punti.length + '</small></summary>' + g.punti.map(function (x) {
          return '<div class="sotto-card altro-punto"><button type="button" class="sc-corpo altro-corpo" data-altro="' + esc(x.tipo + '|' + x.id) + '"><span class="sc-titolo">' + esc(x.nome) + '</span>' + (x.sub ? '<span class="sc-riga">' + esc(x.sub) + '</span>' : '') + '</button><div class="tasti-punto">' + tastiPunto(v, x) + '</div></div>';
        }).join('') + '</details>';
      }).join('') + ((v.luoghi || []).length > 1 ? '<div class="azioni"><button class="btn secondario piccolo" type="button" data-cambia-categorie="' + esc(v.id) + '">🏷️ Cambia categorie</button></div>' : '');
  }
  // tutte le categorie in una schermata sola
  function apriCategorie(id) {
    var esc = ui.esc, v = Store.get(id), l = (v.luoghi || []).slice().sort(function (a, b) { return a.nome.localeCompare(b.nome, 'it', { numeric: true }); });
    modulo('Categorie dei punti', [], {}, {
      extraHtml: '<button type="button" class="btn secondario piccolo" data-cat-auto>✨ Proponi dal nome</button><div class="lista-cat">' + l.map(function (x) {
        return '<label class="campo">' + esc(x.nome) + '<select class="sel-pers" data-cat-punto="' + esc(x.id) + '">' + C.opzioni(categorie(), catDi(x)).replace('>Personalizzato<', '>➕ Nuova categoria…<') + '</select></label>';
      }).join('') + '</div>',
      dopo: function (f) {
        // propone solo dove c'è ancora «Altro»: le scelte fatte a mano restano
        f.querySelector('[data-cat-auto]').onclick = function () {
          var n = 0; f.querySelectorAll('[data-cat-punto]').forEach(function (s) {
            if (s.value !== CAT_ALTRO) return;
            var x = l.filter(function (y) { return y.id === s.dataset.catPunto; })[0], c = catDalNome(x.nome, x.note); if (c !== CAT_ALTRO) { s.value = c; n++; }
          });
          ui.toast(n ? 'Proposte ' + n + ' categorie: controlla e salva' : 'Nessuna proposta dal nome');
        };
      },
      leggiExtra: function (f) { var m = {}; f.querySelectorAll('[data-cat-punto]').forEach(function (s) { m[s.dataset.catPunto] = s.value; }); return { scelte: m }; },
      salva: function (o) {
        var vv = JSON.parse(JSON.stringify(Store.get(id)));
        (vv.luoghi || []).forEach(function (x) { if (o.scelte[x.id] !== undefined) x.simbolo = catFinale(o.scelte[x.id]); });
        Store.upsert(vv); ui.toast('Categorie salvate');
      }
    });
  }
  function htmlDettaglio(id) {
    var esc = ui.esc, v = Store.get(id);
    if (!v || v.eliminato) return '<a class="indietro" href="#viaggi">‹ Viaggi</a><div class="vuoto">Viaggio non trovato.</div>';
    var q = quanto(v.data, v.fine);
    var h = '<a class="indietro" href="#viaggi">‹ Viaggi</a>' +
      '<header class="testa-viaggio"><h1>' + esc(v.titolo) + '</h1><p>' + esc(intervallo(v.data, v.fine)) + ' · <span class="cv-quando ' + q.classe + '">' + q.testo + '</span>' + (v.chi ? ' · ' + esc(v.chi) : '') + '</p>' +
      '<div class="azioni"><button class="btn piccolo secondario" type="button" data-modifica-viaggio="' + esc(v.id) + '">Modifica</button></div></header>';
    h += '<section class="mappa-viaggio"><div id="mappa-viaggio" class="mappa"></div><p id="mappa-nota" class="testo-muto"></p></section>';
    h += '<div id="punti-viaggio">' + htmlPunti(v) + '</div>';
    h += '<div class="azioni"><button class="btn secondario piccolo" type="button" data-aggiungi-punti="' + esc(v.id) + '">+ Aggiungi punti</button><button class="btn secondario piccolo" type="button" data-importa-elenco="' + esc(v.id) + '">⇩ Importa elenco Maps</button></div>' + htmlElenchiMaps(v);
    Object.keys(SEZIONI).forEach(function (sez) {
      var lista = (v[sez] || []).slice().sort(function (a, b) { var x = a.data || a.checkin || a.scadenza || '', y = b.data || b.checkin || b.scadenza || ''; return x < y ? -1 : 1; });
      h += '<h2>' + SEZIONI[sez].titolo + ' <small>' + lista.length + '</small></h2>' + lista.map(function (s) { return rigaSotto(v, sez, s); }).join('') +
        (sez === 'documenti' ? scegliDocumenti(v.id) : '') +
        (sez === 'voli' && v.data >= C.oggi() ? '<button class="btn secondario piccolo aggiungi-sotto" type="button" data-monitora-viaggio="' + esc(v.id) + '">📉 Monitora il prezzo</button>' : '') +
        '<button class="btn secondario piccolo aggiungi-sotto" type="button" data-nuovo-sotto="' + sez + '">Aggiungi ' + SEZIONI[sez].uno + '</button>';
    });
    if (v.note) h += '<h2>Note</h2><div class="sezione"><p style="white-space:pre-wrap;margin:0">' + esc(v.note) + '</p></div>';
    return h;
  }

  // ---------- moduli (foglio a scorrimento) ----------
  var COMPAGNIE = [['Ryanair', 'FR'], ['easyJet', 'U2'], ['Wizz Air', 'W6'], ['Volotea', 'V7'], ['Vueling', 'VY'], ['ITA Airways', 'AZ'], ['Lufthansa', 'LH'], ['Air France', 'AF'], ['KLM', 'KL'], ['British Airways', 'BA'], ['Iberia', 'IB'], ['TAP Air Portugal', 'TP'], ['Swiss', 'LX'], ['Austrian', 'OS'], ['Brussels Airlines', 'SN'], ['Aer Lingus', 'EI'], ['Norwegian', 'DY'], ['SAS', 'SK'], ['Finnair', 'AY'], ['Turkish Airlines', 'TK'], ['Aegean', 'A3'], ['Emirates', 'EK'], ['Qatar Airways', 'QR'], ['Etihad', 'EY'], ['Singapore Airlines', 'SQ'], ['Japan Airlines', 'JL'], ['ANA', 'NH'], ['Air Dolomiti', 'EN'], ['Air Europa', 'UX'], ['Aeroflot', 'SU'], ['Altro', '']];
  function siglaDi(nome) { var c = COMPAGNIE.filter(function (x) { return x[0].toLowerCase() === String(nome || '').trim().toLowerCase(); })[0]; return c ? c[1] : ''; }
  function completaSigla(compagnia, numero) {
    var sig = siglaDi(compagnia.value);
    if (sig && numero && (!numero.value || /^[A-Z0-9]{2}$/.test(numero.value))) numero.value = sig;
  }
  var PREFISSI = [['+39', 'Italia'], ['+41', 'Svizzera'], ['+33', 'Francia'], ['+34', 'Spagna'], ['+43', 'Austria'], ['+49', 'Germania'], ['+44', 'Regno Unito'], ['+351', 'Portogallo'], ['+30', 'Grecia'], ['+385', 'Croazia'], ['+1', 'USA e Canada'], ['+61', 'Australia'], ['+81', 'Giappone']];
  var PREFISSO_PREDEF = '+39';
  var COLORI_ETICHETTA = ['', '#2F6DB5', '#2E8B57', '#E3B505', '#D7263D', '#8A5A2B', '#7D4FA8', '#C2338F', '#1E7F8C'];
  function campoHtml(c, val) {
    var esc = ui.esc, nome = c[0], et = c[1], tipo = c[2], extra = c[3];
    if (tipo === 'textarea') return '<label class="campo">' + et + '<textarea name="' + nome + '" maxlength="2000">' + esc(val || '') + '</textarea></label>';
    if (tipo === 'select' || tipo === 'persone') {
      var op = tipo === 'persone' ? [''].concat(Store.settings().persone) : extra;
      return '<label class="campo">' + et + '<select class="sel-pers" name="' + nome + '">' + C.opzioni(op.filter(Boolean), val || '', op.indexOf('') >= 0 ? 'Tutti e due' : null) + '</select></label>';
    }
    if (tipo === 'categoria') return '<label class="campo">' + et + '<select class="sel-pers" name="' + nome + '">' + C.opzioni((extra || []).concat(categorie()), val || CAT_ALTRO).replace('>Personalizzato<', '>➕ Nuova categoria…<') + '</select></label>';
    if (tipo === 'compagnia') return '<label class="campo">' + et + '<input type="text" name="' + nome + '" list="lista-compagnie" value="' + esc(val || '') + '" placeholder="Scegli o scrivi"></label>';
    if (tipo === 'prefisso') return '<label class="campo">' + et + '<select name="' + nome + '">' + PREFISSI.map(function (p) { return '<option value="' + p[0] + '"' + ((val || PREFISSO_PREDEF) === p[0] ? ' selected' : '') + '>' + p[0] + ' ' + p[1] + '</option>'; }).join('') + '</select></label>';
    if (tipo === 'colore') return '<fieldset class="campo colore-campo"><legend>' + et + '</legend><div class="colori">' + COLORI_ETICHETTA.map(function (c) { return '<label class="colore-pallino" style="--c:' + (c || '#8A9A90') + '"><input type="radio" name="' + nome + '" value="' + c + '"' + ((val || '') === c ? ' checked' : '') + '><span>' + (c ? '' : 'Auto') + '</span></label>'; }).join('') + '</div></fieldset>';
    var num = tipo === 'number' ? ' step="0.01" min="0" inputmode="decimal"' : '';
    return '<label class="campo">' + et + '<input type="' + tipo + '" name="' + nome + '" value="' + esc(val == null ? '' : val) + '"' + num + (extra === true ? ' required' : '') + (typeof extra === 'string' ? ' placeholder="' + esc(extra) + '"' : '') + '></label>';
  }
  function modulo(titolo, campi, dati, opz) {
    var fg = ui.foglio, esc = ui.esc;
    fg.classList.remove('visore');
    var corpo = '', i = 0;
    while (i < campi.length) {
      var c = campi[i], c2 = campi[i + 1];
      var corti = function (x) { return x && (x[2] === 'date' || x[2] === 'time' || x[2] === 'number'); };
      if (corti(c) && corti(c2)) { corpo += '<div class="due">' + campoHtml(c, dati[c[0]]) + campoHtml(c2, dati[c2[0]]) + '</div>'; i += 2; }
      else { corpo += campoHtml(c, dati[c[0]]); i += 1; }
    }
    fg.innerHTML = '<form method="dialog" id="form-viaggi"><div class="maniglia"></div><h3 id="foglio-titolo">' + esc(titolo) + '</h3><div class="campi">' + corpo + (opz.extraHtml || '') +
      '<div class="azioni"><button class="btn" type="submit">Salva</button><button class="btn secondario" type="button" data-annulla>Annulla</button>' +
      (opz.elimina ? '<button class="btn pericolo" type="button" data-elimina style="margin-left:auto">Elimina</button>' : '') + '</div></div></form>';
    var f = fg.querySelector('form');
    anteprime(fg);
    f.querySelector('[data-annulla]').onclick = function () { if (opz.annulla) opz.annulla(); fg.close(); };
    if (opz.elimina) f.querySelector('[data-elimina]').onclick = function () { if (window.confirm(opz.confermaElimina || 'Eliminare?') && (!opz.secondaConferma || window.confirm(opz.secondaConferma))) { opz.elimina(); fg.close(); } };
    f.onsubmit = function (e) {
      e.preventDefault();
      var out = {};
      campi.forEach(function (c) { var el = f.elements[c[0]]; if (el) out[c[0]] = el.value.trim(); });
      if (opz.leggiExtra) Object.assign(out, opz.leggiExtra(f));
      if (opz.valida && !opz.valida(out, f)) return;
      opz.salva(out); fg.close();
    };
    if (!fg.open) fg.showModal();
    if (opz.dopo) opz.dopo(f);
    return f;
  }

  var CAMPI_VIAGGIO = [['titolo', 'Destinazione', 'text', true], ['data', 'Partenza', 'date', true], ['fine', 'Rientro', 'date'], ['chi', 'Chi parte', 'persone'], ['colore', 'Colore etichetta', 'colore'], ['note', 'Note', 'textarea']];
  function apriViaggio(id) {
    var v = id ? JSON.parse(JSON.stringify(Store.get(id))) : { tipo: 'viaggio', titolo: '', data: C.oggi(), fine: '', voli: [], hotel: [], documenti: [] };
    modulo(id ? 'Modifica viaggio' : 'Nuovo viaggio', CAMPI_VIAGGIO, v, {
      valida: function (o, f) { if (!o.titolo) { f.titolo.focus(); return false; } if (o.fine && o.fine < o.data) { ui.toast('Il rientro è prima della partenza'); return false; } return true; },
      salva: function (o) {
        Object.keys(o).forEach(function (k) { v[k] = o[k]; });
        var nuovo = !v.id; Store.upsert(v);
        ui.toast(nuovo ? 'Viaggio creato: aggiungi voli, hotel e documenti' : 'Viaggio aggiornato');
        if (nuovo) location.hash = 'viaggio/' + encodeURIComponent(v.id);
      },
      elimina: id ? function () { Store.elimina(id); location.hash = 'viaggi'; ui.toast('Viaggio eliminato'); } : null,
      confermaElimina: 'Eliminare il viaggio con voli, hotel e documenti? (gli allegati restano su Drive)'
    });
  }
  // codice dell'aeroporto scritto nel campo: «BLQ Bologna», «Bologna BLQ» oppure solo «blq»
  var CAMPI_TRATTA = ['da', 'a', 'data', 'ora', 'dataArrivo', 'arrivo', 'compagnia', 'numero', 'pnr', 'posto'];
  function codiceAer(t) {
    t = String(t || '').trim(); var m = /^[a-z]{3}$/i.test(t) ? [t.toUpperCase()] : t.match(/\b[A-Z]{3}\b/); if (m) return m[0];
    // solo il nome della città, es. «Entebbe»
    var n = t.toLowerCase(), o = n && PrezziVoli.cercaAeroporti(t).filter(function (x) { return x.n.split(' – ')[0].toLowerCase() === n; })[0];
    return o ? o.c : '';
  }
  function conCodice(cod) { var n = PrezziVoli.nomeAeroporto(cod).split(' – ')[0].replace(new RegExp('\\s+' + cod + '$'), ''); return cod + (n ? ' ' + n : ''); }
  // volo nuovo già avviato: il primo dalla tratta monitorata con la stessa partenza, il secondo è il ritorno del primo
  function voloProposto(v) {
    var l = (v.voli || []).slice().sort(function (a, b) { return (a.data || '') < (b.data || '') ? -1 : 1; }), fine = v.fine || v.data;
    if (l.length === 1 && fine > (l[0].data || '') && l[0].da && l[0].a) {
      var t = l[0].tappe || [], arrivo = t.length ? t[t.length - 1].a : l[0].a;
      if (arrivo && arrivo !== l[0].da) return { da: arrivo, a: l[0].da, data: fine, dataArrivo: fine };
    }
    if (!l.length) {
      var m = PrezziVoli.tratte().filter(function (x) { return x.andata === v.data && x.da && x.a; })[0];
      if (m) return { da: conCodice(m.da.split(',')[0]), a: conCodice(m.a.split(',')[0]), data: v.data, dataArrivo: v.data };
    }
    return { data: v.data, dataArrivo: v.data };
  }
  var K_ORARI = 'aec.orariVoli';
  function orariSalvati(k, val) { // un giorno di memoria: la stessa ricerca non si paga due volte
    var o = {}; try { o = JSON.parse(localStorage.getItem(K_ORARI) || '{}') || {}; } catch (e) { o = {}; }
    Object.keys(o).forEach(function (x) { if (Date.now() - o[x].t > 86400000) delete o[x]; });
    if (!val) return o[k] ? o[k].voli : null;
    o[k] = { t: Date.now(), voli: val }; try { localStorage.setItem(K_ORARI, JSON.stringify(o)); } catch (e) { /* niente */ }
    return val;
  }
  function numeroPulito(n) { return String(n || '').toUpperCase().replace(/[^A-Z0-9]/g, ''); }
  function nomeCompagnia(t) { var sig = numeroPulito(t.numero).slice(0, 2), c = COMPAGNIE.filter(function (x) { return x[1] && x[1] === sig; })[0]; return c ? c[0] : t.compagnia || ''; }
  // aeroporti suggeriti mentre si scrive e, con Da, A e data, gli orari dei voli: il tocco compila tutto il modulo
  // el = campi della tratta; opz = { tappe(), scrivi(campi, tappe dopo), stato(), torna(stato) }
  function orariVolo(el, opz) {
    var esc = ui.esc;
    ['da', 'a'].forEach(function (nome) {
      var inp = el[nome], box = document.createElement('div');
      box.className = 'sugg-aer'; box.hidden = true; inp.autocomplete = 'off';
      inp.closest('label').insertAdjacentElement('afterend', box);
      inp.addEventListener('input', function () {
        var l = PrezziVoli.cercaAeroporti(inp.value).slice(0, 6);
        box.innerHTML = l.map(function (o) { return '<button type="button" data-cod="' + esc(o.c) + '"><b>' + esc(o.c) + '</b> ' + esc(o.n) + ' <small>' + esc(o.p) + '</small></button>'; }).join('');
        box.hidden = !l.length;
      });
      box.addEventListener('click', function (e) { var b = e.target.closest('[data-cod]'); if (!b) return; inp.value = conCodice(b.dataset.cod); box.hidden = true; box.innerHTML = ''; inp.dispatchEvent(new Event('input')); box.hidden = true; box.innerHTML = ''; stato(); });
    });
    var zona = document.createElement('div');
    zona.className = 'orari-volo';
    zona.innerHTML = '<button type="button" class="btn secondario" data-cerca-orari>🔎 Cerca orari</button><p class="testo-muto" aria-live="polite"></p><div class="orari-lista"></div>';
    el.data.closest('.due').insertAdjacentElement('afterend', zona);
    var tasto = zona.querySelector('button'), nota = zona.querySelector('p'), lista = zona.querySelector('.orari-lista'), voli = [], attesa = 0;
    function dati() { return { da: codiceAer(el.da.value), a: codiceAer(el.a.value), data: el.data.value }; }
    function manca(q) { return !q.da ? 'Scegli l\'aeroporto di partenza dai suggerimenti' : !q.a ? 'Scegli l\'aeroporto di arrivo dai suggerimenti' : q.da === q.a ? 'Partenza e arrivo sono uguali' : !q.data ? 'Scegli la data' : q.data < C.oggi() ? 'La data è passata: gli orari si trovano solo per i voli futuri' : ''; }
    function stato() {
      attesa++; lista.innerHTML = ''; voli = []; tasto.disabled = false;
      var q = dati(), m = manca(q), gia = !m && orariSalvati([q.da, q.a, q.data].join('|'));
      nota.textContent = m || 'Poi tocca il tuo volo: compila orari, compagnia e numero.';
      if (gia) mostra(gia);
    }
    function durata(m) { return m ? Math.floor(m / 60) + 'h' + (m % 60 ? ' ' + (m % 60) + 'm' : '') : ''; }
    function mostra(l) {
      var cercato = numeroPulito(el.numero.value), mio = function (x) { return cercato.length > 2 && x.t.some(function (t) { return numeroPulito(t.numero) === cercato; }); };
      voli = l.slice().sort(function (x, y) { return (mio(y) - mio(x)) || (x.t.length > 1) - (y.t.length > 1) || (x.t[0].parte < y.t[0].parte ? -1 : 1); });
      nota.textContent = voli.length ? voli.length + (voli.length === 1 ? ' volo trovato' : ' voli trovati') + ': tocca il tuo.' : 'Nessun volo trovato per questa data. Scrivi gli orari a mano.';
      lista.innerHTML = voli.map(function (x, i) {
        var p = x.t[0], u = x.t[x.t.length - 1], gg = C.diffGiorni(p.parte.slice(0, 10), u.arriva.slice(0, 10));
        return '<button type="button" data-volo="' + i + '"' + (mio(x) ? ' class="mio"' : '') + '><b>' + esc(p.parte.slice(11, 16)) + ' → ' + esc(u.arriva.slice(11, 16)) + (gg > 0 ? ' <sup>+' + gg + '</sup>' : '') + '</b><span>' + esc(x.t.map(function (t) { return nomeCompagnia(t) + ' ' + t.numero; }).join(' + ')) + '</span><small>' +
          esc([p.da + ' → ' + u.a, x.t.length > 1 ? (x.t.length === 2 ? '1 scalo (' : (x.t.length - 1) + ' scali (') + x.t.slice(1).map(function (t) { return t.da; }).join(', ') + ')' : 'diretto', durata(x.durata)].filter(Boolean).join(' · ')) + '</small></button>';
      }).join('');
    }
    tasto.onclick = function () {
      var q = dati(), m = manca(q); if (m) { nota.textContent = m; return; }
      if (!Store.configurato()) { nota.textContent = 'Collega prima il foglio di casa (Impostazioni)'; return; }
      var k = [q.da, q.a, q.data].join('|'), gia = orariSalvati(k); if (gia) { mostra(gia); return; }
      var mia = ++attesa;
      tasto.disabled = true; nota.textContent = 'Cerco i voli ' + q.da + ' → ' + q.a + '…'; lista.innerHTML = '';
      Store.chiama('voli_orari', q).then(function (r) {
        var l = r.voli || []; if (l.length) orariSalvati(k, l);
        if (mia !== attesa || !zona.isConnected) return;
        mostra(l); if (r.rimaste != null) nota.textContent += ' Ricerche rimaste questo mese: ' + r.rimaste + '.';
      }).catch(function (e) {
        if (mia !== attesa) return;
        nota.textContent = /Aggiorna lo script/.test(e.message) ? 'Serve lo script nuovo: Altro → ⟳ Aggiorna lo script, poi riprova' : e.message === 'Failed to fetch' ? 'Nessuna connessione' : e.message;
      }).then(function () { if (mia === attesa) tasto.disabled = false; });
    };
    lista.addEventListener('click', function (e) {
      var b = e.target.closest('[data-volo]'); if (!b) return;
      var campi = function (t) { return { compagnia: nomeCompagnia(t), numero: numeroPulito(t.numero), da: conCodice(t.da), a: conCodice(t.a), data: t.parte.slice(0, 10), ora: t.parte.slice(11, 16), dataArrivo: t.arriva.slice(0, 10), arrivo: t.arriva.slice(11, 16) }; };
      var x = voli[+b.dataset.volo], c = campi(x.t[0]);
      var prima = opz.stato(), vecchie = opz.tappe(), arrivo = x.t[x.t.length - 1].a;
      // le tappe già inserite restano se proseguono da dove arriva il volo scelto (es. scelgo Bologna → Istanbul e c'è già Istanbul → Entebbe)
      var i0 = -1; vecchie.forEach(function (t, i) { if (i0 < 0 && codiceAer(t.da) === arrivo) i0 = i; });
      var resto = i0 >= 0 ? vecchie.slice(i0) : [], tolte = vecchie.length - resto.length;
      var dopo = x.t.slice(1).map(function (t) {
        var n = campi(t), v = vecchie.filter(function (y) { return codiceAer(y.da) === t.da && codiceAer(y.a) === t.a; })[0];
        return Object.assign({ pnr: v && v.pnr || el.pnr.value.trim(), posto: v && v.posto || '' }, n);
      });
      var z = opz.scrivi(c, dopo.concat(resto)) || zona, n = z.querySelector('p');
      z.querySelector('.orari-lista').innerHTML = '';
      n.textContent = '✓ Compilato: ' + c.numero + ', ' + c.ora + ' → ' + c.arrivo + (dopo.length ? ' e ' + (dopo.length === 1 ? '1 tappa' : dopo.length + ' tappe') : '') + (resto.length ? '. Tappe successive tenute' : tolte > dopo.length ? '. Attenzione: ho tolto le tappe che c\'erano' : '') + '. Controlla e tocca Salva. ';
      var u = document.createElement('button'); u.type = 'button'; u.className = 'btn secondario piccolo'; u.textContent = '↩ Torna com\'era';
      u.onclick = function () { opz.torna(prima); ui.toast('Rimesso com\'era'); }; n.appendChild(u);
    });
    ['da', 'a', 'data'].forEach(function (n) { el[n].addEventListener('change', stato); });
    stato();
  }
  function apriSotto(idViaggio, sez, idSotto, preset) {
    var v = JSON.parse(JSON.stringify(Store.get(idViaggio))), def = SEZIONI[sez];
    var s = idSotto ? (v[sez] || []).filter(function (x) { return x.id === idSotto; })[0] : null;
    var dati = s || preset || (sez === 'voli' ? voloProposto(v) : sez === 'hotel' ? { checkin: v.data, checkout: v.fine } : { tipo: 'eVisa' });
    var tappeIn = sez === 'voli' ? (dati.tappe || []).map(function (t) { return Object.assign({}, t); }) : null;
    var tappeAttive = tappeIn;
    // tratta prima della tappa i: il volo principale o la tappa precedente
    function trattaPrima(f, i) {
      if (i > 0) return tappeAttive[i - 1];
      var o = {}; CAMPI_TRATTA.forEach(function (k) { o[k] = f.elements[k] ? f.elements[k].value.trim() : ''; }); return o;
    }
    function notaScalo(f, i) {
      var p = trattaPrima(f, i), t = tappeAttive[i], x = codiceAer(p.a), y = codiceAer(t.da);
      if (x && y && x !== y) return '⚠ La tratta prima arriva a ' + x + ', questa parte da ' + y;
      var g = p.dataArrivo || p.data; if (!g || !p.arrivo || !t.data || !t.ora) return '';
      var min = Math.round((new Date(t.data + 'T' + t.ora) - new Date(g + 'T' + p.arrivo)) / 60000);
      return min < 0 ? '⚠ Parte prima dell\'arrivo della tratta precedente' : 'Scalo' + (x ? ' a ' + x : '') + ': ' + Math.floor(min / 60) + 'h ' + (min % 60) + 'm';
    }
    function titoloTappa(i) { var t = tappeAttive[i], r = [codiceAer(t.da) || t.da, codiceAer(t.a) || t.a]; return 'Tappa ' + (i + 1) + (r[0] || r[1] ? ' · ' + (r[0] || '…') + ' → ' + (r[1] || '…') : ''); }
    function righeTappe(f) {
      var box = f.querySelector('#tappe-lista'); if (!box) return;
      var campo = function (t, k, et, tipo, ph) { return '<label class="campo">' + et + '<input type="' + tipo + '" data-k="' + k + '" value="' + ui.esc(t[k] || '') + '"' + (k === 'compagnia' ? ' list="lista-compagnie"' : '') + (ph ? ' placeholder="' + ph + '"' : '') + '></label>'; };
      box.innerHTML = tappeAttive.map(function (t, i) {
        return '<section class="tappa" data-tappa="' + i + '"><div class="tappa-capo"><b></b><button type="button" class="togli" aria-label="Togli tappa ' + (i + 1) + '">✕</button></div><p class="testo-muto tappa-scalo"></p>' +
          campo(t, 'da', 'Da', 'text', 'Città o codice') + campo(t, 'a', 'A', 'text', 'Città o codice') +
          '<div class="due">' + campo(t, 'data', 'Data partenza', 'date') + campo(t, 'ora', 'Ora partenza', 'time') + '</div>' +
          '<div class="due">' + campo(t, 'dataArrivo', 'Data arrivo', 'date') + campo(t, 'arrivo', 'Ora arrivo', 'time') + '</div>' +
          '<div class="due">' + campo(t, 'compagnia', 'Compagnia', 'text', 'Scegli o scrivi') + campo(t, 'numero', 'Numero volo', 'text', 'Es. LH291') + '</div>' +
          '<div class="due">' + campo(t, 'pnr', 'PNR', 'text') + campo(t, 'posto', 'Posti', 'text', 'Es. 23A') + '</div></section>';
      }).join('');
      box.querySelectorAll('.tappa').forEach(function (sez) {
        var i = +sez.dataset.tappa, el = {};
        sez.querySelectorAll('[data-k]').forEach(function (inp) {
          el[inp.dataset.k] = inp;
          inp.addEventListener('input', function () {
            tappeAttive[i][inp.dataset.k] = inp.value.trim();
            if (inp.dataset.k === 'compagnia') { completaSigla(inp, el.numero); tappeAttive[i].numero = el.numero.value.trim(); }
            scriviCapi(f);
          });
        });
        sez.querySelector('.togli').onclick = function () { if (!tappeAttive[i].a || window.confirm('Togliere la tappa ' + (i + 1) + '?')) { tappeAttive.splice(i, 1); righeTappe(f); } };
        orariVolo(el, {
          tappe: function () { return tappeAttive.slice(i + 1); },
          scrivi: function (c, dopo) { Object.assign(tappeAttive[i], c); tappeAttive = tappeAttive.slice(0, i + 1).concat(dopo); righeTappe(f); return f.querySelector('.tappa[data-tappa="' + i + '"] .orari-volo'); },
          stato: function () { return JSON.stringify(tappeAttive); },
          torna: function (st) { tappeAttive = JSON.parse(st); righeTappe(f); }
        });
      });
      scriviCapi(f);
    }
    function scriviCapi(f) {
      f.querySelectorAll('.tappa').forEach(function (sez) { var i = +sez.dataset.tappa, n = notaScalo(f, i), p = sez.querySelector('.tappa-scalo'); sez.querySelector('.tappa-capo b').textContent = titoloTappa(i); p.textContent = n; p.hidden = !n; p.classList.toggle('avviso', n.charAt(0) === '⚠'); });
    }
    function datiVolo(f) { var o = {}; CAMPI_TRATTA.concat('note').forEach(function (k) { o[k] = f.elements[k].value; }); o.tappe = JSON.parse(JSON.stringify(tappeAttive)); return o; }
    function mettiVolo(f, o) { CAMPI_TRATTA.concat('note').forEach(function (k) { f.elements[k].value = o[k] || ''; }); tappeAttive = JSON.parse(JSON.stringify(o.tappe || [])); righeTappe(f); }
    var opzHotel = {
      extraHtml: '<div class="campo posizione-campo"><span>Posizione sulla mappa</span><span class="aiuto" id="pos-stato">' + (dati.lat != null ? 'Posizione segnata' : 'Non ancora segnata') + '</span><div class="posizione-azioni"><button type="button" class="btn secondario piccolo" id="loc-hotel">📍 Localizza</button><button type="button" class="btn secondario piccolo" id="scegli-hotel">🗺️ Scegli sulla mappa</button></div>' +
        '<label class="campo">Coordinate o link Google Maps<span class="aiuto">Facoltativo: incolla coordinate o link, in alternativa a «Localizza».</span><input type="text" name="coordinate" placeholder="Es. 44.12, 11.23"></label>' +
        '<input type="hidden" name="lat" value="' + (dati.lat != null ? dati.lat : '') + '"><input type="hidden" name="lon" value="' + (dati.lon != null ? dati.lon : '') + '"></div>',
      dopo: function (f) {
        var stato = f.querySelector('#pos-stato');
        function scrivi(pos) { f.elements.lat.value = pos[0]; f.elements.lon.value = pos[1]; stato.textContent = 'Trovata: ' + pos[0].toFixed(4) + ', ' + pos[1].toFixed(4); }
        f.querySelector('#loc-hotel').onclick = function () {
          var nome = f.elements.nome.value.trim(), ind = f.elements.indirizzo.value.trim();
          if (!nome && !ind) { stato.textContent = 'Scrivi prima nome o indirizzo'; return; }
          stato.textContent = 'Cerco…';
          geocodifica([ind, nome].filter(Boolean).join(', ')).then(function (pos) { return pos || (nome && ind ? geocodifica(nome) : null); }).then(function (pos) {
            if (pos) scrivi(pos); else stato.textContent = 'Non trovato: prova a scrivere l\'indirizzo completo, oppure usa «Scegli sulla mappa»';
          });
        };
        f.querySelector('#scegli-hotel').onclick = function () {
          var o = {};
          def.campi.forEach(function (c) { var el = f.elements[c[0]]; if (el) o[c[0]] = el.value.trim(); });
          if (!o.nome) { f.elements.nome.focus(); return; }
          var vv = JSON.parse(JSON.stringify(Store.get(v.id)));
          if (!vv.hotel) vv.hotel = [];
          if (s) { var t = vv.hotel.filter(function (x) { return x.id === idSotto; })[0]; Object.keys(o).forEach(function (k) { t[k] = o[k]; }); o.id = t.id; }
          else { o.id = C.nuovoId(); o.allegati = []; vv.hotel.push(o); }
          Store.upsert(vv);
          sceltaHotel = { viaggio: v.id, hotel: o.id, nome: o.nome };
          ui.foglio.close(); disegnaMappa(v.id);
        };
      },
      leggiExtra: function (f) {
        var testo = f.elements.coordinate ? f.elements.coordinate.value.trim() : '';
        var c = testo ? cercaCoordinata(testo) : null;
        if (c) return { lat: c.lat, lon: c.lon };
        var la = parseFloat(f.elements.lat.value), lo = parseFloat(f.elements.lon.value);
        return { lat: isNaN(la) ? undefined : la, lon: isNaN(lo) ? undefined : lo };
      }
    };
    var opzVoli = sez === 'voli' ? {
      extraHtml: (s && (s.versioni || []).length ? '<details class="versioni"><summary>↩ Versioni precedenti</summary>' + s.versioni.map(function (x, i) { return '<button type="button" data-versione="' + i + '"><b>' + ui.esc([x.da, x.a].concat((x.tappe || []).map(function (t) { return t.a; })).filter(Boolean).join(' → ')) + '</b><small>' + ui.esc([x.numero].concat((x.tappe || []).map(function (t) { return t.numero; })).filter(Boolean).join(' + ') + ' · fino al ' + new Date(x.quando).toLocaleString('it-IT', { dateStyle: 'short', timeStyle: 'short' })) + '</small></button>'; }).join('') + '</details>' : '') + '<datalist id="lista-compagnie">' + COMPAGNIE.map(function (c) { return '<option value="' + c[0] + '">'; }).join('') + '</datalist><div class="campo tappe-campo"><span>Tappe successive</span><span class="aiuto">Per voli con scali o cambi: ogni tappa è un volo in più dello stesso viaggio.</span><div id="tappe-lista"></div><div class="tappe-azioni"><button type="button" class="btn secondario piccolo" id="aggiungi-tappa">+ Aggiungi tappa</button><button type="button" class="btn secondario piccolo" id="ar-volo" title="Crea il volo di ritorno con le tratte invertite">⇄ A/R</button></div></div>',
      dopo: function (f) {
        orariVolo(f.elements, {
          tappe: function () { return tappeAttive; },
          scrivi: function (c, dopo) { Object.keys(c).forEach(function (k) { f.elements[k].value = c[k]; }); tappeAttive = dopo; righeTappe(f); return null; },
          stato: function () { return JSON.stringify(datiVolo(f)); },
          torna: function (st) { mettiVolo(f, JSON.parse(st)); var z = f.querySelector('.orari-volo'); z.querySelector('p').textContent = ''; }
        });
        CAMPI_TRATTA.forEach(function (k) { f.elements[k].addEventListener('input', function () { scriviCapi(f); }); });
        f.querySelectorAll('[data-versione]').forEach(function (b) { b.onclick = function () { mettiVolo(f, s.versioni[+b.dataset.versione]); ui.toast('Versione ripresa: controlla e tocca Salva'); }; });
        f.elements.compagnia.addEventListener('input', function () { completaSigla(f.elements.compagnia, f.elements.numero); });
        f.querySelector('#aggiungi-tappa').onclick = function () { 
          // parte già da dove e quando arriva la tratta prima, con la stessa prenotazione
          var p = trattaPrima(f, tappeAttive.length);
          tappeAttive.push({ da: p.a || '', a: '', data: p.dataArrivo || p.data || '', ora: '', dataArrivo: p.dataArrivo || p.data || '', arrivo: '', compagnia: p.compagnia || '', numero: siglaDi(p.compagnia) || numeroPulito(p.numero).slice(0, 2), pnr: p.pnr || '', posto: '' });
          righeTappe(f);
          var n = f.querySelector('.tappa:last-child'); n.scrollIntoView({ block: 'start', behavior: 'smooth' }); n.querySelector('[data-k="a"]').focus({ preventScroll: true });
        };
        f.querySelector('#ar-volo').onclick = function () {
          // ritorno: tratte invertite in ordine inverso, orari e date da reimpostare
          var legs = [{ da: f.elements.da.value.trim(), a: f.elements.a.value.trim() }].concat(tappeAttive.map(function (t) { return { da: t.da || '', a: t.a || '' }; }));
          var ritorno = legs.slice().reverse().map(function (l) { return { da: l.a, a: l.da }; });
          var comp = f.elements.compagnia.value.trim();
          var vuota = function (r) { return { compagnia: comp, numero: '', da: r.da, a: r.a, data: '', ora: '', dataArrivo: '', arrivo: '', pnr: '', posto: '' }; };
          var pre = vuota(ritorno[0]); pre.note = ''; pre.tappe = ritorno.slice(1).map(vuota);
          ui.foglio.close();
          apriSotto(idViaggio, 'voli', null, pre);
          ui.toast('Volo di ritorno: scegli la data e tocca Cerca orari');
        };
        righeTappe(f);
      },
      leggiExtra: function () { return { tappe: tappeAttive.filter(function (t) { return t.da || t.a || t.numero; }) }; }
    } : sez === 'hotel' ? opzHotel : {};
    modulo((s ? 'Modifica ' : 'Nuovo ') + def.uno, def.campi, dati, Object.assign(opzVoli, {
      valida: function (o, f) { var obbl = def.campi.filter(function (c) { return c[3] === true; })[0]; if (obbl && !o[obbl[0]]) { f.elements[obbl[0]].focus(); return false; }
        if (sez === 'documenti') {
          var gia = documentoDoppio(v, Object.assign({ docRif: s ? s.docRif : dati.docRif }, o), idSotto);
          if (gia) { avvisaDoppio(gia); return false; }
        }
        return true; },
      salva: function (o) {
        if (!v[sez]) v[sez] = [];
        if (s) { var t = v[sez].filter(function (x) { return x.id === idSotto; })[0];
          if (sez === 'voli') { // tengo le ultime 3 versioni: una modifica sbagliata si recupera dal modulo
            var vecchio = {}; CAMPI_TRATTA.concat('note', 'tappe').forEach(function (k) { vecchio[k] = t[k] || (k === 'tappe' ? [] : ''); });
            var uguale = CAMPI_TRATTA.concat('note').every(function (k) { return String(vecchio[k]) === String(o[k] || ''); }) && JSON.stringify(vecchio.tappe) === JSON.stringify(o.tappe || []);
            if (!uguale) { vecchio.quando = Date.now(); t.versioni = [vecchio].concat(t.versioni || []).slice(0, 3); }
          }
          Object.keys(o).forEach(function (k) { t[k] = o[k]; }); }
        else { o.id = C.nuovoId(); o.allegati = []; if (dati.docRif) o.docRif = dati.docRif; v[sez].push(o); }
        if (sez === 'voli') v[sez].forEach(function (x) { if (x.da) x.da = x.da.toUpperCase().slice(0, 1) + x.da.slice(1); });
        Store.upsert(v); ui.toast(s ? 'Salvato' : def.uno.charAt(0).toUpperCase() + def.uno.slice(1) + ' aggiunto: puoi allegare i file');
      },
      elimina: s ? function () {
        (s.allegati || []).forEach(function (a) { Store.chiama('allegato_elimina', { id: a.id }).catch(function () {}); });
        v[sez] = v[sez].filter(function (x) { return x.id !== idSotto; }); Store.upsert(v); ui.toast('Eliminato');
      } : null,
      confermaElimina: 'Eliminare questo ' + def.uno + ' e i suoi allegati?',
      secondaConferma: (s && (s.allegati || []).length) ? 'Conferma di nuovo: i file allegati andranno nel cestino di Drive.' : null
    }));
  }

  // ---------- SVEGLIA PER IL VOLO (solo su questo telefono; suona in A&C come le sveglie del turnario) ----------
  var K_SV_VOLI = 'aec.sveglieVoli';
  function sveglieVoli() { try { return JSON.parse(localStorage.getItem(K_SV_VOLI) || '{}') || {}; } catch (e) { return {}; } }
  function salvaSveglieVoli(o) { try { localStorage.setItem(K_SV_VOLI, JSON.stringify(o)); } catch (e) { /* niente */ } }
  function msDi(data, ora) { var o = String(ora || '').split(':'); return new Date(+data.slice(0, 4), +data.slice(5, 7) - 1, +data.slice(8, 10), +o[0] || 0, +o[1] || 0).getTime(); }
  function hhmm(d) { return ('0' + d.getHours()).slice(-2) + ':' + ('0' + d.getMinutes()).slice(-2); }
  function nomeVolo(s) { return '✈ Volo ' + ([s.compagnia, s.numero].filter(Boolean).join(' ') || [s.da, s.a].filter(Boolean).join(' → ') || ''); }
  // eventi per il motore delle sveglie (solo futuri, e solo voli che esistono ancora)
  function eventiSveglieVoli() {
    var sv = sveglieVoli(), out = [], ora = Date.now(), pulito = false;
    Object.keys(sv).forEach(function (k) {
      var p = k.split('|'), it = Store.get(p[0]), vo = it && !it.eliminato ? (it.voli || []).filter(function (x) { return x.id === p[1]; })[0] : null;
      if (!vo || sv[k].t < ora - 86400000) { delete sv[k]; pulito = true; return; }
      if (sv[k].t > ora) out.push({ t: sv[k].t, nome: sv[k].nome || nomeVolo(vo) });
    });
    if (pulito) salvaSveglieVoli(sv);
    return out;
  }
  // ore cambiate dal widget: le riporto sulle sveglie dei voli; restituisce le chiavi usate
  function applicaCambiSveglie(cambi) {
    var sv = sveglieVoli(), usate = [];
    Object.keys(sv).forEach(function (k) {
      var o = String(sv[k].t);
      if (!(o in cambi)) return;
      if (cambi[o]) sv[k].t = cambi[o]; else delete sv[k];
      usate.push(o);
    });
    if (usate.length) salvaSveglieVoli(sv);
    return usate;
  }
  function bottoneSveglia(v, s) {
    var x = sveglieVoli()[v.id + '|' + s.id], esc = ui.esc;
    var testo = x && x.t > Date.now() ? '⏰ ' + C.dataBreve(C.iso(new Date(x.t))) + ' ' + hhmm(new Date(x.t)) : '⏰ Sveglia';
    return '<button type="button" class="sc-sveglia" data-sveglia-volo="' + esc(v.id + '|' + s.id) + '" aria-label="Sveglia per il volo ' + esc([s.compagnia, s.numero].filter(Boolean).join(' ')) + '">' + esc(testo) + '</button>';
  }
  function apriSvegliaVolo(chiave) {
    var p = chiave.split('|'), v = Store.get(p[0]), s = v ? (v.voli || []).filter(function (x) { return x.id === p[1]; })[0] : null, esc = ui.esc, fg = ui.foglio;
    if (!s) return;
    if (!(window.Native && Native.isApp)) { ui.toast('La sveglia funziona nell\'app Android'); return; }
    var sv = sveglieVoli(), x = sv[chiave];
    var partenza = s.data && s.ora ? msDi(s.data, s.ora) : null;
    var proposta = x ? new Date(x.t) : new Date(partenza ? partenza - 3 * 3600000 : msDi(s.data || v.data, '06:00'));
    fg.classList.remove('visore');
    fg.innerHTML = '<form method="dialog" id="form-sveglia-volo"><div class="maniglia"></div><h3 id="foglio-titolo">⏰ Sveglia per il volo</h3><div class="campi">' +
      '<p style="margin:0"><b>' + esc(nomeVolo(s).replace('✈ ', '')) + '</b>' + (s.data ? '<br>' + esc(C.etichettaGiorno(s.data) + (s.ora ? ' alle ' + s.ora : '')) + (s.da ? ' da ' + esc(s.da) : '') : '') + '</p>' +
      (partenza ? '<div class="sv-volo-rapide" role="group" aria-label="Prima della partenza">' + [2, 3, 4, 5].map(function (h) { return '<button type="button" class="btn secondario piccolo" data-prima="' + h + '">' + h + ' ore prima</button>'; }).join('') + '</div>' : '') +
      '<div class="due"><label class="campo">Giorno<input type="date" name="giorno" required value="' + C.iso(proposta) + '"></label><label class="campo">Ora<input type="time" name="ora" required value="' + hhmm(proposta) + '"></label></div>' +
      '<p class="testo-muto" style="margin:0">Suona in A&amp;C anche ad app chiusa, con il suono scelto in Modi → Sveglie, e si spegne o posticipa dalla schermata della sveglia. Vale solo per questo telefono.</p>' +
      '<div class="azioni"><button class="btn" type="submit">Imposta la sveglia</button><button class="btn secondario" type="button" data-annulla>Annulla</button>' +
      (x ? '<button class="btn pericolo" type="button" data-togli style="margin-left:auto">Togli</button>' : '') + '</div></div></form>';
    if (!fg.open) fg.showModal();
    var f = fg.querySelector('form');
    f.querySelectorAll('[data-prima]').forEach(function (b) { b.onclick = function () { var d = new Date(partenza - +b.dataset.prima * 3600000); f.giorno.value = C.iso(d); f.ora.value = hhmm(d); }; });
    f.querySelector('[data-annulla]').onclick = function () { fg.close(); };
    function fatto(msg) { fg.close(); ui.toast(msg); if (ui.programmaSveglie) ui.programmaSveglie(); if (location.hash.indexOf('#viaggio/') === 0) { var r = document.querySelector('[data-sveglia-volo="' + chiave.replace(/"/g, '') + '"]'); if (r) r.outerHTML = bottoneSveglia(v, s); } }
    var tg = f.querySelector('[data-togli]');
    if (tg) tg.onclick = function () { var o = sveglieVoli(); delete o[chiave]; salvaSveglieVoli(o); fatto('Sveglia del volo tolta'); };
    f.onsubmit = function (e) {
      e.preventDefault();
      var t = msDi(f.giorno.value, f.ora.value);
      if (t <= Date.now()) { ui.toast('Quell\'ora è già passata'); return; }
      var o = sveglieVoli(); o[chiave] = { t: t, nome: nomeVolo(s) + (s.ora ? ' alle ' + s.ora : '') }; salvaSveglieVoli(o);
      var d = new Date(t);
      fatto('Sveglia ' + C.etichettaGiorno(C.iso(d)).toLowerCase() + ' alle ' + hhmm(d));
    };
  }

  // ---------- CONCERTI ----------
  var CAMPI_CONCERTO = [['titolo', 'Cantante o band', 'text', true], ['data', 'Data', 'date', true], ['ora', 'Ora', 'time'], ['luogo', 'Luogo', 'text', 'Es. Autodromo di Imola'],
    ['importo', 'Prezzo totale €', 'number'], ['chi', 'Chi va', 'persone'], ['prenotazione', 'Numero di prenotazione', 'text'], ['colore', 'Colore etichetta', 'colore'], ['note', 'Note', 'textarea']];
  function apriConcerto(id) {
    var c = id ? JSON.parse(JSON.stringify(Store.get(id))) : { id: C.nuovoId(), tipo: 'concerto', titolo: '', data: C.oggi(), ora: '21:00', biglietti: [] };
    var nuovi = []; // allegati caricati in questa finestra (da cancellare se si annulla un concerto nuovo)
    function disegnaBiglietti(f) {
      var box = f.querySelector('#biglietti-concerto');
      box.innerHTML = '<span class="campo" style="display:block;margin-bottom:6px">Biglietti digitali</span>' + htmlAllegati(c.biglietti, c.id + '||', 'Allega biglietti');
    }
    modulo(id ? 'Modifica concerto' : 'Nuovo concerto', CAMPI_CONCERTO, c, {
      extraHtml: '<div id="biglietti-concerto"></div>',
      dopo: function (f) {
        disegnaBiglietti(f);
        f.addEventListener('change', function (e) {
          var t = e.target; if (!t.dataset || t.dataset.allega === undefined) return;
          var prima = (c.biglietti || []).length;
          allega(c, c.id + '||', t.files, false).then(function () { nuovi = nuovi.concat((c.biglietti || []).slice(prima).map(function (a) { return a.id; })); disegnaBiglietti(f); });
          t.value = '';
        });
        f.addEventListener('click', function (e) {
          var t = e.target.closest('[data-apri-allegato],[data-togli-allegato]'); if (!t) return;
          e.preventDefault(); e.stopPropagation();
          if (t.dataset.togliAllegato && window.confirm('Togliere questo biglietto? Il file va nel cestino di Drive.')) { var p = t.dataset.togliAllegato.split('|'); togli(c, c.id + '||', p[3], false); disegnaBiglietti(f); }
          else ui.toast('Salva il concerto, poi apri il biglietto dalla lista');
        });
      },
      annulla: function () { if (!id) nuovi.forEach(function (a) { Store.chiama('allegato_elimina', { id: a }).catch(function () {}); }); },
      valida: function (o, f) { if (!o.titolo) { f.titolo.focus(); return false; } return true; },
      salva: function (o) {
        Object.keys(o).forEach(function (k) { c[k] = o[k]; });
        c.importo = o.importo === '' ? '' : Math.round(parseFloat(String(o.importo).replace(',', '.')) * 100) / 100;
        Store.upsert(c); ui.toast(id ? 'Concerto aggiornato' : 'Concerto aggiunto');
      },
      elimina: id ? function () { Store.elimina(id); ui.toast('Concerto eliminato'); } : null,
      confermaElimina: 'Eliminare il concerto? (i biglietti restano su Drive)'
    });
  }
  // card di un concerto (usata in lista e in archivio)
  function cardConcerto(c) {
      var esc = ui.esc, oggi = C.oggi(), d = C.parse(c.data), n = (c.biglietti || []).length, q = quanto(c.data, c.data);
      return '<div class="card-concerto"><button type="button" class="cc-data" data-modifica-concerto="' + esc(c.id) + '"><b>' + d.getDate() + '</b><span>' + C.MESI[d.getMonth()].slice(0, 3) + '</span><small>' + d.getFullYear() + '</small></button>' +
        '<button type="button" class="cc-corpo" data-modifica-concerto="' + esc(c.id) + '"><span class="cc-artista">' + esc(c.titolo) + '</span>' +
        '<span class="cc-meta">' + esc([C.GIORNI_LUNGHI[d.getDay()], c.ora, c.luogo, c.prenotazione ? 'Prenotazione ' + c.prenotazione : ''].filter(Boolean).join(' · ')) + '</span>' +
        '<span class="cc-meta">' + (c.data >= oggi ? '<span class="cv-quando ' + q.classe + '">' + (c.data === oggi ? 'Stasera' : q.testo) + '</span>' : '') + (c.importo ? ' ' + C.euro(c.importo) : '') + (c.chi ? ' · ' + esc(c.chi) : '') + '</span></button>' +
        (c.luogo ? Native.linkNaviga({ q: c.luogo }, '🧭', 'cc-biglietti cc-naviga', 'Naviga a ' + c.luogo) : '') +
        (n ? '<button type="button" class="cc-biglietti" data-apri-allegato="' + esc(c.biglietti[0].id) + '" data-nome="' + esc(c.biglietti[0].nome) + '" data-mime="' + esc(c.biglietti[0].mime || '') + '">🎟<small>' + n + '</small></button>' : '') + '</div>' +
        (n > 1 ? '<div class="cc-altri">' + htmlAllegati(c.biglietti, c.id + '||', 'Allega').replace(/<label class="allega">[\s\S]*<\/label>/, '') + '</div>' : '');
  }
  function htmlConcerti() {
    var oggi = C.oggi(), tutti = concerti();
    var futuri = tutti.filter(function (c) { return c.data >= oggi; }).sort(function (a, b) { return (a.data + (a.ora || '')) < (b.data + (b.ora || '')) ? -1 : 1; });
    if (!tutti.length) return '<div class="vuoto">Nessun concerto. Aggiungine uno con data, cantante e biglietti digitali (PDF o foto): li apri qui anche senza rete.<br><button class="btn piccolo" type="button" data-nuovo-concerto>Nuovo concerto</button></div>';
    var h = futuri.length ? '<h2>In arrivo</h2>' + futuri.map(cardConcerto).join('') : '<p class="testo-muto">Nessun concerto in programma.</p>';
    return h + htmlLinkArchivio();
  }

  // ---------- eventi delle pagine ----------
  function click(e) {
    var t = e.target.closest('button, a'); if (!t) return false;
    var d = t.dataset;
    if (d.apriAllegato) { apriAllegato(d.apriAllegato, d.nome, d.mime); return true; }
    if (d.togliAllegato) {
      var p = d.togliAllegato.split('|'), item = Store.get(p[0]);
      if (item && window.confirm('Togliere l\'allegato? Il file va nel cestino di Drive.')) { item = JSON.parse(JSON.stringify(item)); togli(item, p[0] + '|' + p[1] + '|' + p[2], p[3], true); }
      return true;
    }
    if (d.svegliaVolo) { apriSvegliaVolo(d.svegliaVolo); return true; }
    if (d.nuovoViaggio !== undefined) { apriViaggio(null); return true; }
    if (d.modificaViaggio) { apriViaggio(d.modificaViaggio); return true; }
    if (d.nuovoSotto) { apriSotto(idCorrente(), d.nuovoSotto, null); return true; }
    if (d.togliDocumento) {
      // toglie il documento dal viaggio: le foto in «I miei dati» restano, gli allegati propri del viaggio vanno nel cestino di Drive
      var qd = d.togliDocumento.split('|'), vd = JSON.parse(JSON.stringify(Store.get(qd[0]))), itd = (vd.documenti || []).filter(function (x) { return x.id === qd[1]; })[0];
      if (!itd) return true;
      if (!window.confirm('Togliere questo documento dal viaggio? Le foto in «I miei dati» restano.')) return true;
      if ((itd.allegati || []).length && !window.confirm('Conferma di nuovo: gli allegati propri del viaggio andranno nel cestino di Drive.')) return true;
      (itd.allegati || []).forEach(function (a) { Store.chiama('allegato_elimina', { id: a.id }).catch(function () {}); });
      vd.documenti = vd.documenti.filter(function (x) { return x.id !== qd[1]; });
      Store.upsert(vd); ui.toast('Documento tolto dal viaggio');
      return true;
    }
    if (d.docPersAdd) {
      var selDoc = t.parentElement.querySelector('[data-doc-pers]'), pd = selDoc ? docPersonale(selDoc.value) : null;
      // il documento è già in «I miei dati»: lo aggiungo al viaggio senza chiedere altri dati
      if (pd) {
        var vDoc = JSON.parse(JSON.stringify(Store.get(d.docPersAdd)));
        if (!vDoc.documenti) vDoc.documenti = [];
        var gia = documentoDoppio(vDoc, { docRif: pd.id });
        if (gia) { avvisaDoppio(gia); return true; }
        vDoc.documenti.push({ id: C.nuovoId(), allegati: [], tipo: pd.tipo, persona: pd.persona, numero: pd.numero, rilascio: pd.rilascio, scadenza: pd.scadenza, rilasciatoDa: pd.rilasciatoDa, docRif: pd.id });
        Store.upsert(vDoc); ui.toast('Documento aggiunto al viaggio');
      } else ui.toast('Prima salva il documento in «I miei dati»');
      return true;
    }
    if (d.modificaSotto) { var q = d.modificaSotto.split('|'); apriSotto(idCorrente(), q[0], q[1]); return true; }
    if (d.filtroCat !== undefined) {
      var vf = Store.get(idCorrente()); filtroCat[vf.id] = d.filtroCat;
      if (mappaCorrente) mappaCorrente._toccata = false; // cambio filtro: reinquadro quello che resta
      ridisegnaPunti(vf); disegnaMappa(vf.id); return true;
    }
    if (d.cambiaCategorie) { apriCategorie(d.cambiaCategorie); return true; }
    if (d.versoMaps) { // il link apre Google Maps; qui ricordo che quel punto lo sta salvando nell'elenco
      var qm = d.versoMaps.split('|');
      setTimeout(function () {
        var vm = JSON.parse(JSON.stringify(Store.get(qm[0]))), pm = (vm.luoghi || []).filter(function (x) { return x.id === qm[1]; })[0];
        if (!pm) return; pm.versoMaps = true; Store.upsert(vm);
        ui.toast('In Google Maps tocca Salva e scegli «' + vm.elenchiMaps.map(function (x) { return x.nome; }).join('» o «') + '»');
      }, 300);
      return true;
    }
    if (d.aggiornaElenchi) { aggiornaElenchi(d.aggiornaElenchi, true); return true; }
    if (d.scollegaElenco) {
      var qe = d.scollegaElenco.split('|'), ve = JSON.parse(JSON.stringify(Store.get(qe[0])));
      if (!window.confirm('Non aggiornare più da questo elenco? I punti già importati restano nel viaggio.')) return true;
      ve.elenchiMaps = (ve.elenchiMaps || []).filter(function (x) { return x.codice !== qe[1]; });
      Store.upsert(ve); ui.toast('Elenco scollegato'); return true;
    }
    if (d.importaElenco) { apriElencoMaps(d.importaElenco); return true; }
    if (d.aggiungiPunti) { apriPunti(d.aggiungiPunti); return true; }
    if (d.altro) { var k = d.altro.split('|'), vaggio = idCorrente(); if (k[0] === 'luogo') { var lg = (Store.get(vaggio).luoghi || []).filter(function (x) { return x.id === k[1]; })[0]; if (lg) apriLuogo(vaggio, null, JSON.parse(JSON.stringify(lg))); } else apriSotto(vaggio, 'hotel', k[1]); return true; }
    if (d.nuovoConcerto !== undefined) { apriConcerto(null); return true; }
    if (d.modificaConcerto) { apriConcerto(d.modificaConcerto); return true; }
    return false;
  }
  function change(e) {
    var t = e.target; if (!t.dataset || t.dataset.allega === undefined || !t.files) return false;
    var ctx = t.dataset.allega, item = Store.get(ctx.split('|')[0]);
    if (item) { item = JSON.parse(JSON.stringify(item)); allega(item, ctx, t.files, true); }
    t.value = '';
    return true;
  }
  function idCorrente() { var m = location.hash.match(/^#viaggio\/(.+)$/); return m ? decodeURIComponent(m[1]) : ''; }

  // prossimi eventi per la schermata Oggi
  function prossimi() {
    var oggi = C.oggi(), out = [];
    var v = viaggi().filter(function (x) { return (x.fine || x.data) >= oggi; }).sort(function (a, b) { return a.data < b.data ? -1 : 1; })[0];
    if (v) out.push({ tipo: 'viaggio', item: v, quando: quanto(v.data, v.fine).testo, href: '#viaggio/' + encodeURIComponent(v.id) });
    var c = concerti().filter(function (x) { return x.data >= oggi; }).sort(function (a, b) { return a.data < b.data ? -1 : 1; })[0];
    if (c) out.push({ tipo: 'concerto', item: c, quando: c.data === oggi ? 'Stasera' : quanto(c.data, c.data).testo, href: '#concerti' });
    return out;
  }

  // mappa: aeroporti da voli e indirizzi degli hotel, geocodificati con Nominatim (cache locale)
  var GEO_KEY = 'aec-geo', COLORI_LUOGO = { voli: '#1E7F8C', hotel: '#A3307A' };
  function luoghiViaggio(v) {
    var out = [];
    (v.voli || []).forEach(function (s) {
      [['da', 'Partenza'], ['a', 'Arrivo']].forEach(function (c) {
        var t = (s[c[0]] || '').trim();
        if (t) out.push({ etichetta: c[1] + ' ' + t + (s.numero ? ' · ' + s.numero : ''), q: t + ' airport', col: COLORI_LUOGO.voli, tipo: 'voli' });
      });
    });
    (v.voli || []).forEach(function (s) {
      (s.tappe || []).forEach(function (t, i) {
        [['da', 'Partenza'], ['a', 'Arrivo']].forEach(function (c) {
          var x = (t[c[0]] || '').trim();
          if (x) out.push({ etichetta: c[1] + ' ' + x + ' · tappa ' + (i + 1) + (t.numero ? ' · ' + t.numero : ''), q: x + ' airport', col: COLORI_LUOGO.voli, tipo: 'voli' });
        });
      });
    });
    (v.hotel || []).forEach(function (h) {
      var q = [h.indirizzo || '', h.nome || ''].filter(Boolean).join(', ');
      var nomeHotel = h.nome ? h.nome : '', segnato = h.lat != null && h.lon != null ? [h.lat, h.lon] : null;
      if (q || segnato) out.push({ etichetta: 'Hotel ' + (h.nome || h.indirizzo), q: q, alt: h.indirizzo && nomeHotel ? nomeHotel : '', pos: segnato, col: COLORI_LUOGO.hotel, tipo: 'hotel', id: h.id });
    });
    return out;
  }
  function geoCache() { try { return JSON.parse(localStorage.getItem(GEO_KEY) || '{}'); } catch (e) { return {}; } }
  function geocodifica(q) {
    var c = geoCache();
    if (c[q]) return Promise.resolve(c[q]);
    return fetch('https://nominatim.openstreetmap.org/search?format=json&limit=1&q=' + encodeURIComponent(q), { headers: { 'Accept-Language': 'it' } })
      .then(function (r) { return r.json(); })
      .then(function (j) {
        if (!j || !j[0]) return null; // non trovato: non lo salvo, così riprovo più tardi
        var pos = [+j[0].lat, +j[0].lon], cc = geoCache();
        cc[q] = pos; try { localStorage.setItem(GEO_KEY, JSON.stringify(cc)); } catch (e) { /* cache piena */ }
        return pos;
      })
      .catch(function () { return null; }); // offline: non salvo nulla, riprova più tardi
  }
  // ---------- categorie dei punti: «emoji Nome» nel campo simbolo ----------
  var SIMBOLI_LUOGO = ['🍽️ Ristorante', '🍕 Pizzeria', '☕ Bar o caffè', '🍦 Gelateria o dolci', '🍷 Enoteca o pub', '🏛️ Museo', '🏰 Castello o monumento', '⛪ Chiesa o tempio', '🏞️ Panorama o natura', '🥾 Trekking', '🏖️ Spiaggia', '🎡 Divertimento', '♨️ Terme', '🎤 Concerto o evento', '🛍️ Negozio', '🛒 Supermercato', '🚆 Stazione', '✈️ Aeroporto', '⛴️ Porto', '🚗 Noleggio auto', '🅿️ Parcheggio', '⛽ Distributore', '🏥 Ospedale o farmacia', '🚒 Pompieri', '🏢 Uffici pubblici', '💳 Banca o cambio', '📍 Altro'];
  var CAT_HOTEL = '🏨 Hotel', CAT_AUTO = '✨ Automatica (dal nome)', CAT_ALTRO = '📍 Altro';
  // nomi usati prima: valgono come la categoria nuova
  var CAT_VECCHIE = { '🚒 Caserma dei pompieri': '🚒 Pompieri', '🍕 Pizzeria o bar': '🍕 Pizzeria', '⛪ Chiesa': '⛪ Chiesa o tempio' };
  function catDi(x) { var c = String(x && x.simbolo || '').trim(); return CAT_VECCHIE[c] || c || CAT_ALTRO; }
  function nomeCat(c) { return String(c).replace(/^\S+\s+/, '') || c; }
  // categorie pronte più quelle scritte a mano in qualunque viaggio (quindi anche dall'altro telefono)
  function categorie() {
    var l = SIMBOLI_LUOGO.slice(0, -1), visti = {};
    SIMBOLI_LUOGO.concat([CAT_HOTEL]).forEach(function (c) { visti[nomeCat(c).toLowerCase()] = true; });
    viaggi().forEach(function (v) { (v.luoghi || []).forEach(function (x) { var c = catDi(x), k = nomeCat(c).toLowerCase(); if (!visti[k]) { visti[k] = true; l.push(c); } }); });
    return l.concat([CAT_ALTRO]);
  }
  // categoria scritta a mano: se esiste già uso quella, se manca il simbolo metto 📍
  function catFinale(t) {
    t = String(t || '').replace(/\s+/g, ' ').trim(); if (!t || t === '__pers__') return CAT_ALTRO;
    if (t === CAT_AUTO) return t;
    var conSimbolo = /^(?:\p{Extended_Pictographic}|\p{Regional_Indicator})/u.test(t), nome = conSimbolo ? nomeCat(t) : t;
    var gia = categorie().concat([CAT_HOTEL]).filter(function (c) { return c === t || nomeCat(c).toLowerCase() === nome.toLowerCase(); })[0];
    if (gia) return gia;
    if (conSimbolo) return t;
    return '📍 ' + nome.charAt(0).toUpperCase() + nome.slice(1);
  }
  // categoria dal nome del posto (Google non la manda): parole comuni in più lingue, altrimenti «Altro»
  var INDIZI = [
    [/\b(pizz\w*)\b/, '🍕 Pizzeria'], [/\b(gelat\w*|ice cream|helader\w*|pasticc\w*|patisserie|bakery|boulangerie|dolci|dessert|donut\w*|forno)\b/, '🍦 Gelateria o dolci'],
    [/\b(enotec\w*|winery|wine|cantin\w*|pub|brewery|birr\w*|cocktail\w*|taproom|cervecer\w*)\b/, '🍷 Enoteca o pub'], [/\b(caffe\w*|cafe\w*|coffee|bar|tea ?house|tea room)\b/, '☕ Bar o caffè'],
    [/\b(ristorant\w*|restaurant\w*|trattori\w*|osteri\w*|agriturism\w*|piadin\w*|braceri\w*|tavern\w*|taberna|bistro\w*|brasserie|grill|burger\w*|sushi|ramen|izakaya|noodle\w*|kebab|tapas|steak\w*|food|kitchen|cucina|diner)\b/, '🍽️ Ristorante'],
    [/\b(muse\w*|galleri\w*|gallery|pinacotec\w*|exhibition)\b/, '🏛️ Museo'], [/\b(chies\w*|church|cattedral\w*|cathedral|duomo|basilic\w*|abbazi\w*|abbey|santuari\w*|shrine|temple|tempio|mosque|moschea|sinagoga|synagogue|monaster\w*|eglise|iglesia)\b/, '⛪ Chiesa o tempio'],
    [/\b(vigili del fuoco|vvf|pompier\w*|fire ?(station|department|dept|brigade|house)|firehouse|bomber(os|s)|bombeiros|sapeurs|feuerwehr\w*|feuerwache|brandweer\w*)\b|消防/, '🚒 Pompieri'],
    [/\b(municipio|comune di|palazzo comunale|city hall|town hall|rathaus|ayuntamiento|mairie|hotel de ville|prefettura|questura|anagrafe|ambasciata|embassy|consolato|consulate|tribunale|courthouse|agenzia delle entrate|inps|uffici\w* (postal\w*|pubblic\w*|comunal\w*)|poste italiane|post office|carabinieri|polizia|police)\b/, '🏢 Uffici pubblici'],
    [/\b(castell\w*|castle|rocca|fortezza|fort|torre|tower|monument\w*|palazzo|palace|nuragh\w*|rovine|ruins|arco|ponte|bridge)\b/, '🏰 Castello o monumento'],
    [/\b(spiaggi\w*|beach|playa|plage|lido|cala)\b/, '🏖️ Spiaggia'], [/\b(term\w{1}|spa|onsen|hammam|hot spring\w*)\b/, '♨️ Terme'], [/\b(sentiero|trail|trekking|hike|hiking|rifugio)\b/, '🥾 Trekking'],
    [/\b(aeroport\w*|airport)\b/, '✈️ Aeroporto'], [/\b(stazion\w*|station|bahnhof|metro|subway)\b/, '🚆 Stazione'], [/\b(porto turistico|ferry|traghett\w*|harbou?r)\b/, '⛴️ Porto'], [/\b(parchegg\w*|parking)\b/, '🅿️ Parcheggio'],
    [/\b(rent a car|car rental|autonolegg\w*|hertz|avis|europcar|sixt)\b/, '🚗 Noleggio auto'], [/\b(ospedal\w*|hospital|farmaci\w*|pharmacy|clinic\w*)\b/, '🏥 Ospedale o farmacia'],
    [/\b(supermerc\w*|supermarket|conad|coop|lidl|esselunga|eurospin|carrefour)\b/, '🛒 Supermercato'], [/\b(luna park|zoo|aquarium|acquario|theme park|disneyland|waterpark|acquapark)\b/, '🎡 Divertimento'],
    [/\b(parco|park|giardin\w*|garden\w*|belvedere|viewpoint|mirador|panoram\w*|lago|lake|cascat\w*|waterfall\w*|mont[ei]|mount|grott\w*|cave\w*|riserva|foresta|forest|capo|isola|island)\b/, '🏞️ Panorama o natura'],
    [/\b(shop\w*|store|negozi\w*|market|mercat\w*|outlet|mall|boutique)\b/, '🛍️ Negozio']
  ];
  function catDalNome(nome, nota) {
    var t = function (x) { return String(x || '').toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, ''); }, n = [t(nome), t(nota)];
    for (var j = 0; j < 2; j++) for (var i = 0; i < INDIZI.length; i++) if (n[j] && INDIZI[i][0].test(n[j])) return INDIZI[i][1];
    return CAT_ALTRO;
  }
  var EMOJI_FISSI = { voli: '✈️', hotel: '🏨' };
  var mappaCorrente = null;
  var OPZ_SCHEDA = { minWidth: 215, maxWidth: 240, autoPanPaddingTopLeft: [52, 8], autoPanPaddingBottomRight: [8, 8] }; // lontana dai tasti a sinistra
  function emojiDi(simbolo) { var e = String(simbolo || '📍').split(' ')[0]; return /^(?:\p{Extended_Pictographic}|\p{Regional_Indicator})/u.test(e) ? e : '📍'; }
  function icona(emoji, colore, piccola) {
    if (piccola) return L.divIcon({ className: 'pin-luogo piccolo', html: '<span style="--c:' + colore + '">' + emoji + '</span>', iconSize: [28, 28], iconAnchor: [14, 14] });
    return L.divIcon({ className: 'pin-luogo', html: '<span style="--c:' + colore + '">' + emoji + '</span>', iconSize: [38, 38], iconAnchor: [19, 19] });
  }
  // punti da coordinate, link di Google Maps o elenco (uno per riga)
  var OLC_ALFA = '23456789CFGHJMPQRVWX';
  // Open Location Code (Plus Code), codice completo
  function decodeOLC(code) {
    var c = String(code).toUpperCase().replace(/\+/g, '').replace(/0+$/, '');
    if (c.length < 8) return null;
    var lat = -90, lon = -180, latRes = 0.000125, lonRes = 0.000125, k, idx1, idx2;
    for (k = 0; k < Math.min(c.length, 10) && k < 10; k += 2) {
      idx1 = OLC_ALFA.indexOf(c[k]); idx2 = OLC_ALFA.indexOf(c[k + 1]);
      if (idx1 < 0 || idx2 < 0) return null;
      var res = 20 / Math.pow(20, k / 2);
      lat += idx1 * res; lon += idx2 * res;
    }
    for (var j = 10; j < c.length; j++) {
      var idx = OLC_ALFA.indexOf(c[j]);
      if (idx < 0) return null;
      latRes /= 5; lonRes /= 4;
      lat += Math.floor(idx / 4) * latRes; lon += (idx % 4) * lonRes;
    }
    return { lat: lat + latRes / 2, lon: lon + lonRes / 2 };
  }
  function gradiDecimali(deg, min, sec, emisfero) {
    var v = Math.abs(deg) + (min || 0) / 60 + (sec || 0) / 3600;
    if (deg < 0 || /[SW]/i.test(emisfero || '')) v = -v;
    return v;
  }
  // trova una coordinata nel testo: restituisce lat, lon e la posizione nel testo
  function cercaCoordinata(r) {
    var m = r.match(/!3d(-?\d{1,2}\.\d+)!4d(-?\d{1,3}\.\d+)/) || r.match(/@(-?\d{1,2}\.\d+),\s*(-?\d{1,3}\.\d+)/) || r.match(/[?&](?:q|ll|query|destination)=(-?\d{1,2}\.\d+),\s*(-?\d{1,3}\.\d+)/);
    if (m) return { lat: +m[1], lon: +m[2], idx: m.index };
    // Plus Code (OLC) completo
    var olc = r.toUpperCase().match(/([23456789CFGHJMPQRVWX]{8}\+[23456789CFGHJMPQRVWX]{0,7})/);
    if (olc) { var d = decodeOLC(olc[1]); if (d) return { lat: d.lat, lon: d.lon, idx: olc.index }; }
    // gradi, minuti e secondi (es. 44°07'24.3"N 11°14'05.2"E) o gradi e minuti decimali (44° 07.405' N)
    var dms = [], re = /(-?\d{1,3}(?:[.,]\d+)?)\s*[°º]\s*(?:(\d{1,2}(?:[.,]\d+)?)\s*['′’]?\s*)?(?:(\d{1,2}(?:[.,]\d+)?)\s*["″”]?\s*)?([NSEWO])?/gi, t;
    while ((t = re.exec(r)) !== null) {
      dms.push({ v: gradiDecimali(parseFloat(t[1].replace(',', '.')), parseFloat((t[2] || '0').replace(',', '.')), parseFloat((t[3] || '0').replace(',', '.')), t[4]), e: (t[4] || '').toUpperCase(), idx: t.index });
    }
    if (dms.length >= 2) return pairLatLon(dms[0], dms[1], dms[0].idx);
    // decimali, con o senza lettere N S E O (anche prima del numero)
    var dec = [], rd = /(?:(?<![A-Za-z])([NSEWO])\s*)?(-?\d{1,3}[.,]\d+)\s*°?(?:\s*([NSEWO])(?![A-Za-z]))?/gi;
    while ((t = rd.exec(r)) !== null) {
      var lett = (t[1] || t[3] || '').toUpperCase();
      dec.push({ v: parseFloat(t[2].replace(',', '.')), e: lett, idx: t.index });
    }
    if (dec.length >= 2) {
      var x = dec[0], y = dec[1];
      if (x.e === 'E' || x.e === 'W' || x.e === 'O' || y.e === 'N' || y.e === 'S') { var tmp = x; x = y; y = tmp; }
      return pairLatLon(x, y, x.idx);
    }
    return null;
  }
  function pairLatLon(a, b, idx) {
    var lat = a.v, lon = b.v;
    if (a.e === 'E' || a.e === 'W' || a.e === 'O' || b.e === 'N' || b.e === 'S') { lat = b.v; lon = a.v; }
    if (/[SW]/.test(a.e) && a.e === 'S') lat = -Math.abs(lat);
    if (b.e === 'W' || b.e === 'O') lon = -Math.abs(lon);
    if (Math.abs(lat) > 90 || Math.abs(lon) > 180 || isNaN(lat) || isNaN(lon)) return null;
    return { lat: lat, lon: lon, idx: idx };
  }
  function parsaPunti(testo) {
    var righe = String(testo || '').split(/\r?\n/).map(function (r) { return r.trim(); }).filter(Boolean), punti = [], scartate = 0;
    righe.forEach(function (r) {
      var c = cercaCoordinata(r);
      if (!c) { scartate++; return; }
      var nome = '', luogo = r.match(/\/place\/([^\/@?]+)/);
      if (luogo) { try { nome = decodeURIComponent(luogo[1].replace(/\+/g, ' ')); } catch (e) { nome = luogo[1]; } }
      if (!nome) nome = r.slice(0, c.idx).replace(/https?:\/\/\S*/g, '').replace(/[,;|\t:\s]+$/, '').replace(/^[\s,;|\t]+/, '').trim();
      punti.push({ nome: nome, lat: c.lat, lon: c.lon });
    });
    return { punti: punti, scartate: scartate };
  }
  function apriPunti(id) {
    modulo('Aggiungi punti', [['nome', 'Nome del punto', 'text', 'Es. Ristorante da Mario'], ['testo', 'Coordinate (decimali, gradi o Plus Code), link o elenco, uno per riga', 'textarea'], ['simbolo', 'Categoria', 'categoria']], { nome: '', testo: '', simbolo: CAT_ALTRO }, {
      valida: function (o) {
        var r = parsaPunti(o.testo);
        if (!r.punti.length) { ui.toast(ElencoMaps.trovaLink(o.testo) ? 'Se è il link di un elenco usa «⇩ Importa elenco Maps»; per un punto solo servono le coordinate' : r.scartate ? 'Non riconosco i punti: servono coordinate tipo 44.12, 11.23 o link Google Maps completi' : 'Scrivi almeno un punto'); return false; }
        return true;
      },
      salva: function (o) {
        var r = parsaPunti(o.testo), vv = JSON.parse(JSON.stringify(Store.get(id)));
        if (!vv.luoghi) vv.luoghi = [];
        // il nome scritto nel campo vale per i punti che non ne hanno uno (con più punti: nome 1, nome 2…)
        if (o.nome) r.punti.forEach(function (p, i) { if (!p.nome || r.punti.length === 1) p.nome = r.punti.length === 1 ? o.nome : (p.nome || o.nome + ' ' + (i + 1)); });
        var simbolo = catFinale(o.simbolo);
        var saltati = 0, messi = 0;
        r.punti.forEach(function (p) { if (!p.nome) p.nome = 'Punto'; if (luogoPresente(vv, p)) { saltati++; return; } messi++; vv.luoghi.push({ id: C.nuovoId(), nome: p.nome, lat: p.lat, lon: p.lon, simbolo: simbolo, note: '' }); });
        Store.upsert(vv); disegnaMappa(id);
        ui.toast((messi ? 'Aggiunti ' + messi : 'Nessun punto nuovo') + (saltati ? ' (' + saltati + ' già nel viaggio)' : '') + (r.scartate ? ' (' + r.scartate + ' non riconosciuti)' : ''));
      }
    });
  }
  // ---------- importa un elenco salvato di Google Maps ----------
  var MAX_VIAGGIO = 45000; // una cella del foglio tiene 50.000 caratteri
  function luogoPresente(v, p) { // stesso punto: a meno di 15 m, oppure stesso nome entro 150 m
    return (v.luoghi || []).some(function (x) {
      if (x.lat == null || x.lon == null) return false;
      var dy = (x.lat - p.lat) * 111320, dx = (x.lon - p.lon) * 111320 * Math.cos(p.lat * Math.PI / 180), m = Math.sqrt(dx * dx + dy * dy);
      var stesso = String(x.nome || '').trim().toLowerCase() === p.nome.trim().toLowerCase();
      return stesso ? m < 150 : (m < 15 && p.nome === 'Punto');
    });
  }
  function metri(a, b) { var dy = (a.lat - b.lat) * 111320, dx = (a.lon - b.lon) * 111320 * Math.cos(b.lat * Math.PI / 180); return Math.sqrt(dx * dx + dy * dy); }
  // punti del viaggio che si trovano anche nell'elenco: da app e da elenco diventano la stessa cosa.
  // Quelli mandati a Maps col tasto ➕ si riconoscono dalla posizione, perché Google può dargli un altro nome
  function riconosciPunti(v, punti, codice) {
    var n = 0, presi = {};
    (v.luoghi || []).forEach(function (x) {
      if (x.lat == null) return;
      var p = punti.filter(function (y) { return !presi[y.k] && String(x.nome).trim().toLowerCase() === y.nome.toLowerCase() && metri(x, y) < 150; })[0];
      if (!p && x.versoMaps && !x.elenco) p = punti.filter(function (y) { return !presi[y.k] && metri(x, y) < 60; }).sort(function (a, b) { return metri(x, a) - metri(x, b); })[0];
      if (!p) return;
      presi[p.k] = true;
      if (x.elenco !== codice) { x.elenco = codice; delete x.versoMaps; n++; }
    });
    return { cambiati: n, presi: presi };
  }
  function mettiPunti(v, punti, simbolo, codice) {
    if (!v.luoghi) v.luoghi = [];
    var n = 0;
    punti.forEach(function (p) { if (!luogoPresente(v, p)) { n++; v.luoghi.push({ id: C.nuovoId(), nome: p.nome, lat: p.lat, lon: p.lon, elenco: codice, simbolo: simbolo === CAT_AUTO ? catDalNome(p.nome, p.nota) : simbolo, note: [p.nota, p.indirizzo].filter(Boolean).join(' · ') }); } });
    return n;
  }
  // ultimo controllo di ogni elenco (solo su questo telefono)
  var K_ELENCHI = 'aec.elenchiMaps', OGNI_ELENCO = 10 * 60000, elenchiInCorso = {};
  function statiElenchi() { try { return JSON.parse(localStorage.getItem(K_ELENCHI) || '{}') || {}; } catch (e) { return {}; } }
  function statoElenco(id, codice, errore) { var s = statiElenchi(); s[id + '|' + codice] = { t: Date.now(), e: errore || '' }; try { localStorage.setItem(K_ELENCHI, JSON.stringify(s)); } catch (e) { /* niente */ } }
  function htmlElenchiMaps(v) {
    var esc = ui.esc, l = v.elenchiMaps || [], s = statiElenchi();
    if (!l.length) return '';
    return '<div class="elenchi-maps">' + l.map(function (x) {
      var st = s[v.id + '|' + x.codice], q = st ? new Date(st.t) : null;
      var quando = !st ? 'non ancora controllato' : (st.e ? 'non riuscito: ' + st.e : 'controllato ' + (q.toDateString() === new Date().toDateString() ? 'alle ' : 'il ' + q.toLocaleDateString('it-IT', { day: 'numeric', month: 'short' }) + ' alle ') + q.toLocaleTimeString('it-IT', { hour: '2-digit', minute: '2-digit' }));
      return '<div class="elenco-maps"><span><b>🔗 ' + esc(x.nome) + '</b><small>' + esc(quando) + '</small></span><button type="button" class="togli" data-scollega-elenco="' + esc(v.id + '|' + x.codice) + '" aria-label="Scollega ' + esc(x.nome) + '">✕</button></div>';
    }).join('') + (function () {
      var soli = (v.luoghi || []).filter(function (x) { return !x.elenco; }).length;
      return soli ? '<p class="testo-muto">' + (soli === 1 ? '1 punto è solo in A&amp;C' : soli + ' punti sono solo in A&amp;C') + ': tocca «➕ In Maps» sul punto e in Google Maps salvalo nell\'elenco.</p>' : '';
    })() + '<button type="button" class="btn secondario piccolo" data-aggiorna-elenchi="' + esc(v.id) + '">↻ Aggiorna' + (l.length > 1 ? ' elenchi' : ' elenco') + '</button></div>';
  }
  // rilegge gli elenchi collegati e aggiunge solo i posti mai visti; non toglie mai niente
  function aggiornaElenchi(id, aMano) {
    var v = Store.get(id);
    if (!v || v.eliminato || !(v.elenchiMaps || []).length || elenchiInCorso[id]) return Promise.resolve();
    if (!aMano && (navigator.onLine === false || (v.fine || v.data || '') < C.oggi())) return Promise.resolve();
    var s = statiElenchi(), da = v.elenchiMaps.filter(function (x) { var st = s[id + '|' + x.codice]; return aMano || !st || Date.now() - st.t > OGNI_ELENCO; });
    if (!da.length) return Promise.resolve();
    elenchiInCorso[id] = true;
    if (aMano) ui.toast('Leggo l\'elenco…');
    var esiti = [], errori = [];
    // prima prendo le novità dell'altro telefono, così non si aggiungono due volte gli stessi posti
    return Promise.resolve(Store.sync()).catch(function () {}).then(function () {
      return da.reduce(function (p, el) {
        return p.then(function () { return ElencoMaps.leggiCodice(el.codice); }).then(function (r) { esiti.push({ codice: el.codice, r: r }); })
          .catch(function (e) { errori.push(e.message); statoElenco(id, el.codice, e.message); });
      }, Promise.resolve());
    }).then(function () {
      // con un modulo aperto non tocco il viaggio: il salvataggio del modulo cancellerebbe i punti nuovi. Riprovo alla prossima apertura
      if (!aMano && ui.foglio.open) return;
      var att = Store.get(id); if (!att || att.eliminato) return;
      var vv = JSON.parse(JSON.stringify(att)), tot = 0, nomi = [], cambiato = false, pieno = false;
      esiti.forEach(function (x) {
        var el = (vv.elenchiMaps || []).filter(function (y) { return y.codice === x.codice; })[0]; if (!el) return;
        statoElenco(id, x.codice, '');
        var visti = {}; (el.visti || []).forEach(function (k) { visti[k] = true; });
        var ric = riconosciPunti(vv, x.r.punti, x.codice); if (ric.cambiati) cambiato = true;
        var nuovi = x.r.punti.filter(function (p) { return !visti[p.k]; });
        if (x.r.nome && x.r.nome !== el.nome) { el.nome = x.r.nome; cambiato = true; }
        if (!nuovi.length) return;
        var prova = JSON.parse(JSON.stringify(vv)), elp = prova.elenchiMaps.filter(function (y) { return y.codice === x.codice; })[0];
        var n = mettiPunti(prova, nuovi.filter(function (p) { return !ric.presi[p.k]; }), catDi(el), x.codice);
        elp.visti = (elp.visti || []).concat(nuovi.map(function (p) { return p.k; }));
        if (JSON.stringify(prova).length > MAX_VIAGGIO) { pieno = true; return; }
        vv = prova; cambiato = true; tot += n; if (n) nomi.push(el.nome);
      });
      if (cambiato) Store.upsert(vv);
      else if (esiti.length || errori.length) { var box = document.querySelector('.elenchi-maps'); if (box && idCorrente() === id) box.outerHTML = htmlElenchiMaps(vv); }
      if (pieno) ui.toast('Il viaggio è pieno: i posti nuovi dell\'elenco non ci stanno');
      else if (tot) ui.toast((tot === 1 ? 'Aggiunto 1 punto da ' : 'Aggiunti ' + tot + ' punti da ') + nomi.join(', '));
      else if (aMano) ui.toast(errori.length ? errori[0] : 'Nessun posto nuovo');
    }).then(function () { delete elenchiInCorso[id]; }, function (e) { delete elenchiInCorso[id]; console.warn('Elenchi Maps', e); });
  }
  function apriElencoMaps(id) {
    var inCorso = false;
    modulo('Importa elenco Maps', [['link', 'Link dell\'elenco', 'textarea']], { link: '' }, {
      extraHtml: '<p class="testo-muto" style="margin:0">In Google Maps: Salvati → apri l\'elenco → Condividi → Copia link. L\'elenco deve essere condiviso, non privato.</p>',
      valida: function (o, f) {
        if (inCorso) return false;
        var b = f.querySelector('[type=submit]');
        inCorso = true; b.disabled = true; b.textContent = 'Leggo…';
        ElencoMaps.leggi(o.link).then(function (r) {
          if (f.isConnected && ui.foglio.open) scegliPunti(id, r);
        }).catch(function (e) { if (f.isConnected) ui.toast(e.message); })
          .then(function () { inCorso = false; b.disabled = false; b.textContent = 'Leggi elenco'; });
        return false; // il foglio resta aperto fino alla risposta
      },
      salva: function () {},
      dopo: function (f) { f.querySelector('[type=submit]').textContent = 'Leggi elenco'; f.elements.link.focus(); }
    });
  }
  function scegliPunti(id, r) {
    var esc = ui.esc, v = Store.get(id), gia = r.punti.map(function (p) { return luogoPresente(v, p); });
    var nuovi = gia.filter(function (x) { return !x; }).length;
    var selezionati = function (f) { return Array.prototype.map.call(f.querySelectorAll('[name=punto]:checked'), function (c) { return r.punti[+c.value]; }); };
    var conPunti = function (punti, simbolo, segui) {
      var vv = JSON.parse(JSON.stringify(Store.get(id)));
      riconosciPunti(vv, r.punti, r.codice);
      mettiPunti(vv, punti, simbolo, r.codice);
      // tutti i punti letti contano come visti: quelli non scelti non tornano con l'aggiornamento automatico
      vv.elenchiMaps = (vv.elenchiMaps || []).filter(function (x) { return x.codice !== r.codice; });
      if (segui) vv.elenchiMaps.push({ codice: r.codice, nome: r.nome || 'Elenco Maps', simbolo: simbolo, visti: r.punti.map(function (p) { return p.k; }) });
      return vv;
    };
    var seguito = ((v.elenchiMaps || []).filter(function (x) { return x.codice === r.codice; })[0]);
    modulo(r.nome || 'Elenco Maps', [['simbolo', 'Categoria', 'categoria', [CAT_AUTO]]], { simbolo: seguito ? catDi(seguito) : CAT_AUTO }, {
      extraHtml: '<label class="segui-elenco"><input type="checkbox" name="segui" checked><span><b>Aggiorna da solo</b><small>Quando apri il viaggio aggiunge i posti nuovi dell\'elenco.</small></span></label><fieldset class="punti-elenco"><legend>' + r.punti.length + (r.punti.length === 1 ? ' punto' : ' punti') + (nuovi < r.punti.length ? ', ' + (r.punti.length - nuovi) + ' già nel viaggio' : '') + '</legend>' +
        (nuovi ? '<button type="button" class="btn secondario piccolo" data-tutti>Togli tutti</button>' : '') +
        r.punti.map(function (p, i) {
          return '<label><input type="checkbox" name="punto" value="' + i + '"' + (gia[i] ? ' disabled' : ' checked') + '><span><b>' + esc(p.nome) + '</b>' + (gia[i] ? ' <small>già nel viaggio</small>' : '') + (p.nota || p.indirizzo ? '<small>' + esc([p.nota, p.indirizzo].filter(Boolean).join(' · ')) + '</small>' : '') + '</span></label>';
        }).join('') + '</fieldset>' +
        (r.senza ? '<p class="testo-muto" style="margin:0">' + r.senza + ' senza posizione, non importabili.</p>' : '') +
        (r.troncato ? '<p class="testo-muto" style="margin:0">L\'elenco è molto lungo: qui ci sono solo i primi punti.</p>' : ''),
      dopo: function (f) {
        var b = f.querySelector('[type=submit]'), t = f.querySelector('[data-tutti]');
        var conta = function () { var n = selezionati(f).length; b.textContent = n ? 'Importa ' + n : 'Salva'; b.disabled = !n && !(f.elements.segui.checked && !nuovi); if (t) t.textContent = n ? 'Togli tutti' : 'Scegli tutti'; };
        f.addEventListener('change', conta);
        if (t) t.onclick = function () { var metti = !selezionati(f).length; f.querySelectorAll('[name=punto]:not(:disabled)').forEach(function (c) { c.checked = metti; }); conta(); };
        conta();
      },
      valida: function (o, f) {
        var s = selezionati(f);
        if (JSON.stringify(conPunti(s, CAT_AUTO, true)).length > MAX_VIAGGIO) { ui.toast('Troppi punti per un solo viaggio: togline qualcuno (di solito ci stanno circa 150)'); return false; }
        return true;
      },
      leggiExtra: function (f) { return { punti: selezionati(f), segui: f.elements.segui.checked }; },
      salva: function (o) {
        var prima = (Store.get(id).luoghi || []).length, vv = conPunti(o.punti, catFinale(o.simbolo), o.segui);
        statoElenco(id, r.codice, '');
        Store.upsert(vv); disegnaMappa(id);
        var n = vv.luoghi.length - prima; ui.toast(!n ? (o.segui ? 'Elenco collegato al viaggio' : 'Salvato') : n === 1 ? 'Importato 1 punto' : 'Importati ' + n + ' punti');
      }
    });
  }
  function apriLuogo(id, pos, luogo) {
    var v = JSON.parse(JSON.stringify(Store.get(id)));
    var dati = luogo || { nome: '', simbolo: CAT_ALTRO };
    modulo(luogo ? 'Modifica luogo' : 'Nuovo luogo', [['nome', 'Nome', 'text', true], ['simbolo', 'Categoria', 'categoria'], ['note', 'Note', 'textarea']], Object.assign({}, dati, { simbolo: catDi(dati) }), {
      valida: function (o, f) {
        if (!o.nome) { f.elements.nome.focus(); return false; }
        if (!luogo && luogoPresente(v, { nome: o.nome, lat: pos.lat, lon: pos.lng })) { ui.toast('C\'è già nel viaggio: ' + o.nome); return false; }
        return true;
      },
      salva: function (o) {
        o.simbolo = catFinale(o.simbolo);
        if (!v.luoghi) v.luoghi = [];
        if (luogo) { var t = v.luoghi.filter(function (x) { return x.id === luogo.id; })[0]; Object.keys(o).forEach(function (k) { t[k] = o[k]; }); }
        else { o.id = C.nuovoId(); o.lat = pos.lat; o.lon = pos.lng; v.luoghi.push(o); }
        Store.upsert(v); disegnaMappa(id);
      },
      elimina: luogo ? function () { v.luoghi = v.luoghi.filter(function (x) { return x.id !== luogo.id; }); Store.upsert(v); disegnaMappa(id); } : null,
      confermaElimina: 'Eliminare questo luogo?'
    });
  }
  var sceltaHotel = null; // hotel in attesa di un tocco sulla mappa
  var mioPunto = null;
  // comandi della mappa: la mia posizione e schermo intero
  function ridisegnaPunti(v) {
    var box = document.getElementById('punti-viaggio'); if (box) box.innerHTML = htmlPunti(v);
  }
  function aggiungiComandi(m, contenitore) {
    var Comandi = L.Control.extend({ options: { position: 'topleft' }, onAdd: function () {
      var barra = L.DomUtil.create('div', 'leaflet-bar leaflet-control mappa-comandi');
      var pos = L.DomUtil.create('a', '', barra); pos.href = '#'; pos.title = 'La mia posizione'; pos.setAttribute('aria-label', 'La mia posizione'); pos.textContent = '⌖';
      var sch = L.DomUtil.create('a', '', barra); sch.href = '#'; sch.title = 'Schermo intero'; sch.setAttribute('aria-label', 'Schermo intero'); sch.textContent = contenitore.parentElement.classList.contains('mappa-piena') ? '✕' : '⛶'; sch.className = 'mappa-intera';
      var tut = L.DomUtil.create('a', '', barra); tut.href = '#'; tut.title = 'Mostra tutti i punti'; tut.setAttribute('aria-label', 'Mostra tutti i punti'); tut.textContent = '◎';
      L.DomEvent.disableClickPropagation(barra);
      L.DomEvent.on(tut, 'click', function (e) { L.DomEvent.preventDefault(e); m._toccata = false; if (m._inquadra) m._inquadra(); });
      L.DomEvent.on(pos, 'click', function (e) { L.DomEvent.preventDefault(e); mioPosizione(m); });
      L.DomEvent.on(sch, 'click', function (e) {
        L.DomEvent.preventDefault(e);
        var sezione = contenitore.parentElement;
        sezione.classList.toggle('mappa-piena');
        sch.textContent = sezione.classList.contains('mappa-piena') ? '✕' : '⛶';
        setTimeout(function () { m.invalidateSize(); }, 50);
      });
      return barra;
    } });
    m.addControl(new Comandi());
  }
  function mioPosizione(m) {
    if (!navigator.geolocation) { ui.toast('Posizione non disponibile su questo dispositivo'); return; }
    navigator.geolocation.getCurrentPosition(function (pos) {
      var ll = [pos.coords.latitude, pos.coords.longitude];
      if (mioPunto) mioPunto.setLatLng(ll); else mioPunto = L.circleMarker(ll, { radius: 8, color: '#fff', weight: 3, fillColor: '#1E7F8C', fillOpacity: 1 }).addTo(m);
      m.setView(ll, 15);
    }, function () { ui.toast('Non riesco a leggere la posizione: controlla il permesso di localizzazione'); }, { enableHighAccuracy: true, timeout: 12000 });
  }
  function disegnaMappa(id) {
    var el = document.getElementById('mappa-viaggio'), nota = document.getElementById('mappa-nota');
    if (!el || !nota || !window.L) return;
    var v = Store.get(id), luoghi = v ? luoghiViaggio(v) : [], filtro = v ? filtroDi(v) : '', casaMia = (Store.settings().anagrafica || {}).casa || {};
    if (filtro) luoghi = filtro === CAT_HOTEL ? luoghi.filter(function (l) { return l.tipo === 'hotel'; }) : [];
    var mostrati = (v && v.luoghi || []).filter(function (x) { return !filtro || catDi(x) === filtro; });
    var firma = JSON.stringify([id, filtro, (v && v.elenchiMaps || []).length, luoghi, v && v.luoghi || [], casaMia.lat, casaMia.lon, sceltaHotel]);
    var prima = mappaCorrente, sezione = el.parentElement, ripresa = null;
    // la pagina si ridisegna a ogni sincronizzazione: se i luoghi sono gli stessi rimetto la mappa che c'era, con zoom e posizione
    if (prima && prima._firma === firma && !prima._interrotta) {
      var vecchia = prima.getContainer().parentElement;
      if (vecchia !== sezione) { sezione.replaceWith(vecchia); prima.invalidateSize({ pan: false }); }
      return;
    }
    if (prima) {
      if (prima._viaggio === id) ripresa = { centro: prima.getCenter(), zoom: prima.getZoom(), toccata: prima._toccata, satellite: prima._satellite, piena: prima.getContainer().parentElement.classList.contains('mappa-piena') };
      prima.remove(); mappaCorrente = null;
    }
    mioPunto = null;
    var m = L.map(el, { scrollWheelZoom: false }), meta = [], scali = [], mancanti = [];
    mappaCorrente = m; m._firma = firma; m._viaggio = id; m._toccata = !!(ripresa && ripresa.toccata);
    el.addEventListener('pointerdown', function () { m._toccata = true; }); // da qui in poi decide lui cosa guardare
    m._inquadra = inquadra;
    // inquadra la destinazione (punti e hotel); senza, gli aeroporti; senza, casa
    function inquadra() {
      if (m._toccata) return;
      var p = meta.length ? meta : scali.length ? scali : casaMia.lat != null && casaMia.lon != null ? [[casaMia.lat, casaMia.lon]] : [];
      if (p.length) m.fitBounds(p, { padding: [30, 30], maxZoom: meta.length ? 15 : 11, animate: false });
    }
    var mappaBase = L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© OpenStreetMap' });
    var mappaSat = L.tileLayer('https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}', { maxZoom: 19, attribution: 'Immagini © Esri' });
    L.control.layers({ 'Mappa': mappaBase, 'Satellite': mappaSat }, null, { position: 'topright' }).addTo(m);
    (ripresa && ripresa.satellite ? mappaSat : mappaBase).addTo(m);
    m._satellite = !!(ripresa && ripresa.satellite);
    m.on('baselayerchange', function (e) { m._satellite = e.layer === mappaSat; });
    if (ripresa && ripresa.piena) sezione.classList.add('mappa-piena');
    aggiungiComandi(m, el);
    if (ripresa && ripresa.toccata) m.setView(ripresa.centro, ripresa.zoom, { animate: false }); else m.setView([44.5, 11.3], 4);
    setTimeout(function () { if (mappaCorrente === m) { m.invalidateSize({ pan: false }); inquadra(); } }, 150);
    m.on('click', function (e) {
      if (sceltaHotel && sceltaHotel.viaggio === id) {
        var vv = JSON.parse(JSON.stringify(Store.get(id)));
        var h = (vv.hotel || []).filter(function (x) { return x.id === sceltaHotel.hotel; })[0];
        if (h) { h.lat = e.latlng.lat; h.lon = e.latlng.lng; Store.upsert(vv); ui.toast('Hotel segnato sulla mappa'); }
        sceltaHotel = null; disegnaMappa(id); return;
      }
      apriLuogo(id, e.latlng);
    });
    if (casaMia.lat != null && casaMia.lon != null) {
      var casaPos = [casaMia.lat, casaMia.lon];
      L.marker(casaPos, { icon: icona('🏠', '#1E7F8C'), zIndexOffset: 500 }).bindTooltip('Casa').bindPopup('<b>Casa</b><br>' + Native.linkNaviga({ lat: casaPos[0], lon: casaPos[1] }, '🧭 Naviga', 'naviga-popup')).addTo(m);
    }
    function scheda(x) {
      return '<b>' + esc(x.nome) + '</b><br><span class="popup-cat">' + esc(emojiDi(x.cat) + ' ' + nomeCat(x.cat)) + '</span>' + (x.sub ? '<br>' + esc(x.sub) : '') + '<div class="popup-tasti">' + tastiPunto(v, x) + '<button type="button" class="sc-chiama" data-altro="' + esc(x.tipo + '|' + x.id) + '">✎ Modifica</button></div>';
    }
    var schede = {}; if (v) puntiDi(v).forEach(function (x) { schede[x.tipo + '|' + x.id] = x; });
    var fitti = mostrati.length > 12; // tanti punti: segnaposto più piccoli, si coprono meno
    mostrati.forEach(function (x) {
      if (x.lat == null || x.lon == null) return;
      var pos = [x.lat, x.lon];
      L.marker(pos, { icon: icona(emojiDi(x.simbolo), '#59665D', fitti) }).bindPopup(scheda(schede['luogo|' + x.id]), OPZ_SCHEDA).addTo(m);
      meta.push(pos);
    });
    inquadra();
    function piazza(pos, l) {
      if (!el.isConnected || mappaCorrente !== m) { m._interrotta = true; return; }
      L.marker(pos, { icon: icona(EMOJI_FISSI[l.tipo] || '📍', l.col) }).bindPopup(l.id && schede['hotel|' + l.id] ? scheda(Object.assign({}, schede['hotel|' + l.id], { lat: pos[0], lon: pos[1] })) : '<b>' + esc(l.etichetta) + '</b><br>' + Native.linkNaviga({ lat: pos[0], lon: pos[1] }, '🧭 Naviga', 'naviga-popup'), OPZ_SCHEDA).addTo(m);
      (l.tipo === 'voli' ? scali : meta).push(pos);
      inquadra();
    }
    nota.textContent = luoghi.length ? 'Cerco i luoghi…' : '';
    luoghi.reduce(function (prima, l) {
      return prima.then(function () {
        if (l.pos) { piazza(l.pos, l); return; }
        var daRete = !(l.q in geoCache());
        return new Promise(function (ok) { setTimeout(ok, daRete ? 1100 : 0); }).then(function () { return geocodifica(l.q); }).then(function (pos) {
          if (!pos && l.alt) return new Promise(function (ok) { setTimeout(ok, 1100); }).then(function () { return geocodifica(l.alt); });
          return pos;
        }).then(function (pos) {
          if (!el.isConnected || mappaCorrente !== m) { m._interrotta = true; return; }
          if (!pos) { mancanti.push(l.etichetta); return; }
          piazza(pos, l);
        });
      });
    }, Promise.resolve()).then(function () {
      if (!el.isConnected || mappaCorrente !== m) { m._interrotta = true; return; }
      if (sceltaHotel && sceltaHotel.viaggio === id) {
        nota.innerHTML = 'Tocca la mappa per segnare l\'hotel «' + esc(sceltaHotel.nome) + '». <button type="button" class="btn secondario piccolo" id="annulla-scelta">Annulla</button>';
        nota.querySelector('#annulla-scelta').onclick = function () { sceltaHotel = null; disegnaMappa(id); };
        return;
      }
      nota.textContent = mancanti.length ? 'Non trovati: ' + mancanti.join(', ') + '. Aggiungi l\'indirizzo completo nella scheda, oppure usa «Scegli sulla mappa».' : 'Tocca la mappa per aggiungere un luogo.';
    });
  }
  function esc(t) { return String(t == null ? '' : t).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  return {
    init: function (u) {
      ui = u;
      // gruppi aperti o chiusi: restano così anche quando la pagina si ridisegna
      document.addEventListener('toggle', function (e) {
        var g = e.target && e.target.dataset && e.target.dataset.gruppo, id = idCorrente(); if (!g || !id || filtroCat[id] || !e.target.isConnected) return;
        (gruppiAperti[id] = gruppiAperti[id] || {})[g] = e.target.open;
      }, true);
      // ⤴ accanto a ogni allegato: condivide il file vero (scaricato se serve)
      document.addEventListener('click', function (e) {
        var b = e.target.closest && e.target.closest('[data-condividi-allegato],[data-condividi-lista]');
        if (!b) return;
        e.preventDefault(); e.stopPropagation();
        if (b.dataset.condividiLista) { var l = []; try { l = JSON.parse(b.dataset.condividiLista); } catch (x) { l = []; } condividiAllegati(l); return; }
        condividiAllegato(b.dataset.condividiAllegato, b.dataset.nome, b.dataset.mime);
      }, true);
    },
    disegnaMappa: disegnaMappa, aggiornaElenchi: aggiornaElenchi,
    htmlElenco: htmlElenco, htmlDettaglio: htmlDettaglio, htmlConcerti: htmlConcerti, htmlArchivio: htmlArchivio,
    bottoneCondividi: bottoneCondividi, apriViaggio: apriViaggio, apriConcerto: apriConcerto, apriAllegato: apriAllegato,
    click: click, change: change, prossimi: prossimi, intervallo: intervallo, eventiSveglieVoli: eventiSveglieVoli, applicaCambiSveglie: applicaCambiSveglie,
    allega: allega, togli: togli, htmlAllegati: htmlAllegati, anteprime: anteprime,
    blobAllegato: blobAllegato, docPersonale: docPersonale, fotoPersonali: fotoPersonali,
    docsPerPersona: docsPerPersona, opzioniDocumenti: opzioniDocumenti, geocodifica: geocodifica,
    cercaCoordinata: function (t) { try { var c = cercaCoordinata(String(t || '')); return c && isFinite(c.lat) && isFinite(c.lon) && Math.abs(c.lat) <= 90 && Math.abs(c.lon) <= 180 ? c : null; } catch (e) { return null; } }
  };
})();
