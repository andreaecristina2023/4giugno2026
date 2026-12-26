package it.andreaecristina.casa.vpn;

import java.text.Normalizer;
import java.util.Locale;

/** Confronto di nomi della rubrica e numeri di telefono (senza dipendenze da Android). */
final class Persone {
    private Persone() { }

    /** "Cri ❤️ (3 messaggi)" → "cri": minuscole, senza accenti, emoji e parentesi finali. */
    static String nome(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s*\\([^)]*\\)\\s*:?\\s*$", "");
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return t.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().toLowerCase(Locale.ROOT);
    }

    /**
     * nomi = uno o più nomi separati da virgola, come sono salvati in rubrica (asterischi ed emoji non contano).
     * Con almeno due parole basta l'inizio: "Cristina ***Vi***" vale per "Cristina ***Vi*** Cognome", non per un'altra Cristina.
     */
    static boolean stessoNome(String visto, String nomi) {
        String v = nome(visto);
        if (v.isEmpty() || nomi == null) return false;
        for (String x : nomi.split(",")) {
            String n = nome(x);
            if (v.equals(n) || (n.contains(" ") && v.startsWith(n + " "))) return true;
        }
        return false;
    }

    /** Il titolo della notifica contiene il nome della chat, senza badare a maiuscole, spazi e trattini. */
    static boolean stessaChat(String visto, String chat) {
        String v = nome(visto).replace(" ", ""), c = nome(chat).replace(" ", "");
        return !c.isEmpty() && v.contains(c);
    }

    private static final java.util.regex.Pattern ARRIVO = java.util.regex.Pattern.compile("in arrivo|in entrata|incoming|sta (video)?chiamando|is (video )?calling");
    /** Il testo di una notifica di chiamata dice che sta squillando ("Videochiamata in arrivo")? */
    static boolean diceInArrivo(String testo) { return testo != null && ARRIVO.matcher(testo.toLowerCase(Locale.ROOT)).find(); }

    private static final java.util.regex.Pattern RISPONDI = java.util.regex.Pattern.compile("rispond|accett|answer|accept");
    private static final java.util.regex.Pattern CHIUDI = java.util.regex.Pattern.compile("riaggan|riattacc|termin|chiudi|annulla|hang ?up|end call|^end$|cancel");
    private static final java.util.regex.Pattern USCITA = java.util.regex.Pattern.compile("in uscita|outgoing|squilla|ringing|in corso|ongoing|chiamata a |calling");
    /** 1 = in arrivo, -1 = in uscita o in corso, 0 = non si capisce. Testo e tasti di una notifica di chiamata. */
    static int verso(String testo, String[] tasti) {
        boolean chiudi = false;
        for (String x : tasti) {
            String t = x == null ? "" : x.trim().toLowerCase(Locale.ROOT);
            if (RISPONDI.matcher(t).find()) return 1; // solo chi riceve ha "Rispondi"
            if (CHIUDI.matcher(t).find()) chiudi = true;
        }
        if (diceInArrivo(testo)) return 1;
        return chiudi || (testo != null && USCITA.matcher(testo.toLowerCase(Locale.ROOT)).find()) ? -1 : 0;
    }

    /**
     * Chiamata VoIP che squilla qui? tipo = CallStyle (1 in arrivo), audio = modo audio (1 suoneria, 3 comunicazione).
     * Dal telefono di Andrea: WhatsApp in arrivo ha sempre tipo 1; in uscita tipo 0, audio 3 e un tasto solo.
     */
    static boolean arrivo(int tipo, int audio, int tasti, int verso, boolean schermo, boolean cronometro) {
        if (audio == 2) return false; // telefonata in corso
        if (tipo != 0) return tipo == 1;
        if (cronometro || audio == 3 || tasti == 1) return false;
        return verso > 0 || (verso == 0 && schermo);
    }

    private static final String[] PAROLE = { "videochiamata", "chiamata", "vocale", "in arrivo", "in entrata", "in corso", "in uscita", "squilla", "persa", "perse", "silenziat", "video call", "voice call", "call", "incoming", "ongoing", "ringing", "calling", "missed", "silenced" };
    /** Per la diagnosi: solo le parole note che parlano di chiamate, mai nomi o testo. */
    static String paroleChiamata(String testo) {
        String t = testo == null ? "" : testo.toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (String p : PAROLE) if (t.contains(p)) { b.append(b.length() > 0 ? "+" : "").append(p); t = t.replace(p, " "); }
        return b.toString();
    }

    /** Uguali le ultime 9 cifre: +39 333 1234567 = 3331234567. */
    static boolean stessoNumero(String a, String b) {
        String x = a == null ? "" : a.replaceAll("[^0-9]", ""), y = b == null ? "" : b.replaceAll("[^0-9]", "");
        if (x.length() < 8 || y.length() < 8) return false;
        int n = Math.min(9, Math.min(x.length(), y.length()));
        return x.substring(x.length() - n).equals(y.substring(y.length() - n));
    }
}
