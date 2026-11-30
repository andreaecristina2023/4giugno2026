package it.andreaecristina.casa;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Chiamata allo script del foglio di casa dal codice nativo (widget). Dati in CapacitorStorage "scriptCasa": { url, chiave, chi }. */
public class ScriptCasa {

    static JSONObject conf(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE);
        try { JSONObject d = new JSONObject(p.getString("scriptCasa", "{}")); if (!d.optString("url").isEmpty()) return d; } catch (Exception ignored) { }
        try { return new JSONObject(p.getString("spotifyWeb", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    static boolean attivo(Context c) { return !conf(c).optString("url").isEmpty(); }

    /** Da chiamare in un thread. */
    static JSONObject chiama(Context c, JSONObject corpo) throws Exception {
        JSONObject d = conf(c);
        if (d.optString("url").isEmpty()) throw new Exception("Script del foglio non collegato");
        corpo.put("chiave", d.optString("chiave")).put("chi", d.optString("chi"));
        HttpURLConnection con = (HttpURLConnection) new URL(d.optString("url")).openConnection();
        con.setInstanceFollowRedirects(true);
        con.setConnectTimeout(15000); con.setReadTimeout(30000);
        con.setRequestMethod("POST"); con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "text/plain;charset=utf-8");
        try (OutputStream os = con.getOutputStream()) { os.write(corpo.toString().getBytes(StandardCharsets.UTF_8)); }
        int codice = con.getResponseCode();
        if (codice == 301 || codice == 302 || codice == 303 || codice == 307) {
            String dove = con.getHeaderField("Location");
            con.disconnect();
            con = (HttpURLConnection) new URL(dove).openConnection();
            con.setConnectTimeout(15000); con.setReadTimeout(30000);
            codice = con.getResponseCode();
        }
        if (codice != 200) throw new Exception("Lo script ha risposto " + codice);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = con.getInputStream()) { byte[] b = new byte[8192]; int k; while ((k = in.read(b)) > 0) out.write(b, 0, k); }
        con.disconnect();
        JSONObject r = new JSONObject(out.toString("UTF-8"));
        if (!r.optBoolean("ok")) throw new Exception(r.optString("errore", "Errore dallo script"));
        return r;
    }
}
