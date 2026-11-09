package br.uva.tcconibus;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;

import androidx.appcompat.app.AppCompatActivity;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;

/** Escolher um ponto tocando no mapa (para quando o endereço não é encontrado). */
public class EscolherNoMapaActivity extends AppCompatActivity {

    private MapView mapa;
    private Marker marcador;
    private GeoPoint escolhido;
    private Button btnConfirmar;

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        Mapa.configurar(this);
        setContentView(R.layout.activity_escolher_mapa);
        String titulo = getIntent().getStringExtra("titulo");
        if (titulo != null) setTitle(titulo);

        mapa = findViewById(R.id.mapa);
        Mapa.preparar(mapa);
        btnConfirmar = findViewById(R.id.btnConfirmar);
        btnConfirmar.setEnabled(false);

        mapa.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) {
                marcar(p);
                return true;
            }
            @Override public boolean longPressHelper(GeoPoint p) {
                marcar(p);
                return true;
            }
        }));

        btnConfirmar.setOnClickListener(v -> {
            Intent r = new Intent();
            r.putExtra("lat", escolhido.getLatitude());
            r.putExtra("lon", escolhido.getLongitude());
            setResult(RESULT_OK, r);
            finish();
        });
    }

    private void marcar(GeoPoint p) {
        escolhido = p;
        if (marcador == null) {
            marcador = new Marker(mapa);
            marcador.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            mapa.getOverlays().add(marcador);
        }
        marcador.setPosition(p);
        mapa.invalidate();
        btnConfirmar.setEnabled(true);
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
