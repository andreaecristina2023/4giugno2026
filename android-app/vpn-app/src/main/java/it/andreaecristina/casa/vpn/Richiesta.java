package it.andreaecristina.casa.vpn;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Richiesta da A&C (solo app con la stessa firma):
 * { azione: "connetti"|"scollega", ritorno: "home"|"app" } oppure { azione: "tasto", cifre: "1", ritardo: ms }
 * (tocca le cifre sul tastierino della chiamata appena partita, per il prefisso sulle chiamate).
 */
public class Richiesta extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        String azione = i.getStringExtra("azione");
        Importanti.risveglia(c); // ogni volta che si apre A&C
        if ("importanti".equals(azione)) { // persone che si devono sentire sempre
            String conf = i.getStringExtra("conf");
            VpnAutomatico.prefs(c).edit().putString("importanti", conf == null ? "{}" : conf).apply();
            return;
        }
        if ("prova_importanti".equals(azione)) { 
            java.util.List<String> nomi = Importanti.nomi(c);
            String chi = nomi.isEmpty() ? "" : nomi.get(0);
            if ("chiamata".equals(i.getStringExtra("tipo"))) Suono.chiamata(c, chi); else Suono.messaggio(c, chi);
            return;
        }
        if ("prova_allerta".equals(azione)) { Suono.allerta(c, "Alert comando"); return; }
        if ("ferma_importanti".equals(azione)) { Suono.fermaTutto(c); return; }
        if ("tasto".equals(azione)) {
            String cifre = i.getStringExtra("cifre");
            long ritardo = i.getLongExtra("ritardo", 6000);
            VpnAutomatico.prefs(c).edit().putLong("diag_tasto_richiesta", System.currentTimeMillis()).putString("diag_tasto", "in attesa (" + cifre + " fra " + ritardo / 1000 + " s)").apply();
            VpnAutomatico s = VpnAutomatico.istanza;
            if (s == null) { VpnAutomatico.prefs(c).edit().putString("diag_tasto", "servizio Accessibilità non attivo").apply(); return; }
            s.tocca(cifre, ritardo);
            return;
        }
        if (!"connetti".equals(azione) && !"scollega".equals(azione)) return;
        VpnAutomatico.prefs(c).edit()
            .putString("richiesta", azione)
            .putLong("scade", System.currentTimeMillis() + 25000)
            .putString("ritorno", "app".equals(i.getStringExtra("ritorno")) ? "app" : "home")
            .putLong("diag_richiesta", System.currentTimeMillis()).putString("diag_azione", azione)
            .putString("diag_esito", "in attesa di FortiClient").remove("diag_schermata")
            .apply();
    }
}
