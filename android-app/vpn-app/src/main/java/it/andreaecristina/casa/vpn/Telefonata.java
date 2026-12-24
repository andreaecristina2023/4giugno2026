package it.andreaecristina.casa.vpn;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.telephony.TelephonyManager;

/** Telefonate normali: Android dice che squilla e il numero (permessi Telefono e Registro chiamate). */
public class Telefonata extends BroadcastReceiver {
    private static boolean nostra = false;

    @Override
    public void onReceive(Context c, Intent i) {
        if (!TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(i.getAction())) return;
        String stato = i.getStringExtra(TelephonyManager.EXTRA_STATE);
        if (!TelephonyManager.EXTRA_STATE_RINGING.equals(stato)) { // risposta, rifiutata o finita
            if (nostra) { nostra = false; Suono.ferma(c); }
            return;
        }
        String numero = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
        String chi = numero == null ? null : Importanti.persona(c, null, numero);
        if (chi == null || suonaGia(c, numero)) return;
        nostra = true;
        Importanti.diario(c, "telefonata di " + chi);
        Suono.chiamata(c, chi);
    }

    private static boolean suonaGia(Context c, String numero) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (am == null || nm == null) return true;
        if (am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL || am.getStreamVolume(AudioManager.STREAM_RING) == 0) return false;
        int f = nm.getCurrentInterruptionFilter();
        if (f == NotificationManager.INTERRUPTION_FILTER_ALL || f == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) return true;
        if (f == NotificationManager.INTERRUPTION_FILTER_PRIORITY && Build.VERSION.SDK_INT >= 33) {
            try { return nm.matchesCallFilter(Uri.fromParts("tel", numero, null)); } catch (Exception e) { return false; }
        }
        return false;
    }
}
