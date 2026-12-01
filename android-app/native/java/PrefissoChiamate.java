package it.andreaecristina.casa;

import android.app.role.RoleManager;
import android.content.Context;
import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.telecom.TelecomManager;
import android.net.Uri;
import android.os.Build;
import android.telecom.CallRedirectionService;
import android.telecom.PhoneAccountHandle;
import android.telephony.TelephonyManager;

import org.json.JSONObject;

/**
 * Prefisso automatico sulle chiamate (solo telefono di Andrea, da attivare).
 * Android passa ogni chiamata in uscita a questo servizio (ruolo "Reindirizzamento chiamate", Android 10+):
 * se il prefisso è attivo, al numero italiano si toglie il +39 e si mette davanti il prefisso (es. 41460039).
 * Restano invariati: numeri di emergenza e brevi (112, 115, 1515…), numeri verdi (800, 803),
 * numeri esteri e quelli che hanno già il prefisso.
 * Dopo la risposta può digitare un suffisso (es. "1") dopo una o più pause (ogni pausa "," ≈ 2-3 s, dipende dal telefono).
 * Stato in SharedPreferences "CapacitorStorage", chiave "prefisso": { attivo: bool, prefisso: "41460039", suffisso: "1", pause: 1 }.
 */
public class PrefissoChiamate extends CallRedirectionService {

    static final String PREDEFINITO = "41460039";

    static SharedPreferences prefs(Context c) { return ComandiTelefono.prefs(c); }

    static JSONObject conf(Context c) {
        try {
            String s = prefs(c).getString("prefisso", null);
            return s == null ? new JSONObject() : new JSONObject(s);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static String prefisso(Context c) {
        String p = conf(c).optString("prefisso", "").replaceAll("[^0-9]", "");
        return p.isEmpty() ? PREDEFINITO : p;
    }

    /** Suffisso da digitare dopo la risposta ("" = nessuno). */
    static String suffisso(Context c) {
        JSONObject o = conf(c);
        return o.has("suffisso") ? o.optString("suffisso", "").replaceAll("[^0-9*#]", "") : "1";
    }

    static int pause(Context c) { return Math.max(1, Math.min(5, conf(c).optInt("pause", 1))); }

    static boolean andrea(Context c) { return ComandiTelefono.configurazione(c).optBoolean("andrea", false); }

    static boolean disponibile() { return Build.VERSION.SDK_INT >= 29; }

    /** A&C ha il ruolo di reindirizzamento chiamate? */
    static boolean ruolo(Context c) {
        if (!disponibile()) return false;
        RoleManager rm = c.getSystemService(RoleManager.class);
        return rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION) && rm.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION);
    }

    /** Il prefisso viene davvero aggiunto: interruttore acceso, telefono di Andrea e ruolo concesso. */
    static boolean attivo(Context c) { return conf(c).optBoolean("attivo", false) && andrea(c) && ruolo(c); }

    static void imposta(Context c, Boolean attivo, String prefisso) { imposta(c, attivo, prefisso, null, null); }

    static void imposta(Context c, Boolean attivo, String prefisso, String suffisso, Integer pause) {
        try {
            JSONObject o = conf(c);
            if (attivo != null) o.put("attivo", attivo.booleanValue());
            if (prefisso != null) {
                String p = prefisso.replaceAll("[^0-9]", "");
                o.put("prefisso", p.isEmpty() ? PREDEFINITO : p);
            }
            if (suffisso != null) o.put("suffisso", suffisso.replaceAll("[^0-9*#]", ""));
            if (pause != null) o.put("pause", Math.max(1, Math.min(5, pause.intValue())));
            prefs(c).edit().putString("prefisso", o.toString()).commit();
        } catch (Exception ignored) { }
    }

    static JSONObject stato(Context c) {
        JSONObject o = new JSONObject();
        try {
            o.put("disponibile", disponibile());
            o.put("ruolo", ruolo(c));
            o.put("acceso", conf(c).optBoolean("attivo", false));
            o.put("attivo", attivo(c));
            o.put("prefisso", prefisso(c));
            o.put("suffisso", suffisso(c));
            o.put("pause", pause(c));
            o.put("permessoTelefono", permessoTelefono(c));
        } catch (Exception ignored) { }
        return o;
    }

    /**
     * Numero da chiamare con il prefisso, oppure null se va lasciato com'è.
     * Esempi (prefisso 41460039): +39 338 725 6343 → 414600393387256343; 0543 410853 → 414600390543410853; 112 → null; 800 123456 → null.
     */
    static String converti(Context c, String numero, String prefisso) {
        if (numero == null) return null;
        // numero con cifre già da digitare dopo la risposta (es. interno "…,23"): resta com'è
        if (numero.indexOf(',') >= 0 || numero.indexOf(';') >= 0 || numero.indexOf('p') >= 0 || numero.indexOf('w') >= 0) return null;
        String n = numero.replaceAll("[^0-9+*#]", "");
        if (n.isEmpty() || n.contains("*") || n.contains("#")) return null; // codici del telefono (es. *#06#)
        if (n.startsWith("+39")) n = n.substring(3);
        else if (n.startsWith("0039")) n = n.substring(4);
        else if (n.startsWith("+") || n.startsWith("00")) return null;        // numeri esteri
        if (n.startsWith(prefisso)) return null;                              // ha già il prefisso
        if (n.length() < 7) return null;                                      // 112, 113, 115, 118, 1515, 1530, 1522, 116117…
        if (n.startsWith("800") || n.startsWith("803")) return null;          // numeri verdi
        if (n.startsWith("1")) return null;                                   // numeri di pubblica utilità (1xx…)
        try {
            TelephonyManager tm = c.getSystemService(TelephonyManager.class);
            if (tm != null && Build.VERSION.SDK_INT >= 29 && tm.isEmergencyNumber(n)) return null;
        } catch (Exception ignored) { }
        return prefisso + n;
    }

    /** Pause + suffisso da digitare dopo la risposta (es. ",1"), "" se nessuno. */
    static String coda(Context c) {
        String suf = suffisso(c);
        if (suf.isEmpty()) return "";
        StringBuilder attesa = new StringBuilder();
        for (int i = 0; i < pause(c); i++) attesa.append(',');
        return attesa + suf;
    }

    static boolean permessoTelefono(Context c) { return c.checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED; }

    @Override
    public void onPlaceCall(Uri handle, PhoneAccountHandle initialPhoneAccount, boolean allowInteractiveResponse) {
        try {
            Context c = getApplicationContext();
            if (handle == null || !"tel".equals(handle.getScheme()) || !conf(c).optBoolean("attivo", false) || !andrea(c)) {
                placeCallUnmodified();
                return;
            }
            String nuovo = converti(c, handle.getSchemeSpecificPart(), prefisso(c));
            if (nuovo == null) { placeCallUnmodified(); return; }
            String coda = coda(c);
            if (coda.isEmpty() || !permessoTelefono(c)) {
                redirectCall(Uri.fromParts("tel", nuovo, null), initialPhoneAccount, false);
                return;
            }
            // Android toglie le cifre dopo la pausa ai numeri reindirizzati: annullo e richiamo io
            // "prefisso+numero,1". La nuova chiamata ripassa di qui, ha già il prefisso e parte così com'è,
            // con le cifre dopo la pausa (che il telefono digita da solo).
            final Uri conCoda = Uri.fromParts("tel", nuovo + coda, null);
            final PhoneAccountHandle account = initialPhoneAccount;
            cancelCall();
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                try {
                    TelecomManager tm = c.getSystemService(TelecomManager.class);
                    Bundle extra = new Bundle();
                    if (account != null) extra.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, account);
                    tm.placeCall(conCoda, extra);
                } catch (Exception e) {
                    android.widget.Toast.makeText(c, "Prefisso: chiamata non riuscita (" + e.getMessage() + ")", android.widget.Toast.LENGTH_LONG).show();
                }
            }, 600);
        } catch (Exception e) {
            placeCallUnmodified();
        }
    }
}
