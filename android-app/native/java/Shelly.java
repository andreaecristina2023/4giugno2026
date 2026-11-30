package it.andreaecristina.casa;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Shelly Gen3 sul Wi-Fi di casa (API locale RPC: /rpc/Switch.Set, /rpc/Switch.GetStatus).
 * Uso: alimentazione della striscia LED comandata anche dai deviatori.
 * Dati in CapacitorStorage "shelly": { ip, luce: id della luce Tuya alimentata, nome }.
 */
public class Shelly {

    static JSONObject conf(Context c) {
        try { return new JSONObject(c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).getString("shelly", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    static void salva(Context c, JSONObject d) { c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).edit().putString("shelly", d.toString()).apply(); }

    /** Lo Shelly che alimenta questa luce, o null. */
    static String ipPer(Context c, String idLuce) {
        JSONObject d = conf(c);
        if (d.optString("ip").isEmpty()) return null;
        String l = d.optString("luce");
        return l.isEmpty() || l.equals(idLuce) ? d.optString("ip") : null;
    }

    static JSONObject rpc(String ip, String metodo) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL("http://" + ip + "/rpc/" + metodo).openConnection();
        con.setConnectTimeout(2500); con.setReadTimeout(3000);
        int cod;
        try { cod = con.getResponseCode(); } catch (Exception e) { throw new Exception("Lo Shelly non risponde su " + ip + " (sei sul Wi-Fi di casa?)"); }
        if (cod == 401) throw new Exception("Lo Shelly ha la password: toglila nell'app Shelly (Impostazioni → Autenticazione)");
        if (cod != 200) throw new Exception("Lo Shelly ha risposto " + cod);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = con.getInputStream()) { byte[] b = new byte[4096]; int k; while ((k = in.read(b)) > 0) out.write(b, 0, k); }
        con.disconnect();
        String t = out.toString("UTF-8").trim();
        return t.startsWith("{") ? new JSONObject(t) : new JSONObject();
    }

    static boolean acceso(String ip) throws Exception { return rpc(ip, "Switch.GetStatus?id=0").optBoolean("output"); }
    static void imposta(String ip, boolean on) throws Exception { rpc(ip, "Switch.Set?id=0&on=" + on); }
}
