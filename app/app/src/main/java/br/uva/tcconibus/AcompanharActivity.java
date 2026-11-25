package br.uva.tcconibus;

import android.graphics.Paint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Acompanhar o ônibus até o ponto, como num app de corrida: mapa com o ônibus
 * (posição GPS do feed da Prefeitura), o ponto e o rastro do caminho que falta,
 * e um cartão com o tempo que falta. Atualiza a cada 20 s e segue sempre o mesmo
 * ônibus.
 *
 * Movimento: o GPS chega com ~40 s de atraso e só a cada 20 s. Entre uma posição
 * e outra, o ícone ANDA PELO TRAJETO na velocidade que a API usou no cálculo
 * (estimativa, como nos apps de corrida): começa adiantado pelo atraso da
 * posição, o rastro encolhe atrás dele e a distância/tempo do cartão contam
 * para baixo. Quando chega posição nova, o ícone se ajusta suavemente a ela.
 * Para não "chegar" sozinho, não passa de 20 m antes do ponto nem anda mais de
 * 40 s além da última posição recebida.
 *
 * Extras: shape_id, stop_id, linha, sentido, apos_min (2º ônibus da troca),
 * ponto_troca (boolean), ponto_nome, ponto_lat, ponto_lon.
 */
public class AcompanharActivity extends AppCompatActivity {
    private static final long INTERVALO_MS = 20_000;

    private MapView mapa;
    private Marker onibus, ponto;
    private Polyline rastro, contorno;
    private TextView txtStatus, txtFalta, txtFonte, btnProcurar;
    private String shapeId, stopId, linha, veiculo;
    private int aposMin;
    private boolean pontoDeTroca, seguir = true, primeira = true;
    // ---- animação ao longo do trajeto
    private static final long QUADRO_MS = 100;            // 10 quadros por segundo
    private static final long AJUSTE_MS = 900;            // suavizar o salto na posição nova
    private final List<GeoPoint> trajeto = new ArrayList<>();
    private double[] acumulado = new double[0];           // metros desde o início do trajeto
    private double sAtual, sLimite, velMs;                // posição, limite (m) e velocidade (m/s)
    private long ultimoQuadro, inicioAjuste;
    private GeoPoint ajusteDe;
    private boolean animando;
    private final Runnable quadro = new Runnable() {
        @Override public void run() {
            avancar();
            if (animando) relogio.postDelayed(this, QUADRO_MS);
        }
    };
    private final Handler relogio = new Handler(Looper.getMainLooper());
    private final Runnable atualizar = new Runnable() {
        @Override public void run() {
            buscar();
            relogio.postDelayed(this, INTERVALO_MS);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Mapa.configurar(this);
        setContentView(R.layout.activity_acompanhar);
        shapeId = getIntent().getStringExtra("shape_id");
        stopId = getIntent().getStringExtra("stop_id");
        linha = getIntent().getStringExtra("linha");
        aposMin = getIntent().getIntExtra("apos_min", 0);
        pontoDeTroca = getIntent().getBooleanExtra("ponto_troca", false);

        ((TextView) findViewById(R.id.txtLinhaAcomp)).setText(
                "Linha " + linha + " · sentido " + getIntent().getStringExtra("sentido"));
        txtStatus = findViewById(R.id.txtStatusAcomp);
        txtFalta = findViewById(R.id.txtFaltaAcomp);
        txtFonte = findViewById(R.id.txtFonteAcomp);
        btnProcurar = findViewById(R.id.btnProcurarAcomp);
        findViewById(R.id.btnVoltarAcomp).setOnClickListener(v -> finish());
        findViewById(R.id.btnCentralizarAcomp).setOnClickListener(v -> {
            seguir = true;
            enquadrar(true);
        });
        btnProcurar.setOnClickListener(v -> {           // larga o ônibus atual e procura outro
            veiculo = null;
            btnProcurar.setVisibility(View.GONE);
            txtStatus.setText("Procurando ônibus…");
            buscar();
        });

        mapa = findViewById(R.id.mapaAcomp);
        Mapa.preparar(mapa);
        mapa.setMaxZoomLevel(18.0);        // além disso os quadros do mapa ficam serrilhados
        mapa.setOnTouchListener((v, e) -> {             // mexeu no mapa: para de seguir
            if (e.getAction() == MotionEvent.ACTION_MOVE) seguir = false;
            return false;
        });
        int azul = ContextCompat.getColor(this, R.color.azul_baia);
        int borda = ContextCompat.getColor(this, R.color.contorno_trajeto);
        contorno = linhaMapa(borda, 16f);
        rastro = linhaMapa(azul, 10f);
        mapa.getOverlays().add(contorno);
        mapa.getOverlays().add(rastro);

        double plat = getIntent().getDoubleExtra("ponto_lat", Double.NaN);
        double plon = getIntent().getDoubleExtra("ponto_lon", Double.NaN);
        ponto = marcador(R.drawable.marcador_parada,
                (pontoDeTroca ? "Ponto de troca: " : "Seu ponto: ")
                        + getIntent().getStringExtra("ponto_nome"));
        if (!Double.isNaN(plat)) {
            ponto.setPosition(new GeoPoint(plat, plon));
            mapa.getOverlays().add(ponto);
            mapa.getController().setZoom(16.0);
            mapa.getController().setCenter(ponto.getPosition());
        }
        onibus = marcador(R.drawable.marcador_onibus, "Ônibus " + linha);
    }

    private void buscar() {
        Api.proximoOnibus(this, shapeId, stopId, veiculo == null ? aposMin : 0, veiculo, true,
                new Api.Retorno<JSONObject>() {
                    @Override public void ok(JSONObject r) {
                        mostrar(r);
                    }

                    @Override public void erro(String m) {
                        txtStatus.setText("Tempo real indisponível agora");
                        txtFalta.setVisibility(View.GONE);
                        txtFonte.setVisibility(View.GONE);
                    }
                });
    }

    private void mostrar(JSONObject r) {
        String status = r.optString("status");
        String nomePonto = pontoDeTroca ? "ponto de troca" : "ponto";
        btnProcurar.setVisibility(View.GONE);
        txtFalta.setVisibility(View.GONE);
        txtFonte.setVisibility(View.GONE);
        switch (status) {
            case "a_caminho":
            case "no_ponto": {
                veiculo = r.optString("veiculo", null);
                int min = r.optInt("minutos");
                txtStatus.setText("no_ponto".equals(status) ? "Está no " + nomePonto
                        : min <= 1 ? "Chegando ao " + nomePonto
                        : "Chega ao " + nomePonto + " em ~" + min + " min");
                txtFalta.setText("Faltam " + distancia(r.optInt("falta_m")) + " pelo trajeto");
                txtFalta.setVisibility(View.VISIBLE);
                txtFonte.setText(Texto.tempoRealFonte(r) + " · entre as posições, o ícone"
                        + " anda pelo trajeto (estimado)");
                txtFonte.setVisibility(View.VISIBLE);
                desenhar(r);
                break;
            }
            case "passou":
                txtStatus.setText("Esse ônibus já passou do " + nomePonto);
                btnProcurar.setVisibility(View.VISIBLE);
                tirarOnibus();
                break;
            case "perdido":
                txtStatus.setText("Perdemos o sinal deste ônibus");
                btnProcurar.setVisibility(View.VISIBLE);
                tirarOnibus();
                break;
            case "nenhum":
                txtStatus.setText("Nenhum " + linha + " encontrado a caminho agora");
                tirarOnibus();
                break;
            default:
                txtStatus.setText("Tempo real indisponível agora");
        }
    }

    /** Posição nova: monta o trajeto até o ponto e (re)começa a animação. */
    private void desenhar(JSONObject r) {
        trajeto.clear();
        JSONArray c = r.optJSONArray("caminho");
        if (c != null) {
            for (int i = 0; i < c.length(); i++) {
                JSONArray p = c.optJSONArray(i);
                if (p != null) trajeto.add(new GeoPoint(p.optDouble(0), p.optDouble(1)));
            }
        }
        if (trajeto.isEmpty()) trajeto.add(new GeoPoint(r.optDouble("lat"), r.optDouble("lon")));
        acumulado = acumular(trajeto);
        double comp = acumulado[acumulado.length - 1];
        velMs = Math.max(0, r.optDouble("vel_m_min", 0)) / 60.0;
        boolean noPonto = "no_ponto".equals(r.optString("status"));
        // a posição do GPS é de idade_s atrás: o ônibus já andou um pouco desde então
        double adiantar = velMs * Math.max(0, r.optInt("idade_s"));
        sLimite = noPonto ? comp : Math.max(0, Math.min(comp - 20, adiantar + velMs * 40));
        sAtual = noPonto ? comp : Math.min(adiantar, sLimite);

        JSONObject pt = r.optJSONObject("ponto");
        if (pt != null && !mapa.getOverlays().contains(ponto)) {
            ponto.setPosition(new GeoPoint(pt.optDouble("lat"), pt.optDouble("lon")));
            mapa.getOverlays().add(ponto);
        }
        if (!mapa.getOverlays().contains(onibus)) {
            onibus.setPosition(pontoEm(sAtual));
            mapa.getOverlays().add(onibus);
            ajusteDe = null;
        } else {
            ajusteDe = onibus.getPosition();                  // suaviza o salto até a nova
            inicioAjuste = System.currentTimeMillis();
        }
        List<GeoPoint> resto = restoDesde(sAtual);
        rastro.setPoints(resto);
        contorno.setPoints(resto);
        if (primeira || seguir) {
            enquadrar(!primeira);
            primeira = false;
        }
        iniciarAnimacao();
    }

    private void iniciarAnimacao() {
        ultimoQuadro = System.currentTimeMillis();
        if (!animando) {
            animando = true;
            relogio.post(quadro);
        }
    }

    private void pararAnimacao() {
        animando = false;
        relogio.removeCallbacks(quadro);
    }

    /** Um quadro: anda pelo trajeto, encolhe o rastro e atualiza o cartão. */
    private void avancar() {
        if (trajeto.isEmpty()) return;
        long agora = System.currentTimeMillis();
        double dt = (agora - ultimoQuadro) / 1000.0;
        ultimoQuadro = agora;
        sAtual = Math.min(sLimite, sAtual + velMs * dt);
        GeoPoint alvo = pontoEm(sAtual);
        if (ajusteDe != null) {
            double f = Math.min(1.0, (agora - inicioAjuste) / (double) AJUSTE_MS);
            f = f * f * (3 - 2 * f);                          // começa e termina devagar
            alvo = new GeoPoint(ajusteDe.getLatitude() + (alvo.getLatitude() - ajusteDe.getLatitude()) * f,
                    ajusteDe.getLongitude() + (alvo.getLongitude() - ajusteDe.getLongitude()) * f);
            if (f >= 1.0) ajusteDe = null;
        }
        onibus.setPosition(alvo);
        List<GeoPoint> resto = restoDesde(sAtual);
        rastro.setPoints(resto);
        contorno.setPoints(resto);
        double falta = acumulado[acumulado.length - 1] - sAtual;
        if (txtFalta.getVisibility() == View.VISIBLE && falta > 0) {
            txtFalta.setText("Faltam " + distancia((int) Math.round(falta)) + " pelo trajeto");
            if (velMs > 0 && !txtStatus.getText().toString().startsWith("Está")) {
                int min = (int) Math.round(falta / velMs / 60);
                String nome = pontoDeTroca ? "ponto de troca" : "ponto";
                txtStatus.setText(min <= 1 ? "Chegando ao " + nome : "Chega ao " + nome + " em ~" + min + " min");
            }
        }
        mapa.invalidate();
    }

    /** Distância acumulada (m) de cada ponto do trajeto desde o primeiro. */
    private static double[] acumular(List<GeoPoint> pts) {
        double[] a = new double[pts.size()];
        for (int i = 1; i < pts.size(); i++) {
            a[i] = a[i - 1] + metros(pts.get(i - 1), pts.get(i));
        }
        return a;
    }

    private static double metros(GeoPoint p, GeoPoint q) {
        double cos = Math.cos(Math.toRadians((p.getLatitude() + q.getLatitude()) / 2));
        double dy = (q.getLatitude() - p.getLatitude()) * 111_195.0;
        double dx = (q.getLongitude() - p.getLongitude()) * 111_195.0 * cos;
        return Math.hypot(dx, dy);
    }

    /** Ponto do trajeto a s metros do início (interpolado entre os pontos). */
    private GeoPoint pontoEm(double s) {
        int n = trajeto.size();
        if (n == 1 || s <= 0) return trajeto.get(0);
        for (int i = 1; i < n; i++) {
            if (acumulado[i] >= s) {
                double seg = acumulado[i] - acumulado[i - 1];
                double f = seg <= 0 ? 0 : (s - acumulado[i - 1]) / seg;
                GeoPoint a = trajeto.get(i - 1), b = trajeto.get(i);
                return new GeoPoint(a.getLatitude() + (b.getLatitude() - a.getLatitude()) * f,
                        a.getLongitude() + (b.getLongitude() - a.getLongitude()) * f);
            }
        }
        return trajeto.get(n - 1);
    }

    /** O pedaço do trajeto que ainda falta, a partir de s metros. */
    private List<GeoPoint> restoDesde(double s) {
        List<GeoPoint> r = new ArrayList<>();
        r.add(pontoEm(s));
        for (int i = 0; i < trajeto.size(); i++) {
            if (acumulado[i] > s) r.add(trajeto.get(i));
        }
        return r;
    }

    private void tirarOnibus() {
        pararAnimacao();
        trajeto.clear();
        mapa.getOverlays().remove(onibus);
        rastro.setPoints(new ArrayList<>());
        contorno.setPoints(new ArrayList<>());
        mapa.invalidate();
    }

    /** Mostra o ônibus e o ponto juntos. */
    private void enquadrar(boolean animar) {
        List<GeoPoint> pts = new ArrayList<>(rastro.getActualPoints());
        if (mapa.getOverlays().contains(onibus)) pts.add(onibus.getPosition());
        if (mapa.getOverlays().contains(ponto)) pts.add(ponto.getPosition());
        if (pts.size() < 2) return;
        BoundingBox caixa = BoundingBox.fromGeoPoints(pts).increaseByScale(1.4f);
        // Ônibus já pertinho do ponto: a caixa fica minúscula e o mapa ampliaria
        // até os quadradinhos aparecerem. Garante pelo menos ~400 m de lado.
        double minGrau = 0.0036;
        if (caixa.getLatitudeSpan() < minGrau || caixa.getLongitudeSpan() < minGrau) {
            double cLat = caixa.getCenterLatitude(), cLon = caixa.getCenterLongitude();
            double dLat = Math.max(caixa.getLatitudeSpan(), minGrau) / 2;
            double dLon = Math.max(caixa.getLongitudeSpan(), minGrau) / 2;
            caixa = new BoundingBox(cLat + dLat, cLon + dLon, cLat - dLat, cLon - dLon);
        }
        final BoundingBox alvo = caixa;          // a lambda precisa de uma variável final
        mapa.post(() -> mapa.zoomToBoundingBox(alvo, animar));
    }

    private Polyline linhaMapa(int cor, float larguraDp) {
        float dp = getResources().getDisplayMetrics().density;
        Polyline p = new Polyline(mapa);
        p.setInfoWindow(null);
        Paint tinta = p.getOutlinePaint();
        tinta.setColor(cor);
        tinta.setStrokeWidth(larguraDp * dp / 2f);
        tinta.setStrokeCap(Paint.Cap.ROUND);
        tinta.setStrokeJoin(Paint.Join.ROUND);
        return p;
    }

    private Marker marcador(int icone, String titulo) {
        Marker m = new Marker(mapa);
        m.setIcon(ContextCompat.getDrawable(this, icone));
        m.setTitle(titulo);
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        return m;
    }

    private static String distancia(int m) {
        return m < 1000 ? m + " m" : String.format(Locale.forLanguageTag("pt-BR"), "%.1f km", m / 1000.0);
    }

    @Override
    protected void onResume() {
        super.onResume();
        mapa.onResume();
        relogio.post(atualizar);
        if (!trajeto.isEmpty()) iniciarAnimacao();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mapa.onPause();
        relogio.removeCallbacks(atualizar);
        pararAnimacao();
    }
}
