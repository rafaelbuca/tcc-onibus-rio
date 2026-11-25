package br.uva.tcconibus;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ListView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONException;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Tela 2 (conceito Sinal, página 4): as opções como cartões, numa lista só,
 * linhas diretas e com duas linhas juntas, a mais rápida primeiro. Os chips
 * mudam a ordem; o filtro (Todas / Linhas diretas / Com duas linhas) mostra
 * só um tipo. Nada é inventado aqui: tudo vem da resposta da API.
 */
public class ResultadosActivity extends AppCompatActivity {

    /** Dados com mais dias que isto ganham aviso de "estimativa antiga". */
    private static final int DIAS_AVISO_DADOS = 2;

    private final List<Opcao> diretas = new ArrayList<>();
    private final List<Opcao> trocas = new ArrayList<>();
    /** O que a lista mostra, já filtrado e ordenado. */
    private final List<Opcao> visiveis = new ArrayList<>();
    private boolean porChegada = true;
    /** Busca "chegar até": ordena por quem deixa sair mais tarde (com folga). */
    private boolean chegar;
    private String filtro = Texto.FILTRO_TODAS;
    private String dadosAte;
    private String tipoDia;
    private String horaConsulta;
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

        String dia = Texto.tipoDia(resp.tipoDia);
        chegar = !resp.chegarAte.isEmpty();
        txtSaida.setText((chegar ? Texto.chegadaDaConsulta(resp.chegarAte) + " com folga"
                : Texto.saidaDaConsulta(resp.horaConsulta))
                + (dia.isEmpty() ? "" : " · " + dia));

        dadosAte = resp.dadosAte;
        tipoDia = resp.tipoDia;
        horaConsulta = resp.horaConsulta;
        if (resp.opcoes.isEmpty() && resp.baldeacoes.isEmpty()) {
            mostrarVazio(vazio, chips, lista, resp.mensagem.isEmpty()
                    ? "Não encontramos linha direta entre esses dois pontos nesse horário."
                    : resp.mensagem.startsWith("Nenhuma linha direta")
                    ? resp.mensagem + " Também não achamos uma combinação com uma troca de ônibus."
                    : resp.mensagem);
            return;
        }
        diretas.addAll(resp.opcoes);
        trocas.addAll(resp.baldeacoes);

        // Cabeçalho e rodapé fazem parte da lista, para rolarem junto com os cartões.
        View cab = getLayoutInflater().inflate(R.layout.cabecalho_resultados, lista, false);
        View rod = getLayoutInflater().inflate(R.layout.rodape_resultados, lista, false);
        txtResumo = cab.findViewById(R.id.txtResumo);
        cab.findViewById(R.id.btnComoEstimamos).setOnClickListener(v -> explicarEstimativa());
        avisos(cab, resp);
        if (diretas.isEmpty()) {
            TextView t = cab.findViewById(R.id.txtAvisoBaldeacao);
            t.setText(Texto.AVISO_SEM_DIRETA);
            t.setVisibility(View.VISIBLE);
        }
        if (resp.raioAmpliadoM > 0) {
            TextView t = cab.findViewById(R.id.txtAvisoRaio);
            t.setText(Texto.avisoRaio(resp.raioAmpliadoM));
            t.setVisibility(View.VISIBLE);
        }
        ((TextView) rod.findViewById(R.id.txtRodape)).setText(
                trocas.isEmpty() ? Texto.RODAPE_DIRETAS : Texto.RODAPE_BALDEACAO);
        lista.addHeaderView(cab, null, false);
        lista.addFooterView(rod, null, false);

        adaptador = new OpcaoAdapter(this, visiveis);
        adaptador.definirEtiquetas(Etiquetas.calcular(diretas, trocas));
        lista.setAdapter(adaptador);
        prepararFiltro();
        atualizar();

        chips.setOnCheckedStateChangeListener((grupo, marcados) -> {
            porChegada = !marcados.contains(R.id.chipCaminhada);
            atualizar();
        });

        lista.setOnItemClickListener((pai, v, posicao, id) -> {
            Object item = pai.getItemAtPosition(posicao);
            if (!(item instanceof Opcao)) return;          // cabeçalho/rodapé
            Intent i = new Intent(this, DetalheActivity.class);
            i.putExtra("opcao", ((Opcao) item).json);
            i.putExtra("dados_ate", dadosAte);
            i.putExtra("tipo_dia", tipoDia);
            i.putExtra("hora_consulta", horaConsulta);
            i.putExtra("origem_nome", getIntent().getStringExtra("origem_nome"));
            i.putExtra("destino_nome", getIntent().getStringExtra("destino_nome"));
            for (String k : new String[]{"olat", "olon", "dlat", "dlon"}) {
                i.putExtra(k, getIntent().getDoubleExtra(k, Double.NaN));
            }
            startActivity(i);
        });
    }

    /** O filtro só aparece quando há os dois tipos; ao abrir, fica em "Todas". */
    private void prepararFiltro() {
        TextInputLayout campo = findViewById(R.id.campoFiltro);
        MaterialAutoCompleteTextView menu = findViewById(R.id.filtroTipo);
        if (diretas.isEmpty() || trocas.isEmpty()) {
            campo.setVisibility(View.GONE);
            return;
        }
        String[] escolhas = {Texto.FILTRO_TODAS, Texto.FILTRO_DIRETAS, Texto.FILTRO_DUAS_LINHAS};
        menu.setSimpleItems(escolhas);
        menu.setText(Texto.FILTRO_TODAS, false);
        menu.setOnItemClickListener((pai, v, posicao, id) -> {
            filtro = escolhas[posicao];
            atualizar();
        });
        campo.setVisibility(View.VISIBLE);
    }

    /**
     * Monta a lista: aplica o filtro e ordena pela chegada (total) ou pela
     * caminhada somada (empate vai pelo total). Diretas e com duas linhas
     * ficam misturadas; o cartão com duas placas mostra que tem troca.
     */
    private void atualizar() {
        visiveis.clear();
        if (!filtro.equals(Texto.FILTRO_DUAS_LINHAS)) visiveis.addAll(diretas);
        if (!filtro.equals(Texto.FILTRO_DIRETAS)) visiveis.addAll(trocas);
        Comparator<Opcao> porTotal = chegar
                ? (a, b) -> Integer.compare(a.totalFolgaMin, b.totalFolgaMin)
                : (a, b) -> Integer.compare(a.totalMin, b.totalMin);
        Collections.sort(visiveis, porChegada ? porTotal : (a, b) -> {
            int c = Integer.compare(a.caminhadaTotalMin(), b.caminhadaTotalMin());
            return c != 0 ? c : Integer.compare(a.totalMin, b.totalMin);
        });
        int nd = filtro.equals(Texto.FILTRO_DUAS_LINHAS) ? 0 : diretas.size();
        int nt = filtro.equals(Texto.FILTRO_DIRETAS) ? 0 : trocas.size();
        txtResumo.setText(Texto.resumoLista(nd, nt, porChegada));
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
