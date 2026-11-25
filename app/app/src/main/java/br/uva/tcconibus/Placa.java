package br.uva.tcconibus;

import android.content.Context;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

/**
 * Placa (letreiro) da linha: fundo escuro, número amarelo, letra condensada.
 * Uma opção com baldeação mostra duas placas com uma seta entre elas.
 */
final class Placa {
    private Placa() { }

    static TextView criar(Context c, String linha) {
        float dp = c.getResources().getDisplayMetrics().density;
        TextView t = new TextView(c);
        t.setText(linha);
        t.setContentDescription("Linha " + linha);
        t.setBackgroundResource(R.drawable.bg_letreiro);
        t.setTextColor(ContextCompat.getColor(c, R.color.amarelo_sinal));
        t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(Math.round(56 * dp));
        t.setPadding(Math.round(10 * dp), Math.round(4 * dp), Math.round(10 * dp), Math.round(4 * dp));
        return t;
    }

    /** Preenche `onde` com a(s) placa(s) da opção: "305" ou "305 › 130". */
    static void preencher(LinearLayout onde, Opcao o) {
        Context c = onde.getContext();
        float dp = c.getResources().getDisplayMetrics().density;
        onde.removeAllViews();
        for (int i = 0; i < o.trechos.size(); i++) {
            if (i > 0) {
                ImageView seta = new ImageView(c);
                seta.setImageResource(R.drawable.ic_voltar);
                seta.setRotation(180f);
                seta.setColorFilter(ContextCompat.getColor(c, R.color.cinza_calcada));
                seta.setImportantForAccessibility(ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        Math.round(20 * dp), Math.round(20 * dp));
                lp.setMarginStart(Math.round(6 * dp));
                lp.setMarginEnd(Math.round(6 * dp));
                onde.addView(seta, lp);
            }
            onde.addView(criar(c, o.trechos.get(i).linha));
        }
        if (o.baldeacao()) {
            onde.setContentDescription("Linha " + o.primeiro().linha + ", depois linha "
                    + o.ultimo().linha);
        }
    }
}
