package it.andreaecristina.casa.vpn;

import android.app.NotificationManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.io.File;
import java.util.Locale;

/**
 * Suono delle persone importanti sul canale della sveglia: si sente anche in silenzioso e con Non disturbare.
 * La voce dice chi è ("Cri", "Mamma") prima della suoneria o dopo il suono del messaggio; se la voce manca il suono parte lo stesso.
 * Ogni persona può avere un suo suono per i messaggi (file copiato nell'app da Avvio).
 * Alla fine rimette volume e Non disturbare com'erano. Tutto sul thread principale.
 */
final class Suono {
    private Suono() { }

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static MediaPlayer player;
    private static TextToSpeech voce;
    private static boolean vocePronta = false, suonoFinito = false;
    private static AudioTrack silenzio;
    /** Messaggi: canale della musica (come il lettore, niente effetti del telefono sulle sveglie). Chiamate: sempre sveglia. */
    private static boolean musica = false;
    private static int flusso() { return musica ? AudioManager.STREAM_MUSIC : AudioManager.STREAM_ALARM; }
    static boolean suMusica(Context c) { return VpnAutomatico.prefs(c).getBoolean("messaggi_musica", true); }
    static boolean vibraMessaggi(Context c) { return VpnAutomatico.prefs(c).getBoolean("messaggi_vibra", true); }
    /** Pausa fra il volume alzato e il primo suono, in millisecondi. */
    private static final long PAUSA = 900;
    private static long voceDa = 0;
    private static boolean squilla = false;
    private static int volumePrima = -1, volumeMesso = -1, filtroPrima = -1;

    /** Suoneria in continuo finché si risponde, si rifiuta o smette (al massimo un minuto). */
    static void chiamata(Context c, String chi) {
        final Context a = c.getApplicationContext();
        H.post(() -> {
            if (squilla) return;
            if (allerta) allertaDopo = fraseAllerta; // la chiamata ha la precedenza, l'allerta si ripete dopo
            avvia(a, RingtoneManager.TYPE_RINGTONE, true, chi);
        });
    }
    static void messaggio(Context c, String chi) {
        final Context a = c.getApplicationContext();
        H.post(() -> { if (squilla) return; if (allerta) { messaggioDopo = chi; return; } avvia(a, RingtoneManager.TYPE_NOTIFICATION, false, chi); });
    }
    /** Messaggio letto: smette, ma non tocca una chiamata che squilla. */
    static void fermaMessaggio(Context c) {
        final Context a = c.getApplicationContext();
        H.post(() -> { if (!squilla && !allerta) chiudi(a); });
    }
    static void ferma(Context c) {
        final Context a = c.getApplicationContext();
        H.post(() -> { if (!allerta) termina(a); }); // un'allerta si sente sempre fino in fondo
    }
    /**
     * WhatsApp può togliere la notifica quando apre la schermata della chiamata, mentre sta ancora squillando:
     * finché l'audio è in modo suoneria continuo, poi ci pensa sorveglia().
     */
    static void notificaTolta(Context c) {
        final Context a = c.getApplicationContext();
        H.post(() -> {
            if (!squilla) return;
            boolean ancora = modo(a) == AudioManager.MODE_RINGTONE;
            Importanti.diarioSuono(a, ancora ? "notifica tolta ma squilla ancora: continuo" : "notifica tolta: smetto (audio " + modo(a) + ")");
            if (!ancora) termina(a);
        });
    }
    private static int modo(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        return am == null ? AudioManager.MODE_NORMAL : am.getMode();
    }
    /** Se il telefono era in modo suoneria e ne esce (risposto, rifiutato, finito) la suoneria smette. */
    private static void sorveglia(Context c, boolean visto, int fuori) {
        H.postDelayed(() -> {
            if (!squilla) return;
            boolean ora = modo(c) == AudioManager.MODE_RINGTONE;
            int f = visto && !ora ? fuori + 1 : 0;
            if (f >= 2) { Importanti.diarioSuono(c, "non squilla più: smetto (audio " + modo(c) + ")"); termina(c); return; }
            sorveglia(c, visto || ora, f);
        }, 400);
    }
    /** Dopo un paio di secondi scrive nella diagnosi se il suono sta davvero andando e a che volume. */
    private static void verifica(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        boolean va = false;
        try { va = player != null && player.isPlaying(); } catch (Exception e) { /* no */ }
        Importanti.diarioSuono(c, (va ? "sta suonando" : "NON suona") + " [audio " + modo(c) + (am == null ? "" : ", volume " + am.getStreamVolume(flusso()) + "/" + am.getStreamMaxVolume(flusso())
            + (am.isStreamMute(flusso()) ? " muto" : "")) + ", filtro " + (nm == null ? "?" : nm.getCurrentInterruptionFilter()) + "]");
    }

    /** Cinema: smette tutto, anche quello in attesa. */
    static void fermaTutto(Context c) {
        final Context a = c.getApplicationContext();
        H.post(() -> { allertaDopo = null; messaggioDopo = null; chiudi(a); });
    }

    // ---------- Allerta Comando: bip lungo, frase, bip ----------
    private static boolean allerta = false, attendeVoce = false, secondoFatto = false;
    private static String fraseAllerta, allertaDopo, messaggioDopo;
    private static AudioTrack bip;
    private static PowerManager.WakeLock sveglio;

    static void allerta(Context c, String frase) {
        final Context a = c.getApplicationContext();
        H.post(() -> { if (squilla) { allertaDopo = frase; return; } avviaAllerta(a, frase); });
    }

    private static void avviaAllerta(Context c, String frase) {
        chiudi(c);
        allerta = true;
        fraseAllerta = frase;
        musica = suMusica(c);
        try { // a schermo spento il processore non deve addormentarsi fra un suono e l'altro
            sveglio = ((PowerManager) c.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "aec:allerta");
            sveglio.acquire(20000);
        } catch (Exception e) { sveglio = null; }
        vibra(c, false);
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        // durante una telefonata solo vibrazione
        if (am == null || am.getMode() == AudioManager.MODE_IN_CALL || am.getMode() == AudioManager.MODE_IN_COMMUNICATION) { H.postDelayed(() -> termina(c), 1500); return; }
        voceAllerta(c, frase);
        H.postDelayed(() -> { garantisci(c, am); scalda(); }, 650);
        long bip1 = 650 + PAUSA;
        H.postDelayed(() -> bip(1100), bip1);
        H.postDelayed(() -> { attendeVoce = true; if (vocePronta) dici(frase); }, bip1 + 1250);
        H.postDelayed(() -> secondoBip(c), bip1 + 1250 + 5000); // se la voce manca o si blocca
    }

    private static void voceAllerta(Context c, String frase) {
        final TextToSpeech[] questa = new TextToSpeech[1];
        try {
            questa[0] = new TextToSpeech(c, esito -> H.post(() -> {
                if (voce == null || voce != questa[0]) return;
                if (esito != TextToSpeech.SUCCESS) { Importanti.diario(c, "voce non disponibile"); return; }
                voce.setLanguage(Locale.ITALIAN);
                voce.setAudioAttributes(new AudioAttributes.Builder().setUsage(musica ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                voce.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) { H.post(() -> { if (voce == questa[0]) secondoBip(c); }); }
                    @Override public void onError(String id) { H.post(() -> { if (voce == questa[0]) secondoBip(c); }); }
                });
                vocePronta = true;
                if (attendeVoce) dici(frase);
            }));
            voce = questa[0];
        } catch (Exception e) { voce = null; }
    }

    private static void secondoBip(Context c) {
        if (!allerta || secondoFatto) return;
        secondoFatto = true;
        bip(600);
        H.postDelayed(() -> termina(c), 1000);
    }

    /** Un bip di 1 kHz, con inizio e fine sfumati per non fare "clic". */
    private static void bip(int ms) {
        try {
            if (bip != null) { bip.release(); bip = null; }
            int hz = 44100, n = hz * ms / 1000, r = hz / 100;
            short[] onda = new short[n];
            for (int i = 0; i < n; i++) {
                double t = 2 * Math.PI * 1000 * i / hz, v = 0.8 * Math.sin(t) + 0.15 * Math.sin(3 * t);
                onda[i] = (short) (v * 30000 * Math.min(1.0, Math.min(i, n - 1 - i) / (double) r));
            }
            bip = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(musica ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(n * 2).build();
            bip.write(onda, 0, n);
            bip.play();
        } catch (Exception e) { /* resta la voce */ }
    }

    /** Chiude e fa partire quello che era rimasto in attesa (prima l'allerta, poi il messaggio). */
    private static void termina(Context c) {
        chiudi(c);
        if (allertaDopo != null) { String f = allertaDopo; allertaDopo = null; H.postDelayed(() -> avviaAllerta(c, f), 500); }
        else if (messaggioDopo != null) { String m = messaggioDopo; messaggioDopo = null; H.postDelayed(() -> avvia(c, RingtoneManager.TYPE_NOTIFICATION, false, m), 500); }
    }

    /** Suono dei messaggi scelto per questa persona (può non esistere). */
    static File fileDi(Context c, String chi) { return new File(c.getFilesDir(), "messaggio_" + Persone.nome(chi).replace(' ', '_')); }

    static boolean diceNome(Context c) { return VpnAutomatico.prefs(c).getBoolean("dice_nome", true); }

    private static void preparaVoce(Context c, String chi, boolean continuo) {
        if (chi == null || chi.isEmpty() || !diceNome(c)) return;
        final TextToSpeech[] questa = new TextToSpeech[1];
        try {
            questa[0] = new TextToSpeech(c, esito -> H.post(() -> {
                if (voce == null || voce != questa[0]) return; // nel frattempo ha smesso
                if (esito != TextToSpeech.SUCCESS) { Importanti.diario(c, "voce non disponibile"); return; }
                voce.setLanguage(Locale.ITALIAN);
                voce.setAudioAttributes(new AudioAttributes.Builder().setUsage(musica ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                vocePronta = true;
                if (continuo) {
                    // detto il nome parte la suoneria (se la voce tarda parte comunque, vedi avvia)
                    voce.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) { }
                        @Override public void onDone(String id) { H.post(() -> suoneria(c, chi)); }
                        @Override public void onError(String id) { H.post(() -> suoneria(c, chi)); }
                    });
                    H.postDelayed(() -> { if (player == null) dici(chi); }, Math.max(0, voceDa - SystemClock.uptimeMillis()));
                } else if (suonoFinito) dici(chi); // il suono è già finito, la voce era in ritardo
            }));
            voce = questa[0];
        } catch (Exception e) { voce = null; }
    }

    private static void dici(String chi) { try { voce.speak(chi, TextToSpeech.QUEUE_FLUSH, null, "chi"); } catch (Exception e) { /* niente */ } }

    /** Finito il suono del messaggio: dice il nome, poi rimette tutto com'era. */
    private static void finito(Context c, String chi) {
        if (player != null) { player.release(); player = null; }
        suonoFinito = true;
        if (voce == null) { chiudi(c); return; }
        if (vocePronta) dici(chi);
        H.postDelayed(() -> chiudi(c), 3000);
    }

    private static void avvia(Context c, int tipo, boolean continuo, String chi) {
        chiudi(c);
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        squilla = continuo;
        musica = !continuo && suMusica(c); // dopo chiudi(), che rimette il volume del canale di prima
        H.postDelayed(() -> { if (continuo) termina(c); else finito(c, chi); }, continuo ? 60000 : 30000); // chiudi() toglie i timer: niente code
        // durante una telefonata solo vibrazione
        // (una chiamata WhatsApp che squilla può già risultare "in comunicazione": vale solo se c'è un'altra conversazione)
        if (am == null || am.getMode() == AudioManager.MODE_IN_CALL
            || (am.getMode() == AudioManager.MODE_IN_COMMUNICATION && (!continuo || Importanti.staParlando()))) { vibra(c, continuo); return; }
        if (continuo) sorveglia(c, false, 0);
        if (continuo) { // volume, pausa, nome, poi suoneria e vibrazione insieme
            garantisci(c, am);
            scalda();
            voceDa = SystemClock.uptimeMillis() + PAUSA;
            preparaVoce(c, chi, true);
            // al massimo aspetto la voce due secondi e mezzo
            H.postDelayed(() -> suoneria(c, chi), voce == null ? PAUSA : PAUSA + 2500);
            return;
        }
        // vibrazione (mezzo secondo), volume, pausa, suono, nome: mai due cose insieme
        boolean vib = vibraMessaggi(c);
        int attesa = vib ? 650 : 0;
        if (vib) vibra(c, false);
        preparaVoce(c, chi, false);
        H.postDelayed(() -> { garantisci(c, am); scalda(); }, attesa);
        H.postDelayed(() -> {
            File suo = chi == null ? null : fileDi(c, chi);
            if (suo != null && suo.length() > 0 && prova(c, Uri.fromFile(suo), false, chi)) return;
            suona(c, tipo, false, chi);
        }, attesa + PAUSA);
    }

    /**
     * Un secondo e mezzo di silenzio sul canale della sveglia: l'altoparlante si accende e il volume appena alzato
     * si assesta qui, così il suono vero (che parte dopo PAUSA) si sente pieno dall'inizio.
     */
    private static void scalda() {
        try {
            int hz = 44100, campioni = hz * 3 / 2;
            silenzio = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(musica ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(campioni * 2).build();
            silenzio.write(new short[campioni], 0, campioni);
            silenzio.play();
        } catch (Exception e) { spegniSilenzio(); }
    }
    private static void spegniSilenzio() {
        if (silenzio != null) { try { silenzio.release(); } catch (Exception e) { /* niente */ } silenzio = null; }
    }

    /** Suoneria della chiamata, a volume pieno, una volta sola per chiamata. */
    private static void suoneria(Context c, String chi) {
        if (!squilla || player != null) return;
        vibra(c, true);
        suona(c, RingtoneManager.TYPE_RINGTONE, true, chi);
        H.postDelayed(() -> { if (squilla) verifica(c); }, 1500);
    }

    private static void suona(Context c, int tipo, boolean continuo, String chi) {
        Uri u = RingtoneManager.getActualDefaultRingtoneUri(c, tipo);
        if (!prova(c, u, continuo, chi) && !prova(c, RingtoneManager.getValidRingtoneUri(c), continuo, chi)) {
            Importanti.diario(c, "suono non riproducibile");
            if (!continuo) finito(c, chi); // almeno la voce
        }
    }

    private static boolean prova(Context c, Uri u, boolean continuo, String chi) {
        if (u == null) return false;
        MediaPlayer p = new MediaPlayer();
        try {
            p.setAudioAttributes(new AudioAttributes.Builder().setUsage(musica ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            p.setDataSource(c, u);
            p.setLooping(continuo);
            if (!continuo) p.setOnCompletionListener(x -> { if (x == player) finito(c, chi); });
            p.prepare();
            p.start();
            player = p;
            return true;
        } catch (Exception e) {
            p.release();
            return false;
        }
    }

    private static void vibra(Context c, boolean continuo) {
        Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null) return;
        long[] schema = continuo ? new long[] { 0, 800, 600 } : new long[] { 0, 200, 100, 200 };
        try {
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(schema, continuo ? 0 : -1), new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            else v.vibrate(schema, continuo ? 0 : -1);
        } catch (Exception e) { /* niente */ }
    }

    /** Volume del canale almeno al 70%; se Non disturbare zittisce anche le sveglie, "solo sveglie" finché suona. */
    private static void garantisci(Context c, AudioManager am) {
        int max = am.getStreamMaxVolume(flusso()), v = am.getStreamVolume(flusso()), minimo = Math.round(max * 0.7f);
        if (v < minimo) {
            try { am.setStreamVolume(flusso(), minimo, 0); volumePrima = v; volumeMesso = minimo; } catch (Exception e) { /* niente */ }
        }
        Importanti s = Importanti.istanza;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (s == null || nm == null) return;
        try {
            int f = nm.getCurrentInterruptionFilter();
            boolean mute = f == NotificationManager.INTERRUPTION_FILTER_NONE;
            if (f == NotificationManager.INTERRUPTION_FILTER_PRIORITY && Build.VERSION.SDK_INT >= 28 && nm.isNotificationPolicyAccessGranted())
                mute = (nm.getNotificationPolicy().priorityCategories & (musica ? NotificationManager.Policy.PRIORITY_CATEGORY_MEDIA : NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS)) == 0;
            if (mute) { s.requestInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS); filtroPrima = f; }
        } catch (Exception e) { /* niente */ }
    }

    private static void chiudi(Context c) {
        H.removeCallbacksAndMessages(null);
        squilla = false;
        allerta = false; attendeVoce = false; secondoFatto = false;
        if (bip != null) { bip.release(); bip = null; }
        if (sveglio != null) { try { if (sveglio.isHeld()) sveglio.release(); } catch (Exception e) { /* scaduto */ } sveglio = null; }
        if (player != null) { try { player.stop(); } catch (Exception e) { /* già fermo */ } player.release(); player = null; }
        vocePronta = false;
        suonoFinito = false;
        spegniSilenzio();
        if (voce != null) { try { voce.stop(); voce.shutdown(); } catch (Exception e) { /* niente */ } voce = null; }
        Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null) v.cancel();
        if (volumePrima >= 0) {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            // se nel frattempo il volume è stato cambiato (tasti o altro modo) lo lascio com'è
            try { if (am != null && am.getStreamVolume(flusso()) == volumeMesso) am.setStreamVolume(flusso(), volumePrima, 0); } catch (Exception e) { /* niente */ }
            volumePrima = -1;
        }
        if (filtroPrima >= 0) {
            try { if (Importanti.istanza != null) Importanti.istanza.requestInterruptionFilter(filtroPrima); } catch (Exception e) { /* niente */ }
            filtroPrima = -1;
        }
    }
}
