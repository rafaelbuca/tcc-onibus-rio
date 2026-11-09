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

import java.util.List;

/**
 * Preenche cada cartão da lista de resultados (layout item_opcao.xml, conceito
 * Sinal): letreiro da linha, chegada em destaque, barra a pé / ônibus / a pé e
 * quando a linha costuma passar no ponto. Tudo vem do que a API já devolve.
 */
class OpcaoAdapter extends ArrayAdapter<Opcao> {

    /** Peso mínimo de um trecho na barra, para caminhadas curtas não sumirem. */
    private static final float PESO_MINIMO = 3f;

    OpcaoAdapter(Context c, List<Opcao> opcoes) {
        super(c, 0, opcoes);
    }

    @Override
    public View getView(int posicao, View v, ViewGroup pai) {
        if (v == null) {
            v = LayoutInflater.from(getContext()).inflate(R.layout.item_opcao, pai, false);
        }
        Opcao o = getItem(posicao);
        if (o == null) return v;

        texto(v, R.id.txtLetreiro, o.linha);
        texto(v, R.id.txtSentido, Texto.sentido(o));
        texto(v, R.id.txtChegada, Texto.hora(o.chegadaEstimada));

        // Barra proporcional ao tempo de cada trecho (a espera conta junto do ônibus).
        int onibus = o.esperaMin + o.veiculoMin;
        peso(v, R.id.barraApe1, o.caminhadaInicialMin);
        peso(v, R.id.barraOnibus, onibus);
        peso(v, R.id.barraApe2, o.caminhadaFinalMin);
        texto(v, R.id.txtApe1, o.caminhadaInicialMin + " min");
        texto(v, R.id.txtOnibus, "cerca de " + o.veiculoMin + " min");
        texto(v, R.id.txtApe2, o.caminhadaFinalMin + " min");

        ((TextView) v.findViewById(R.id.txtPassagem))
                .setText(Html.fromHtml(Texto.passagemHtml(o), Html.FROM_HTML_MODE_COMPACT));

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

    private static void peso(View v, int id, int minutos) {
        View barra = v.findViewById(id);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) barra.getLayoutParams();
        lp.weight = Math.max(PESO_MINIMO, minutos);
        barra.setLayoutParams(lp);
    }
}
