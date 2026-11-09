package br.uva.tcconibus;

import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONException;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Tela 3: mapa com caminhada (tracejada), trecho de ônibus (azul) e o passo a passo. */
public class DetalheActivity extends AppCompatActivity {

    private static final int AZUL = Color.parseColor("#1565C0");
    private static final int CINZA = Color.parseColor("#616161");
    private MapView mapa;

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        Mapa.configurar(this);
        setContentView(R.layout.activity_detalhe);

        TextView detalhe = findViewById(R.id.txtDetalhe);
        mapa = findViewById(R.id.mapa);
        Mapa.preparar(mapa);

        Opcao o;
        try {
            o = Opcao.deJson(getIntent().getStringExtra("opcao"));
        } catch (JSONException | NullPointerException e) {
            detalhe.setText("Não foi possível abrir esta opção.");
            return;
        }
        setTitle("Linha " + o.linha);
        detalhe.setText(Texto.detalhe(o));

        GeoPoint embarque = new GeoPoint(o.embarque.lat, o.embarque.lon);
        GeoPoint desembarque = new GeoPoint(o.desembarque.lat, o.desembarque.lon);
        List<GeoPoint> onibus = new ArrayList<>();
        for (double[] p : o.geometria) onibus.add(new GeoPoint(p[0], p[1]));
        if (onibus.size() < 2) onibus = Arrays.asList(embarque, desembarque);

        List<GeoPoint> todos = new ArrayList<>(onibus);
        double oLat = getIntent().getDoubleExtra("olat", Double.NaN);
        double oLon = getIntent().getDoubleExtra("olon", Double.NaN);
        double dLat = getIntent().getDoubleExtra("dlat", Double.NaN);
        double dLon = getIntent().getDoubleExtra("dlon", Double.NaN);

        if (!Double.isNaN(oLat)) {
            GeoPoint origem = new GeoPoint(oLat, oLon);
            mapa.getOverlays().add(linha(Arrays.asList(origem, embarque), CINZA, 8f, true));
            mapa.getOverlays().add(marcador(origem, "Origem"));
            todos.add(origem);
        }
        mapa.getOverlays().add(linha(onibus, AZUL, 12f, false));
        if (!Double.isNaN(dLat)) {
            GeoPoint destino = new GeoPoint(dLat, dLon);
            mapa.getOverlays().add(linha(Arrays.asList(desembarque, destino), CINZA, 8f, true));
            mapa.getOverlays().add(marcador(destino, "Destino"));
            todos.add(destino);
        }
        mapa.getOverlays().add(marcador(embarque, "Embarque: " + o.embarque.nome));
        mapa.getOverlays().add(marcador(desembarque, "Desembarque: " + o.desembarque.nome));

        final BoundingBox caixa = BoundingBox.fromGeoPoints(todos).increaseByScale(1.3f);
        // O enquadramento precisa esperar o mapa ter tamanho na tela
        mapa.post(() -> mapa.zoomToBoundingBox(caixa, false));
    }

    private Polyline linha(List<GeoPoint> pontos, int cor, float largura, boolean tracejada) {
        Polyline p = new Polyline(mapa);
        p.setPoints(pontos);
        Paint tinta = p.getOutlinePaint();
        tinta.setColor(cor);
        tinta.setStrokeWidth(largura);
        if (tracejada) tinta.setPathEffect(new DashPathEffect(new float[]{25f, 20f}, 0f));
        return p;
    }

    private Marker marcador(GeoPoint ponto, String titulo) {
        Marker m = new Marker(mapa);
        m.setPosition(ponto);
        m.setTitle(titulo);
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        return m;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mapa != null) mapa.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mapa != null) mapa.onPause();
    }
}
