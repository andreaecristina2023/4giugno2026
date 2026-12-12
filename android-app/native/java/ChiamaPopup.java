package it.andreaecristina.casa;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

/**
 * Finestra a comparsa dal tasto 📞 del widget Rifiuti (nome sotto la cornetta):
 * tre tasti grandi per raggiungere l'altra persona — Chiama, WhatsApp, Telegram.
 */
public class ChiamaPopup extends Activity {

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }

    private GradientDrawable sfondo(int colore, float raggio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(colore);
        g.setCornerRadius(dp(raggio));
        return g;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final JSONObject a = Messaggi.altro(this);
        if (a == null) {
            Toast.makeText(this, "Manca il numero: A&C → Dati personali", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        final String tel = a.optString("tel").replaceAll("[^0-9+]", "");
        boolean scuro = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int carta = scuro ? Color.parseColor("#1C2520") : Color.parseColor("#F7F8F3");
        int inchiostro = scuro ? Color.parseColor("#E6EBE3") : Color.parseColor("#1E2B25");

        FrameLayout radice = new FrameLayout(this);
        radice.setBackgroundColor(Color.parseColor("#73000000"));
        radice.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });

        LinearLayout scheda = new LinearLayout(this);
        scheda.setOrientation(LinearLayout.VERTICAL);
        scheda.setPadding(dp(16), dp(16), dp(16), dp(10));
        scheda.setBackground(sfondo(carta, 24));
        scheda.setClickable(true);
        radice.addView(scheda, new FrameLayout.LayoutParams(Math.min(dp(320), getResources().getDisplayMetrics().widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView titolo = new TextView(this);
        titolo.setText(a.optString("nome", "Contatto"));
        titolo.setTextColor(inchiostro);
        titolo.setTextSize(17);
        titolo.setTypeface(titolo.getTypeface(), android.graphics.Typeface.BOLD);
        titolo.setPadding(dp(4), 0, 0, dp(10));
        scheda.addView(titolo);

        tasto(scheda, "📞  Chiama", Color.parseColor("#7A1F3D"), new Runnable() { @Override public void run() {
            boolean puo = checkSelfPermission(android.Manifest.permission.CALL_PHONE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
            avvia(new Intent(puo ? Intent.ACTION_CALL : Intent.ACTION_DIAL, android.net.Uri.fromParts("tel", tel, null)), "Telefono");
        } });
        tasto(scheda, "💬  WhatsApp", Color.parseColor("#1F8A4C"), new Runnable() { @Override public void run() {
            avvia(Messaggi.whatsapp(ChiamaPopup.this, tel, ""), "WhatsApp");
        } });
        tasto(scheda, "✈️  Telegram", Color.parseColor("#2A8BC9"), new Runnable() { @Override public void run() {
            avvia(Messaggi.telegram(ChiamaPopup.this, tel), "Telegram");
        } });

        setContentView(radice);
    }

    private void tasto(LinearLayout dove, String testo, int colore, final Runnable azione) {
        TextView t = new TextView(this);
        t.setText(testo);
        t.setTextColor(Color.WHITE);
        t.setTextSize(17);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(16), dp(13), dp(16), dp(13));
        t.setBackground(sfondo(colore, 16));
        t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { azione.run(); } });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        dove.addView(t, lp);
    }

    private void avvia(Intent i, String app) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(i); } catch (Exception e) { Toast.makeText(this, app + " non trovato", Toast.LENGTH_SHORT).show(); }
        finish();
    }
}
