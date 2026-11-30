package it.andreaecristina.casa;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

import org.json.JSONObject;

/** Widget "A&C Luce": solo la luce scelta (★ o l'ultima usata nei colori). Il tocco passa dallo stesso comando del widget Comandi. */
public class LuceWidget extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        for (int id : ids) disegna(context, manager, id);
        final PendingResult pr = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(() -> { try { LuciWidget.riallinea(app); } finally { pr.finish(); } }).start();
    }

    static void disegnaTutti(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        for (int id : m.getAppWidgetIds(new ComponentName(c, LuceWidget.class))) disegna(c, m, id);
    }

    static void disegna(Context c, AppWidgetManager manager, int widgetId) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_luce);
        JSONObject luce = LuciWidget.prima(c);
        PendingIntent piApp = PendingIntent.getActivity(c, 130, new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (luce == null) {
            v.setTextViewText(R.id.l_icona, "💡");
            v.setTextViewText(R.id.l_nome, "Luci");
            v.setInt(R.id.l_luce, "setBackgroundResource", R.drawable.widget_tasto);
            v.setOnClickPendingIntent(R.id.l_luce, piApp);
            v.setOnClickPendingIntent(R.id.l_colori, piApp);
        } else {
            boolean on = luce.optBoolean("acceso"), online = luce.optBoolean("online", true);
            v.setTextViewText(R.id.l_icona, !online ? "⚠️" : on ? "💡" : "🔅");
            v.setTextViewText(R.id.l_nome, luce.optString("nome", "Luce"));
            v.setInt(R.id.l_luce, "setBackgroundResource", on ? R.drawable.widget_tasto_luce : R.drawable.widget_tasto);
            v.setOnClickPendingIntent(R.id.l_luce, ComandiWidget.comando(c, 31, "luce", null));
            Intent col = new Intent(c, LuciPopup.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
            v.setOnClickPendingIntent(R.id.l_colori, PendingIntent.getActivity(c, 131, col, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        manager.updateAppWidget(widgetId, v);
    }
}
