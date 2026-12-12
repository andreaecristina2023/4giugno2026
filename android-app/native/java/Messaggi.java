package it.andreaecristina.casa;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

/**
 * WhatsApp e Telegram verso l'altra persona (numero da Dati personali, configurazione "comandi" → chiama)
 * e avviso «Arrivato!» a inizio turno (solo Andrea, programmato da TurnoAuto).
 */
public final class Messaggi {
    private Messaggi() {}

    static final String CANALE = "casa-arrivato";
    private static final int ID_AVVISO = 4242;

    /** { nome, tel } dell'altra persona, o null se manca il numero. */
    static JSONObject altro(Context c) {
        JSONObject ch = ComandiTelefono.configurazione(c).optJSONObject("chiama");
        if (ch == null) return null;
        String tel = ch.optString("tel", "").replaceAll("[^0-9+]", "");
        return tel.length() >= 6 ? ch : null;
    }

    /** Solo cifre con il prefisso internazionale, come vogliono wa.me e Telegram (senza +, 39 se manca). */
    static String cifre(String tel) {
        String t = tel == null ? "" : tel.replaceAll("[^0-9+]", "");
        if (t.startsWith("+")) return t.substring(1);
        if (t.startsWith("00")) return t.substring(2);
        return "39" + t;
    }

    /** Chat WhatsApp con il numero, con un testo già scritto (resta da toccare Invia). */
    static Intent whatsapp(Context c, String tel, String testo) {
        String u = "https://wa.me/" + cifre(tel) + (testo == null || testo.isEmpty() ? "" : "?text=" + Uri.encode(testo));
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(u));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // WhatsApp normale se c'è, altrimenti Business o il browser
        for (String pkg : new String[] { "com.whatsapp", "com.whatsapp.w4b" }) {
            Intent x = new Intent(i).setPackage(pkg);
            if (x.resolveActivity(c.getPackageManager()) != null) return x;
        }
        return i;
    }

    /** Chat Telegram con il numero (funziona se il numero è su Telegram ed è tra i contatti o visibile). */
    static Intent telegram(Context c, String tel) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?phone=" + cifre(tel)));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (i.resolveActivity(c.getPackageManager()) != null) return i;
        Intent w = new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/+" + cifre(tel)));
        w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return w;
    }

    /** Notifica con suono: «Sei in turno — invia Arrivato! a Cri». Un tocco apre WhatsApp col messaggio pronto. */
    static void avvisoArrivato(Context c) {
        JSONObject a = altro(c);
        if (a == null) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Uri suono = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CANALE) == null) {
            NotificationChannel ch = new NotificationChannel(CANALE, "Arrivato in turno", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("A inizio turno: manda «Arrivato!» su WhatsApp");
            ch.setSound(suono, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            ch.enableVibration(true);
            nm.createNotificationChannel(ch);
        }
        String nome = a.optString("nome", "");
        PendingIntent pi = PendingIntent.getActivity(c, 43, whatsapp(c, a.optString("tel"), "Arrivato!"),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CANALE) : new Notification.Builder(c);
        b.setSmallIcon(c.getResources().getIdentifier("ic_stat_casa", "drawable", c.getPackageName()))
                .setContentTitle("🚒 Sei in turno")
                .setContentText("Tocca per mandare «Arrivato!»" + (nome.isEmpty() ? "" : " a " + nome) + " su WhatsApp")
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(null, "Invia «Arrivato!»", pi).build())
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE);
        if (Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(4 * 3600 * 1000L);
        if (Build.VERSION.SDK_INT < 26) b.setSound(suono).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_VIBRATE);
        try { nm.notify(ID_AVVISO, b.build()); } catch (SecurityException e) { /* notifiche non concesse */ }
    }
}
