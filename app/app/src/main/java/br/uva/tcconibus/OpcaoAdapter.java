package br.uva.tcconibus;

import android.content.Context;
import android.text.Html;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.card.MaterialCardView;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Preenche cada cartão da lista de resultados (layout item_opcao.xml, conceito
 * Sinal): placa(s) da linha, chegada em destaque, barra a pé / ônibus / a pé e
 * quando a linha costuma passar no ponto. Na baldeação a barra ganha a troca a
 * pé e o segundo ônibus. Etiquetas ("Mais rápida", "Menos caminhada", "Sem
 * troca") e a duração total ficam acima da barra. Tudo vem do que a API já devolve.
 */
class OpcaoAdapter extends ArrayAdapter<Opcao> {

    /** Peso mínimo de um trecho na barra, para caminhadas curtas não sumirem. */
    private static final float PESO_MINIMO = 3f;

    /** Etiquetas de cada opção ("Mais rápida" etc.), calculadas sobre a busca inteira. */
    private Map<Opcao, List<String>> etiquetas = new IdentityHashMap<>();

    OpcaoAdapter(Context c, List<Opcao> opcoes) {
        super(c, 0, opcoes);
    }

    void definirEtiquetas(Map<Opcao, List<String>> e) {
        etiquetas = e;
    }

    @Override
    public View getView(int posicao, View v, ViewGroup pai) {
        if (v == null) {
            v = LayoutInflater.from(getContext()).inflate(R.layout.item_opcao, pai, false);
        }
        Opcao o = getItem(posicao);
        if (o == null) return v;
        Trecho t1 = o.primeiro();
        boolean dois = o.baldeacao();

        Placa.preencher(v.findViewById(R.id.placas), o);
        if (dois) {
            texto(v, R.id.txtSentidoRotulo, "troca em");
            texto(v, R.id.txtSentido, t1.desembarque.nome);
        } else {
            texto(v, R.id.txtSentidoRotulo, "sentido");
            texto(v, R.id.txtSentido, Texto.sentido(t1));
        }
        String preco = Texto.precoCartaoHtml(o);
        // Preço simples (direta, tarifa comum) vai ao lado do tempo; com troca ou
        // executivo o texto é maior e vai numa linha própria logo abaixo.
        TextView precoLinha = v.findViewById(R.id.txtPrecoLinha);
        boolean precoAbaixo = !preco.isEmpty()
                && (o.baldeacao() || o.tarifaExecutiva || o.chegarAte());
        precoLinha.setVisibility(precoAbaixo ? View.VISIBLE : View.GONE);
        if (precoAbaixo) {
            precoLinha.setText(Html.fromHtml(preco, Html.FROM_HTML_MODE_COMPACT));
            preco = "";
        }
        if (o.chegarAte()) {
            // Busca "chegar até": em destaque, a hora de SAIR para chegar a tempo
            // mesmo num dia ruim; ao lado, a hora num dia típico.
            texto(v, R.id.txtChegadaRotulo, "Saia até, para chegar com folga");
            texto(v, R.id.txtChegada, Texto.hora(o.sairComFolga));
            ((TextView) v.findViewById(R.id.txtDuracao)).setText(Html.fromHtml(
                    "num dia típico, até " + Texto.hora(o.sairTipico)
                            + (preco.isEmpty() ? "" : " · " + preco),
                    Html.FROM_HTML_MODE_COMPACT));
        } else {
            texto(v, R.id.txtChegadaRotulo, "Chega ao destino por volta de");
            texto(v, R.id.txtChegada, Texto.hora(o.chegadaEstimada));
            ((TextView) v.findViewById(R.id.txtDuracao)).setText(Html.fromHtml(
                    Texto.duracaoTotal(o.totalMin) + (preco.isEmpty() ? "" : " · " + preco),
                    Html.FROM_HTML_MODE_COMPACT));
        }

        List<String> etq = etiquetas.get(o);
        if (etq == null) etq = Collections.emptyList();
        mostrar(v, R.id.etqRapida, etq.contains(Etiquetas.MAIS_RAPIDA));
        mostrar(v, R.id.etqCaminhada, etq.contains(Etiquetas.MENOS_CAMINHADA));
        mostrar(v, R.id.etqSemTroca, etq.contains(Etiquetas.SEM_TROCA));
        mostrar(v, R.id.etiquetas, !etq.isEmpty());

        // Barra proporcional ao tempo de cada trecho (a espera conta junto do ônibus).
        peso(v, R.id.barraApe1, o.caminhadaInicialMin);
        peso(v, R.id.barraOnibus, t1.esperaMin + t1.veiculoMin);
        View troca = v.findViewById(R.id.barraTroca);
        View onibus2 = v.findViewById(R.id.barraOnibus2);
        troca.setVisibility(dois && o.caminhadaTrocaM > 0 ? View.VISIBLE : View.GONE);
        onibus2.setVisibility(dois ? View.VISIBLE : View.GONE);
        if (dois) {
            Trecho t2 = o.ultimo();
            peso(v, R.id.barraTroca, o.caminhadaTrocaMin);
            peso(v, R.id.barraOnibus2, t2.esperaMin + t2.veiculoMin);
        }
        peso(v, R.id.barraApe2, o.caminhadaFinalMin);

        texto(v, R.id.txtApe1, o.caminhadaInicialMin + " min");
        int noOnibus = 0;
        for (Trecho t : o.trechos) noOnibus += t.veiculoMin;
        texto(v, R.id.txtOnibus, "cerca de " + noOnibus + " min"
                + (dois ? " em 2 ônibus" : ""));
        texto(v, R.id.txtApe2, o.caminhadaFinalMin + " min");

        ((TextView) v.findViewById(R.id.txtPassagem))
                .setText(Html.fromHtml(Texto.passagemHtml(o), Html.FROM_HTML_MODE_COMPACT));

        TextView txtTroca = v.findViewById(R.id.txtTroca);
        if (dois) {
            txtTroca.setText(Html.fromHtml(Texto.trocaHtml(o), Html.FROM_HTML_MODE_COMPACT));
            txtTroca.setVisibility(View.VISIBLE);
        } else {
            txtTroca.setVisibility(View.GONE);
        }

        TextView aviso = v.findViewById(R.id.txtAviso);
        if (o.avisoCaminhada) {
            aviso.setText("Caminhada longa (mais de 800 m)");
            aviso.setVisibility(View.VISIBLE);
        } else {
            aviso.setVisibility(View.GONE);
        }

        // A primeira opção da ordem atual ganha borda azul (é a "recomendada").
        MaterialCardView cartao = v.findViewById(R.id.cartao);
        float dp = getContext().getResources().getDisplayMetrics().density;
        boolean primeira = posicao == 0;
        cartao.setStrokeColor(ContextCompat.getColor(getContext(),
                primeira ? R.color.azul_baia : R.color.borda));
        cartao.setStrokeWidth(Math.round((primeira ? 2 : 1) * dp));
        return v;
    }

    private static void texto(View v, int id, String t) {
        ((TextView) v.findViewById(id)).setText(t);
    }

    private static void mostrar(View v, int id, boolean visivel) {
        v.findViewById(id).setVisibility(visivel ? View.VISIBLE : View.GONE);
    }

    private static void peso(View v, int id, int minutos) {
        View barra = v.findViewById(id);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) barra.getLayoutParams();
        lp.weight = Math.max(PESO_MINIMO, minutos);
        barra.setLayoutParams(lp);
    }
}
