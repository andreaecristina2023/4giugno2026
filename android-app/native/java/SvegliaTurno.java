package it.andreaecristina.casa;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Sveglie che seguono il turnario VVF (l'Orologio di Android non accetta sveglie in una data precisa).
 * L'app salva in CapacitorStorage, chiave "sveglieTurno": { attive, eventi: [ { t: ms, nome: "Diurno" } ] }.
 * Dal widget (SvegliaPopup): "svegliaCambi" { "ms originale": ms nuovo, 0 = non suonare } vale solo per quella volta,
 * "sveglieWidget" [ { t, nome } ] sono le sveglie create da lì (testi JSON: li legge anche il sito).
 * Una sola sveglia di sistema alla volta (setAlarmClock: esatta, anche in risparmio energetico); quando suona
 * avvia SvegliaSuono (notifica, suono scelto in loop, schermata SvegliaSchermo con Spegni / Posticipa 10 minuti).
 */
public class SvegliaTurno extends BroadcastReceiver {

    static final String SUONA = "it.andreaecristina.casa.SVEGLIA_SUONA";
    static final String SPEGNI = "it.andreaecristina.casa.SVEGLIA_SPEGNI";
    static final String POSTICIPA = "it.andreaecristina.casa.SVEGLIA_POSTICIPA";
    static final String ALBA = "it.andreaecristina.casa.SVEGLIA_ALBA";
    static final String CANALE = "casa-sveglie";
    static final int ID_NOTIFICA = 4242;

    static SharedPreferences prefs(Context c) { return ComandiTelefono.prefs(c); }

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction() == null ? "" : i.getAction();
        if (SUONA.equals(a)) {
            suona(c, i.getStringExtra("nome"), i.getLongExtra("t", System.currentTimeMillis()));
            prefs(c).edit().putLong("svegliaUltima", i.getLongExtra("t", 0)).remove("svegliaPosticipo").apply();
            programma(c);
        } else if (SPEGNI.equals(a)) {
            spegni(c);
        } else if (ALBA.equals(a)) {
            AlbaLuce.avvia(c, i.getLongExtra("t", System.currentTimeMillis() + 600000L)); // luce che si accende piano prima della sveglia
        } else if (POSTICIPA.equals(a)) {
            posticipa(c, i.getStringExtra("nome"));
        } else {
            programma(c); // riavvio del telefono o aggiornamento dell'app
        }
    }

    static void spegni(Context c) {
        SvegliaSuono.ferma(c);
    }

    static void posticipa(Context c, String nome) {
        spegni(c);
        long t = System.currentTimeMillis() + 10 * 60 * 1000L;
        prefs(c).edit().putLong("svegliaPosticipo", t).putString("svegliaPosticipoNome", nome == null ? "Sveglia" : nome).apply();
        programma(c);
    }

    /** Fa suonare la sveglia (servizio in primo piano con notifica e suono scelto). */
    static void suona(Context c, String nome, long t) {
        SvegliaSuono.avvia(c, nome == null || nome.isEmpty() ? "Sveglia" : nome, t);
    }

    /** La luce si accende solo con la sveglia del turno diurno (non smonto, voli, prova). */
    static boolean conLuce(String nome) { return nome != null && nome.startsWith("Diurno"); }

    /** Programma la prossima sveglia (eventi del turnario o posticipo). */
    static void programma(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        Intent i = new Intent(c, SvegliaTurno.class).setAction(SUONA);
        PendingIntent vecchia = PendingIntent.getBroadcast(c, 4200, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(vecchia);
        Intent ia = new Intent(c, SvegliaTurno.class).setAction(ALBA);
        am.cancel(PendingIntent.getBroadcast(c, 4210, ia, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));

        long ora = System.currentTimeMillis(), quando = -1, ultima = prefs(c).getLong("svegliaUltima", 0);
        String nome = "";
        String tipo = "";
        long orig = 0; // ora originale della sveglia scelta (prima di un cambio dal widget)
        long posticipo = prefs(c).getLong("svegliaPosticipo", 0);
        if (posticipo > ora) { quando = posticipo; orig = posticipo; tipo = "posticipo"; nome = prefs(c).getString("svegliaPosticipoNome", "Sveglia"); }
        JSONObject cambi = cambi(c);
        try {
            JSONObject conf = new JSONObject(prefs(c).getString("sveglieTurno", "{}"));
            JSONArray ev = conf.optBoolean("attive", false) ? conf.optJSONArray("eventi") : null;
            for (int k = 0; ev != null && k < ev.length(); k++) {
                JSONObject e = ev.optJSONObject(k);
                if (e == null) continue;
                long t0 = e.optLong("t"), t = cambi.optLong(String.valueOf(t0), t0);
                if (t > ora + 1000 && t != ultima && (quando < 0 || t < quando)) { quando = t; orig = t0; tipo = "evento"; nome = e.optString("nome", "Turno"); }
            }
        } catch (Exception e) { /* niente */ }
        JSONArray mie = delWidget(c);
        for (int k = 0; k < mie.length(); k++) {
            JSONObject e = mie.optJSONObject(k);
            long t = e == null ? 0 : e.optLong("t");
            if (t > ora + 1000 && t != ultima && (quando < 0 || t < quando)) { quando = t; orig = t; tipo = "widget"; nome = e.optString("nome", "Sveglia"); }
        }
        prefs(c).edit().putLong("svegliaProssima", Math.max(0, quando)).putString("svegliaProssimaNome", nome)
            .putLong("svegliaProssimaOrig", orig).putString("svegliaProssimaTipo", tipo).apply();
        if (quando < 0) return;

        i.putExtra("nome", nome).putExtra("t", quando);
        PendingIntent pi = PendingIntent.getBroadcast(c, 4200, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent apri = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent mostra = PendingIntent.getActivity(c, 4201, apri, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setAlarmClock(new AlarmManager.AlarmClockInfo(quando, mostra), pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, pi);
        }

        // luce "alba": parte qualche minuto prima (non per i posticipi)
        JSONObject luce = AlbaLuce.conf(c);
        long alba = quando - Math.max(1, luce.optInt("minuti", 10)) * 60000L;
        if ("alba".equals(luce.optString("modo")) && quando != posticipo && conLuce(nome) && alba > ora + 5000) {
            ia.putExtra("t", quando);
            PendingIntent pa = PendingIntent.getBroadcast(c, 4210, ia, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            try {
                if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alba, pa);
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alba, pa);
            } catch (SecurityException e) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alba, pa); }
        }
    }

    // ---------- prossima sveglia (widget Comandi e SvegliaPopup) ----------
    static class Prossima { long t; String nome = ""; boolean nostra; long orig; String tipo = ""; }

    static JSONObject cambi(Context c) { try { return new JSONObject(prefs(c).getString("svegliaCambi", "{}")); } catch (Exception e) { return new JSONObject(); } }
    static JSONArray delWidget(Context c) { try { return new JSONArray(prefs(c).getString("sveglieWidget", "[]")); } catch (Exception e) { return new JSONArray(); } }

    /** Sveglia di un'altra app (di solito l'Orologio) che Android dà come prossima; 0 se non c'è o se la prossima è di A&C. */
    static long diAltri(Context c) {
        try {
            AlarmManager.AlarmClockInfo a = ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).getNextAlarmClock();
            if (a == null || a.getTriggerTime() <= System.currentTimeMillis()) return 0;
            PendingIntent chi = a.getShowIntent();
            return chi != null && c.getPackageName().equals(chi.getCreatorPackage()) ? 0 : a.getTriggerTime();
        } catch (Exception e) { return 0; }
    }

    /** La prossima sveglia del telefono, di A&C o dell'Orologio; null se non ce ne sono. */
    static Prossima prossima(Context c) {
        SharedPreferences s = prefs(c);
        long mia = s.getLong("svegliaProssima", 0), altra = diAltri(c);
        if (mia <= System.currentTimeMillis()) mia = 0;
        if (mia == 0 && altra == 0) return null;
        Prossima p = new Prossima();
        p.nostra = mia > 0 && (altra == 0 || mia <= altra);
        p.t = p.nostra ? mia : altra;
        if (p.nostra) { p.nome = s.getString("svegliaProssimaNome", "Sveglia"); p.orig = s.getLong("svegliaProssimaOrig", mia); p.tipo = s.getString("svegliaProssimaTipo", "evento"); }
        return p;
    }

    /** Sposta una sveglia di A&C solo per quella volta (t = 0: non suona). */
    static void sposta(Context c, Prossima p, long t) {
        SharedPreferences.Editor e = prefs(c).edit();
        try {
            if ("posticipo".equals(p.tipo)) {
                if (t > 0) e.putLong("svegliaPosticipo", t); else e.remove("svegliaPosticipo");
            } else if ("widget".equals(p.tipo)) {
                JSONArray nuove = new JSONArray(), v = delWidget(c);
                for (int k = 0; k < v.length(); k++) { JSONObject x = v.optJSONObject(k); if (x != null && x.optLong("t") != p.orig) nuove.put(x); }
                if (t > 0) nuove.put(new JSONObject().put("t", t).put("nome", p.nome));
                e.putString("sveglieWidget", nuove.toString());
            } else {
                JSONObject v = cambi(c), nuovi = new JSONObject();
                long ieri = System.currentTimeMillis() - 2 * 86400000L;
                for (java.util.Iterator<String> i = v.keys(); i.hasNext(); ) { String k = i.next(); if (Long.parseLong(k) > ieri) nuovi.put(k, v.optLong(k)); }
                if (t == p.orig) nuovi.remove(String.valueOf(p.orig)); else nuovi.put(String.valueOf(p.orig), t);
                e.putString("svegliaCambi", nuovi.toString());
            }
        } catch (Exception x) { /* resta com'era */ }
        e.commit();
        programma(c);
    }

    /** Nuova sveglia di A&C, una volta sola. */
    static void aggiungi(Context c, long t, String nome) {
        JSONArray nuove = new JSONArray(), v = delWidget(c);
        try {
            for (int k = 0; k < v.length(); k++) { JSONObject x = v.optJSONObject(k); if (x != null && x.optLong("t") > System.currentTimeMillis() && x.optLong("t") != t) nuove.put(x); }
            nuove.put(new JSONObject().put("t", t).put("nome", nome));
        } catch (Exception e) { /* niente */ }
        prefs(c).edit().putString("sveglieWidget", nuove.toString()).commit();
        programma(c);
    }

    /** La sveglia dell'Orologio a quell'ora è ancora accesa? Tolgo un attimo la nostra, che altrimenti potrebbe coprirla. */
    static boolean ancoraNellOrologio(Context c, long t) {
        try {
            ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).cancel(PendingIntent.getBroadcast(c, 4200, new Intent(c, SvegliaTurno.class).setAction(SUONA), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            return diAltri(c) == t;
        } finally { programma(c); }
    }

    static String hhmm(long t) { return new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(new java.util.Date(t)); }

    /** "oggi", "domani" oppure il giorno breve ("ven 25"). */
    static String giorno(long t) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.ITALY);
        java.util.Calendar d = java.util.Calendar.getInstance();
        String g = f.format(new java.util.Date(t));
        if (g.equals(f.format(d.getTime()))) return "oggi";
        d.add(java.util.Calendar.DAY_OF_YEAR, 1);
        if (g.equals(f.format(d.getTime()))) return "domani";
        return new java.text.SimpleDateFormat("EEE d", java.util.Locale.ITALY).format(new java.util.Date(t));
    }
}
