package br.uva.tcconibus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

/**
 * Gráfico pequeno de ônibus por hora (0h a 23h) de uma linha, com a hora da
 * viagem destacada na cor primária. Sem eixo vertical nem grade: a altura só
 * compara as horas entre si; o número da hora destacada vai no texto ao lado.
 */
public class BarrasHoras extends View {
    private final Paint barra = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint destaque = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint letra = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private int[] valores = new int[24];
    private int hora = -1;

    public BarrasHoras(Context c, AttributeSet a) {
        super(c, a);
        barra.setColor(ContextCompat.getColor(c, R.color.barra_ape));
        destaque.setColor(ContextCompat.getColor(c, R.color.azul_baia));
        letra.setColor(ContextCompat.getColor(c, R.color.cinza_calcada));
        letra.setTextSize(11 * getResources().getDisplayMetrics().density);
        letra.setTextAlign(Paint.Align.CENTER);
    }

    void definir(int[] porHora, int horaDestacada) {
        valores = porHora;
        hora = horaDestacada;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float dp = getResources().getDisplayMetrics().density;
        int max = 1;
        for (int v : valores) max = Math.max(max, v);
        float rotulo = letra.getTextSize() + 6 * dp;
        float altura = getHeight() - rotulo;
        float passo = getWidth() / 24f;
        float folga = Math.max(1f, passo * 0.18f);
        for (int h = 0; h < 24; h++) {
            float esq = h * passo + folga, dir = (h + 1) * passo - folga;
            if (valores[h] > 0) {
                float alto = Math.max(3 * dp, altura * valores[h] / max);
                r.set(esq, altura - alto, dir, altura);
                canvas.drawRoundRect(r, 2 * dp, 2 * dp, h == hora ? destaque : barra);
            } else {
                // hora sem operação típica: traço baixo, para não parecer dado faltando
                r.set(esq, altura - dp, dir, altura);
                canvas.drawRect(r, barra);
            }
            if (h % 6 == 0) {
                canvas.drawText(h + "h", h * passo + passo / 2, getHeight() - 2 * dp, letra);
            }
        }
    }
}
