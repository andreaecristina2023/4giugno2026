package it.andreaecristina.casa;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Widget "A&C Termostato": temperatura del sensore Shelly H&T e temperatura voluta; − e + la cambiano fino al prossimo
 * cambio di fascia. Il termostato gira nello script del foglio (termo_*), qui c'è solo l'ultima risposta (CapacitorStorage "termo").
 */
public class TermostatoWidget extends AppWidgetProvider {

    static final String AZIONE = "it.andreaecristina.casa.TERMO";

    static JSONObject dati(Context c) {
        try { return new JSONObject(c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).getString("termo", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    static void salva(Context c, JSONObject t) {
        if (t == null) return;
        android.content.SharedPreferences.Editor e = c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).edit().putString("termo", t.toString());
        JSONObject u = t.optJSONObject("ultimo"); // stato della caldaia visto dal termostato: vale anche per il tasto 🔥
        if (u != null && u.has("acceso") && u.optString("errore").isEmpty()) e.putString("caldaiaAccesa", String.valueOf(u.optBoolean("acceso"))).putString("caldaiaFine", String.valueOf(u.optLong("fine")));
        e.apply();
    }

    /** Rilegge dallo script (in un thread). */
    static JSONObject aggiorna(Context c, boolean giro) throws Exception {
        JSONObject r = ScriptCasa.chiama(c, new JSONObject().put("azione", "termo_stato").put("aggiorna", giro));
        salva(c, r.optJSONObject("termo"));
        return r.optJSONObject("termo");
    }
    static JSONObject imposta(Context c, JSONObject req) throws Exception {
        JSONObject r = ScriptCasa.chiama(c, req.put("azione", "termo_imposta"));
        salva(c, r.optJSONObject("termo"));
        return r.optJSONObject("termo");
    }

    static String gradi(double t) { return (t == Math.rint(t) ? String.valueOf((int) t) : String.format(java.util.Locale.ITALY, "%.1f", t)) + "°"; }

    /** Riga breve per widget e finestrella. */
    static String riassunto(JSONObject t) {
        if (t == null || !t.has("attivo")) return "Tocca per impostare";
        JSONObject u = t.optJSONObject("ultimo"), ob = t.optJSONObject("obiettivo");
        if ("estate".equals(t.optString("stagione"))) return "☀️ Estate";
        String s = !t.optBoolean("attivo") ? "Termostato spento" : "voluti " + (ob != null ? gradi(ob.optDouble("t")) : "--") + (ob != null && ob.optBoolean("manuale") ? " ✋" : "");
        // errore dell'ultimo controllo: lo segnalo senza nascondere lo stato della caldaia (riga sopra)
        if (u != null && !u.optString("errore").isEmpty()) s = "⚠️ " + s;
        return s;
    }

    /** Riga dello stato della caldaia: accesa (fino a…) / spenta, oppure non aggiornata se l'ultimo controllo è vecchio. */
    static String statoCaldaia(JSONObject t) {
        JSONObject u = t == null ? null : t.optJSONObject("ultimo");
        if (u == null || !u.has("acceso")) return "Caldaia: stato sconosciuto";
        long quando = u.optLong("quando"), fine = u.optLong("fine");
        if (quando > 0 && System.currentTimeMillis() - quando > 20 * 60000L) return "Caldaia: non aggiornato";
        if (!u.optBoolean("acceso") || (fine > 0 && fine < System.currentTimeMillis())) return "○ Caldaia spenta";
        if (fine > 0) { java.util.Calendar k = java.util.Calendar.getInstance(); k.setTimeInMillis(fine); return String.format(java.util.Locale.ITALY, "🔥 Accesa fino %02d:%02d", k.get(java.util.Calendar.HOUR_OF_DAY), k.get(java.util.Calendar.MINUTE)); }
        return "🔥 Caldaia accesa";
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) disegna(context, manager, id);
        if (!ScriptCasa.attivo(context)) return;
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(() -> { try { aggiorna(app, false); disegnaTutti(app); } catch (Exception ignored) { } finally { pr.finish(); } }).start();
    }

    static void disegnaTutti(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int id : m.getAppWidgetIds(new ComponentName(c, TermostatoWidget.class))) disegna(c, m, id);
        RifiutiWidget.aggiornaTutti(c); // il widget Rifiuti ha la stessa riga del termostato
    }

    private static PendingIntent tastoPreset(Context c, int codice, String preset) {
        Intent i = new Intent(c, TermostatoWidget.class).setAction(AZIONE).putExtra("preset", preset);
        return PendingIntent.getBroadcast(c, 140 + codice, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static PendingIntent tasto(Context c, int codice, double delta) {
        Intent i = new Intent(c, TermostatoWidget.class).setAction(AZIONE).putExtra("delta", delta);
        return PendingIntent.getBroadcast(c, 140 + codice, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void disegna(Context c, AppWidgetManager manager, int widgetId) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_termostato);
        riempi(c, v);
        manager.updateAppWidget(widgetId, v);
    }

    /** Termostato configurato (c'è almeno una risposta dello script)? */
    static boolean configurato(Context c) { return dati(c).has("attivo"); }

    /** Riempie la riga del termostato (layout widget_termostato_riga) in qualsiasi widget che la contiene. */
    static void riempi(Context c, RemoteViews v) {
        JSONObject t = dati(c), u = t.optJSONObject("ultimo"), sonda = u != null ? u.optJSONObject("sonda") : null;
        v.setTextViewText(R.id.t_temp, "🌡 " + (sonda != null ? gradi(sonda.optDouble("t")) + (sonda.isNull("h") ? "" : "  " + sonda.optInt("h") + "%") : "--°"));
        v.setTextViewText(R.id.t_info, riassunto(t));
        String st = statoCaldaia(t);
        v.setTextViewText(R.id.t_stato, st);
        boolean caldo = st.startsWith("🔥");
        v.setInt(R.id.t_centro, "setBackgroundResource", caldo ? R.drawable.widget_tasto_attivo : R.drawable.widget_tasto);
        Intent ri = new Intent(c, RiscaldamentoPopup.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        v.setOnClickPendingIntent(R.id.t_centro, PendingIntent.getActivity(c, 140, ri, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        v.setOnClickPendingIntent(R.id.t_meno, tasto(c, 1, -0.5));
        v.setOnClickPendingIntent(R.id.t_piu, tasto(c, 2, 0.5));
        // T1 / T2: temperatura fissa per la durata scelta in A&C; acceso = colorato
        JSONObject ob = t.optJSONObject("obiettivo");
        String attivo = ob != null && ob.optBoolean("manuale") && ob.optLong("fino") > System.currentTimeMillis() ? ob.optString("preset", "") : "";
        v.setTextViewText(R.id.t_t1_val, gradi(t.optDouble("t1", 21)));
        v.setTextViewText(R.id.t_t2_val, gradi(t.optDouble("t2", 18)));
        v.setInt(R.id.t_t1, "setBackgroundResource", "t1".equals(attivo) ? R.drawable.widget_tasto_attivo : R.drawable.widget_tasto);
        v.setInt(R.id.t_t2, "setBackgroundResource", "t2".equals(attivo) ? R.drawable.widget_tasto_attivo : R.drawable.widget_tasto);
        v.setOnClickPendingIntent(R.id.t_t1, tastoPreset(c, 3, "t1"));
        v.setOnClickPendingIntent(R.id.t_t2, tastoPreset(c, 4, "t2"));
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        super.onReceive(c, intent);
        if (!AZIONE.equals(intent.getAction())) return;
        final double delta = intent.getDoubleExtra("delta", 0);
        final String preset = intent.getStringExtra("preset");
        final Context app = c.getApplicationContext();
        JSONObject t = dati(app);
        if ("estate".equals(t.optString("stagione"))) { Toast.makeText(c, "☀️ Modalità estate: riscaldamento bloccato", Toast.LENGTH_LONG).show(); return; }
        if (preset != null) {
            // subito il tasto colorato (o spento, se era già attivo), poi lo script
            try {
                JSONObject ob = t.optJSONObject("obiettivo"); if (ob == null) { ob = new JSONObject(); t.put("obiettivo", ob); }
                boolean annulla = preset.equals(ob.optString("preset")) && ob.optBoolean("manuale") && ob.optLong("fino") > System.currentTimeMillis();
                if (annulla) ob.put("manuale", false).put("preset", "");
                else { double h = t.optDouble("durataT", 2); ob.put("t", t.optDouble(preset, 20)).put("manuale", true).put("preset", preset).put("fino", System.currentTimeMillis() + (long) (h * 3600000)); t.put("attivo", true); }
                salva(app, t); disegnaTutti(app);
                Toast.makeText(c, annulla ? "Torna al programma" : "🌡 " + gradi(t.optDouble(preset, 20)) + " per " + gradi(t.optDouble("durataT", 2)).replace("°", " h"), Toast.LENGTH_SHORT).show();
            } catch (Exception ignored) { }
            final PendingResult pr = goAsync();
            new Thread(() -> {
                try { imposta(app, new JSONObject().put("preset", preset)); }
                catch (Exception e) { LuciWidget.avviso(app, e.getMessage()); try { aggiorna(app, false); } catch (Exception ignored) { } }
                finally { new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { disegnaTutti(app); ComandiWidget.aggiornaTutti(app); }); pr.finish(); }
            }).start();
            return;
        }
        if (!t.optBoolean("attivo")) { Toast.makeText(c, "Accendi il termostato dalla finestrella (tocca al centro)", Toast.LENGTH_LONG).show(); return; }
        // subito il numero nuovo nel widget, poi lo script
        try { JSONObject ob = t.optJSONObject("obiettivo"); if (ob != null) { ob.put("t", ob.optDouble("t") + delta).put("manuale", true); salva(app, t); disegnaTutti(app); } } catch (Exception ignored) { }
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try { imposta(app, new JSONObject().put("delta", delta)); }
            catch (Exception e) { LuciWidget.avviso(app, e.getMessage()); try { aggiorna(app, false); } catch (Exception ignored) { } }
            finally { new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> { disegnaTutti(app); ComandiWidget.aggiornaTutti(app); }); pr.finish(); }
        }).start();
    }
}
