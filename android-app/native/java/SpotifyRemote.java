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
        h.post(() -> {
            try {
                SpotifyAppRemote.connect(c.getApplicationContext(), new ConnectionParams.Builder(id.trim()).setRedirectUri(REDIRECT).showAuthView(true).build(),
                    new Connector.ConnectionListener() {
                        @Override public void onConnected(SpotifyAppRemote r) { SpotifyAppRemote.disconnect(r); esito.fatto(null); }
                        @Override public void onFailure(Throwable t) { esito.fatto(spiega(t)); }
                    });
            } catch (Throwable t) { esito.fatto(spiega(t)); }
        });
    }

    /** Fa suonare uri (spotify:playlist:…, spotify:track:…). */
    static void suona(Context c, String uri, Esito esito) {
        String id = clientId(c);
        if (id.isEmpty()) { esito.fatto("Spotify non collegato"); return; }
        h.post(() -> {
            try {
                SpotifyAppRemote.connect(c.getApplicationContext(), new ConnectionParams.Builder(id).setRedirectUri(REDIRECT).showAuthView(false).build(),
                    new Connector.ConnectionListener() {
                        @Override public void onConnected(SpotifyAppRemote r) {
                            r.getPlayerApi().play(uri)
                                .setResultCallback(x -> { esito.fatto(null); h.postDelayed(() -> SpotifyAppRemote.disconnect(r), 15000); })
                                .setErrorCallback(t -> { esito.fatto(spiega(t)); SpotifyAppRemote.disconnect(r); });
                        }
                        @Override public void onFailure(Throwable t) { esito.fatto(spiega(t)); }
                    });
            } catch (Throwable t) { esito.fatto(spiega(t)); }
        });
    }

    static String spiega(Throwable t) {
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
