package br.uva.tcconibus;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;

import java.util.List;

/**
 * Escolher um ponto tocando no mapa. Para chegar rápido à região certa:
 * - busca por endereço no topo: o mapa vai até o lugar escolhido e já deixa
 *   o ponto marcado ali (dá para tocar em outro lugar para ajustar);
 * - botão de localização: o mapa vai até onde você está (ponto azul), sem
 *   marcar; você toca para escolher o ponto.
 */
public class EscolherNoMapaActivity extends AppCompatActivity {

    private static final double ZOOM_LUGAR = 17.5;

    private MapView mapa;
    private Marker marcador, voce;
    private GeoPoint escolhido;
    private Button btnConfirmar;
    private EditText campoBusca;
    private LinearLayout listaResultados;
    private View carregando;
    private final Handler tela = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String[]> pedirLocalizacao =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    r -> {
                        if (r.containsValue(Boolean.TRUE)) irParaMinhaLocalizacao();
                        else avisar("Sem permissão de localização. Use a busca ou o mapa.");
                    });

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        Mapa.configurar(this);
        setContentView(R.layout.activity_escolher_mapa);
        String titulo = getIntent().getStringExtra("titulo");
        if (titulo != null) {
            setTitle(titulo);
            ((TextView) findViewById(R.id.txtDicaMapa))
                    .setText(titulo + " Toque no mapa para marcar.");
        }

        mapa = findViewById(R.id.mapa);
        Mapa.preparar(mapa);
        btnConfirmar = findViewById(R.id.btnConfirmar);
        btnConfirmar.setEnabled(false);
        campoBusca = findViewById(R.id.campoBuscaMapa);
        listaResultados = findViewById(R.id.listaResultadosMapa);
        carregando = findViewById(R.id.carregandoMapa);

        // Começa onde já estava o ponto, se houver
        double lat = getIntent().getDoubleExtra("lat", Double.NaN);
        double lon = getIntent().getDoubleExtra("lon", Double.NaN);
        if (!Double.isNaN(lat) && !Double.isNaN(lon)) {
            GeoPoint p = new GeoPoint(lat, lon);
            mapa.getController().setZoom(16.0);
            mapa.getController().setCenter(p);
            marcar(p);
        }

        mapa.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) {
                fecharResultados();
                marcar(p);
                return true;
            }
            @Override public boolean longPressHelper(GeoPoint p) {
                fecharResultados();
                marcar(p);
                return true;
            }
        }));

        findViewById(R.id.btnVoltarMapa).setOnClickListener(v -> finish());
        findViewById(R.id.btnMinhaLocalizacaoMapa).setOnClickListener(v -> {
            fecharResultados();
            if (temPermissao()) irParaMinhaLocalizacao();
            else pedirLocalizacao.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION});
        });
        campoBusca.setOnEditorActionListener((v, acao, evento) -> {
            boolean enter = evento != null && evento.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && evento.getAction() == KeyEvent.ACTION_DOWN;
            if (acao == EditorInfo.IME_ACTION_SEARCH || enter) {
                buscar();
                return true;
            }
            return false;
        });

        btnConfirmar.setOnClickListener(v -> {
            Intent r = new Intent();
            r.putExtra("lat", escolhido.getLatitude());
            r.putExtra("lon", escolhido.getLongitude());
            setResult(RESULT_OK, r);
            finish();
        });
    }

    // ------------------------------------------------------------ marcar
    private void marcar(GeoPoint p) {
        escolhido = p;
        if (marcador == null) {
            marcador = new Marker(mapa);
            if (getIntent().getBooleanExtra("origem", false)) {      // de onde sai: bonequinho
                marcador.setIcon(ContextCompat.getDrawable(this, R.drawable.marcador_origem));
                marcador.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            } else {                                                  // para onde vai: alfinete
                marcador.setIcon(ContextCompat.getDrawable(this, R.drawable.marcador_destino));
                marcador.setAnchor(Marker.ANCHOR_CENTER, 44f / 48f);
            }
            marcador.setInfoWindow(null);
            mapa.getOverlays().add(marcador);
        }
        marcador.setPosition(p);
        mapa.invalidate();
        btnConfirmar.setEnabled(true);
    }

    private void irPara(GeoPoint p) {
        mapa.getController().animateTo(p, ZOOM_LUGAR, 800L);
    }

    // ------------------------------------------------------------ busca
    private void buscar() {
        String texto = campoBusca.getText().toString().trim();
        if (texto.length() < 3) {
            avisar("Digite pelo menos 3 letras.");
            return;
        }
        esconderTeclado();
        if (Api.modoDemo(this)) {
            avisar("A busca de endereço precisa do servidor (modo demonstração ligado).");
            return;
        }
        carregando.setVisibility(View.VISIBLE);
        Api.geocodificar(this, texto, new Api.Retorno<List<Api.Local>>() {
            @Override public void ok(List<Api.Local> lista) {
                carregando.setVisibility(View.GONE);
                if (lista.isEmpty()) {
                    avisar("Nenhum lugar encontrado. Tente com o bairro, ex.: \"Rua X, Tijuca\".");
                } else if (lista.size() == 1) {
                    escolherResultado(lista.get(0));
                } else {
                    mostrarResultados(lista);
                }
            }

            @Override public void erro(String m) {
                carregando.setVisibility(View.GONE);
                avisar(m);
            }
        });
    }

    private void mostrarResultados(List<Api.Local> lista) {
        listaResultados.removeAllViews();
        for (int i = 0; i < Math.min(5, lista.size()); i++) {
            Api.Local l = lista.get(i);
            View v = getLayoutInflater().inflate(R.layout.item_endereco, listaResultados, false);
            String[] partes = l.nome.split(",", 2);
            ((TextView) v.findViewById(R.id.txtTitulo)).setText(partes[0].trim());
            TextView det = v.findViewById(R.id.txtDetalhe);
            det.setText(partes.length > 1 ? partes[1].trim() : "");
            det.setVisibility(partes.length > 1 ? View.VISIBLE : View.GONE);
            ((ImageView) v.findViewById(R.id.imgPonto)).setImageResource(R.drawable.ic_parada);
            v.findViewById(R.id.divisor).setVisibility(i == 0 ? View.GONE : View.VISIBLE);
            v.setOnClickListener(x -> escolherResultado(l));
            listaResultados.addView(v);
        }
        listaResultados.setVisibility(View.VISIBLE);
    }

    private void escolherResultado(Api.Local l) {
        fecharResultados();
        GeoPoint p = new GeoPoint(l.lat, l.lon);
        irPara(p);
        marcar(p);
    }

    private void fecharResultados() {
        listaResultados.setVisibility(View.GONE);
    }

    // ------------------------------------------------------------ localização
    private boolean temPermissao() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Leva o mapa até a posição atual (última conhecida recente, ou uma nova). */
    @SuppressLint("MissingPermission")
    private void irParaMinhaLocalizacao() {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        Location recente = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            if (!lm.isProviderEnabled(p)) continue;
            Location l = lm.getLastKnownLocation(p);
            if (l != null && (recente == null || l.getTime() > recente.getTime())) recente = l;
        }
        if (recente != null) mostrarVoce(recente);        // vai logo para a última conhecida
        if (recente != null && System.currentTimeMillis() - recente.getTime() < 2 * 60_000) return;

        String provedor = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                ? LocationManager.GPS_PROVIDER
                : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                ? LocationManager.NETWORK_PROVIDER : null;
        if (provedor == null) {
            avisar("Ative a localização do celular.");
            return;
        }
        if (recente == null) avisar("Procurando sua localização…");
        final boolean[] recebeu = {false};
        LocationListener ouvinte = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                recebeu[0] = true;
                lm.removeUpdates(this);
                mostrarVoce(l);
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        lm.requestLocationUpdates(provedor, 0, 0f, ouvinte, Looper.getMainLooper());
        final Location antiga = recente;
        tela.postDelayed(() -> {
            if (recebeu[0]) return;
            lm.removeUpdates(ouvinte);
            if (antiga == null) avisar("Não foi possível obter sua localização.");
        }, 12000);
    }

    /** Ponto azul "você está aqui" e o mapa centrado nele (não marca o ponto). */
    private void mostrarVoce(Location l) {
        GeoPoint p = new GeoPoint(l.getLatitude(), l.getLongitude());
        if (voce == null) {
            voce = new Marker(mapa);
            voce.setIcon(ContextCompat.getDrawable(this, R.drawable.marcador_voce));
            voce.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
            voce.setInfoWindow(null);
            mapa.getOverlays().add(voce);
        }
        voce.setPosition(p);
        irPara(p);
        mapa.invalidate();
    }

    // ------------------------------------------------------------ util
    private void esconderTeclado() {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(campoBusca.getWindowToken(), 0);
        campoBusca.clearFocus();
    }

    private void avisar(String m) {
        Toast.makeText(this, m, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        mapa.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mapa.onPause();
    }
}
