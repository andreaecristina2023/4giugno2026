package it.andreaecristina.casa.vpn;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Schermata dell'icona "A&C VPN": stato del servizio, diagnosi dell'ultimo tentativo, link all'Accessibilità. */
public class Avvio extends Activity {
    private static String ora(long t) { return t == 0 ? "mai" : new SimpleDateFormat("dd/MM HH:mm:ss", Locale.ITALY).format(new Date(t)); }

    @Override
    protected void onResume() {
        super.onResume();
        Importanti.risveglia(this);
        int p = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 20, getResources().getDisplayMetrics()));
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(p, p, p, p);
        TextView t = new TextView(this);
        t.setTextSize(16);
        boolean on = VpnAutomatico.attivo(this);
        t.setText(on
            ? "✓ VPN in un tocco è attiva.\n\nUsa il tasto VPN in A&C (Modi e comandi) o nel widget \"A&C Comandi\"."
            : "✗ Il servizio NON è attivo.\n\n1. In FortiClient spunta \"Salva password\" e collegati una volta a mano.\n2. Tocca qui sotto, poi Servizi installati → A&C · VPN in un tocco → attiva.");
        l.addView(t);
        Button b = new Button(this);
        b.setText(on ? "Impostazioni Accessibilità" : "Apri Accessibilità");
        b.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        l.addView(b);

        TextView ti = new TextView(this);
        ti.setTextSize(16);
        ti.setPadding(0, p, 0, 0);
        boolean not = Importanti.abilitato(this), tel = checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) == android.content.pm.PackageManager.PERMISSION_GRANTED
            && checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        ti.setText("SEMPRE RAGGIUNGIBILE\n" + (not ? "✓" : "✗") + " Accesso alle notifiche (messaggi e chiamate WhatsApp)\n" + (tel ? "✓" : "✗") + " Permessi Telefono e Registro chiamate (telefonate)");
        l.addView(ti);
        if (!not) {
            Button n = new Button(this);
            n.setText("Consenti accesso alle notifiche");
            n.setOnClickListener(v -> startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")));
            l.addView(n);
        }
        if (!tel) {
            Button n = new Button(this);
            n.setText("Consenti telefono e registro chiamate");
            n.setOnClickListener(v -> requestPermissions(new String[] { android.Manifest.permission.READ_PHONE_STATE, android.Manifest.permission.READ_CALL_LOG }, 1));
            l.addView(n);
        }

        SharedPreferences sp = VpnAutomatico.prefs(this);
        CheckBox voce = new CheckBox(this);
        voce.setText("Dice a voce chi è");
        voce.setTextSize(16);
        voce.setChecked(Suono.diceNome(this));
        voce.setOnCheckedChangeListener((x, si) -> sp.edit().putBoolean("dice_nome", si).apply());
        l.addView(voce);
        CheckBox vib = new CheckBox(this);
        vib.setText("Messaggi: vibra prima del suono");
        vib.setTextSize(16);
        vib.setChecked(Suono.vibraMessaggi(this));
        vib.setOnCheckedChangeListener((x, si) -> sp.edit().putBoolean("messaggi_vibra", si).apply());
        l.addView(vib);
        CheckBox mus = new CheckBox(this);
        mus.setText("Messaggi: suona come la musica (togli la spunta per suonare come la sveglia)");
        mus.setTextSize(16);
        mus.setChecked(Suono.suMusica(this));
        mus.setOnCheckedChangeListener((x, si) -> sp.edit().putBoolean("messaggi_musica", si).apply());
        l.addView(mus);
        for (String chi : Importanti.nomi(this)) {
            boolean suo = Suono.fileDi(this, chi).length() > 0;
            TextView n = new TextView(this);
            n.setTextSize(16);
            n.setPadding(0, p / 2, 0, 0);
            n.setText("Messaggi di " + chi + ": " + (suo ? sp.getString("suono_nome_" + Persone.nome(chi), "suono scelto") : "suono normale"));
            l.addView(n);
            LinearLayout r = new LinearLayout(this);
            Button s = new Button(this);
            s.setText("Scegli suono");
            s.setOnClickListener(v -> {
                sp.edit().putString("suono_per", chi).apply();
                try { startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*"), 2); }
                catch (Exception e) { Toast.makeText(this, "Nessuna app per scegliere i file", Toast.LENGTH_LONG).show(); }
            });
            r.addView(s);
            Button a = new Button(this);
            a.setText("▶ Prova");
            a.setOnClickListener(v -> Suono.messaggio(this, chi));
            r.addView(a);
            if (suo) {
                Button z = new Button(this);
                z.setText("Togli");
                z.setOnClickListener(v -> { Suono.fileDi(this, chi).delete(); onResume(); });
                r.addView(z);
            }
            l.addView(r);
        }

        TextView d = new TextView(this);
        d.setTextSize(13);
        d.setTextIsSelectable(true);
        d.setPadding(0, p, 0, 0);
        d.setText("DIAGNOSI (mandala se qualcosa non va)\nVersione: 26 dicembre, mattina\n"
            + "Servizio avviato: " + ora(sp.getLong("diag_servizio", 0)) + "\n"
            + "Ultima richiesta da A&C: " + ora(sp.getLong("diag_richiesta", 0)) + " (" + sp.getString("diag_azione", "-") + ")\n"
            + "Ultima schermata vista: " + sp.getString("diag_pacchetto", "-") + " alle " + ora(sp.getLong("diag_evento", 0)) + "\n"
            + "VPN adesso: " + (VpnAutomatico.vpnAttiva(this) ? "collegata" : "non collegata") + "\n"
            + "Esito: " + sp.getString("diag_esito", "-") + "\n"
            + "Sempre raggiungibile: " + ora(sp.getLong("diag_imp_ora", 0)) + " → " + sp.getString("diag_imp", "-") + "\n"
            + "Ascolto notifiche: " + (Importanti.istanza != null ? "attivo" : "FERMO") + " dal " + ora(sp.getLong("diag_ascolto", 0)) + "\n"
            + "Sempre raggiungibile è: " + (Importanti.conf(this).optBoolean("attivo") ? "acceso" : "SPENTO (o Cinema)") + "\n"
            + "Nomi cercati: " + Importanti.tuttiINomi(this) + "\n"
            + "Suono delle chiamate:\n" + sp.getString("diag_suono", "-") + "\n"
            + "Ultime notifiche di chiamata:\n" + sp.getString("diag_chiamate", "-") + "\n"
            + "Suffisso chiamate: " + ora(sp.getLong("diag_tasto_richiesta", 0)) + " → " + sp.getString("diag_tasto", "-") + "\n\n"
            + sp.getString("diag_schermata", ""));
        l.addView(d);
        ScrollView sc = new ScrollView(this);
        sc.addView(l);
        setContentView(sc);
    }

    /** Copio il file nell'app: così il suono resta anche se l'originale viene spostato o cancellato. */
    @Override
    protected void onActivityResult(int codice, int esito, Intent dati) {
        super.onActivityResult(codice, esito, dati);
        Uri u = dati == null ? null : dati.getData();
        String chi = VpnAutomatico.prefs(this).getString("suono_per", "");
        if (codice != 2 || esito != RESULT_OK || u == null || chi.isEmpty()) return;
        File f = Suono.fileDi(this, chi), nuovo = new File(getFilesDir(), "suono_in_arrivo");
        try {
            try (InputStream in = getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(nuovo)) {
                byte[] b = new byte[16384];
                for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
            }
            if (nuovo.length() == 0 || !nuovo.renameTo(f)) throw new Exception("copia non riuscita");
            String nome = "suono scelto";
            try (Cursor c = getContentResolver().query(u, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) nome = c.getString(0);
            } catch (Exception e) { /* resta il nome generico */ }
            VpnAutomatico.prefs(this).edit().putString("suono_nome_" + Persone.nome(chi), nome).apply();
        } catch (Exception e) {
            nuovo.delete();
            Toast.makeText(this, "Suono non salvato: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
