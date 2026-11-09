package br.uva.tcconibus;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONException;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Tela 2 (conceito Sinal, página 4): opções de linha direta como cartões.
 * Os chips só reordenam a lista que a API já devolveu; nada é inventado aqui.
 */
public class ResultadosActivity extends AppCompatActivity {

    /** Dados com mais dias que isto ganham aviso de "estimativa antiga". */
    private static final int DIAS_AVISO_DADOS = 2;

    private final List<Opcao> opcoes = new ArrayList<>();
    private OpcaoAdapter adaptador;
    private TextView txtResumo;
    private ListView lista;

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        setContentView(R.layout.activity_resultados);

        findViewById(R.id.btnVoltar).setOnClickListener(v -> finish());
        String origem = getIntent().getStringExtra("origem_nome");
        String destino = getIntent().getStringExtra("destino_nome");
        ((TextView) findViewById(R.id.txtTrajeto)).setText(
                vazioSe(origem, "Origem") + " → " + vazioSe(destino, "Destino"));
        TextView txtSaida = findViewById(R.id.txtSaida);
        TextView vazio = findViewById(R.id.txtVazio);
        lista = findViewById(R.id.lista);
        ChipGroup chips = findViewById(R.id.chipsOrdem);

        Resposta resp;
        try {
            resp = new Resposta(getIntent().getStringExtra("json"));
        } catch (JSONException | NullPointerException e) {
            mostrarVazio(vazio, chips, lista, "A resposta do servidor veio num formato inesperado.");
            return;
        }

        String saida = Texto.horaDaConsulta(resp.horaConsulta);
        String dia = Texto.tipoDia(resp.tipoDia);
        txtSaida.setText("Saída às " + saida + (dia.isEmpty() ? "" : " · " + dia));

        if (resp.opcoes.isEmpty()) {
            mostrarVazio(vazio, chips, lista, resp.mensagem.isEmpty()
                    ? "Não encontramos linha direta entre esses dois pontos nesse horário."
                    : resp.mensagem);
            return;
        }
        opcoes.addAll(resp.opcoes);

        // Cabeçalho e rodapé fazem parte da lista, para rolarem junto com os cartões.
        View cab = getLayoutInflater().inflate(R.layout.cabecalho_resultados, lista, false);
        View rod = getLayoutInflater().inflate(R.layout.rodape_resultados, lista, false);
        txtResumo = cab.findViewById(R.id.txtResumo);
        cab.findViewById(R.id.btnComoEstimamos).setOnClickListener(v -> explicarEstimativa());
        avisos(cab, resp);
        ((TextView) rod.findViewById(R.id.txtRodape)).setText(
                "Mostramos só linhas diretas, sem baldeação. Horários estimados com o "
                        + "histórico de viagens da Prefeitura (DATA.RIO), não em tempo real.");
        lista.addHeaderView(cab, null, false);
        lista.addFooterView(rod, null, false);

        adaptador = new OpcaoAdapter(this, opcoes);
        lista.setAdapter(adaptador);
        ordenar(true);

        chips.setOnCheckedStateChangeListener((grupo, marcados) ->
                ordenar(!marcados.contains(R.id.chipCaminhada)));

        lista.setOnItemClickListener((pai, v, posicao, id) -> {
            Object item = pai.getItemAtPosition(posicao);
            if (!(item instanceof Opcao)) return;          // cabeçalho/rodapé
            Intent i = new Intent(this, DetalheActivity.class);
            i.putExtra("opcao", ((Opcao) item).json);
            for (String k : new String[]{"olat", "olon", "dlat", "dlon"}) {
                i.putExtra(k, getIntent().getDoubleExtra(k, Double.NaN));
            }
            startActivity(i);
        });
    }

    /** Reordena pela chegada (total) ou pela caminhada somada; empate vai pelo total. */
    private void ordenar(boolean porChegada) {
        if (porChegada) {
            Collections.sort(opcoes, (a, b) -> Integer.compare(a.totalMin, b.totalMin));
        } else {
            Collections.sort(opcoes, (a, b) -> {
                int c = Integer.compare(a.caminhadaInicialMin + a.caminhadaFinalMin,
                        b.caminhadaInicialMin + b.caminhadaFinalMin);
                return c != 0 ? c : Integer.compare(a.totalMin, b.totalMin);
            });
        }
        int n = opcoes.size();
        txtResumo.setText(n + (n == 1 ? " linha direta" : " linhas diretas")
                + " · " + (porChegada ? "pela chegada" : "pela caminhada"));
        adaptador.notifyDataSetChanged();
        lista.setSelection(0);      // volta ao topo para a nova ordem ficar visível
    }

    private void avisos(View cab, Resposta resp) {
        int h = horaInt(resp.horaConsulta);
        if (h >= 0 && (h < 5 || h >= 22)) {
            TextView t = cab.findViewById(R.id.txtAvisoNoite);
            t.setText("À noite e de madrugada passam menos ônibus e alguns horários "
                    + "deixam de existir. Confira com folga.");
            t.setVisibility(View.VISIBLE);
        }
        long dias = diasDesde(resp.dadosAte);
        if (dias > DIAS_AVISO_DADOS) {
            TextView t = cab.findViewById(R.id.txtAvisoDados);
            t.setText("Estimativas com dados de " + dias + " dias atrás (até "
                    + diaMes(resp.dadosAte) + ").");
            t.setVisibility(View.VISIBLE);
        }
    }

    private void explicarEstimativa() {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Como estimamos?")
                .setMessage("Usamos o histórico de viagens dos ônibus publicado pela Prefeitura "
                        + "(DATA.RIO) nas últimas 8 semanas, separado por linha, dia da semana "
                        + "e hora.\n\n"
                        + "• Tempo no ônibus: o que essa linha costuma levar entre os dois "
                        + "pontos nesse horário.\n"
                        + "• Espera: nas linhas que passam com frequência, a espera típica "
                        + "pelo intervalo real entre os ônibus; nas outras, o horário em que "
                        + "a linha costuma passar no ponto.\n"
                        + "• Caminhada: distância até o ponto a passo tranquilo.\n\n"
                        + "Não é tempo real: trânsito, chuva e imprevistos do dia não entram.")
                .setPositiveButton("Entendi", null)
                .show();
    }

    private static void mostrarVazio(TextView vazio, View chips, View lista, String msg) {
        vazio.setText(msg);
        vazio.setVisibility(View.VISIBLE);
        chips.setVisibility(View.GONE);
        lista.setVisibility(View.GONE);
    }

    private static String vazioSe(String s, String padrao) {
        return s == null || s.trim().isEmpty() ? padrao : s;
    }

    private static int horaInt(String iso) {
        int t = iso == null ? -1 : iso.indexOf('T');
        try {
            return t < 0 ? -1 : Integer.parseInt(iso.substring(t + 1, t + 3));
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static long diasDesde(String data) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(data);
            return (System.currentTimeMillis() - d.getTime()) / 86_400_000L;
        } catch (ParseException | NullPointerException e) {
            return 0;
        }
    }

    private static String diaMes(String data) {
        return data != null && data.length() >= 10
                ? data.substring(8, 10) + "/" + data.substring(5, 7) : "";
    }
}
