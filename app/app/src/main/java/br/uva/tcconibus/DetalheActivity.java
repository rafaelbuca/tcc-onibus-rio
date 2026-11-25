package br.uva.tcconibus;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Html;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONException;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;

/**
 * Tela 3 (conceito Sinal): mapa com caminhada pontilhada e ônibus em linha
 * cheia com contorno; folha inferior com placa(s), chegada, selo Estimado e o
 * passo a passo. Serve para linha direta e para baldeação (dois ônibus).
 */
public class DetalheActivity extends AppCompatActivity {

    /** Fração da altura da tela ocupada pela folha quando recolhida. */
    private static final float FRACAO_FOLHA = 0.45f;

    private MapView mapa;
    /** Lembrete esperando a resposta do pedido de permissão de notificação. */
    private Runnable aposPermissao;
    private final ActivityResultLauncher<String> pedirNotificacao =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), ok -> {
                if (ok && aposPermissao != null) {
                    aposPermissao.run();
                } else if (!ok) {
                    Toast.makeText(this, "Sem permissão de notificação, o app não consegue avisar.",
                            Toast.LENGTH_LONG).show();
                }
                aposPermissao = null;
            });
    private final List<GeoPoint> todos = new ArrayList<>();

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        Mapa.configurar(this);
        setContentView(R.layout.activity_detalhe);

        findViewById(R.id.btnVoltar).setOnClickListener(v -> finish());
        findViewById(R.id.btnEnquadrar).setOnClickListener(v -> enquadrar(true));
        mapa = findViewById(R.id.mapa);
        Mapa.preparar(mapa);
        prepararFolha();

        Opcao o;
        try {
            o = Opcao.deJson(getIntent().getStringExtra("opcao"));
        } catch (JSONException | NullPointerException e) {
            ((TextView) findViewById(R.id.txtSubtitulo)).setText("Não foi possível abrir esta opção.");
            return;
        }
        preencherFolha(o);
        desenharMapa(o);
        // "Estou no ônibus": só as viagens marcadas assim entram no histórico do
        // Sinalzinho (olhar opções não conta). Some quando a opção veio do próprio histórico.
        android.widget.Button noOnibus = findViewById(R.id.btnNoOnibus);
        if (getIntent().getBooleanExtra("do_historico", false)) {
            noOnibus.setVisibility(android.view.View.GONE);
        } else {
            noOnibus.setOnClickListener(v -> estouNoOnibus(o, noOnibus));
        }
        findViewById(R.id.btnCompartilhar).setOnClickListener(v -> compartilhar(o));
        findViewById(R.id.btnLembrete).setOnClickListener(v -> lembrete(o));
    }

    private void estouNoOnibus(Opcao o, android.widget.Button botao) {
        if (Api.modoDemo(this)) {
            Toast.makeText(this, "No modo demonstração as viagens não são guardadas.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        Historico.registrar(this, getIntent(), o);
        botao.setText("Viagem guardada");
        botao.setEnabled(false);
        Toast.makeText(this, "Boa viagem! Guardei no seu histórico; o Sinalzinho já sabe dela.",
                Toast.LENGTH_LONG).show();
    }

    /** Notificações do app desligadas (no sistema ou só no canal): leva aos ajustes. */
    private void avisarNotificacoesDesligadas() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Notificações desligadas")
                .setMessage("As notificações do app estão desligadas no celular, então o "
                        + "lembrete não apareceria. Ligue em Ajustes e tente de novo.")
                .setPositiveButton("Abrir ajustes", (d, w) -> startActivity(
                        new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())))
                .setNegativeButton("Agora não", null)
                .show();
    }

    /** Explica quando vai avisar e agenda, pedindo a permissão se preciso. */
    private void lembrete(Opcao o) {
        Trecho t = o.primeiro();
        Lembrete.Horarios h = Lembrete.calcular(getIntent().getStringExtra("hora_consulta"),
                t.horarioEmbarque, o.caminhadaInicialMin);
        if (h == null) {
            Toast.makeText(this, "Não foi possível calcular a hora de sair.", Toast.LENGTH_LONG).show();
            return;
        }
        String saida = Lembrete.hhmm(h.saida);
        String texto = "Saia por volta de " + saida + ": caminhe " + o.caminhadaInicialMin
                + " min até o " + Texto.ponto(t.embarque.nome) + " para pegar a linha " + t.linha
                + ". Horário estimado pelo histórico, não é tempo real.";
        if (h.aviso - System.currentTimeMillis() < 60_000L) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Já é hora de sair")
                    .setMessage("Para essa opção, o ideal é sair por volta de " + saida
                            + ". Não dá mais para agendar um aviso com antecedência.")
                    .setPositiveButton("Entendi", null)
                    .show();
            return;
        }
        Runnable agendar = () -> {
            if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                avisarNotificacoesDesligadas();
                return;
            }
            Lembrete.agendar(this, h.aviso, "Daqui a " + Lembrete.ANTECEDENCIA_MIN
                    + " min, hora de sair", texto);
            Toast.makeText(this, "Lembrete às " + Lembrete.hhmm(h.aviso)
                    + (Lembrete.alarmeExato(this) ? "." : " (pode atrasar até 10 min)."),
                    Toast.LENGTH_LONG).show();
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle("Lembrar de sair")
                .setMessage("Avisamos às " + Lembrete.hhmm(h.aviso) + ", "
                        + Lembrete.ANTECEDENCIA_MIN + " min antes da hora de sair (" + saida
                        + "), para pegar a linha " + t.linha + ". Se já houver um lembrete, "
                        + "este fica no lugar dele.")
                .setPositiveButton("Agendar", (d, w) -> {
                    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this,
                            Manifest.permission.POST_NOTIFICATIONS)
                            != PackageManager.PERMISSION_GRANTED) {
                        aposPermissao = agendar;
                        pedirNotificacao.launch(Manifest.permission.POST_NOTIFICATIONS);
                    } else {
                        agendar.run();
                    }
                })
                .setNegativeButton("Agora não", null)
                .show();
    }

    /** Abre o "Compartilhar" do Android com um resumo em texto da viagem. */
    private void compartilhar(Opcao o) {
        String texto = Texto.resumoCompartilhar(o,
                getIntent().getStringExtra("origem_nome"),
                getIntent().getStringExtra("destino_nome"));
        Intent envio = new Intent(Intent.ACTION_SEND);
        envio.setType("text/plain");
        envio.putExtra(Intent.EXTRA_TEXT, texto);
        startActivity(Intent.createChooser(envio, "Compartilhar viagem"));
    }

    // ------------------------------------------------------------ folha
    private void prepararFolha() {
        View folha = findViewById(R.id.folha);
        BottomSheetBehavior<View> b = BottomSheetBehavior.from(folha);
        int altura = getResources().getDisplayMetrics().heightPixels;
        float dp = getResources().getDisplayMetrics().density;
        b.setFitToContents(false);
        b.setHideable(false);
        b.setPeekHeight(Math.round(altura * FRACAO_FOLHA));
        b.setHalfExpandedRatio(0.7f);
        // Aberta por inteiro, a folha para abaixo dos botões do mapa
        b.setExpandedOffset(Math.round(72 * dp));
        b.setState(BottomSheetBehavior.STATE_COLLAPSED);
    }

    private void preencherFolha(Opcao o) {
        Placa.preencher(findViewById(R.id.placas), o);
        ((TextView) findViewById(R.id.txtSubtitulo)).setText(Texto.subtituloDetalhe(o));
        TextView chegada = findViewById(R.id.txtChegada);
        chegada.setText(Texto.hora(o.chegadaEstimada));
        chegada.setContentDescription("por volta de " + Texto.hora(o.chegadaEstimada));
        ((TextView) findViewById(R.id.txtDuracao)).setText(Texto.duracao(o));
        TextView passagem = findViewById(R.id.txtPassagem);
        String preco = Texto.precoDetalhe(o);
        passagem.setText(preco);
        passagem.setVisibility(preco.isEmpty() ? View.GONE : View.VISIBLE);

        TextView aviso = findViewById(R.id.txtAviso);
        if (o.avisoCaminhada) {
            aviso.setText("Caminhada longa em algum trecho (mais de 800 m).");
            aviso.setVisibility(View.VISIBLE);
        } else if (o.baldeacao()) {
            aviso.setText("Com troca de ônibus, a chegada é mais incerta: a espera pelo "
                    + "segundo ônibus também é estimada.");
            aviso.setVisibility(View.VISIBLE);
        }

        LinearLayout passos = findViewById(R.id.passos);
        LayoutInflater inf = getLayoutInflater();
        for (Passo p : Texto.passos(o)) {
            View v = inf.inflate(R.layout.item_passo, passos, false);
            ((ImageView) v.findViewById(R.id.icone)).setImageResource(p.icone);
            ((TextView) v.findViewById(R.id.txtTitulo))
                    .setText(Html.fromHtml(p.tituloHtml, Html.FROM_HTML_MODE_COMPACT));
            TextView det = v.findViewById(R.id.txtDetalhe);
            det.setText(p.detalhe);
            det.setVisibility(p.detalhe.isEmpty() ? View.GONE : View.VISIBLE);
            ((Conector) v.findViewById(R.id.conector)).definir(p.conector);
            if (p.trecho != null && !p.trecho.shapeId.isEmpty()) prepararTempoReal(v, p);
            passos.addView(v);
        }
        // Um link discreto por linha com dados de intervalo; a folha abre ao tocar
        LinearLayout padroes = findViewById(R.id.padroes);
        for (Trecho t : o.trechos) {
            if (t.onibusPorHora == null) continue;
            TextView link = (TextView) inf.inflate(R.layout.item_link_linha, padroes, false);
            link.setText(Texto.linkPadrao(t));
            if ("irregular".equals(t.regularidade)) {
                int cor = ContextCompat.getColor(this, R.color.poente);
                link.setTextColor(cor);
                link.setCompoundDrawableTintList(ColorStateList.valueOf(cor));
            }
            link.setOnClickListener(v -> mostrarPadrao(t));
            padroes.addView(link);
            if (Texto.horasComTempo(t) >= 3) {
                TextView melhor = (TextView) inf.inflate(R.layout.item_link_linha, padroes, false);
                melhor.setText("Qual o melhor horário para pegar a linha " + t.linha + "?");
                melhor.setOnClickListener(v -> mostrarMelhorHorario(t));
                padroes.addView(melhor);
            }
        }
        ((TextView) findViewById(R.id.txtConfianca)).setText(Texto.confianca(o));
        ((TextView) findViewById(R.id.txtRodape)).setText(
                Texto.rodapeDetalhe(getIntent().getStringExtra("dados_ate")));
    }

    /** Folha "Como a linha costuma passar": regularidade e ônibus por hora. */
    private void mostrarPadrao(Trecho t) {
        BottomSheetDialog folha = new BottomSheetDialog(this);
        View v = getLayoutInflater().inflate(R.layout.dialog_padrao_linha, null);
        String dia = Texto.tipoDia(getIntent().getStringExtra("tipo_dia"));
        ((TextView) v.findViewById(R.id.txtTituloPadrao)).setText(
                "Como a linha " + t.linha + " costuma passar");
        ((TextView) v.findViewById(R.id.txtSubtituloPadrao)).setText(
                "Sentido " + Texto.sentido(t) + (dia.isEmpty() ? "" : " · " + dia));
        ((TextView) v.findViewById(R.id.txtRegularidade)).setText(Texto.regularidade(t));
        // Mesma hora da frase de regularidade, para texto e gráfico baterem
        int hora = t.horaPadrao >= 0 ? t.horaPadrao : Texto.horaDe(t.horarioEmbarque);
        ((BarrasHoras) v.findViewById(R.id.graficoHoras)).definir(t.onibusPorHora, hora);
        ((TextView) v.findViewById(R.id.txtHoraViagem)).setText(Texto.onibusNaHora(t, hora));
        folha.setContentView(v);
        folha.show();
    }

    /** Folha "Qual o melhor horário": tempo no ônibus no trecho em cada hora. */
    private void mostrarMelhorHorario(Trecho t) {
        BottomSheetDialog folha = new BottomSheetDialog(this);
        View v = getLayoutInflater().inflate(R.layout.dialog_melhor_horario, null);
        String dia = Texto.tipoDia(getIntent().getStringExtra("tipo_dia"));
        ((TextView) v.findViewById(R.id.txtTituloMelhor)).setText(
                "Qual o melhor horário para pegar a linha " + t.linha + "?");
        ((TextView) v.findViewById(R.id.txtSubtituloMelhor)).setText(
                "Sentido " + Texto.sentido(t) + (dia.isEmpty() ? "" : " · " + dia));
        int hora = t.horaPadrao >= 0 ? t.horaPadrao : Texto.horaDe(t.horarioEmbarque);
        ((BarrasHoras) v.findViewById(R.id.graficoTempo)).definir(t.tempoPorHora, hora);
        TextView frase = v.findViewById(R.id.txtTempoDia);
        frase.setText(Texto.tempoNoDia(t, hora));
        frase.setVisibility(frase.getText().length() == 0 ? View.GONE : View.VISIBLE);
        ((TextView) v.findViewById(R.id.txtManha)).setText(Texto.melhorHora(t, 6, 11));
        ((TextView) v.findViewById(R.id.txtTarde)).setText(Texto.melhorHora(t, 12, 17));
        ((TextView) v.findViewById(R.id.txtNoite)).setText(Texto.melhorHora(t, 18, 23));
        folha.setContentView(v);
        folha.show();
    }

    // ------------------------------------------------------------ mapa
    private void desenharMapa(Opcao o) {
        int corOnibus = ContextCompat.getColor(this, R.color.azul_baia);
        int corContorno = ContextCompat.getColor(this, R.color.contorno_trajeto);
        int corApe = ContextCompat.getColor(this, R.color.cinza_calcada);

        GeoPoint origem = ponto("olat", "olon");
        GeoPoint destino = ponto("dlat", "dlon");
        Trecho primeiro = o.primeiro(), ultimo = o.ultimo();

        // Caminhadas (pontilhadas): origem -> 1º ponto, troca, último ponto -> destino
        if (origem != null) {
            mapa.getOverlays().add(linha(Arrays.asList(origem, geo(primeiro.embarque)), corApe, 7f, true));
        }
        for (int i = 1; i < o.trechos.size(); i++) {
            Parada desce = o.trechos.get(i - 1).desembarque, sobe = o.trechos.get(i).embarque;
            if (!Texto.mesmoPonto(desce, sobe)) {
                mapa.getOverlays().add(linha(Arrays.asList(geo(desce), geo(sobe)), corApe, 7f, true));
            }
        }
        if (destino != null) {
            mapa.getOverlays().add(linha(Arrays.asList(geo(ultimo.desembarque), destino), corApe, 7f, true));
        }

        // Ônibus: contorno largo por baixo e a linha na cor primária por cima
        for (Trecho t : o.trechos) {
            List<GeoPoint> pts = new ArrayList<>();
            for (double[] p : t.geometria) pts.add(new GeoPoint(p[0], p[1]));
            if (pts.size() < 2) pts = Arrays.asList(geo(t.embarque), geo(t.desembarque));
            mapa.getOverlays().add(linha(pts, corContorno, 16f, false));
            mapa.getOverlays().add(linha(pts, corOnibus, 10f, false));
            todos.addAll(pts);
        }

        // Marcadores: origem = anel, destino = quadrado, pontos = círculo com rótulo
        if (origem != null) {
            mapa.getOverlays().add(marcador(origem, R.drawable.marcador_origem, "Origem"));
            todos.add(origem);
        }
        if (destino != null) {
            Marker fim = marcador(destino, R.drawable.marcador_destino, "Destino");
            fim.setAnchor(Marker.ANCHOR_CENTER, 44f / 48f);     // ponta do alfinete no destino
            mapa.getOverlays().add(fim);
            todos.add(destino);
        }
        for (int i = 0; i < o.trechos.size(); i++) {
            Trecho t = o.trechos.get(i);
            String sobe = (i == 0 ? "Embarque: " : "Troca: ") + t.embarque.nome;
            boolean ultimoTrecho = i == o.trechos.size() - 1;
            boolean mesmo = !ultimoTrecho && Texto.mesmoPonto(t.desembarque, o.trechos.get(i + 1).embarque);
            mapa.getOverlays().add(marcador(geo(t.embarque), R.drawable.marcador_parada, sobe));
            mapa.getOverlays().add(rotulo(geo(t.embarque), "Linha " + t.linha + " · " + t.embarque.nome));
            if (!mesmo) {
                String desce = (ultimoTrecho ? "Desembarque: " : "Desça aqui: ") + t.desembarque.nome;
                mapa.getOverlays().add(marcador(geo(t.desembarque), R.drawable.marcador_parada, desce));
                mapa.getOverlays().add(rotulo(geo(t.desembarque), "Desça · " + t.desembarque.nome));
            }
        }

        // O enquadramento precisa esperar o mapa ter tamanho na tela
        mapa.post(() -> enquadrar(false));
    }

    /** Mostra o trajeto inteiro na parte do mapa que a folha não cobre. */
    private void enquadrar(boolean animar) {
        if (todos.isEmpty()) return;
        BoundingBox caixa = BoundingBox.fromGeoPoints(todos).increaseByScale(1.25f);
        // A folha cobre a parte de baixo do mapa: estica a caixa para o sul na
        // mesma proporção, para o trajeto ficar na parte visível.
        // Um pouco de folga no norte também, para os botões do topo não
        // cobrirem o começo do trajeto.
        double altura = caixa.getLatNorth() - caixa.getLatSouth();
        double extra = altura * FRACAO_FOLHA / (1 - FRACAO_FOLHA);
        caixa = new BoundingBox(caixa.getLatNorth() + altura * 0.15, caixa.getLonEast(),
                caixa.getLatSouth() - extra, caixa.getLonWest());
        mapa.zoomToBoundingBox(caixa, animar);
    }

    private GeoPoint ponto(String lat, String lon) {
        double a = getIntent().getDoubleExtra(lat, Double.NaN);
        double b = getIntent().getDoubleExtra(lon, Double.NaN);
        return Double.isNaN(a) || Double.isNaN(b) ? null : new GeoPoint(a, b);
    }

    private static GeoPoint geo(Parada p) {
        return new GeoPoint(p.lat, p.lon);
    }

    private Polyline linha(List<GeoPoint> pontos, int cor, float larguraDp, boolean pontilhada) {
        float dp = getResources().getDisplayMetrics().density;
        Polyline p = new Polyline(mapa);
        p.setPoints(pontos);
        p.setInfoWindow(null);
        Paint tinta = p.getOutlinePaint();
        tinta.setColor(cor);
        tinta.setStrokeWidth(larguraDp * dp / 2f);
        tinta.setStrokeCap(Paint.Cap.ROUND);
        tinta.setStrokeJoin(Paint.Join.ROUND);
        if (pontilhada) {
            tinta.setPathEffect(new DashPathEffect(new float[]{0.1f, 10 * dp}, 0f));
        }
        return p;
    }

    private Marker marcador(GeoPoint ponto, int icone, String titulo) {
        Marker m = new Marker(mapa);
        m.setPosition(ponto);
        m.setIcon(ContextCompat.getDrawable(this, icone));
        m.setTitle(titulo);
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        return m;
    }

    /** Rótulo de texto sempre visível, logo acima do ponto (não depende de tocar). */
    private Marker rotulo(GeoPoint ponto, String texto) {
        float dp = getResources().getDisplayMetrics().density;
        Paint letra = new Paint(Paint.ANTI_ALIAS_FLAG);
        letra.setColor(ContextCompat.getColor(this, R.color.tinta));
        letra.setTextSize(13 * dp);
        letra.setTypeface(Typeface.DEFAULT_BOLD);
        String t = texto.length() > 34 ? texto.substring(0, 33) + "…" : texto;
        float pad = 6 * dp;
        int w = Math.round(letra.measureText(t) + 2 * pad);
        int h = Math.round(letra.descent() - letra.ascent() + 2 * pad);
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint fundo = new Paint(Paint.ANTI_ALIAS_FLAG);
        fundo.setColor(ContextCompat.getColor(this, R.color.superficie));
        RectF r = new RectF(0, 0, w, h);
        c.drawRoundRect(r, 8 * dp, 8 * dp, fundo);
        Paint borda = new Paint(Paint.ANTI_ALIAS_FLAG);
        borda.setStyle(Paint.Style.STROKE);
        borda.setStrokeWidth(dp);
        borda.setColor(ContextCompat.getColor(this, R.color.borda));
        r.inset(dp / 2, dp / 2);
        c.drawRoundRect(r, 8 * dp, 8 * dp, borda);
        c.drawText(t, pad, pad - letra.ascent(), letra);     // ascent é negativo

        Marker m = new Marker(mapa);
        m.setPosition(ponto);
        m.setIcon(new BitmapDrawable(getResources(), bmp));
        // Âncora abaixo do rótulo: ele fica acima do ponto, sem cobrir o marcador
        m.setAnchor(Marker.ANCHOR_CENTER, 1.6f);
        m.setInfoWindow(null);
        m.setTitle(texto);
        return m;
    }

    // ------------------------------------------------------------ tempo real
    /** Passo "Pegue a linha...": tocável; abre o mapa de acompanhamento do ônibus. */
    private void prepararTempoReal(View v, Passo p) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        v.setBackgroundResource(tv.resourceId);
        TextView titulo = v.findViewById(R.id.txtTitulo);
        titulo.setText(Html.fromHtml(p.tituloHtml + " ›", Html.FROM_HTML_MODE_COMPACT));
        v.setContentDescription(titulo.getText() + ". Toque para acompanhar o ônibus no mapa.");
        v.setOnClickListener(x -> {
            String motivo = semTempoReal();
            if (motivo != null) {
                Toast.makeText(this, motivo, Toast.LENGTH_LONG).show();
                return;
            }
            Trecho t = p.trecho;
            boolean troca = p.indiceTrecho > 0;
            startActivity(new Intent(this, AcompanharActivity.class)
                    .putExtra("shape_id", t.shapeId)
                    .putExtra("stop_id", t.embarque.stopId)
                    .putExtra("linha", t.linha)
                    .putExtra("sentido", Texto.sentido(t))
                    .putExtra("apos_min", troca && saindoAgora() ? minutosAteOPonto(t) : 0)
                    .putExtra("ponto_troca", troca)
                    .putExtra("ponto_nome", t.embarque.nome)
                    .putExtra("ponto_lat", t.embarque.lat)
                    .putExtra("ponto_lon", t.embarque.lon));
        });
    }

    /** Por que não dá para mostrar o tempo real, ou null se dá. */
    private String semTempoReal() {
        return Api.modoDemo(this)
                ? "O tempo real precisa do servidor (modo demonstração ligado)." : null;
    }

    /**
     * A busca é para sair agora (hoje, até 20 min de diferença)? Se não for, o
     * tempo real continua aparecendo, mas mostra os ônibus de agora e avisa.
     */
    private boolean saindoAgora() {
        String consulta = getIntent().getStringExtra("hora_consulta");
        if (consulta == null || consulta.length() < 16) return true;
        Calendar c = Calendar.getInstance();
        int min = minutosDoDia(consulta.substring(11, 16));
        int agora = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        String hoje = String.format(java.util.Locale.ROOT, "%04d-%02d-%02d",
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
        return consulta.startsWith(hoje) && Math.abs(min - agora) <= 20;
    }

    /** Minutos de agora até a pessoa chegar ao ponto do trecho (embarque menos a espera). */
    private static int minutosAteOPonto(Trecho t) {
        Calendar c = Calendar.getInstance();
        int agora = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        int falta = minutosDoDia(t.horarioEmbarque) - t.esperaMin - agora;
        if (falta < -12 * 60) falta += 24 * 60;               // passou da meia-noite
        return Math.max(0, falta);
    }

    private static int minutosDoDia(String hhmm) {
        try {
            return Integer.parseInt(hhmm.substring(0, 2)) * 60 + Integer.parseInt(hhmm.substring(3, 5));
        } catch (RuntimeException e) {
            return 0;
        }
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
