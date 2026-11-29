package it.andreaecristina.casa;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.spotify.android.appremote.api.ConnectionParams;
import com.spotify.android.appremote.api.Connector;
import com.spotify.android.appremote.api.SpotifyAppRemote;

/**
 * Collegamento ufficiale con l'app Spotify (Spotify App Remote, serve Premium): fa suonare un brano o una playlist
 * anche a telefono bloccato. Il Client ID dell'app creata su developer.spotify.com è in CapacitorStorage "spotifyClientId".
 * Tutte le chiamate vanno fatte sul thread principale.
 */
public class SpotifyRemote {

    static final String REDIRECT = "aec-casa://spotify";
    static final Handler h = new Handler(Looper.getMainLooper());

    interface Esito { void fatto(String errore); } // errore null = tutto bene

    static String clientId(Context c) { return c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).getString("spotifyClientId", ""); }

    /** Prima volta: Spotify chiede di autorizzare A&C. */
    static void collega(Context c, String id, Esito esito) {
        c.getSharedPreferences("CapacitorStorage", Context.MODE_PRIVATE).edit().putString("spotifyClientId", id.trim()).apply();
        final boolean[] finito = { false };
        final Esito una = err -> { if (finito[0]) return; finito[0] = true; esito.fatto(err); };
        // Spotify deve essere avviato: lo apro un attimo, poi chiedo il collegamento (con la finestra di autorizzazione)
        try {
            android.content.Intent l = c.getPackageManager().getLaunchIntentForPackage("com.spotify.music");
            if (l == null) { una.fatto("Spotify non è installato"); return; }
        } catch (Exception ignored) { }
        h.postDelayed(() -> {
            try {
                SpotifyAppRemote.connect(c, new ConnectionParams.Builder(id.trim()).setRedirectUri(REDIRECT).showAuthView(true).build(),
                    new Connector.ConnectionListener() {
                        @Override public void onConnected(SpotifyAppRemote r) { SpotifyAppRemote.disconnect(r); una.fatto(null); }
                        @Override public void onFailure(Throwable t) { una.fatto(spiega(t)); }
                    });
            } catch (Throwable t) { una.fatto(spiega(t)); }
        }, 300);
        h.postDelayed(() -> una.fatto("Spotify non ha risposto: apri l'app Spotify (accedi e fai partire un brano), poi torna qui e premi di nuovo Collega"), 30000);
    }

    /** Dopo l'autorizzazione: verifica che il collegamento con l'app Spotify funzioni. */
    static void prova(Context c, Esito esito) {
        String id = clientId(c);
        final boolean[] finito = { false };
        final Esito una = err -> { if (finito[0]) return; finito[0] = true; esito.fatto(err); };
        h.post(() -> {
            try {
                // contesto dell'attività (non dell'applicazione): così Spotify può mostrare la richiesta di autorizzazione
                SpotifyAppRemote.connect(c, new ConnectionParams.Builder(id).setRedirectUri(REDIRECT).showAuthView(true).build(),
                    new Connector.ConnectionListener() {
                        @Override public void onConnected(SpotifyAppRemote r) {
                            // verifico subito che i comandi siano davvero autorizzati
                            r.getPlayerApi().getPlayerState()
                                .setResultCallback(x -> { SpotifyAppRemote.disconnect(r); una.fatto(null); })
                                .setErrorCallback(t -> { SpotifyAppRemote.disconnect(r); una.fatto(spiega(t)); });
                        }
                        @Override public void onFailure(Throwable t) { una.fatto(spiega(t)); }
                    });
            } catch (Throwable t) { una.fatto(spiega(t)); }
        });
        h.postDelayed(() -> una.fatto("Autorizzato, ma l'app Spotify non risponde: aprila, fai partire un brano e riprova"), 30000);
    }

    static SpotifyAppRemote aperto; // collegamento riusato

    /** Fa suonare uri (spotify:playlist:…, spotify:track:…). Risponde sempre entro 25 secondi, dicendo a che punto si è fermato. */
    static void suona(Context c, String uri, Esito esito) {
        String id = clientId(c);
        if (id.isEmpty()) { esito.fatto("Spotify non collegato"); return; }
        final boolean[] finito = { false };
        final String[] fase = { "collegamento all'app Spotify" };
        final Esito una = err -> { if (finito[0]) return; finito[0] = true; esito.fatto(err); };
        h.post(() -> {
            if (aperto != null && aperto.isConnected()) { gioca(aperto, uri, fase, una); return; }
            try {
                SpotifyAppRemote.connect(c, new ConnectionParams.Builder(id).setRedirectUri(REDIRECT).showAuthView(true).build(),
                    new Connector.ConnectionListener() {
                        @Override public void onConnected(SpotifyAppRemote r) { aperto = r; gioca(r, uri, fase, una); }
                        @Override public void onFailure(Throwable t) { aperto = null; una.fatto(spiega(t)); }
                    });
            } catch (Throwable t) { una.fatto(spiega(t)); }
        });
        h.postDelayed(() -> una.fatto("Spotify non ha risposto (fermo a: " + fase[0] + "). Apri Spotify, controlla che suoni su «Questo telefono» e riprova."), 25000);
    }

    static void gioca(SpotifyAppRemote r, String uri, String[] fase, Esito una) {
        fase[0] = "comando play inviato";
        try {
            r.getPlayerApi().play(uri)
                .setResultCallback(x -> una.fatto(null))
                .setErrorCallback(t -> { una.fatto(spiega(t)); });
        } catch (Throwable t) { una.fatto(spiega(t)); }
    }

    static String spiega(Throwable t) {
        String base = spiegaBase(t);
        String n = t == null ? "" : t.getClass().getSimpleName() + ": " + t.getMessage();
        return base + (n.isEmpty() ? "" : "\n\nDettaglio: " + n);
    }

    static String spiegaBase(Throwable t) {
        String n = t == null ? "" : t.getClass().getSimpleName() + " " + t.getMessage();
        if (n.contains("NotLoggedIn")) return "Spotify: accedi all'app Spotify sul telefono";
        if (n.contains("UserNotAuthorized") || n.contains("AUTHENTICATION")) return "Spotify: autorizzazione mancante (ricollega da A&C) o account non aggiunto in User Management";
        if (n.contains("CouldNotFindSpotifyApp")) return "Spotify non è installato";
        if (n.contains("OfflineMode")) return "Spotify è offline";
        if (n.contains("UnsupportedFeatureVersion") || n.contains("SpotifyRemoteServiceException")) return "Aggiorna l'app Spotify";
        if (n.contains("Premium") || n.contains("premium")) return "Serve Spotify Premium";
        return "Spotify: " + (t == null ? "errore" : t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
    }
}
