package it.andreaecristina.casa.vpn;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * "Sempre raggiungibile": chiamate e messaggi delle persone scelte in A&C suonano in qualunque modo audio.
 * Guarda solo chi ha scritto o chiama (nome, numero, app), mai il testo; non salva e non invia nulla.
 * Interviene solo se il telefono non suonerebbe già da solo (vibrazione, silenzioso, Non disturbare).
 * Configurazione da A&C (Richiesta → "importanti"): { attivo, persone: [ { nomi: "Cri, Cristina", tel: "333…" } ] }.
 */
public class Importanti extends NotificationListenerService {

    static volatile Importanti istanza;
    private final Map<String, Long> visti = new HashMap<>();
    private String messaggioSuona; // chiave della notifica del messaggio che sta suonando
    private String chiamata; // chiave della notifica di chiamata che sta suonando

    static JSONObject conf(Context c) {
        try { return new JSONObject(VpnAutomatico.prefs(c).getString("importanti", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    static boolean abilitato(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(new ComponentName(c, Importanti.class).flattenToString());
    }

    /** Nomi scritti in A&C; i valori iniziali di prima non bastavano a riconoscere i contatti della rubrica. */
    static String nomiDi(JSONObject p) {
        String n = p.optString("nomi").trim();
        return "Cri, Cristina".equals(n) ? "Cri, Cristina ***Vi***" : n;
    }
    static String tuttiINomi(Context c) {
        StringBuilder t = new StringBuilder();
        JSONArray a = conf(c).optJSONArray("persone");
        for (int i = 0; a != null && i < a.length(); i++) if (a.optJSONObject(i) != null) t.append(t.length() > 0 ? " | " : "").append(nomiDi(a.optJSONObject(i)));
        return t.length() > 0 ? t.toString() : "nessuno (apri A&C)";
    }

    /** Nome della persona scelta che corrisponde a questo nome o numero, o null. */
    static String persona(Context c, String nome, String numero) {
        JSONObject o = conf(c);
        if (!o.optBoolean("attivo")) return null;
        JSONArray a = o.optJSONArray("persone");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p == null) continue;
            String tel = p.optString("tel"), nomi = nomiDi(p);
            if (Persone.stessoNome(nome, nomi) || Persone.stessoNumero(numero, tel) || Persone.stessoNumero(nome, tel)) return nomi.split(",")[0].trim();
        }
        return null;
    }

    /** Nomi brevi delle persone scelte, nell'ordine di A&C ("Cri", "Mamma"). */
    static java.util.List<String> nomi(Context c) {
        java.util.List<String> l = new java.util.ArrayList<>();
        JSONArray a = conf(c).optJSONArray("persone");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            String n = p == null ? "" : p.optString("nomi").split(",")[0].trim();
            if (!n.isEmpty()) l.add(n);
        }
        return l;
    }

    static void diario(Context c, String t) {
        VpnAutomatico.prefs(c).edit().putLong("diag_imp_ora", System.currentTimeMillis()).putString("diag_imp", t).apply();
    }

    /** Cosa ha fatto davvero il suono delle chiamate: ultime 8 righe, la più recente in alto. */
    static void diarioSuono(Context c, String t) {
        String[] prima = VpnAutomatico.prefs(c).getString("diag_suono", "").split("\n");
        StringBuilder b = new StringBuilder(new java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ITALY).format(new java.util.Date())).append(' ').append(t);
        for (int i = 0; i < prima.length && i < 7; i++) if (!prima[i].isEmpty()) b.append('\n').append(prima[i]);
        VpnAutomatico.prefs(c).edit().putString("diag_suono", b.toString()).apply();
    }

    @Override public void onListenerConnected() {
        istanza = this;
        VpnAutomatico.prefs(this).edit().putLong("diag_ascolto", System.currentTimeMillis()).apply();
    }
    @Override public void onListenerDisconnected() { istanza = null; risveglia(this); }

    /** Accesso concesso ma ascolto fermo (capita dopo un aggiornamento): chiedo ad Android di ricollegarlo. */
    static void risveglia(Context c) {
        if (istanza != null || !abilitato(c)) return;
        try { requestRebind(new ComponentName(c, Importanti.class)); } catch (Exception e) { /* niente */ }
    }

    /** Registro delle ultime chiamate viste nelle notifiche e perché suonano o no (mai il nome di chi chiama), dalla più recente. */
    private String diarioUltimo;
    private void diarioChiamata(StatusBarNotification s, String esito) {
        String questo = s.getKey() + esito;
        if (questo.equals(diarioUltimo)) return; // aggiornamento della stessa notifica
        diarioUltimo = questo;
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        Notification n = s.getNotification();
        String riga = new java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.ITALY).format(new java.util.Date()) + " " + s.getPackageName() + ": " + esito
            + " [tipo " + n.extras.getInt("android.callType", 0) + ", audio " + (am == null ? "?" : am.getMode()) + (n.fullScreenIntent != null ? ", schermo" : "")
            + (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false) ? ", cronometro" : "") + ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 ? ", riepilogo" : "")
            + ", tasti " + (n.actions == null ? 0 : n.actions.length) + ", verso " + verso(n) + (n.category == null ? "" : ", " + n.category)
            + (eMessaggio(n) ? "" : ", " + Persone.paroleChiamata(testi(n.extras))) + "]";
        String[] prima = VpnAutomatico.prefs(this).getString("diag_chiamate", "").split("\n");
        StringBuilder t = new StringBuilder(riga);
        for (int i = 0; i < prima.length && i < 11; i++) if (!prima[i].isEmpty()) t.append('\n').append(prima[i]);
        VpnAutomatico.prefs(this).edit().putString("diag_chiamate", t.toString()).apply();
    }

    private static boolean eChiamata(Notification n) { return Notification.CATEGORY_CALL.equals(n.category) || n.extras.getInt("android.callType", 0) != 0; }
    private static boolean eChiamata(StatusBarNotification s) {
        // WhatsApp non sempre dichiara "chiamata": la schermata a tutto schermo o il testo lo fanno capire (il verso lo decide inArrivo)
        return eChiamata(s.getNotification()) || (whatsapp(s) && !eMessaggio(s.getNotification())
            && (s.getNotification().fullScreenIntent != null || Persone.diceInArrivo(testi(s.getNotification().extras))));
    }
    private static boolean whatsapp(StatusBarNotification s) { return s.getPackageName().startsWith("com.whatsapp"); }
    private static boolean eMessaggio(Notification n) {
        Parcelable[] m = n.extras.getParcelableArray("android.messages");
        return Notification.CATEGORY_MESSAGE.equals(n.category) || (m != null && m.length > 0);
    }
    /** Testi brevi della notifica (non dei messaggi: vedi eMessaggio). */
    private static String testi(Bundle x) {
        return testo(x, Notification.EXTRA_TITLE) + " " + testo(x, Notification.EXTRA_TEXT) + " " + testo(x, Notification.EXTRA_SUB_TEXT) + " " + testo(x, "android.bigText") + " " + testo(x, "android.verificationText");
    }

    /** C'è già una conversazione in corso (un'altra notifica di chiamata, non quella che squilla)? */
    static boolean staParlando() {
        Importanti s = istanza;
        if (s == null) return true;
        try {
            for (StatusBarNotification x : s.getActiveNotifications()) {
                if (x.getKey().equals(s.chiamata) || !eChiamata(x.getNotification())) continue;
                Bundle b = x.getNotification().extras;
                boolean stessaApp = s.chiamata != null && s.chiamata.contains("|" + x.getPackageName() + "|");
                // la stessa app può avere due notifiche mentre squilla: lì vale solo il cronometro
                if ((!stessaApp && b.getInt("android.callType", 0) == 2) || b.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) return true;
            }
        } catch (Exception e) { /* niente */ }
        return false;
    }

    /** Persona scelta fra i nomi che la notifica di chiamata mostra: titolo, testo, persona, elenco persone. */
    private String chiChiama(Bundle x) {
        java.util.List<String> nomi = new java.util.ArrayList<>();
        nomi.add(testo(x, Notification.EXTRA_TITLE));
        nomi.add(testo(x, Notification.EXTRA_TEXT));
        java.util.List<Person> persone = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 28) {
            Object p = x.get("android.callPerson");
            if (p instanceof Person) persone.add((Person) p);
            Object l = x.get("android.people.list");
            if (l instanceof java.util.List) for (Object o : (java.util.List<?>) l) if (o instanceof Person) persone.add((Person) o);
            for (Person q : persone) {
                if (q.getName() != null) nomi.add(q.getName().toString());
                if (q.getUri() != null && q.getUri().startsWith("tel:")) nomi.add(android.net.Uri.decode(q.getUri().substring(4)));
            }
        }
        for (String n : nomi) { String chi = n.isEmpty() ? null : persona(this, n, null); if (chi != null) return chi; }
        return null;
    }
    @Override public void onDestroy() { istanza = null; super.onDestroy(); }

    @Override
    public void onNotificationPosted(StatusBarNotification s, RankingMap r) {
        try { valuta(s, r); } catch (Exception e) { diario(this, "errore: " + e.getClass().getSimpleName()); }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification s) {
        if (s == null) return;
        if (s.getKey().equals(chiamata)) { chiamata = null; Suono.notificaTolta(this); }
        else if (s.getKey().equals(messaggioSuona)) { messaggioSuona = null; if (chiamata == null) Suono.fermaMessaggio(this); } // letto: smette
    }

    /** Allerta Comando: ogni messaggio nuovo della chat Telegram scelta fa bip, frase, bip. True se la notifica è di quella chat. */
    private boolean allerta(StatusBarNotification s) {
        JSONObject a = conf(this).optJSONObject("allerta");
        if (a == null || !a.optBoolean("attivo")) return false;
        String pkg = s.getPackageName();
        if (!pkg.contains("telegram") && !pkg.contains("challegram")) return false;
        Notification n = s.getNotification();
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return false;
        Bundle x = n.extras;
        String chat = a.optString("chat");
        if (!Persone.stessaChat(testo(x, Notification.EXTRA_TITLE), chat) && !Persone.stessaChat(testo(x, "android.conversationTitle"), chat)) return false;
        long quando = n.when > 0 ? n.when : s.getPostTime();
        Parcelable[] mess = x.getParcelableArray("android.messages");
        if (mess != null && mess.length > 0 && mess[mess.length - 1] instanceof Bundle) quando = ((Bundle) mess[mess.length - 1]).getLong("time", quando);
        // Telegram ripubblica la stessa notifica: suona solo un messaggio nuovo, anche se arriva con un po' di ritardo
        Long prima = visti.get(s.getKey());
        if ((prima != null && quando <= prima) || System.currentTimeMillis() - quando > 30 * 60000L) return true;
        if (visti.size() > 100) visti.clear();
        visti.put(s.getKey(), quando);
        diario(this, "allerta (" + pkg + ")");
        Suono.allerta(this, a.optString("frase", "Alert comando"));
        return true;
    }
    private static String testo(Bundle x, String k) { CharSequence t = x.getCharSequence(k); return t == null ? "" : t.toString(); }

    private void valuta(StatusBarNotification s, RankingMap r) {
        if (s == null || allerta(s)) return;
        if (!conf(this).optBoolean("attivo")) {
            if (eChiamata(s)) diarioChiamata(s, "Sempre raggiungibile spento o Cinema");
            return;
        }
        String pkg = s.getPackageName();
        Notification n = s.getNotification();
        if (pkg.startsWith("it.andreaecristina.casa")) return;
        // tutto quello che WhatsApp pubblica oltre ai messaggi, per capire come segnala uno squillo
        if (whatsapp(s) && !eChiamata(s) && !eMessaggio(n)) diarioChiamata(s, "altra notifica");
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 && !eChiamata(s)) return;
        Bundle x = n.extras;
        CharSequence tt = x.getCharSequence(Notification.EXTRA_TITLE);
        String titolo = tt == null ? "" : tt.toString();

        if (eChiamata(s)) {
            boolean arrivo = inArrivo(s);
            if (s.getKey().equals(chiamata)) { if (!arrivo) { chiamata = null; Suono.ferma(this); } return; }
            if (!arrivo) { diarioChiamata(s, "non sembra in arrivo"); return; }
            String chi = chiChiama(x);
            if (chi == null) { diarioChiamata(s, titolo.isEmpty() ? "notifica senza nome" : "nome diverso da quelli scelti"); return; }
            if (suonaGia(s, r, true)) { diarioChiamata(s, "suona già il telefono"); return; }
            chiamata = s.getKey();
            diarioChiamata(s, "riconosciuta" + (staParlando() ? ", ma c'è già una conversazione" : ""));
            diario(this, "chiamata di " + chi + " (" + pkg + ")");
            Suono.chiamata(this, chi);
            return;
        }

        Parcelable[] mess = x.getParcelableArray("android.messages");
        boolean messaggio = Notification.CATEGORY_MESSAGE.equals(n.category) || (mess != null && mess.length > 0);
        if (!messaggio || x.getBoolean("android.isGroupConversation", false)) return;
        long quando = n.when > 0 ? n.when : s.getPostTime();
        String nome = titolo, uri = null;
        if (mess != null && mess.length > 0 && mess[mess.length - 1] instanceof Bundle) {
            Bundle u = (Bundle) mess[mess.length - 1];
            quando = u.getLong("time", quando);
            CharSequence mitt = u.getCharSequence("sender");
            Person p = Build.VERSION.SDK_INT >= 28 ? (Person) u.getParcelable("sender_person") : null;
            if (mitt == null && p == null) return; // l'ultimo messaggio l'ho scritto io
            if (p != null) uri = p.getUri();
            if (persona(this, titolo, null) == null) nome = p != null && p.getName() != null ? p.getName().toString() : mitt != null ? mitt.toString() : titolo;
        }
        String chi = persona(this, nome, uri != null && uri.startsWith("tel:") ? uri : null);
        if (chi == null) return;
        // le app ripubblicano la stessa notifica: suono solo per un messaggio nuovo e recente
        Long prima = visti.get(s.getKey());
        if ((prima != null && quando <= prima) || System.currentTimeMillis() - quando > 120000) return;
        if (visti.size() > 100) visti.clear();
        visti.put(s.getKey(), quando);
        if (suonaGia(s, r, false)) return;
        diario(this, "messaggio di " + chi + " (" + pkg + ")");
        messaggioSuona = s.getKey();
        Suono.messaggio(this, chi);
    }

    private static int verso(Notification n) {
        int q = n.actions == null ? 0 : n.actions.length;
        String[] tasti = new String[q];
        for (int i = 0; i < q; i++) tasti[i] = n.actions[i] == null || n.actions[i].title == null ? "" : n.actions[i].title.toString();
        return Persone.verso(testi(n.extras), tasti);
    }

    /** La notifica è di una chiamata che squilla qui (non in corso, non in uscita). */
    private boolean inArrivo(StatusBarNotification s) {
        Notification n = s.getNotification();
        String pkg = s.getPackageName();
        if (pkg.contains("dialer") || pkg.contains("incallui") || pkg.equals("com.android.server.telecom")) { // telefonate: lo sa Android
            try {
                android.telephony.TelephonyManager t = (android.telephony.TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
                return t != null && t.getCallState() == android.telephony.TelephonyManager.CALL_STATE_RINGING;
            } catch (SecurityException e) { return n.extras.getInt("android.callType", 0) == 1; }
        }
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        return Persone.arrivo(n.extras.getInt("android.callType", 0), am == null ? 0 : am.getMode(), n.actions == null ? 0 : n.actions.length, verso(n),
            n.fullScreenIntent != null, n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false));
    }

    /** Il telefono la fa già sentire da solo? */
    private boolean suonaGia(StatusBarNotification s, RankingMap r, boolean chiamata) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return true;
        if (am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return false;
        if (am.getStreamVolume(chiamata ? AudioManager.STREAM_RING : AudioManager.STREAM_NOTIFICATION) == 0) return false;
        Ranking k = new Ranking();
        if (r != null && r.getRanking(s.getKey(), k)) return k.matchesInterruptionFilter();
        return getCurrentInterruptionFilter() == NotificationManager.INTERRUPTION_FILTER_ALL;
    }
}
