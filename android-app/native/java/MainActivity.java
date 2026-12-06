package it.andreaecristina.casa;

import android.content.Intent;
import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    /** Pagina da aprire chiesta da un widget (es. "tv"): la legge il sito all'avvio con AudioModi.prendiRotta. */
    static volatile String rottaInAttesa = null;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CasaWidgetPlugin.class);
        registerPlugin(AudioModiPlugin.class);
        rottaInAttesa = rottaDa(getIntent());
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String r = rottaDa(intent);
        if (r == null) return;
        rottaInAttesa = null;
        // app già aperta: cambio pagina subito
        try { getBridge().getWebView().post(() -> getBridge().getWebView().evaluateJavascript("location.hash='#" + r + "'", null)); }
        catch (Exception e) { rottaInAttesa = r; }
    }

    static String rottaDa(Intent i) {
        String r = i == null ? null : i.getStringExtra("rotta");
        return r != null && r.matches("[a-z]{2,20}") ? r : null;
    }
}
