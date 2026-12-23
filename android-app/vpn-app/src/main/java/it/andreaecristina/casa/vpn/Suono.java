package it.andreaecristina.casa.vpn;

import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * Suono delle persone importanti sul canale della sveglia: si sente anche in silenzioso e con Non disturbare.
 * Alla fine rimette volume e Non disturbare com'erano. Tutto sul thread principale.
 */
final class Suono {
    private Suono() { }

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static MediaPlayer player;
    private static boolean squilla = false;
    private static int volumePrima = -1, volumeMesso = -1, filtroPrima = -1;

    /** Suoneria in continuo finché si risponde, si rifiuta o smette (al massimo un minuto). */
    static void chiamata(Context c) {
        final Context a = c.getApplicationContext();
        H.post(() -> { if (squilla) return; avvia(a, RingtoneManager.TYPE_RINGTONE, true); });
    }
    static void messaggio(Context c) {
        final Context a = c.getApplicationContext();
        H.post(() -> { if (squilla) return; avvia(a, RingtoneManager.TYPE_NOTIFICATION, false); });
    }
    static void ferma(Context c) {
        final Context a = c.getApplicationContext();
        H.post(() -> chiudi(a));
    }

    private static void avvia(Context c, int tipo, boolean continuo) {
        chiudi(c);
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        vibra(c, continuo);
        squilla = continuo;
        H.postDelayed(() -> chiudi(c), continuo ? 60000 : 12000); // chiudi() toglie i timer: niente code
        // durante una telefonata solo vibrazione
        if (am == null || am.getMode() == AudioManager.MODE_IN_CALL || am.getMode() == AudioManager.MODE_IN_COMMUNICATION) return;
        garantisci(c, am);
        Uri u = RingtoneManager.getActualDefaultRingtoneUri(c, tipo);
        if (!prova(c, u, continuo) && !prova(c, RingtoneManager.getValidRingtoneUri(c), continuo)) Importanti.diario(c, "suono non riproducibile");
    }

    private static boolean prova(Context c, Uri u, boolean continuo) {
        if (u == null) return false;
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            p.setDataSource(c, u);
            p.setLooping(continuo);
            if (!continuo) p.setOnCompletionListener(x -> chiudi(c));
            p.prepare();
            p.start();
            player = p;
            return true;
        } catch (Exception e) {
            p.release();
            return false;
        }
    }

    private static void vibra(Context c, boolean continuo) {
        Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null) return;
        long[] schema = continuo ? new long[] { 0, 800, 600 } : new long[] { 0, 250, 150, 250 };
        try {
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(schema, continuo ? 0 : -1), new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            else v.vibrate(schema, continuo ? 0 : -1);
        } catch (Exception e) { /* niente */ }
    }

    /** Volume sveglia almeno al 70%; se Non disturbare zittisce anche le sveglie, "solo sveglie" finché suona. */
    private static void garantisci(Context c, AudioManager am) {
        int max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM), v = am.getStreamVolume(AudioManager.STREAM_ALARM), minimo = Math.round(max * 0.7f);
        if (v < minimo) {
            try { am.setStreamVolume(AudioManager.STREAM_ALARM, minimo, 0); volumePrima = v; volumeMesso = minimo; } catch (Exception e) { /* niente */ }
        }
        Importanti s = Importanti.istanza;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (s == null || nm == null) return;
        try {
            int f = nm.getCurrentInterruptionFilter();
            boolean mute = f == NotificationManager.INTERRUPTION_FILTER_NONE;
            if (f == NotificationManager.INTERRUPTION_FILTER_PRIORITY && Build.VERSION.SDK_INT >= 28 && nm.isNotificationPolicyAccessGranted())
                mute = (nm.getNotificationPolicy().priorityCategories & NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS) == 0;
            if (mute) { s.requestInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS); filtroPrima = f; }
        } catch (Exception e) { /* niente */ }
    }

    private static void chiudi(Context c) {
        H.removeCallbacksAndMessages(null);
        squilla = false;
        if (player != null) { try { player.stop(); } catch (Exception e) { /* già fermo */ } player.release(); player = null; }
        Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null) v.cancel();
        if (volumePrima >= 0) {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            // se nel frattempo il volume è stato cambiato (tasti o altro modo) lo lascio com'è
            try { if (am != null && am.getStreamVolume(AudioManager.STREAM_ALARM) == volumeMesso) am.setStreamVolume(AudioManager.STREAM_ALARM, volumePrima, 0); } catch (Exception e) { /* niente */ }
            volumePrima = -1;
        }
        if (filtroPrima >= 0) {
            try { if (Importanti.istanza != null) Importanti.istanza.requestInterruptionFilter(filtroPrima); } catch (Exception e) { /* niente */ }
            filtroPrima = -1;
        }
    }
}
