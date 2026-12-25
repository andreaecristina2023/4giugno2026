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

    /** nomi = uno o più nomi separati da virgola, come sono salvati in rubrica. */
    static boolean stessoNome(String visto, String nomi) {
        String v = nome(visto);
        if (v.isEmpty() || nomi == null) return false;
        for (String n : nomi.split(",")) if (v.equals(nome(n))) return true;
        return false;
    }

    /** Il titolo della notifica contiene il nome della chat, senza badare a maiuscole, spazi e trattini. */
    static boolean stessaChat(String visto, String chat) {
        String v = nome(visto).replace(" ", ""), c = nome(chat).replace(" ", "");
        return !c.isEmpty() && v.contains(c);
    }

    /** Uguali le ultime 9 cifre: +39 333 1234567 = 3331234567. */
    static boolean stessoNumero(String a, String b) {
        String x = a == null ? "" : a.replaceAll("[^0-9]", ""), y = b == null ? "" : b.replaceAll("[^0-9]", "");
        if (x.length() < 8 || y.length() < 8) return false;
        int n = Math.min(9, Math.min(x.length(), y.length()));
        return x.substring(x.length() - n).equals(y.substring(y.length() - n));
    }
}
