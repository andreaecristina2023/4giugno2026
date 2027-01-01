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
    // la sera prima del diurno: "Confermi la sveglia o la anticipi di mezz'ora?"
    static final String CHIEDI = "it.andreaecristina.casa.SVEGLIA_CHIEDI";
    static final String CONFERMA = "it.andreaecristina.casa.SVEGLIA_CONFERMA";
    static final String ANTICIPA = "it.andreaecristina.casa.SVEGLIA_ANTICIPA";
    static final String CANALE_SERA = "casa-sveglia-sera";
    static final int ID_SERA = 4243;
    static final long MEZZORA = 30 * 60000L;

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
        } else if (CONFERMA.equals(a)) {
            long t = oraAttuale(c, i.getLongExtra("orig", 0));
            if (t > 0) esitoSera(c, "✓ Sveglia confermata", giorno(t) + " alle " + hhmm(t)); else togliSera(c);
        } else if (ANTICIPA.equals(a)) {
            anticipa(c, i.getLongExtra("orig", 0), i.getLongExtra("t", 0), i.getStringExtra("nome"));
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

    // ---------- domanda della sera prima del diurno ----------
    /** Ora a cui suonerà davvero la sveglia del turnario nata alle "orig"; 0 se è stata tolta. */
    static long oraAttuale(Context c, long orig) { return cambi(c).optLong(String.valueOf(orig), orig); }

    /** All'ora scelta (di solito le 21) della sera prima. */
    static long seraPrima(long t, String hhmm) {
        int o = 21, m = 0;
        try { String[] x = hhmm.split(":"); o = Integer.parseInt(x[0]); m = Integer.parseInt(x[1]); } catch (Exception e) { /* 21:00 */ }
        java.util.Calendar d = java.util.Calendar.getInstance();
        d.setTimeInMillis(t);
        d.add(java.util.Calendar.DAY_OF_YEAR, -1);
        d.set(java.util.Calendar.HOUR_OF_DAY, o); d.set(java.util.Calendar.MINUTE, m); d.set(java.util.Calendar.SECOND, 0); d.set(java.util.Calendar.MILLISECOND, 0);
        return d.getTimeInMillis();
    }

    /** Mostra la domanda se è il momento (una volta per sveglia, solo la sera prima) e programma la prossima. */
    private static void programmaSera(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = PendingIntent.getBroadcast(c, 4220, new Intent(c, SvegliaTurno.class).setAction(CHIEDI), PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.cancel(pi);
        long ora = System.currentTimeMillis(), prossima = -1, chiesta = prefs(c).getLong("svegliaChiesta", 0);
        boolean vale = false; // la sveglia della domanda già mostrata esiste ancora a quell'ora?
        try {
            JSONObject conf = new JSONObject(prefs(c).getString("sveglieTurno", "{}")), av = conf.optJSONObject("avviso");
            JSONArray ev = conf.optBoolean("attive", false) && av != null && av.optBoolean("on") ? conf.optJSONArray("eventi") : null;
            for (int k = 0; ev != null && k < ev.length(); k++) {
                JSONObject e = ev.optJSONObject(k);
                if (e == null || !conLuce(e.optString("nome"))) continue; // solo il diurno
                if (e.optLong("t") == chiesta) vale = true;
                long t0 = e.optLong("t"), t = oraAttuale(c, t0), sera = seraPrima(t0, av.optString("ora", "21:00"));
                if (t <= ora || prefs(c).getLong("svegliaChiesta", 0) == t0) continue; // tolta, passata o già chiesta
                if (sera > ora) { if (prossima < 0 || sera < prossima) prossima = sera; }
                else if ("domani".equals(giorno(t0))) { // è ora (o il telefono era spento), ma mai dopo mezzanotte
                    prefs(c).edit().putLong("svegliaChiesta", t0).apply();
                    chiedi(c, t0, t, e.optString("nome"));
                }
            }
            // ora del diurno cambiata nell'app dopo la domanda: quella vecchia sposterebbe una sveglia che non c'è più
            if (chiesta > 0 && !vale && prefs(c).getLong("svegliaChiesta", 0) == chiesta) { togliSera(c); prefs(c).edit().remove("svegliaChiesta").apply(); }
        } catch (Exception e) { /* niente domanda, la sveglia resta */ }
        if (prossima < 0) return;
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prossima, pi);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prossima, pi);
        } catch (SecurityException e) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, prossima, pi); }
    }

    private static Notification.Builder sera(Context c, NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANALE_SERA) == null) {
            NotificationChannel ch = new NotificationChannel(CANALE_SERA, "Sveglia del diurno, la sera prima", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Chiede se confermare o anticipare la sveglia del giorno dopo");
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CANALE_SERA) : new Notification.Builder(c).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        return b.setSmallIcon(c.getResources().getIdentifier("ic_stat_casa", "drawable", c.getPackageName())).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER);
    }

    private static void chiedi(Context c, long orig, long t, String nome) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        int f = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent si = PendingIntent.getBroadcast(c, 4221, new Intent(c, SvegliaTurno.class).setAction(CONFERMA).putExtra("orig", orig), f);
        PendingIntent prima = PendingIntent.getBroadcast(c, 4222, new Intent(c, SvegliaTurno.class).setAction(ANTICIPA).putExtra("orig", orig).putExtra("t", t).putExtra("nome", nome), f);
        PendingIntent apri = PendingIntent.getActivity(c, 4223, new Intent(c, SvegliaPopup.class).putExtra("orig", orig).putExtra("nome", nome)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK), f);
        Notification.Builder b = sera(c, nm).setContentTitle("⏰ Domani diurno: sveglia alle " + hhmm(t))
            .setContentText("La confermi o la anticipi di mezz'ora?").setContentIntent(apri)
            .addAction(new Notification.Action.Builder(null, "Conferma", si).build())
            .addAction(new Notification.Action.Builder(null, "Anticipa alle " + hhmm(t - MEZZORA), prima).build());
        if (Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(Math.max(60000, t - System.currentTimeMillis()));
        try { nm.notify(ID_SERA, b.build()); } catch (SecurityException e) { /* notifiche non concesse */ }
    }

    /** t = ora mostrata nella domanda: un secondo tocco non toglie un'altra mezz'ora. */
    private static void anticipa(Context c, long orig, long t, String nome) {
        long nuova = t - MEZZORA;
        if (orig <= 0 || nuova <= System.currentTimeMillis() + 60000) { togliSera(c); return; }
        Prossima p = new Prossima();
        p.t = t; p.orig = orig; p.nostra = true; p.tipo = "evento"; p.nome = nome == null ? "Diurno" : nome;
        sposta(c, p, nuova);
        ComandiWidget.aggiornaTutti(c);
        esitoSera(c, "⏰ Sveglia anticipata", giorno(nuova) + " alle " + hhmm(nuova));
    }

    /** La risposta prende il posto della domanda e sparisce dopo un minuto. */
    private static void esitoSera(Context c, String titolo, String testo) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification.Builder b = sera(c, nm).setContentTitle(titolo).setContentText(testo.substring(0, 1).toUpperCase(java.util.Locale.ITALY) + testo.substring(1)).setOnlyAlertOnce(true);
        if (Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(60000);
        try { nm.notify(ID_SERA, b.build()); } catch (SecurityException e) { /* notifiche non concesse */ }
    }
    static void togliSera(Context c) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(ID_SERA);
    }

    /** Programma la prossima sveglia (eventi del turnario o posticipo). */
    static void programma(Context c) {
        programmaSera(c);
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
    static class Prossima {
        long t; String nome = ""; boolean nostra; long orig; String tipo = "";
        String app = ""; // sveglie di altri: nome dell'app che la fa suonare

        /** Titolo corto per il tasto del widget: "Diurno", "Smonto", "✈ Volo …", il nome dato alla sveglia o l'app. */
        String breve() {
            if (!nostra) return nome.isEmpty() ? app : nome;
            if (nome.startsWith("Diurno")) return "Diurno";
            if (nome.startsWith("Smonto")) return "Smonto";
            return "widget".equals(tipo) && "Sveglia".equals(nome) ? "A&C" : nome;
        }

        /** Da dove viene, per la finestrella. */
        String origine() {
            if (!nostra) return "App " + app;
            if ("posticipo".equals(tipo)) return "Posticipata · A&C";
            if ("widget".equals(tipo)) return "Aggiunta dal widget · A&C";
            return nome.startsWith("Diurno") || nome.startsWith("Smonto") ? "Dal turnario · A&C" : "A&C";
        }
    }

    /**
     * Android non dice il titolo delle sveglie dell'Orologio: si conosce solo quello delle sveglie create da A&C
     * ("sveglieNomi" [ { ora, minuti, giorni, nome } ]), riconosciute da ora e giorno. Vuoto se non si sa.
     */
    static String titoloOrologio(Context c, long t) {
        try {
            java.util.Calendar d = java.util.Calendar.getInstance();
            d.setTimeInMillis(t);
            int g = (d.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7 + 1; // lun=1 … dom=7
            JSONArray l = new JSONArray(prefs(c).getString("sveglieNomi", "[]"));
            String unaVolta = "";
            for (int k = 0; k < l.length(); k++) {
                JSONObject x = l.optJSONObject(k);
                if (x == null || x.optInt("ora", -1) != d.get(java.util.Calendar.HOUR_OF_DAY) || x.optInt("minuti", -1) != d.get(java.util.Calendar.MINUTE)) continue;
                JSONArray gg = x.optJSONArray("giorni");
                if (gg == null || gg.length() == 0) { unaVolta = x.optString("nome", ""); continue; }
                for (int j = 0; j < gg.length(); j++) if (gg.optInt(j) == g) return x.optString("nome", "");
            }
            return unaVolta;
        } catch (Exception e) { return ""; }
    }

    /** Nome dell'app che ha messo la prossima sveglia di Android (Orologio, Calendario…). */
    static String appDiAltri(Context c) {
        try {
            String pk = ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).getNextAlarmClock().getShowIntent().getCreatorPackage();
            android.content.pm.PackageManager pm = c.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pk, 0)).toString();
        } catch (Exception e) { return "Orologio"; }
    }

    static JSONObject cambi(Context c) { try { return new JSONObject(prefs(c).getString("svegliaCambi", "{}")); } catch (Exception e) { return new JSONObject(); } }
    static JSONArray delWidget(Context c) { try { return new JSONArray(prefs(c).getString("sveglieWidget", "[]")); } catch (Exception e) { return new JSONArray(); } }

    /** Sveglia di un'altra app (di solito l'Orologio) che Android dà come prossima; 0 se non c'è o se la prossima è di A&C. */
    static long diAltri(Context c) {
        try {
            AlarmManager.AlarmClockInfo a = ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).getNextAlarmClock();
            if (a == null || a.getTriggerTime() <= System.currentTimeMillis()) return 0;
            PendingIntent chi = a.getShowIntent();
            String pk = chi == null || chi.getCreatorPackage() == null ? "" : chi.getCreatorPackage();
            return c.getPackageName().equals(pk) || calendario(pk) ? 0 : a.getTriggerTime();
        } catch (Exception e) { return 0; }
    }

    /** I promemoria del calendario passano dallo stesso elenco di Android, ma non sono sveglie ("Spazio di archiviazione in Calendario"). */
    static boolean calendario(String pk) { return pk.contains("calendar"); }

    /** Ora del promemoria del calendario che Android dà come prossima sveglia, 0 se non è un promemoria: le sveglie dell'Orologio dopo non si vedono. */
    static long promemoriaCalendario(Context c) {
        try {
            AlarmManager.AlarmClockInfo a = ((AlarmManager) c.getSystemService(Context.ALARM_SERVICE)).getNextAlarmClock();
            return a != null && a.getTriggerTime() > System.currentTimeMillis() && calendario(a.getShowIntent().getCreatorPackage()) ? a.getTriggerTime() : 0;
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
        else { p.app = appDiAltri(c); p.nome = titoloOrologio(c, altra); }
        return p;
    }

    /** Sposta una sveglia di A&C solo per quella volta (t = 0: non suona). */
    static void sposta(Context c, Prossima p, long t) {
        if (p.orig == prefs(c).getLong("svegliaChiesta", 0)) togliSera(c); // la domanda della sera ha già avuto risposta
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
