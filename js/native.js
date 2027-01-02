/* Ponte verso l'app Android (Capacitor): notifiche programmate e dati del widget.
   Nel browser non fa nulla di invasivo: al massimo mostra un avviso quando il sito è aperto. */
var Native = (function () {
  'use strict';
  var cap = window.Capacitor;
  var isApp = !!(cap && cap.isNativePlatform && cap.isNativePlatform());
  var LN = null, Prefs = null, Widget = null, AudioPl = null;
  if (isApp) {
    LN = cap.registerPlugin('LocalNotifications');
    Prefs = cap.registerPlugin('Preferences');
    Widget = cap.registerPlugin('CasaWidget');
    AudioPl = cap.registerPlugin('AudioModi');
  }
  var ultimaFirma = '';
  var esatte = true; // sveglie esatte consentite? (Android 12+ può negarle)
  if (isApp) {
    LN.checkExactNotificationSetting().then(function (r) { esatte = r.exact_alarm === 'granted'; }).catch(function () {});
    // tasto indietro: chiude il foglio aperto, poi torna alla sezione precedente, poi esce
    var AppPl = cap.registerPlugin('App');
    AppPl.addListener('backButton', function (ev) {
      var d = document.querySelector('dialog[open]');
      if (d) { d.close(); return; }
      var piena = document.querySelector('.mappa-piena .mappa-intera'); if (piena) { piena.click(); return; }
      if (location.hash && location.hash !== '#oggi') { location.hash = 'oggi'; return; }
      AppPl.exitApp();
    });
  }

  function dataDa(q) { // "YYYY-MM-DDTHH:MM" → Date locale
    return new Date(+q.slice(0, 4), +q.slice(5, 7) - 1, +q.slice(8, 10), +q.slice(11, 13), +q.slice(14, 16), 0);
  }

  function permesso() {
    if (!isApp) {
      if (!('Notification' in window)) return Promise.resolve('non supportate');
      if (Notification.permission === 'granted') return Promise.resolve('granted');
      return Notification.requestPermission();
    }
    return LN.checkPermissions().then(function (p) {
      if (p.display === 'granted') return 'granted';
      return LN.requestPermissions().then(function (r) { return r.display; });
    });
  }

  // Riprogramma le notifiche dei prossimi 21 giorni (massimo 60)
  function programma(items, cfgRifiuti) {
    if (!isApp) return Promise.resolve(0);
    var adesso = new Date();
    var da = Casa.oggi(), a = Casa.addGiorni(da, 21);
    var lista = Casa.promemoria(items, cfgRifiuti, da, a).filter(function (p) { return dataDa(p.quando) > adesso; }).slice(0, 60);
    var firma = JSON.stringify(lista);
    if (firma === ultimaFirma) return Promise.resolve(lista.length);
    ultimaFirma = firma;
    return LN.getPending().then(function (pend) {
      var vecchie = (pend.notifications || []).map(function (n) { return { id: n.id }; });
      return vecchie.length ? LN.cancel({ notifications: vecchie }) : null;
    }).then(function () {
      if (!lista.length) return 0;
      return LN.schedule({
        notifications: lista.map(function (p) {
          return {
            id: Casa.hashInt(p.chiave), title: p.titolo, body: p.testo,
            schedule: { at: dataDa(p.quando), allowWhileIdle: true },
            isExactNotification: esatte,
            smallIcon: /^v/.test(p.chiave) ? 'ic_stat_volo' : 'ic_stat_casa', channelId: 'casa-promemoria' // aereo per voli e partenze
          };
        })
      }).then(function () { return lista.length; });
    }).catch(function (e) { console.warn('Notifiche non programmate', e); return 0; });
  }

  // notifica subito (es. prezzo di un volo sceso): { chiave, titolo, testo, icona }
  function notificaSubito(n) {
    if (!isApp) {
      if ('Notification' in window && Notification.permission === 'granted') { try { new Notification(n.titolo, { body: n.testo, icon: 'icons/icon-192.png' }); } catch (e) { /* niente */ } }
      return Promise.resolve();
    }
    return LN.schedule({ notifications: [{ id: Casa.hashInt(n.chiave || n.titolo), title: n.titolo, body: n.testo || '', smallIcon: n.icona || 'ic_stat_casa', channelId: 'casa-promemoria' }] })
      .catch(function (e) { console.warn('Notifica non mostrata', e); });
  }

  function creaCanale() {
    if (!isApp) return Promise.resolve();
    return LN.createChannel({ id: 'casa-promemoria', name: 'Promemoria casa', description: 'Rifiuti, pagamenti e appuntamenti', importance: 4, visibility: 1, vibration: true }).catch(function () {});
  }

  // Dati per il widget: righe dei prossimi 10 giorni, il widget sceglie da oggi in poi
  function aggiornaWidget(items, cfgRifiuti) {
    if (!isApp) return Promise.resolve();
    var da = Casa.oggi(), a = Casa.addGiorni(da, 10), righe = [];
    Casa.agenda(items, cfgRifiuti, da, a).forEach(function (x) {
      if (x.tipo === 'rifiuti') {
        righe.push({ data: Casa.addGiorni(x.data, -1), testo: 'Fuori ' + Casa.nomiFrazioni(x.frazioni), colore: Casa.FRAZIONI[x.frazioni[0]].colore, rifiuti: true });
      } else if (!x.fatto) {
        var testo = (x.ora ? x.ora + ' ' : '') + x.item.titolo + (x.item.importo && x.tipo !== 'concerto' ? ' ' + Casa.euro(x.item.importo) : '');
        if (x.tipo === 'volo') testo = (x.ora ? x.ora + ' ' : '') + '✈ Volo ' + [x.volo.numero, [x.volo.da, x.volo.a].filter(Boolean).join('→')].filter(Boolean).join(' ');
        else if (x.tipo === 'hotel') testo = 'Check-in ' + (x.hotel.nome || '');
        else if (x.tipo === 'viaggio') testo = (x.ruolo === 'rientro' ? 'Rientro ' : 'Partenza ') + x.item.titolo;
        else if (x.tipo === 'concerto') testo = (x.ora ? x.ora + ' ' : '') + '🎤 ' + x.item.titolo;
        var col = { pagamento: '#7A1F3D', appuntamento: '#1F4E5F', viaggio: '#1E7F8C', volo: '#1E7F8C', hotel: '#1E7F8C', concerto: '#A3307A' }[x.tipo] || '#B8901A';
        righe.push({ data: x.data, testo: testo, colore: col });
      }
    });
    var tcfg = (Store.settings() || {}).turni;
    for (var g = da; g <= a; g = Casa.addGiorni(g, 1)) {
      var tt = Casa.turnoDel(tcfg, g);
      if (tt && (Casa.STATI_TURNO[tt.stato].lavoro || tt.stato === 'salto' || Casa.STATI_TURNO[tt.stato].assenza)) righe.push({ data: g, testo: Casa.testoTurno(tt) + (tt.nota ? ' · ' + tt.nota : ''), colore: Casa.STATI_TURNO[tt.stato].colore, turno: true });
    }
    righe = righe.filter(function (r) { return r.data >= da; }).sort(function (p, q) { return p.data < q.data ? -1 : p.data > q.data ? 1 : (p.turno ? -1 : q.turno ? 1 : (q.rifiuti ? 1 : -1)); });
    // in servizio (tutti i turni) per i prossimi 35 giorni: il widget mostra quello di oggi
    var servizio = {};
    if (tcfg && tcfg.attivo) for (var gs = da; gs <= Casa.addGiorni(da, 35); gs = Casa.addGiorni(gs, 1)) servizio[gs] = Casa.servizioDel(gs);
    var eventiGiorni = {};
    righe.forEach(function (r) { if (!r.rifiuti && !r.turno) eventiGiorni[r.data] = (eventiGiorni[r.data] || 0) + 1; });
    var json = JSON.stringify({ aggiornato: Date.now(), righe: righe.slice(0, 12), servizio: servizio, mioTurno: (tcfg && tcfg.attivo && tcfg.turno) || '' });
    // widget solo rifiuti: giorni di ritiro delle prossime 3 settimane
    var giorni = (cfgRifiuti && cfgRifiuti.attivo !== false) ? Casa.calendarioRifiuti(cfgRifiuti, da, Casa.addGiorni(da, 21)).map(function (x) {
      return { data: x.data, nota: x.nota || '', frazioni: x.frazioni.map(function (f) { var fr = Casa.FRAZIONI[f] || { nome: f, colore: '#6B6F73' }; return { n: fr.nome.split(' ')[0], c: fr.colore }; }) };
    }) : [];
    return Prefs.set({ key: 'widget', value: json })
      .then(function () { return Prefs.set({ key: 'widgetRifiuti', value: JSON.stringify({ aggiornato: Date.now(), giorni: giorni, eventi: eventiGiorni }) }); })
      .then(function () { return Widget.aggiorna().catch(function () {}); }).catch(function () {});
  }

  // Nel browser: avviso una volta al giorno se stasera c'è da esporre qualcosa
  function avvisoBrowser(items, cfgRifiuti) {
    if (isApp || !('Notification' in window) || Notification.permission !== 'granted') return;
    var chiave = 'casa.avviso.' + Casa.oggi();
    try { if (localStorage.getItem(chiave)) return; } catch (e) { return; }
    var dom = Casa.ritiri(cfgRifiuti, Casa.addGiorni(Casa.oggi(), 1));
    if (!dom.frazioni.length || new Date().getHours() < 17) return;
    try { new Notification('A&C · Stasera fuori: ' + Casa.nomiFrazioni(dom.frazioni), { body: 'Ritiro domani mattina', icon: 'icons/icon-192.png' }); localStorage.setItem(chiave, '1'); } catch (e) { /* alcuni browser richiedono il service worker */ }
  }

  // Widget "A&C Foto": 12 foto a caso, rinnovate una volta al giorno (o dopo un caricamento)
  var fotoInCorso = false;
  function aggiornaFoto(forza) {
    if (!isApp || fotoInCorso || !window.Album || !Album.numero() || !Store.configurato()) return Promise.resolve();
    var chiave = 'aec.widgetFoto', oggi = Casa.oggi();
    try { if (!forza && localStorage.getItem(chiave) === oggi) return Promise.resolve(); } catch (e) { /* niente */ }
    fotoInCorso = true;
    return Album.perWidget(12).then(function (lista) {
      if (!lista.length) return null;
      return lista.reduce(function (p, x) { return p.then(function () { return Widget.salvaFoto(x); }); }, Promise.resolve())
        .then(function () { return Widget.impostaFoto({ nomi: lista.map(function (x) { return x.nome; }) }); })
        .then(function () { try { localStorage.setItem(chiave, oggi); } catch (e) { /* niente */ } });
    }).catch(function (e) { console.warn('Widget foto non aggiornato', e); }).then(function () { fotoInCorso = false; });
  }

  function aggiorna(items, cfgRifiuti) {
    return Promise.all([programma(items, cfgRifiuti), aggiornaWidget(items, cfgRifiuti)]).then(function (r) { avvisoBrowser(items, cfgRifiuti); return r[0]; });
  }

  // Modi audio, rotazione schermo, VPN FortiClient e DNS privato (solo app)
  var soloApp = function () { return Promise.reject({ code: 'SOLO_APP', message: 'Disponibile solo nell\'app Android' }); };
  var audio = {
    stato: function () { return AudioPl ? AudioPl.stato() : soloApp(); },
    applica: function (m) { return AudioPl ? AudioPl.applica(m) : soloApp(); },
    rotazione: function (r) { return AudioPl ? AudioPl.rotazione({ rotazione: r }) : soloApp(); },
    apriPermesso: function (quale) { return AudioPl ? AudioPl.apriPermesso({ quale: quale }) : soloApp(); },
    segna: function (id) { return AudioPl ? AudioPl.segna({ id: id || '' }) : soloApp(); },
    dns: function (modo, host) { return AudioPl ? AudioPl.dns({ modo: modo, host: host || '' }) : soloApp(); },
    apriFortiClient: function () { return AudioPl ? AudioPl.apriFortiClient() : soloApp(); },
    // sveglie nell'app Orologio del telefono: { ora, minuti, giorni: [1=lun…7=dom], nome, vibra }
    sveglia: function (sv) { return AudioPl ? AudioPl.sveglia(sv) : soloApp(); },
    togliSveglia: function (sv) { return AudioPl ? AudioPl.togliSveglia({ ora: sv.ora, minuti: sv.minuti }) : soloApp(); },
    elencoSveglie: function () { return AudioPl ? AudioPl.elencoSveglie() : soloApp(); },
    // modo automatico durante i turni VVF: { attivo, inTurno, dopo, modi, intervalli: [[inizioMs, fineMs]] }
    turnoAuto: function (conf) { return AudioPl ? AudioPl.turnoAuto(conf) : soloApp(); },
    // sveglie che seguono il turnario: { attive, eventi: [ { t: ms, nome } ] }
    sveglieTurno: function (conf) { return AudioPl ? AudioPl.sveglieTurno(conf) : soloApp(); },
    // ore cambiate dal widget solo per una volta { "ms originale": ms nuovo (0 = non suona) } e sveglie create da lì
    cambiSveglie: function () {
      if (!Prefs) return Promise.resolve({ cambi: {}, extra: [] });
      return Promise.all([Prefs.get({ key: 'svegliaCambi' }), Prefs.get({ key: 'sveglieWidget' })])
        .then(function (r) { return { cambi: JSON.parse(r[0].value || '{}'), extra: JSON.parse(r[1].value || '[]') }; })
        .catch(function () { return { cambi: {}, extra: [] }; });
    },
    // titoli delle sveglie create da A&C nell'Orologio: il widget li mostra (Android non li fa leggere)
    salvaNomiSveglie: function (l) {
      if (!Prefs) return Promise.resolve();
      return Prefs.set({ key: 'sveglieNomi', value: JSON.stringify(l || []) }).then(function () { return AudioPl && AudioPl.aggiornaWidget ? AudioPl.aggiornaWidget() : null; }).catch(function () {});
    },
    salvaCambiSveglie: function (cambi) { return Prefs ? Prefs.set({ key: 'svegliaCambi', value: JSON.stringify(cambi) }) : Promise.resolve(); },
    // indirizzo e chiave dello script per il widget (comandi da fuori casa)
    salvaScript: function (o) { return Prefs ? Prefs.set({ key: 'scriptCasa', value: JSON.stringify(o || {}) }).catch(function () {}) : Promise.resolve(); },
    // luminosità dello schermo al massimo mentre si mostra un codice a barre
    luminosita: function (max) { return AudioPl && AudioPl.luminosita ? AudioPl.luminosita({ max: !!max }).catch(function () {}) : Promise.resolve(); },
    salvaTermo: function (t) {
      if (!Prefs || !t) return Promise.resolve();
      return Prefs.set({ key: 'termo', value: JSON.stringify(t) }).then(function () { return AudioPl && AudioPl.aggiornaWidget ? AudioPl.aggiornaWidget() : null; }).catch(function () {});
    },
    salvaRisc: function (o) {
      if (!Prefs) return Promise.resolve();
      return Promise.all([Prefs.set({ key: 'caldaiaIp', value: o.ip }), Prefs.set({ key: 'caldaiaAccesa', value: String(o.accesa) }), Prefs.set({ key: 'caldaiaFine', value: String(o.fine) })])
        .then(function () { return AudioPl && AudioPl.aggiornaWidget ? AudioPl.aggiornaWidget() : null; }).catch(function () {});
    },
    salvaSpotifyWeb: function (o) { return Prefs ? Prefs.set({ key: 'spotifyWeb', value: JSON.stringify(o || {}) }) : Promise.resolve(); },
    spotifyStato: function () { return AudioPl && AudioPl.spotifyStato ? AudioPl.spotifyStato().catch(function () { return { collegato: false }; }) : Promise.resolve({ collegato: false }); },
    spotifyCollega: function (id) { return AudioPl.spotifyCollega({ clientId: id }); },
    spotifyProva: function (uri) { return AudioPl.spotifyProva({ uri: uri }); },
    spotifyScollega: function () { return AudioPl.spotifyScollega(); },
    provaLuce: function (luce) { return AudioPl ? AudioPl.provaLuce({ luce: luce }) : soloApp(); },
    provaSveglia: function (suono) { return AudioPl ? AudioPl.provaSveglia({ nome: 'Prova', suono: suono || null }) : soloApp(); },
    fermaSveglia: function () { return AudioPl ? AudioPl.fermaSveglia() : soloApp(); },
    // brano dal telefono per la sveglia: { uri, nome }
    scegliBrano: function () { return AudioPl ? AudioPl.scegliBrano() : soloApp(); },
    permessoSchermoSveglia: function () { return AudioPl ? AudioPl.permessoSchermoSveglia() : soloApp(); },
    // prefisso automatico sulle chiamate (solo Andrea): stato { disponibile, ruolo, acceso, attivo, prefisso }
    importantiStato: function () { return AudioPl && AudioPl.importantiStato ? AudioPl.importantiStato().catch(function () { return {}; }) : Promise.resolve({}); },
    importantiInvia: function (azione, extra) { return AudioPl ? AudioPl.importantiInvia(Object.assign({ azione: azione }, extra || {})) : soloApp(); },
    importantiApri: function () { return AudioPl ? AudioPl.importantiApri() : soloApp(); },
    prefissoStato: function () { return AudioPl ? AudioPl.prefissoStato() : soloApp(); },
    prefissoImposta: function (o) { return AudioPl ? AudioPl.prefissoImposta(o || {}) : soloApp(); },
    prefissoRuolo: function () { return AudioPl ? AudioPl.prefissoRuolo() : soloApp(); },
    permessoChiamate: function () { return AudioPl ? AudioPl.permessoChiamate() : soloApp(); },
    provaArrivato: function () { return AudioPl ? AudioPl.provaArrivato() : soloApp(); },
    prendiRotta: function () { return AudioPl && AudioPl.prendiRotta ? AudioPl.prendiRotta() : Promise.resolve({}); },
    // dati per il widget "A&C Comandi": { modi, andrea, dnsHost }
    salvaWidget: function (dati) {
      if (!AudioPl) return Promise.resolve();
      return Prefs.set({ key: 'comandi', value: JSON.stringify(dati) }).then(function () { return AudioPl.aggiornaWidget(); }).catch(function () {});
    }
  };

  // ---------- navigazione con Google Maps, in auto ----------
  // d = { lat, lon } oppure { q: 'indirizzo' }. Nell'app parte subito la navigazione (google.navigation, mode=d);
  // nel browser il link "indicazioni in auto" con avvio della navigazione.
  function urlNaviga(d) {
    var dest = d.lat != null && d.lon != null ? (+d.lat) + ',' + (+d.lon) : encodeURIComponent(String(d.q || ''));
    return 'https://www.google.com/maps/dir/?api=1&destination=' + dest + '&travelmode=driving&dir_action=navigate';
  }
  function naviga(d) {
    if (!d || (d.lat == null && !d.q)) return;
    if (AudioPl) AudioPl.naviga({ lat: d.lat != null ? +d.lat : null, lon: d.lon != null ? +d.lon : null, q: d.q || '' }).catch(function () { window.open(urlNaviga(d), '_blank'); });
    else window.open(urlNaviga(d), '_blank', 'noopener');
  }
  function escAttr(t) { return String(t == null ? '' : t).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  // link "Naviga" da mettere in qualsiasi elenco: href per il browser, data-naviga-* per l'app
  function linkNaviga(d, testo, classe, aria) {
    if (!d || (d.lat == null && !d.q)) return '';
    return '<a class="' + escAttr(classe || 'naviga') + '" href="' + escAttr(urlNaviga(d)) + '" target="_blank" rel="noopener"' +
      (d.lat != null ? ' data-naviga-lat="' + (+d.lat) + '" data-naviga-lon="' + (+d.lon) + '"' : ' data-naviga-q="' + escAttr(d.q) + '"') +
      ' aria-label="' + escAttr(aria || 'Naviga in auto con Google Maps') + '">' + (testo || '🧭 Naviga') + '</a>';
  }
  // un solo gestore per tutta l'app (fase di cattura: arriva prima degli altri)
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest && e.target.closest('[data-naviga-lat], [data-naviga-q]');
    if (!a) return;
    e.preventDefault(); e.stopPropagation();
    naviga(a.dataset.navigaQ ? { q: a.dataset.navigaQ } : { lat: a.dataset.navigaLat, lon: a.dataset.navigaLon });
  }, true);

  // luci del widget "A&C Comandi": { url, chiave, chi, luci: [{ id, nome, acceso, online, colore, luminosita, temperatura, modo, ha }] }
  var luci = {
    salvaWidget: function (dati) {
      if (!AudioPl) return Promise.resolve();
      return Prefs.set({ key: 'luci', value: JSON.stringify(dati) }).then(function () { return AudioPl.aggiornaLuci(); }).catch(function () {});
    },
    // sul Wi-Fi di casa, senza cloud (solo app)
    locale: {
      stato: function () { return AudioPl && AudioPl.luciLocaliStato ? AudioPl.luciLocaliStato().catch(function () { return { configurato: false }; }) : Promise.resolve({ configurato: false }); },
      importa: function (o) { return AudioPl.luciLocaliImporta(o); },
      salva: function (luci) { return AudioPl.luciLocaliSalva({ luci: luci }); },
      esporta: function () { return AudioPl.luciLocaliEsporta().then(function (r) { return r.luci || []; }); },
      cerca: function () { return AudioPl.luciLocaliCerca(); },
      elenco: function () { return AudioPl.luciLocaliElenco(); },
      comando: function (id, cmd) { return AudioPl.luciLocaliComando({ id: id, cmd: cmd }); },
      togli: function () { return AudioPl.luciLocaliTogli(); },
      shelly: function (ip, luce) { return AudioPl.shellyImposta({ ip: ip || '', luce: luce || '' }); },
      // indirizzo arrivato dall'altro telefono: lo salvo senza provarlo (potrei essere fuori casa)
      shellySalva: function (o) { return Prefs ? Prefs.set({ key: 'shelly', value: JSON.stringify(o && o.ip ? { ip: o.ip, luce: o.luce || '' } : {}) }).catch(function () {}) : Promise.resolve(); },
      rpc: function (ip, metodo) { return AudioPl.shellyRpc({ ip: ip, metodo: metodo }); },
      shellyStato: function () { return AudioPl && AudioPl.shellyStato ? AudioPl.shellyStato().catch(function () { return {}; }) : Promise.resolve({}); }
    }
  };

  // TV LG sul Wi-Fi di casa (solo app)
  var tv = {
    stato: function () { return AudioPl && AudioPl.tvStato ? AudioPl.tvStato().catch(function () { return { collegata: false }; }) : Promise.resolve({ collegata: false }); },
    cerca: function () { return AudioPl.tvCerca(); },
    abbina: function (ip) { return AudioPl.tvAbbina({ ip: ip }); },
    info: function () { return AudioPl.tvInfo(); },
    comando: function (tipo, valore, payload) { var o = { tipo: tipo, valore: valore || '' }; if (payload) o.payload = payload; return AudioPl.tvComando(o); },
    togli: function () { return AudioPl.tvTogli(); }
  };

  // condividi un file (Blob) col menu di condivisione: nell'app quello di Android, nel browser quello del sistema
  function base64(blob) { return new Promise(function (ok, ko) { var r = new FileReader(); r.onload = function () { ok(String(r.result).split(',')[1] || ''); }; r.onerror = ko; r.readAsDataURL(blob); }); }
  function condividiFile(blob, nome) {
    var lista = Array.isArray(blob) ? blob : [{ blob: blob, nome: nome }];
    if (isApp && AudioPl && AudioPl.condividiFile) {
      return Promise.all(lista.map(function (x) { return base64(x.blob).then(function (b) { return { dati: b, mime: x.blob.type || 'application/octet-stream', nome: x.nome }; }); }))
        .then(function (files) { return AudioPl.condividiFile({ files: files }); });
    }
    var fs = lista.map(function (x) { return new File([x.blob], x.nome, { type: x.blob.type || 'application/octet-stream' }); });
    if (navigator.canShare && navigator.canShare({ files: fs })) return navigator.share({ files: fs, title: lista[0].nome }).catch(function (e) { if (e && e.name === 'AbortError') return; throw e; });
    return Promise.reject(new Error('Questo browser non sa condividere file: usa ⤓ per scaricarlo'));
  }
  return { isApp: isApp, condividiFile: condividiFile, audio: audio, luci: luci, tv: tv, naviga: naviga, linkNaviga: linkNaviga, urlNaviga: urlNaviga, permesso: permesso, aggiorna: aggiorna, notificaSubito: notificaSubito, creaCanale: creaCanale, aggiornaFoto: aggiornaFoto };
})();
