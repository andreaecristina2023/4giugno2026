package it.andreaecristina.casa;

import android.app.role.RoleManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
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
 * Suffisso (es. "1"): Android toglie le cifre dopo la pausa ai numeri reindirizzati, quindi lo "tocca" l'app
 * A&C VPN (Accessibilità) sul tastierino della chiamata, qualche secondo dopo l'avvio.
 * Stato in SharedPreferences "CapacitorStorage", chiave "prefisso": { attivo: bool, prefisso: "41460039", suffisso: "1", secondi: 6 }.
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

    /** Secondi dall'avvio della chiamata prima di toccare il suffisso. */
    static int secondi(Context c) { return Math.max(2, Math.min(30, conf(c).optInt("secondi", 6))); }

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

    static void imposta(Context c, Boolean attivo, String prefisso, String suffisso, Integer secondi) {
        try {
            JSONObject o = conf(c);
            if (attivo != null) o.put("attivo", attivo.booleanValue());
            if (prefisso != null) {
                String p = prefisso.replaceAll("[^0-9]", "");
                o.put("prefisso", p.isEmpty() ? PREDEFINITO : p);
            }
            if (suffisso != null) o.put("suffisso", suffisso.replaceAll("[^0-9*#]", ""));
            if (secondi != null) o.put("secondi", Math.max(2, Math.min(30, secondi.intValue())));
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
            o.put("secondi", secondi(c));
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

    /** Chiede ad A&C VPN di toccare il suffisso sul tastierino della chiamata dopo qualche secondo. */
    static void chiediTasto(Context c) {
        String suf = suffisso(c);
        if (suf.isEmpty()) return;
        try {
            Intent r = new Intent(ComandiTelefono.PKG_VPN + ".RICHIESTA");
            r.setComponent(new ComponentName(ComandiTelefono.PKG_VPN, ComandiTelefono.PKG_VPN + ".Richiesta"));
            r.putExtra("azione", "tasto").putExtra("cifre", suf).putExtra("ritardo", secondi(c) * 1000L);
            r.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            c.sendBroadcast(r, "it.andreaecristina.casa.permission.VPN");
        } catch (Exception ignored) { }
    }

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
            redirectCall(Uri.fromParts("tel", nuovo, null), initialPhoneAccount, false);
            chiediTasto(c);
        } catch (Exception e) {
            placeCallUnmodified();
        }
    }
}
