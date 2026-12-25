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

    /** Nome della persona scelta che corrisponde a questo nome o numero, o null. */
    static String persona(Context c, String nome, String numero) {
        JSONObject o = conf(c);
        if (!o.optBoolean("attivo")) return null;
        JSONArray a = o.optJSONArray("persone");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p == null) continue;
            String tel = p.optString("tel"), nomi = p.optString("nomi");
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

    @Override public void onListenerConnected() { istanza = this; }
    @Override public void onListenerDisconnected() { istanza = null; }
    @Override public void onDestroy() { istanza = null; super.onDestroy(); }

    @Override
    public void onNotificationPosted(StatusBarNotification s, RankingMap r) {
        try { valuta(s, r); } catch (Exception e) { diario(this, "errore: " + e.getClass().getSimpleName()); }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification s) {
        if (s == null) return;
        if (s.getKey().equals(chiamata)) { chiamata = null; Suono.ferma(this); }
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
        if (s == null || allerta(s) || !conf(this).optBoolean("attivo")) return;
        String pkg = s.getPackageName();
        Notification n = s.getNotification();
        if (pkg.startsWith("it.andreaecristina.casa") || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        Bundle x = n.extras;
        CharSequence tt = x.getCharSequence(Notification.EXTRA_TITLE);
        String titolo = tt == null ? "" : tt.toString();

        if (Notification.CATEGORY_CALL.equals(n.category)) {
            boolean arrivo = inArrivo(n, x);
            if (s.getKey().equals(chiamata)) { if (!arrivo) { chiamata = null; Suono.ferma(this); } return; }
            if (!arrivo) return;
            String nome = titolo;
            if (Build.VERSION.SDK_INT >= 31) {
                Person p = x.getParcelable("android.callPerson");
                if (p != null && p.getName() != null && persona(this, titolo, null) == null) nome = p.getName().toString();
            }
            String chi = persona(this, nome, null);
            if (chi == null || suonaGia(s, r, true)) return;
            chiamata = s.getKey();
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

    /** La notifica è di una chiamata che squilla (non in corso, non in uscita). */
    private boolean inArrivo(Notification n, Bundle x) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        int m = am == null ? AudioManager.MODE_NORMAL : am.getMode();
        if (m == AudioManager.MODE_IN_CALL || m == AudioManager.MODE_IN_COMMUNICATION) return false;
        int tipo = x.getInt("android.callType", 0); // 1 = in arrivo, 2 = in corso, 3 = filtrata
        if (tipo != 0) return tipo == 1;
        if (x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)) return false;
        return n.fullScreenIntent != null || (n.actions != null && n.actions.length >= 2);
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
