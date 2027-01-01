package it.andreaecristina.casa;

import android.app.Activity;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;

/**
 * Prossima sveglia a comparsa (tasto ⏰ del widget "A&C Comandi"): si cambia l'ora solo per quella volta.
 * - sveglia di A&C (turnario, volo, creata da qui): si sposta e basta;
 * - sveglia dell'Orologio: Android non lascia modificarla, quindi la nuova ora la fa suonare A&C e all'Orologio
 *   si chiede di spegnere la vecchia; poi si controlla che l'abbia fatto davvero, altrimenti lo si dice.
 */
public class SvegliaPopup extends Activity {

    int carta, inchiostro, muschio, confine, sangiovese;
    boolean scuro;
    LinearLayout scheda;
    TextView vOra, vQuando;
    SvegliaTurno.Prossima p;   // sveglia che si sta cambiando (null = nuova)
    int ora = 6, minuti = 30;
    boolean attesa = false;    // chiesto all'Orologio di spegnere la vecchia, in attesa della risposta
    final Handler h = new Handler(Looper.getMainLooper());

    private int dp(float v) { return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics())); }
    private GradientDrawable sfondo(int colore, float raggio, int bordo) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(colore); g.setCornerRadius(dp(raggio));
        if (bordo != 0) g.setStroke(dp(1), bordo);
        return g;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        scuro = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        carta = Color.parseColor(scuro ? "#1C2520" : "#F7F8F3");
        inchiostro = Color.parseColor(scuro ? "#E6EBE3" : "#1E2B25");
        muschio = Color.parseColor(scuro ? "#9BA89E" : "#59665D");
        confine = Color.parseColor(scuro ? "#2E3A33" : "#D2D7CA");
        sangiovese = Color.parseColor("#7A1F3D");

        FrameLayout radice = new FrameLayout(this);
        radice.setBackgroundColor(Color.parseColor("#73000000"));
        radice.setOnClickListener(v -> finish());
        scheda = new LinearLayout(this);
        scheda.setOrientation(LinearLayout.VERTICAL);
        scheda.setPadding(dp(16), dp(14), dp(16), dp(12));
        scheda.setBackground(sfondo(carta, 24, 0));
        scheda.setClickable(true);
        radice.addView(scheda, new FrameLayout.LayoutParams(Math.min(dp(340), getResources().getDisplayMetrics().widthPixels - dp(32)), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setContentView(radice);

        SvegliaTurno.Prossima q = null;
        long orig = getIntent().getLongExtra("orig", 0); // dalla domanda della sera prima: proprio quella sveglia
        long t = orig > 0 ? SvegliaTurno.oraAttuale(this, orig) : 0;
        if (t > System.currentTimeMillis()) {
            q = new SvegliaTurno.Prossima();
            q.t = t; q.orig = orig; q.nostra = true; q.tipo = "evento";
            q.nome = getIntent().getStringExtra("nome") == null ? "Diurno" : getIntent().getStringExtra("nome");
        }
        carica(q != null ? q : SvegliaTurno.prossima(this));
    }

    void carica(SvegliaTurno.Prossima quale) {
        p = quale;
        if (p != null) {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(p.t);
            ora = c.get(Calendar.HOUR_OF_DAY); minuti = c.get(Calendar.MINUTE);
        } else { ora = 6; minuti = 30; }
        disegna();
    }

    void disegna() {
        scheda.removeAllViews();
        testo(p == null ? "⏰ Nuova sveglia" : "⏰ Prossima sveglia", 18, inchiostro, true);
        if (p != null && !p.nome.isEmpty()) testo(p.nome, 17, inchiostro, true); // il titolo, per capire qual è
        testo(p == null ? "Suona una volta sola, in A&C" : p.origine(), 13, muschio, false);

        vOra = testo("", 52, inchiostro, true);
        vOra.setGravity(Gravity.CENTER);
        vOra.setPadding(0, dp(6), 0, 0);
        vOra.setOnClickListener(v -> new TimePickerDialog(this,
            scuro ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert,
            (tp, o, m) -> { ora = o; minuti = m; aggiornaOra(); }, ora, minuti, true).show());
        vQuando = testo("", 14, muschio, false);
        vQuando.setGravity(Gravity.CENTER);
        vQuando.setPadding(0, 0, 0, dp(8));
        aggiornaOra();

        LinearLayout r = riga();
        for (int d : new int[] { -15, -5, 5, 15 }) {
            final int passo = d;
            tasto(r, (d > 0 ? "+" : "−") + Math.abs(d), false, () -> {
                int tot = ((ora * 60 + minuti + passo) % 1440 + 1440) % 1440;
                ora = tot / 60; minuti = tot % 60; aggiornaOra();
            });
        }
        r = riga();
        if (p != null && p.nostra) tasto(r, "Non suonare", false, () -> {
            SvegliaTurno.sposta(this, p, 0);
            LuciWidget.avviso(getApplicationContext(), "Sveglia " + SvegliaTurno.giorno(p.t) + " tolta");
            chiudi();
        });
        tasto(r, p == null ? "Imposta" : "Salva", true, this::salva);

        long cal = SvegliaTurno.promemoriaCalendario(this);
        if (cal > 0) testo(SvegliaTurno.giorno(cal) + " alle " + SvegliaTurno.hhmm(cal) + " c'è un promemoria del calendario: finché non passa, le sveglie dell'Orologio dopo quell'ora qui non si vedono.", 12, muschio, false).setPadding(dp(4), dp(8), dp(4), 0);
        if (p != null) collegamento("+ Aggiungi un'altra sveglia", () -> carica(null));
        collegamento("Apri l'Orologio ›", this::apriOrologio);
    }

    /** Il momento scelto: stesso giorno della sveglia che si cambia; per una nuova, la prima volta che arriva quell'ora. */
    long scelta() {
        Calendar c = Calendar.getInstance();
        if (p != null) c.setTimeInMillis(p.t);
        c.set(Calendar.HOUR_OF_DAY, ora); c.set(Calendar.MINUTE, minuti); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        if (p == null && c.getTimeInMillis() <= System.currentTimeMillis()) c.add(Calendar.DAY_OF_YEAR, 1);
        return c.getTimeInMillis();
    }

    void aggiornaOra() {
        vOra.setText(String.format(java.util.Locale.ITALY, "%02d:%02d", ora, minuti));
        long t = scelta();
        String data = new java.text.SimpleDateFormat("EEEE d MMMM", java.util.Locale.ITALY).format(new java.util.Date(t));
        String g = SvegliaTurno.giorno(t);
        vQuando.setText(("oggi".equals(g) || "domani".equals(g) ? g + ", " : "") + data + (t <= System.currentTimeMillis() ? " · già passata" : ""));
    }

    void salva() {
        if (attesa) return;
        long t = scelta();
        if (t <= System.currentTimeMillis() + 5000) { LuciWidget.avviso(getApplicationContext(), "Quell'ora è già passata"); return; }
        if (p != null && t == p.t) { finish(); return; }
        if (p != null && p.nostra) { 
            SvegliaTurno.sposta(this, p, t);
            SvegliaTurno.Prossima q = SvegliaTurno.prossima(this);
            if (q != null && !q.nostra && q.t < t) primaAltra(t, q); else fatto(t);
            return;
        }
        // prima metto al sicuro la nuova, poi chiedo di spegnere la vecchia: nel dubbio suonano tutte e due
        SvegliaTurno.aggiungi(this, t, p != null && !p.nome.isEmpty() ? p.nome : "Sveglia");
        if (p == null) { fatto(t); return; }
        attesa = true;
        try {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(p.t);
            startActivity(ComandiTelefono.intentTogliSveglia(new org.json.JSONObject().put("ora", c.get(Calendar.HOUR_OF_DAY)).put("minuti", c.get(Calendar.MINUTE))));
        } catch (Exception e) { verifica(); return; }
        // se l'Orologio lavora senza mostrare niente la finestra può non passare da onResume
        h.postDelayed(() -> { if (hasWindowFocus()) verifica(); }, 3000);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (attesa) h.postDelayed(this::verifica, 1500);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!attesa) finish();
    }

    void verifica() {
        if (!attesa || isFinishing()) return;
        attesa = false;
        long t = scelta();
        if (!SvegliaTurno.ancoraNellOrologio(this, p.t)) { fatto(t); return; }
        ComandiWidget.aggiornaTutti(this);
        scheda.removeAllViews();
        testo("⚠️ Spegni la vecchia a mano", 18, inchiostro, true);
        testo("La nuova sveglia delle " + SvegliaTurno.hhmm(t) + " è impostata, ma quella delle " + SvegliaTurno.hhmm(p.t) + " risulta ancora accesa nell'Orologio: se non la spegni suonano tutte e due.", 14, muschio, false).setPadding(0, dp(6), 0, dp(10));
        LinearLayout r = riga();
        tasto(r, "Lascia così", false, this::finish);
        tasto(r, "Apri l'Orologio", true, this::apriOrologio);
    }

    /** Spostata la nostra, ma prima suona ancora quella di un'altra app: sembrerebbe che l'ora non sia cambiata. */
    void primaAltra(long t, SvegliaTurno.Prossima q) {
        ComandiWidget.aggiornaTutti(this);
        scheda.removeAllViews();
        testo("⚠️ C'è un'altra sveglia prima", 18, inchiostro, true);
        testo("Questa è spostata a " + SvegliaTurno.giorno(t) + " alle " + SvegliaTurno.hhmm(t) + ", ma " + SvegliaTurno.giorno(q.t) + " alle " + SvegliaTurno.hhmm(q.t)
            + " suona anche " + (q.nome.isEmpty() ? "quella" : "«" + q.nome + "»") + " dell'app " + q.app + ". Se non ti serve, spegnila lì.", 14, muschio, false).setPadding(0, dp(6), 0, dp(10));
        LinearLayout r = riga();
        tasto(r, "Lascia così", false, this::finish);
        tasto(r, "Apri l'Orologio", true, this::apriOrologio);
    }

    void fatto(long t) {
        LuciWidget.avviso(getApplicationContext(), "⏰ Sveglia " + SvegliaTurno.giorno(t) + " alle " + SvegliaTurno.hhmm(t));
        chiudi();
    }

    void chiudi() { ComandiWidget.aggiornaTutti(this); finish(); }

    void apriOrologio() {
        try { startActivity(ComandiTelefono.intentElencoSveglie()); }
        catch (Exception e) { LuciWidget.avviso(getApplicationContext(), "Nessuna app Orologio trovata"); }
        finish();
    }

    // ---------- pezzi della finestra ----------
    TextView testo(String s, float grandezza, int colore, boolean grassetto) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(grandezza); t.setTextColor(colore);
        if (grassetto) t.setTypeface(t.getTypeface(), Typeface.BOLD);
        scheda.addView(t);
        return t;
    }

    LinearLayout riga() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        scheda.addView(r);
        return r;
    }

    void tasto(LinearLayout r, String s, boolean pieno, Runnable azione) {
        TextView b = new TextView(this);
        b.setText(s); b.setGravity(Gravity.CENTER); b.setTextSize(15); b.setMaxLines(1);
        b.setTypeface(b.getTypeface(), Typeface.BOLD);
        b.setTextColor(pieno ? Color.WHITE : inchiostro);
        b.setBackground(sfondo(pieno ? sangiovese : carta, 14, pieno ? 0 : confine));
        b.setOnClickListener(v -> { v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); azione.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        r.addView(b, lp);
    }

    void collegamento(String s, Runnable azione) {
        TextView t = testo(s, 14, muschio, false);
        t.setPadding(dp(4), dp(10), dp(4), dp(6));
        t.setOnClickListener(v -> azione.run());
    }
}
