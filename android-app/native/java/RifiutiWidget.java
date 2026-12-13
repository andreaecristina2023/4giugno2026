package it.andreaecristina.casa;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * Widget trasparente "Rifiuti": mostra i bidoni da portare fuori stasera (o il prossimo ritiro).
 * Dati preparati dall'app in SharedPreferences "CapacitorStorage", chiave "widgetRifiuti":
 * { giorni: [ { data: "YYYY-MM-DD" (giorno del ritiro), frazioni: [ {n: "Umido", c: "#8A5A2B"} ], nota: "" } ] }
 */
public class RifiutiWidget extends AppWidgetProvider {

    // al massimo due bidoni
    private static final int[] BOX = { R.id.r_box1, R.id.r_box2 };
    private static final int[] BIN = { R.id.r_bin1, R.id.r_bin2 };
    private static final int[] NOME = { R.id.r_nome1, R.id.r_nome2 };
    private static final String[] GIORNI = { "dom", "lun", "mar", "mer", "gio", "ven", "sab" };

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) disegna(context, manager, id);
        // riga del termostato: rileggo lo stato dallo script (come il widget A&C Termostato)
        if (!ScriptCasa.attivo(context) || !TermostatoWidget.configurato(context)) return;
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(() -> { try { TermostatoWidget.aggiorna(app, false); TermostatoWidget.disegnaTutti(app); } catch (Exception ignored) { } finally { pr.finish(); } }).start();
    }

    public static void aggiornaTutti(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, RifiutiWidget.class));
        for (int id : ids) disegna(context, manager, id);
    }

    private static String iso(Calendar c) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ITALY).format(c.getTime());
    }

    private static String giornoPrima(String data) {
        try {
            Calendar c = Calendar.getInstance();
            c.setTime(new SimpleDateFormat("yyyy-MM-dd", Locale.ITALY).parse(data));
            c.add(Calendar.DAY_OF_MONTH, -1);
            return GIORNI[c.get(Calendar.DAY_OF_WEEK) - 1] + " " + c.get(Calendar.DAY_OF_MONTH);
        } catch (Exception e) {
            return data;
        }
    }

    private static String prima(String data) {
        try {
            Calendar c = Calendar.getInstance();
            c.setTime(new SimpleDateFormat("yyyy-MM-dd", Locale.ITALY).parse(data));
            c.add(Calendar.DAY_OF_MONTH, -1);
            return iso(c);
        } catch (Exception e) {
            return data;
        }
    }

    static void disegna(Context context, AppWidgetManager manager, int widgetId) {
        RemoteViews v = new RemoteViews(context.getPackageName(), R.layout.widget_rifiuti);

        Intent apri = new Intent(context, MainActivity.class);
        apri.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(context, 1, apri, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(R.id.r_radice, pi);

        Calendar c = Calendar.getInstance();
        int ora = c.get(Calendar.HOUR_OF_DAY);
        String oggi = iso(c);
        c.add(Calendar.DAY_OF_MONTH, 1);
        String domani = iso(c);

        String quando = "Nessun ritiro in vista";
        JSONObject scelto = null;
        // giorno al quale si riferisce il widget: oggi per «Stasera» e «Fuori adesso», la sera prima per gli altri
        String dataMostrata = oggi;
        JSONObject mappaEventi = null;
        try {
            SharedPreferences prefs = context.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE);
            String json = prefs.getString("widgetRifiuti", null);
            JSONObject radice = json == null ? null : new JSONObject(json);
            JSONArray giorni = radice == null ? null : radice.optJSONArray("giorni");
            mappaEventi = radice == null ? null : radice.optJSONObject("eventi");
            for (int i = 0; giorni != null && i < giorni.length(); i++) {
                JSONObject g = giorni.getJSONObject(i);
                String data = g.optString("data", "");
                if (ora < 5 && data.equals(oggi)) { scelto = g; quando = "Fuori adesso"; break; }
                if (data.equals(domani)) { scelto = g; quando = "Stasera fuori"; break; }
                if (data.compareTo(domani) > 0) { scelto = g; quando = "Fuori " + giornoPrima(data) + " sera"; dataMostrata = prima(data); break; }
            }
        } catch (Exception e) {
            scelto = null;
        }

        v.setTextViewText(R.id.r_quando, quando);
        int mostrati = 0;
        String nota = "";
        boolean staSera = scelto != null && (quando.equals("Stasera fuori") || quando.equals("Fuori adesso"));
        if (staSera) {
            JSONArray fr = scelto.optJSONArray("frazioni");
            nota = scelto.optString("nota", "");
            for (int i = 0; fr != null && i < fr.length() && mostrati < BOX.length; i++) {
                JSONObject f = fr.optJSONObject(i);
                if (f == null) continue;
                int colore;
                try { colore = Color.parseColor(f.optString("c", "#6B6F73")); } catch (Exception e) { colore = Color.GRAY; }
                v.setViewVisibility(BOX[mostrati], View.VISIBLE);
                v.setInt(BIN[mostrati], "setColorFilter", colore);
                v.setTextViewText(NOME[mostrati], f.optString("n", ""));
                mostrati++;
            }
        } else {
            // nulla da portare fuori stasera: cestini vuoti, sbiaditi
            for (int i = 0; i < BOX.length; i++) {
                v.setViewVisibility(BOX[i], View.VISIBLE);
                v.setInt(BIN[i], "setColorFilter", Color.parseColor("#9AA59C"));
                v.setFloat(BIN[i], "setAlpha", 0.35f);
                v.setTextViewText(NOME[i], "");
            }
            mostrati = BOX.length;
            if (scelto != null) v.setTextViewText(R.id.r_quando, "Fuori stasera: nulla");
            if (scelto == null) nota = "Apri l'app per aggiornare";
        }
        for (int i = mostrati; i < BOX.length; i++) v.setViewVisibility(BOX[i], View.GONE);
        CharSequence serv = TurniVVF.etichetta(context, Calendar.getInstance());
        if (serv != null) v.setTextViewText(R.id.r_servizio, serv);
        v.setViewVisibility(R.id.r_colonna_turno, serv == null ? View.GONE : View.VISIBLE);
        v.setViewVisibility(R.id.r_sep1, serv == null ? View.GONE : View.VISIBLE);
        if (scelto == null) v.setTextViewText(R.id.r_quando, "Apri A&C per aggiornare");
        // eventi (appuntamenti, pagamenti, viaggi) del giorno: un segnale che apre l'app
        int eventi = mappaEventi == null ? 0 : mappaEventi.optInt(dataMostrata, 0);
        if (eventi > 0) {
            v.setTextViewText(R.id.r_eventi, "● " + eventi + (eventi == 1 ? " evento" : " eventi"));
            v.setViewVisibility(R.id.r_eventi, View.VISIBLE);
            v.setOnClickPendingIntent(R.id.r_eventi, pi);
        } else {
            v.setViewVisibility(R.id.r_eventi, View.GONE);
        }
        v.setViewVisibility(R.id.r_nota, View.GONE);
        // 📞 chiama l'altra persona (numero da Dati personali, passato da A&C nella configurazione "comandi")
        JSONObject ch = ComandiTelefono.configurazione(context).optJSONObject("chiama");
        String tel = ch == null ? "" : ch.optString("tel", "").replaceAll("[^0-9+]", "");
        if (tel.length() >= 6) {
            boolean puo = context.checkSelfPermission(android.Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
            Intent chiama = new Intent(puo ? Intent.ACTION_CALL : Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", tel, null));
            chiama.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            int fl = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            v.setOnClickPendingIntent(R.id.r_chiama_tel, PendingIntent.getActivity(context, 7, chiama, fl));
            v.setOnClickPendingIntent(R.id.r_chiama_wa, PendingIntent.getActivity(context, 8, Messaggi.whatsapp(context, tel, ""), fl));
            v.setOnClickPendingIntent(R.id.r_chiama_tg, PendingIntent.getActivity(context, 9, Messaggi.telegram(context, tel), fl));
            String nome = ch.optString("nome", "");
            v.setTextViewText(R.id.r_chiama_nome, nome.isEmpty() ? "Chiama" : nome);
            v.setViewVisibility(R.id.r_colonna_chiama, View.VISIBLE);
            v.setViewVisibility(R.id.r_sep2, View.VISIBLE);
        } else {
            v.setViewVisibility(R.id.r_colonna_chiama, View.GONE);
            v.setViewVisibility(R.id.r_sep2, View.GONE);
        }
        // riga del termostato sotto (solo se il termostato è configurato in A&C)
        boolean termo = TermostatoWidget.configurato(context);
        v.setViewVisibility(R.id.t_riga, termo ? View.VISIBLE : View.GONE);
        if (termo) TermostatoWidget.riempi(context, v);
        manager.updateAppWidget(widgetId, v);
    }
}
