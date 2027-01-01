package it.andreaecristina.casa;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import androidx.activity.result.ActivityResult;

import org.json.JSONObject;

/**
 * Ponte dal sito ai comandi del telefono (vedi ComandiTelefono): modi audio, rotazione schermo,
 * VPN FortiClient e DNS privato. Dopo ogni comando ridisegna il widget "A&C Comandi".
 */
@CapacitorPlugin(name = "AudioModi", permissions = { @Permission(strings = { android.Manifest.permission.CALL_PHONE }, alias = "telefono") })
public class AudioModiPlugin extends Plugin {

    private void rispondi(PluginCall call, JSONObject stato) {
        ComandiWidget.aggiornaTutti(getContext());
        try { call.resolve(JSObject.fromJSONObject(stato)); } catch (Exception e) { call.resolve(); }
    }

    @PluginMethod
    public void stato(PluginCall call) {
        try { call.resolve(JSObject.fromJSONObject(ComandiTelefono.stato(getContext()))); } catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void applica(PluginCall call) {
        try {
            rispondi(call, ComandiTelefono.applica(getContext(), call.getData()));
        } catch (ComandiTelefono.Errore e) {
            call.reject(e.getMessage(), e.codice);
        } catch (Exception e) {
            call.reject("Modo non applicato: " + e.getMessage());
        }
    }

    /** { id } oppure { id: "" }: segna quale modo è attivo (anche per il widget). */
    @PluginMethod
    public void segna(PluginCall call) {
        ComandiTelefono.segnaAttivo(getContext(), call.getString("id", ""));
        rispondi(call, ComandiTelefono.stato(getContext()));
    }

    /** { rotazione: "auto"|"bloccata" } */
    @PluginMethod
    public void rotazione(PluginCall call) {
        if (!ComandiTelefono.permessoSistema(getContext())) { call.reject("Serve il permesso Modifica impostazioni di sistema", "PERMESSO_SISTEMA"); return; }
        try {
            ComandiTelefono.impostaRotazione(getContext(), call.getString("rotazione"));
            rispondi(call, ComandiTelefono.stato(getContext()));
        } catch (Exception e) {
            call.reject("Rotazione non cambiata: " + e.getMessage());
        }
    }

    /** { modo: "host"|"auto"|"off", host } */
    @PluginMethod
    public void dns(PluginCall call) {
        try {
            ComandiTelefono.impostaDns(getContext(), call.getString("modo"), call.getString("host"));
            // scelta a mano: vince lei; "spento a mano" blocca il DNS attivo di default finché non si riattiva
            ComandiTelefono.prefs(getContext()).edit().remove("dnsDaRipristinare").putBoolean("dnsManualeOff", !"host".equals(call.getString("modo"))).apply();
            rispondi(call, ComandiTelefono.stato(getContext()));
        } catch (ComandiTelefono.Errore e) {
            call.reject(e.getMessage(), e.codice);
        } catch (Exception e) {
            call.reject("DNS non cambiato: " + e.getMessage());
        }
    }

    /** Tasto VPN dell'app: collega o scollega (con "VPN in un tocco" attivo), altrimenti apre FortiClient. */
    @PluginMethod
    public void apriFortiClient(PluginCall call) {
        try {
            JSObject r = new JSObject();
            r.put("azione", ComandiTelefono.avviaVpn(getContext(), "app"));
            call.resolve(r);
        } catch (Exception e) { call.reject("FortiClient non trovato"); }
    }

    /** { quale: "dnd" | "sistema" | "rete" | "vpn" } */
    @PluginMethod
    public void apriPermesso(PluginCall call) {
        try { getContext().startActivity(ComandiTelefono.intentPermesso(getContext(), call.getString("quale"))); call.resolve(); }
        catch (Exception e) { call.reject("Impostazioni non disponibili: " + e.getMessage()); }
    }

    /** { ora, minuti, giorni, nome, vibra, mostra }: crea la sveglia nell'Orologio del telefono. */
    @PluginMethod
    public void sveglia(PluginCall call) {
        try { getContext().startActivity(ComandiTelefono.intentSveglia(call.getData())); call.resolve(); }
        catch (android.content.ActivityNotFoundException e) { call.reject("Nessuna app Orologio che accetti sveglie", "NO_OROLOGIO"); }
        catch (Exception e) { call.reject("Sveglia non impostata: " + e.getMessage()); }
    }

    /** { ora, minuti }: spegne la sveglia nell'Orologio. */
    @PluginMethod
    public void togliSveglia(PluginCall call) {
        try { getContext().startActivity(ComandiTelefono.intentTogliSveglia(call.getData())); call.resolve(); }
        catch (Exception e) { call.reject("Apri l'Orologio per toglierla", "NO_OROLOGIO"); }
    }

    @PluginMethod
    public void elencoSveglie(PluginCall call) {
        try { getContext().startActivity(ComandiTelefono.intentElencoSveglie()); call.resolve(); }
        catch (Exception e) { call.reject("Orologio non disponibile", "NO_OROLOGIO"); }
    }

    /**
     * Modo automatico nei turni (solo Andrea): { attivo, inTurno, dopo, modi, intervalli: [[inizioMs, fineMs]] }.
     * Risponde con lo stato e "inTurno": true se adesso è in turno.
     */
    @PluginMethod
    public void turnoAuto(PluginCall call) {
        try {
            ComandiTelefono.prefs(getContext()).edit().putString("turnoAuto", call.getData().toString()).commit();
            TurnoAuto.programma(getContext());
            JSObject r = JSObject.fromJSONObject(ComandiTelefono.stato(getContext()));
            r.put("turnoAutoFatto", ComandiTelefono.prefs(getContext()).getString("turnoAutoFatto", ""));
            call.resolve(r);
        } catch (Exception e) {
            call.reject("Turni automatici non programmati: " + e.getMessage());
        }
    }

    /** Prova dell'avviso «Arrivato!»: mostra subito la notifica con suono. */
    @PluginMethod
    public void provaArrivato(PluginCall call) {
        if (Messaggi.altro(getContext()) == null) { call.reject("Manca il telefono dell'altra persona in Dati personali", "NO_NUMERO"); return; }
        Messaggi.avvisoArrivato(getContext());
        call.resolve();
    }

    /**
     * Navigazione in auto con Google Maps: { lat, lon } oppure { q: indirizzo }.
     * Parte subito la guida (google.navigation, mode=d); senza Google Maps apre il link delle indicazioni.
     */
    @PluginMethod
    public void naviga(PluginCall call) {
        Double lat = call.getDouble("lat"), lon = call.getDouble("lon");
        String q = call.getString("q", "");
        String dest = lat != null && lon != null ? lat + "," + lon : android.net.Uri.encode(q);
        try {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("google.navigation:q=" + dest + "&mode=d"));
            i.setPackage("com.google.android.apps.maps");
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            try {
                android.content.Intent w = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + dest + "&travelmode=driving&dir_action=navigate"));
                w.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(w);
                call.resolve();
            } catch (Exception e2) {
                call.reject("Google Maps non disponibile");
            }
        }
    }

    /**
     * Sveglie dal turnario: { attive, eventi: [ { t: ms, nome } ] }. Risponde con la prossima sveglia
     * e se Android lascia mostrare la schermata della sveglia a telefono bloccato.
     */
    @PluginMethod
    public void sveglieTurno(PluginCall call) {
        try {
            ComandiTelefono.prefs(getContext()).edit().putString("sveglieTurno", call.getData().toString()).commit();
            SvegliaTurno.programma(getContext());
            ComandiWidget.aggiornaTutti(getContext()); // l'ora nuova si vede subito sul widget
            JSObject r = new JSObject();
            android.content.SharedPreferences p = ComandiTelefono.prefs(getContext());
            r.put("prossima", p.getLong("svegliaProssima", 0));
            r.put("nome", p.getString("svegliaProssimaNome", ""));
            android.app.NotificationManager nm = (android.app.NotificationManager) getContext().getSystemService(android.content.Context.NOTIFICATION_SERVICE);
            r.put("schermoBloccato", android.os.Build.VERSION.SDK_INT < 34 || (nm != null && nm.canUseFullScreenIntent()));
            android.app.AlarmManager am = (android.app.AlarmManager) getContext().getSystemService(android.content.Context.ALARM_SERVICE);
            r.put("esatte", android.os.Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
            r.put("permessoDnd", ComandiTelefono.permessoDnd(getContext()));
            call.resolve(r);
        } catch (Exception e) {
            call.reject("Sveglie non programmate: " + e.getMessage());
        }
    }

    /** Sceglie un brano dal telefono per la sveglia: { uri, nome } (permesso di lettura che resta). */
    @PluginMethod
    public void scegliBrano(PluginCall call) {
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        startActivityForResult(call, i, "branoScelto");
    }

    @ActivityCallback
    private void branoScelto(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != android.app.Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) { call.reject("Nessun brano scelto", "ANNULLATO"); return; }
        android.net.Uri u = result.getData().getData();
        try { getContext().getContentResolver().takePersistableUriPermission(u, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception e) { /* alcuni gestori non lo permettono */ }
        String nome = "";
        try (android.database.Cursor cur = getContext().getContentResolver().query(u, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (cur != null && cur.moveToFirst()) nome = cur.getString(0);
        } catch (Exception e) { /* niente */ }
        JSObject r = new JSObject();
        r.put("uri", u.toString());
        r.put("nome", nome == null ? "" : nome);
        call.resolve(r);
    }

    /** Ferma il suono della prova (o della sveglia). */
    @PluginMethod
    public void fermaSveglia(PluginCall call) {
        SvegliaSuono.ferma(getContext());
        call.resolve();
    }

    /** Prova della sveglia: suona subito. */
    /** Prova della luce della sveglia: "insieme" subito, "alba" accelerata in 40 secondi. */
    @PluginMethod
    public void provaLuce(PluginCall call) {
        try {
            JSObject luce = call.getObject("luce");
            android.content.SharedPreferences p = ComandiTelefono.prefs(getContext());
            org.json.JSONObject conf = new org.json.JSONObject(p.getString("sveglieTurno", "{}"));
            if (luce != null) { conf.put("luce", luce); p.edit().putString("sveglieTurno", conf.toString()).commit(); }
            org.json.JSONObject l = AlbaLuce.conf(getContext());
            if (AlbaLuce.idLuce(getContext(), l).isEmpty()) { call.reject("Scegli prima le luci in 💡 Luci (☆) o leggile dal Wi-Fi"); return; }
            if ("alba".equals(l.optString("modo"))) AlbaLuce.avvia(getContext(), System.currentTimeMillis() + 40000);
            else { final android.content.Context app = getContext().getApplicationContext(); new Thread(() -> AlbaLuce.finale(app, l)).start(); }
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void provaSveglia(PluginCall call) {
        try {
            JSObject suono = call.getObject("suono");
            if (suono != null) {
                android.content.SharedPreferences p = ComandiTelefono.prefs(getContext());
                org.json.JSONObject conf = new org.json.JSONObject(p.getString("sveglieTurno", "{}"));
                conf.put("suono", suono);
                p.edit().putString("sveglieTurno", conf.toString()).commit();
            }
        } catch (Exception e) { /* niente */ }
        SvegliaTurno.suona(getContext(), call.getString("nome", "Prova"), System.currentTimeMillis());
        call.resolve();
    }

    /** Pagina di Android per consentire la sveglia a schermo intero (Android 14+). */
    @PluginMethod
    public void permessoSchermoSveglia(PluginCall call) {
        try {
            android.content.Intent i = new android.content.Intent(android.os.Build.VERSION.SDK_INT >= 34 ? "android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT" : android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS,
                android.net.Uri.parse("package:" + getContext().getPackageName()));
            if (android.os.Build.VERSION.SDK_INT < 34) { i = new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS); i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getContext().getPackageName()); }
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) { call.reject("Impostazioni non disponibili"); }
    }

    // ---------- luci sul Wi-Fi di casa (senza cloud) ----------
    private void inFondo(PluginCall call, Lavoro l) {
        new Thread(() -> {
            try { JSObject r = JSObject.fromJSONObject(l.fai()); call.resolve(r); }
            catch (Exception e) { call.reject(e.getMessage() != null ? e.getMessage() : "Errore"); }
        }).start();
    }
    interface Lavoro { JSONObject fai() throws Exception; }

    @PluginMethod
    public void luciLocaliStato(PluginCall call) {
        try {
            JSONObject d = LuciLocali.dati(getContext());
            org.json.JSONArray a = d.optJSONArray("luci");
            call.resolve(JSObject.fromJSONObject(new JSONObject().put("configurato", a != null && a.length() > 0).put("luci", a != null ? a.length() : 0).put("aggiornato", d.optLong("aggiornato"))));
        } catch (Exception e) { call.reject(e.getMessage()); }
    }
    @PluginMethod
    public void luciLocaliImporta(PluginCall call) {
        String id = call.getString("id", ""), secret = call.getString("secret", ""), reg = call.getString("regione", "eu");
        if (id.isEmpty() || secret.isEmpty()) { call.reject("Servono Access ID e Access Secret"); return; }
        inFondo(call, () -> { JSONObject r = LuciLocali.importa(getContext(), id, secret, reg); r.put("trovate", LuciLocali.cerca(getContext())); return r; });
    }
    @PluginMethod
    public void luciLocaliSalva(PluginCall call) {
        org.json.JSONArray l = call.getArray("luci");
        if (l == null) { call.reject("Nessuna luce"); return; }
        inFondo(call, () -> { int n = LuciLocali.salvaElenco(getContext(), l); return new JSONObject().put("luci", n).put("trovate", n > 0 ? LuciLocali.cerca(getContext()) : 0); });
    }
    @PluginMethod
    public void luciLocaliEsporta(PluginCall call) { inFondo(call, () -> new JSONObject().put("luci", LuciLocali.esporta(getContext()))); }
    @PluginMethod
    public void shellyImposta(PluginCall call) {
        String ip = call.getString("ip", "").trim(), luce = call.getString("luce", "");
        if (ip.isEmpty()) { Shelly.salva(getContext(), new JSONObject()); call.resolve(); return; }
        inFondo(call, () -> {
            boolean on = Shelly.acceso(ip); // prova
            JSONObject d = new JSONObject().put("ip", ip).put("luce", luce);
            Shelly.salva(getContext(), d);
            return new JSONObject().put("acceso", on);
        });
    }
    /** Comando locale a uno Shelly qualsiasi (es. caldaia): metodo RPC come "Switch.Set?id=0&on=true&toggle_after=3600". */
    /** Luminosità della finestra al massimo (codice a barre alla cassa) o di nuovo automatica. */
    @PluginMethod
    public void luminosita(PluginCall call) {
        final boolean max = call.getBoolean("max", false);
        getActivity().runOnUiThread(() -> {
            android.view.WindowManager.LayoutParams lp = getActivity().getWindow().getAttributes();
            lp.screenBrightness = max ? 1f : android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getActivity().getWindow().setAttributes(lp);
            if (max) getActivity().getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getActivity().getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            call.resolve();
        });
    }

    /** Condivide un file (base64) col menu di Android: WhatsApp, mail, Drive… */
    @PluginMethod
    public void condividiFile(PluginCall call) {
        try {
            org.json.JSONArray lista = call.getData().optJSONArray("files");
            if (lista == null) lista = new org.json.JSONArray().put(new JSONObject().put("dati", call.getString("dati", "")).put("mime", call.getString("mime", "")).put("nome", call.getString("nome", "allegato")));
            java.io.File dir = new java.io.File(getContext().getCacheDir(), "condivisi");
            java.io.File[] vecchi = dir.listFiles();
            if (vecchi != null) for (java.io.File f : vecchi) if (System.currentTimeMillis() - f.lastModified() > 3600000L) f.delete();
            dir.mkdirs();
            java.util.ArrayList<android.net.Uri> uris = new java.util.ArrayList<>();
            String mime = null, primo = "allegato";
            for (int k = 0; k < lista.length(); k++) {
                JSONObject x = lista.getJSONObject(k);
                String dati = x.optString("dati"), m = x.optString("mime", "application/octet-stream");
                String nome = x.optString("nome", "allegato").replaceAll("[\\\\/:*?\"<>|]", "_");
                if (dati.isEmpty()) continue;
                java.io.File f = new java.io.File(dir, nome);
                try (java.io.FileOutputStream os = new java.io.FileOutputStream(f)) { os.write(android.util.Base64.decode(dati, android.util.Base64.DEFAULT)); }
                uris.add(androidx.core.content.FileProvider.getUriForFile(getContext(), "it.andreaecristina.casa.condividi", f));
                if (k == 0) primo = nome;
                mime = mime == null ? m : (mime.equals(m) ? mime : (mime.split("/")[0].equals(m.split("/")[0]) ? mime.split("/")[0] + "/*" : "*/*"));
            }
            if (uris.isEmpty()) { call.reject("File vuoto"); return; }
            android.content.Intent i;
            if (uris.size() == 1) i = new android.content.Intent(android.content.Intent.ACTION_SEND).putExtra(android.content.Intent.EXTRA_STREAM, uris.get(0));
            else i = new android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris);
            i.setType(mime).putExtra(android.content.Intent.EXTRA_SUBJECT, primo).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            android.content.ClipData clip = android.content.ClipData.newRawUri(primo, uris.get(0));
            for (int k = 1; k < uris.size(); k++) clip.addItem(new android.content.ClipData.Item(uris.get(k)));
            i.setClipData(clip);
            android.content.Intent scelta = android.content.Intent.createChooser(i, uris.size() == 1 ? "Condividi " + primo : "Condividi " + uris.size() + " file").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(scelta);
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void shellyRpc(PluginCall call) {
        String ip = call.getString("ip", "").trim(), m = call.getString("metodo", "");
        if (ip.isEmpty() || m.isEmpty()) { call.reject("Manca l'indirizzo dello Shelly"); return; }
        inFondo(call, () -> Shelly.rpc(ip, m));
    }
    @PluginMethod
    public void shellyStato(PluginCall call) { try { call.resolve(JSObject.fromJSONObject(Shelly.conf(getContext()))); } catch (Exception e) { call.reject(e.getMessage()); } }
    @PluginMethod
    public void luciLocaliCerca(PluginCall call) { inFondo(call, () -> new JSONObject().put("trovate", LuciLocali.cerca(getContext()))); }
    @PluginMethod
    public void luciLocaliElenco(PluginCall call) { inFondo(call, () -> LuciLocali.elenco(getContext())); }
    @PluginMethod
    public void luciLocaliComando(PluginCall call) {
        String id = call.getString("id", "");
        JSObject cmd = call.getObject("cmd", new JSObject());
        inFondo(call, () -> new JSONObject().put("luce", LuciLocali.comando(getContext(), id, cmd)));
    }
    @PluginMethod
    public void luciLocaliTogli(PluginCall call) {
        LuciLocali.prefs(getContext()).edit().remove("luciLocali").apply();
        call.resolve();
    }

    // ---------- TV LG (webOS) sul Wi-Fi di casa ----------
    @PluginMethod
    public void tvStato(PluginCall call) {
        try {
            JSONObject d = TvCasa.conf(getContext());
            d.remove("chiave");
            d.put("collegata", !TvCasa.conf(getContext()).optString("chiave").isEmpty());
            call.resolve(JSObject.fromJSONObject(d));
        } catch (Exception e) { call.reject(e.getMessage()); }
    }
    @PluginMethod
    public void tvCerca(PluginCall call) { inFondo(call, () -> { String ip = TvCasa.cerca(getContext()); return new JSONObject().put("ip", ip == null ? "" : ip); }); }
    @PluginMethod
    public void tvAbbina(PluginCall call) {
        String ip = call.getString("ip", "").trim();
        if (ip.isEmpty()) { call.reject("Scrivi l'indirizzo della TV"); return; }
        inFondo(call, () -> { JSONObject d = TvCasa.abbina(getContext(), ip); d.remove("chiave"); return d.put("collegata", true); });
    }
    @PluginMethod
    public void tvInfo(PluginCall call) { inFondo(call, () -> { JSONObject d = TvCasa.aggiornaInfo(getContext()); d.remove("chiave"); return d.put("collegata", true); }); }
    @PluginMethod
    public void tvComando(PluginCall call) {
        JSObject cmd = call.getData();
        inFondo(call, () -> TvCasa.comando(getContext(), cmd));
    }
    @PluginMethod
    public void tvTogli(PluginCall call) { TvCasa.prefs(getContext()).edit().remove("tv").commit(); ComandiWidget.aggiornaTutti(getContext()); call.resolve(); }

    // ---------- Spotify App Remote (sveglia con la playlist a telefono bloccato) ----------
    @PluginMethod
    public void spotifyStato(PluginCall call) {
        JSObject r = new JSObject();
        r.put("collegato", !SpotifyRemote.clientId(getContext()).isEmpty());
        call.resolve(r);
    }
    @PluginMethod
    public void spotifyCollega(PluginCall call) {
        String id = call.getString("clientId", "").trim();
        if (id.isEmpty()) { call.reject("Incolla il Client ID"); return; }
        getContext().getSharedPreferences("CapacitorStorage", android.content.Context.MODE_PRIVATE).edit().putString("spotifyClientId", id).apply();
        try {
            // 1) autorizzazione con la libreria ufficiale di accesso (si apre Spotify o la pagina di accesso)
            com.spotify.sdk.android.auth.AuthorizationRequest req = new com.spotify.sdk.android.auth.AuthorizationRequest.Builder(id,
                com.spotify.sdk.android.auth.AuthorizationResponse.Type.TOKEN, SpotifyRemote.REDIRECT).setScopes(new String[] { "app-remote-control" }).build();
            android.content.Intent i = com.spotify.sdk.android.auth.AuthorizationClient.createLoginActivityIntent(getActivity(), req);
            startActivityForResult(call, i, "spotifyAutorizzato");
        } catch (Exception e) { call.reject("Spotify: " + e.getMessage()); }
    }

    @ActivityCallback
    private void spotifyAutorizzato(PluginCall call, ActivityResult result) {
        if (call == null) return;
        com.spotify.sdk.android.auth.AuthorizationResponse r = com.spotify.sdk.android.auth.AuthorizationClient.getResponse(result.getResultCode(), result.getData());
        switch (r.getType()) {
            case TOKEN:
                // 2) prova del collegamento App Remote (ora senza finestra)
                SpotifyRemote.prova(getActivity() != null ? getActivity() : getContext(), err -> { if (err == null) call.resolve(); else call.reject(err); });
                break;
            case ERROR:
                String e = r.getError() == null ? "" : r.getError();
                call.reject(e.contains("INVALID_CLIENT") || e.contains("invalid_client") ? "Client ID non valido" : e.contains("redirect") ? "Redirect URI diverso: deve essere aec-casa://spotify" : "Spotify: " + e);
                break;
            default:
                call.reject("Autorizzazione annullata");
        }
    }
    @PluginMethod
    public void spotifyProva(PluginCall call) {
        String uri = call.getString("uri", "");
        if (uri.isEmpty()) { call.reject("Prima incolla il link di Spotify"); return; }
        SpotifyRemote.suona(getActivity() != null ? getActivity() : getContext(), uri, err -> { if (err == null) call.resolve(); else call.reject(err); });
    }
    @PluginMethod
    public void spotifyScollega(PluginCall call) {
        getContext().getSharedPreferences("CapacitorStorage", android.content.Context.MODE_PRIVATE).edit().remove("spotifyClientId").apply();
        call.resolve();
    }

    /** Il sito ha salvato le luci del widget: ridisegno "A&C Luci". */
    @PluginMethod
    public void aggiornaLuci(PluginCall call) {
        LuciWidget.aggiornaTutti(getContext());
        call.resolve();
    }

    /** Permesso "Telefono" (CALL_PHONE): il tasto 📞 del widget chiama subito invece di aprire il tastierino. */
    @PluginMethod
    public void permessoChiamate(PluginCall call) {
        if (getPermissionState("telefono") == com.getcapacitor.PermissionState.GRANTED) { permessoChiamateFatto(call); return; }
        requestPermissionForAlias("telefono", call, "permessoChiamateFatto");
    }

    @PermissionCallback
    private void permessoChiamateFatto(PluginCall call) {
        RifiutiWidget.aggiornaTutti(getContext());
        JSObject r = new JSObject();
        r.put("concesso", getPermissionState("telefono") == com.getcapacitor.PermissionState.GRANTED);
        call.resolve(r);
    }

    // ---------- persone importanti: si sentono in ogni modo (app A&C VPN) ----------
    @PluginMethod
    public void importantiStato(PluginCall call) {
        try { call.resolve(JSObject.fromJSONObject(ComandiTelefono.statoImportanti(getContext()))); } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** { azione: "importanti"|"prova_importanti"|"ferma_importanti", conf?: testo JSON, tipo?: "chiamata"|"messaggio" } */
    @PluginMethod
    public void importantiInvia(PluginCall call) {
        String azione = call.getString("azione", "importanti");
        if ("importanti".equals(azione)) ComandiTelefono.salvaImportanti(getContext(), call.getString("conf", null));
        else ComandiTelefono.inviaImportanti(getContext(), azione, call.getString("conf", null), call.getString("tipo", null));
        call.resolve();
    }

    @PluginMethod
    public void importantiApri(PluginCall call) {
        android.content.Intent i = ComandiTelefono.intentAvvioVpn(getContext());
        if (i == null) { call.reject("A&C VPN non è installata"); return; }
        getContext().startActivity(i);
        call.resolve();
    }

    // ---------- prefisso automatico sulle chiamate (PrefissoChiamate) ----------
    @PluginMethod
    public void prefissoStato(PluginCall call) {
        try { call.resolve(JSObject.fromJSONObject(PrefissoChiamate.stato(getContext()))); } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** { attivo?: bool, prefisso?: "41460039", suffisso?: "1", secondi?: 2..30 } */
    @PluginMethod
    public void prefissoImposta(PluginCall call) {
        PrefissoChiamate.imposta(getContext(), call.getData().has("attivo") ? call.getBoolean("attivo") : null, call.getString("prefisso", null),
            call.getString("suffisso", null), call.getData().has("secondi") ? call.getInt("secondi") : null);
        rispondi(call, PrefissoChiamate.stato(getContext()));
    }

    /** Chiede ad Android il ruolo "Reindirizzamento chiamate" per A&C. */
    @PluginMethod
    public void prefissoRuolo(PluginCall call) {
        if (!PrefissoChiamate.disponibile()) { call.reject("Serve Android 10 o successivo", "NON_DISPONIBILE"); return; }
        if (PrefissoChiamate.ruolo(getContext())) { rispondi(call, PrefissoChiamate.stato(getContext())); return; }
        android.app.role.RoleManager rm = getContext().getSystemService(android.app.role.RoleManager.class);
        if (rm == null || !rm.isRoleAvailable(android.app.role.RoleManager.ROLE_CALL_REDIRECTION)) { call.reject("Questo telefono non permette il reindirizzamento delle chiamate", "NON_DISPONIBILE"); return; }
        startActivityForResult(call, rm.createRequestRoleIntent(android.app.role.RoleManager.ROLE_CALL_REDIRECTION), "prefissoRuoloFatto");
    }

    @ActivityCallback
    private void prefissoRuoloFatto(PluginCall call, ActivityResult result) {
        if (call == null) return;
        rispondi(call, PrefissoChiamate.stato(getContext()));
    }

    /** Pagina chiesta dal widget all'apertura dell'app (es. "tv"), poi dimenticata. */
    @PluginMethod
    public void prendiRotta(PluginCall call) {
        JSObject r = new JSObject();
        r.put("rotta", MainActivity.rottaInAttesa);
        MainActivity.rottaInAttesa = null;
        call.resolve(r);
    }

    /** Il sito ha salvato modi o impostazioni: ridisegno il widget. */
    @PluginMethod
    public void aggiornaWidget(PluginCall call) {
        ComandiWidget.aggiornaTutti(getContext());
        RifiutiWidget.aggiornaTutti(getContext());
        call.resolve();
    }
}
