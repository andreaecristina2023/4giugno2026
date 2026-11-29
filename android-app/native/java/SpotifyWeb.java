package it.andreaecristina.casa;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Sveglia con Spotify tramite il servizio online (Web API) passando dallo script del foglio di casa:
 * lo script ha l'autorizzazione e dice a Spotify "suona questo brano su questo dispositivo" (telefono, Alexa…).
 * Dati in CapacitorStorage "spotifyWeb": { url, chiave, chi }.
 */
public class SpotifyWeb {

    static JSONObject conf(Context c) {
        try { return new JSONObject(c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).getString("spotifyWeb", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    static boolean attivo(Context c) { return !conf(c).optString("url").isEmpty(); }

    /** Da chiamare in un thread. Restituisce la risposta dello script ({ dispositivo, tipo }). */
    static JSONObject suona(Context c, String uri) throws Exception {
        JSONObject d = conf(c);
        JSONObject corpo = new JSONObject().put("azione", "spotify_suona").put("uri", uri).put("telefono", true)
            .put("chiave", d.optString("chiave")).put("chi", d.optString("chi"));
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
