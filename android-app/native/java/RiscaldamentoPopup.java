package it.andreaecristina.casa;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Telecomando della caldaia (tasto 🔥 del widget Comandi): stato, 1 h / 2 h / Spegni e termostato (T1, −, Auto, +, T2). */
public class RiscaldamentoPopup extends Activity {

    static String ip(Context c) { return c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).getString("caldaiaIp", "192.168.1.198"); }

    /** Legge lo stato dallo Shelly e lo salva per il widget. Da chiamare in un thread. */
    static JSONObject aggiorna(Context c) throws Exception {
        JSONObject st;
        try { st = Shelly.rpc(ip(c), "Switch.GetStatus?id=0"); }
        catch (Exception e) {
            if (!ScriptCasa.attivo(c)) throw e; // fuori casa: passa dallo Shelly Cloud tramite lo script
            st = ScriptCasa.chiama(c, new JSONObject().put("azione", "shelly_cloud_stato").put("disp", "caldaia")).getJSONObject("stato");
        }
        return salva(c, st);
    }

    /** Accende per sec secondi (0 = spegne), in casa diretto, fuori tramite cloud. Da chiamare in un thread. */
    static JSONObject comanda(Context c, int sec) throws Exception {
        if (sec > 0 && "estate".equals(TermostatoWidget.dati(c).optString("stagione"))) throw new Exception("☀️ Modalità estate: riscaldamento bloccato (cambiala in A&C → 🌡 Termostato)");
        try {
            Shelly.rpc(ip(c), sec > 0 ? "Switch.Set?id=0&on=true&toggle_after=" + sec : "Switch.Set?id=0&on=false");
        } catch (Exception e) {
            if (!ScriptCasa.attivo(c)) throw e;
            JSONObject r = ScriptCasa.chiama(c, new JSONObject().put("azione", "shelly_cloud").put("disp", "caldaia").put("on", sec > 0).put("sec", sec));
            return salva(c, r.getJSONObject("stato"));
        }
        return aggiorna(c);
    }

    static JSONObject salva(Context c, JSONObject st) {
        long fine = 0;
        if (st.optBoolean("output") && st.has("timer_started_at") && st.has("timer_duration"))
            fine = Math.round((st.optDouble("timer_started_at") + st.optDouble("timer_duration")) * 1000);
        c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).edit()
            .putString("caldaiaAccesa", String.valueOf(st.optBoolean("output"))).putString("caldaiaFine", String.valueOf(fine)).apply();
        return st;
    }

    // salvati come testo (Capacitor Preferences scrive solo stringhe)
    static boolean accesa(Context c) { try { return "true".equals(c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).getString("caldaiaAccesa", "false")); } catch (Exception e) { return false; } }
    static long fine(Context c) { try { return Long.parseLong(c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).getString("caldaiaFine", "0")); } catch (Exception e) { return 0; } }

    static String testo(Context c) {
        if (!accesa(c)) return "Spento · comanda il termostato";
        long fine = fine(c);
        if (fine <= 0) return "🔥 Acceso";
        long min = Math.max(0, (fine - System.currentTimeMillis()) / 60000);
        return "🔥 Acceso · ancora " + (min >= 60 ? (min / 60) + " h " + (min % 60) + " min" : min + " min");
    }

    final Handler ui = new Handler(Looper.getMainLooper());
    TextView stato;
    int carta, inchiostro, muschio, confine, sangiovese;

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }
    private GradientDrawable sfondo(int colore, float raggio, int bordo) {
        GradientDrawable g = new GradientDrawable(); g.setColor(colore); g.setCornerRadius(dp(raggio)); if (bordo != 0) g.setStroke(dp(1), bordo); return g;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean scuro = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        carta = scuro ? Color.parseColor("#1C2520") : Color.parseColor("#F7F8F3");
        inchiostro = scuro ? Color.parseColor("#E6EBE3") : Color.parseColor("#1E2B25");
        muschio = scuro ? Color.parseColor("#9BA89E") : Color.parseColor("#59665D");
        confine = scuro ? Color.parseColor("#2E3A33") : Color.parseColor("#D2D7CA");
        sangiovese = Color.parseColor("#7A1F3D");
        FrameLayout radice = new FrameLayout(this);
        radice.setBackgroundColor(Color.parseColor("#73000000"));
        radice.setOnClickListener(v -> finish());
        LinearLayout scheda = new LinearLayout(this);
        scheda.setOrientation(LinearLayout.VERTICAL);
        scheda.setPadding(dp(16), dp(14), dp(16), dp(14));
        scheda.setBackground(sfondo(carta, 24, 0));
        scheda.setClickable(true);
        radice.addView(scheda, new FrameLayout.LayoutParams(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(radice);

        TextView t = new TextView(this);
        t.setText("🔥 Riscaldamento"); t.setTextSize(18); t.setTextColor(inchiostro); t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        scheda.addView(t);
        stato = new TextView(this);
        stato.setText(testo(this)); stato.setTextSize(14); stato.setTextColor(muschio); stato.setPadding(0, dp(4), 0, dp(10));
        scheda.addView(stato);

        LinearLayout riga = new LinearLayout(this);
        riga.setOrientation(LinearLayout.HORIZONTAL);
        riga.addView(tasto("1 h", true, 3600), peso());
        riga.addView(tasto("2 h", true, 7200), peso());
        riga.addView(tasto("Spegni", false, 0), peso());
        scheda.addView(riga);

        // termostato (gira nello script del foglio con il sensore Shelly H&T)
        if (ScriptCasa.attivo(this)) {
            termo = new TextView(this);
            termo.setTextSize(14); termo.setTextColor(muschio); termo.setPadding(0, dp(14), 0, dp(8));
            scheda.addView(termo);
            LinearLayout r2 = new LinearLayout(this);
            r2.setOrientation(LinearLayout.HORIZONTAL);
            r2.addView(tastoTermo("−", -0.5), peso());
            autoTasto = tastoTermo("Auto", 0);
            r2.addView(autoTasto, peso());
            r2.addView(tastoTermo("+", 0.5), peso());
            scheda.addView(r2);
            // T1 / T2: temperatura fissa per la durata scelta in A&C, poi torna al programma
            LinearLayout r3 = new LinearLayout(this);
            r3.setOrientation(LinearLayout.HORIZONTAL); r3.setPadding(0, dp(8), 0, 0);
            t1Tasto = tastoPreset("t1"); t2Tasto = tastoPreset("t2");
            r3.addView(t1Tasto, peso()); r3.addView(t2Tasto, peso());
            scheda.addView(r3);
            mostraTermo(TermostatoWidget.dati(this));
            new Thread(() -> { try { JSONObject tr = TermostatoWidget.aggiorna(getApplicationContext(), false); ui.post(() -> mostraTermo(tr)); } catch (Exception e) { ui.post(() -> termo.setText("🌡 " + e.getMessage())); } }).start();
        }

        new Thread(() -> { try { aggiorna(getApplicationContext()); } catch (Exception e) { ui.post(() -> stato.setText(e.getMessage())); return; } ui.post(() -> { stato.setText(testo(this)); ComandiWidget.aggiornaTutti(getApplicationContext()); }); }).start();
    }

    TextView termo, autoTasto, t1Tasto, t2Tasto;

    TextView tastoPreset(String p) {
        TextView b = new TextView(this);
        b.setGravity(Gravity.CENTER); b.setTextSize(16); b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setOnClickListener(v -> {
            final Context app = getApplicationContext();
            termo.setText("…");
            new Thread(() -> {
                try { JSONObject t = TermostatoWidget.imposta(app, new JSONObject().put("preset", p)); ui.post(() -> { mostraTermo(t); stato.setText(testo(app)); ComandiWidget.aggiornaTutti(app); TermostatoWidget.disegnaTutti(app); }); }
                catch (Exception e) { ui.post(() -> termo.setText(e.getMessage())); }
            }).start();
        });
        return b;
    }

    void mostraTermo(JSONObject t) {
        if (termo == null || t == null) return;
        JSONObject u = t.optJSONObject("ultimo"), sonda = u != null ? u.optJSONObject("sonda") : null;
        String casa = sonda != null ? "🌡 In casa " + TermostatoWidget.gradi(sonda.optDouble("t")) + (sonda.has("misurata") && sonda.optDouble("misurata") != sonda.optDouble("t") ? " (misurati " + TermostatoWidget.gradi(sonda.optDouble("misurata")) + ")" : "") + (sonda.isNull("h") ? "" : " · " + sonda.optInt("h") + "%") : "🌡 Sensore: nessun dato";
        termo.setText(casa + "\n" + TermostatoWidget.riassunto(t));
        boolean on = t.optBoolean("attivo");
        autoTasto.setText(on ? "Auto ✓" : "Auto");
        autoTasto.setTextColor(on ? Color.WHITE : inchiostro);
        autoTasto.setBackground(sfondo(on ? sangiovese : carta, 16, on ? 0 : confine));
        JSONObject ob = t.optJSONObject("obiettivo");
        String attivo = ob != null && ob.optBoolean("manuale") && ob.optLong("fino") > System.currentTimeMillis() ? ob.optString("preset", "") : "";
        for (String p : new String[] { "t1", "t2" }) {
            TextView b = "t1".equals(p) ? t1Tasto : t2Tasto; if (b == null) continue;
            boolean sel = p.equals(attivo);
            String fino = sel ? " ✓ fino " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(new java.util.Date(ob.optLong("fino"))) : "";
            b.setText(p.toUpperCase() + "  " + TermostatoWidget.gradi(t.optDouble(p, "t1".equals(p) ? 21 : 18)) + fino);
            b.setTextColor(sel ? Color.WHITE : inchiostro);
            b.setBackground(sfondo(sel ? sangiovese : carta, 16, sel ? 0 : confine));
        }
    }

    TextView tastoTermo(String testo, double delta) {
        TextView b = new TextView(this);
        b.setText(testo); b.setGravity(Gravity.CENTER); b.setTextSize(delta == 0 ? 16 : 22); b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setTextColor(inchiostro); b.setBackground(sfondo(carta, 16, confine));
        b.setOnClickListener(v -> {
            final Context app = getApplicationContext();
            JSONObject req = new JSONObject();
            try {
                if (delta == 0) req.put("attivo", !TermostatoWidget.dati(app).optBoolean("attivo"));
                else { if (!TermostatoWidget.dati(app).optBoolean("attivo")) { termo.setText("Accendi prima Auto"); return; } req.put("delta", delta); }
            } catch (Exception ignored) { }
            termo.setText("…");
            new Thread(() -> {
                try { JSONObject t = TermostatoWidget.imposta(app, req); ui.post(() -> { mostraTermo(t); stato.setText(testo(app)); ComandiWidget.aggiornaTutti(app); }); }
                catch (Exception e) { ui.post(() -> termo.setText(e.getMessage())); }
            }).start();
        });
        return b;
    }

    LinearLayout.LayoutParams peso() { LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(54), 1); lp.setMargins(dp(3), 0, dp(3), 0); return lp; }

    TextView tasto(String testo, boolean caldo, int sec) {
        TextView b = new TextView(this);
        b.setText(testo); b.setGravity(Gravity.CENTER); b.setTextSize(17); b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        b.setTextColor(caldo ? Color.WHITE : inchiostro);
        b.setBackground(sfondo(caldo ? sangiovese : carta, 16, caldo ? 0 : confine));
        b.setOnClickListener(v -> {
            stato.setText("…");
            final Context app = getApplicationContext();
            new Thread(() -> {
                String msg;
                try {
                    JSONObject st = comanda(app, sec);
                    msg = testo(app) + (st.optBoolean("cloud") ? " (da fuori casa)" : "");
                } catch (Exception e) { msg = e.getMessage(); }
                final String m = msg;
                ui.post(() -> { stato.setText(m); ComandiWidget.aggiornaTutti(app); });
            }).start();
        });
        return b;
    }
}
