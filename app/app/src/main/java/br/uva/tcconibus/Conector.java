package br.uva.tcconibus;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import androidx.core.content.ContextCompat;

/**
 * Linha vertical que liga um passo da viagem ao seguinte: pontilhada e cinza
 * para caminhada, cheia e na cor primária para o trecho de ônibus.
 * (O Android não desenha linha pontilhada vertical com um drawable simples.)
 */
public class Conector extends View {
    private final Paint tinta = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Passo.Conector tipo = Passo.Conector.NENHUM;

    public Conector(Context c, AttributeSet a) {
        super(c, a);
        tinta.setStrokeCap(Paint.Cap.ROUND);
        // Pontilhado desenhado por software: em aparelhos antigos a aceleração
        // por hardware ignora o efeito tracejado. A view é pequena; custo baixo.
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    void definir(Passo.Conector t) {
        tipo = t;
        float dp = getResources().getDisplayMetrics().density;
        if (t == Passo.Conector.ONIBUS) {
            tinta.setColor(ContextCompat.getColor(getContext(), R.color.azul_baia));
            tinta.setStrokeWidth(5 * dp);
            tinta.setPathEffect(null);
        } else {
            tinta.setColor(ContextCompat.getColor(getContext(), R.color.cinza_calcada));
            tinta.setStrokeWidth(3 * dp);
            tinta.setPathEffect(new DashPathEffect(new float[]{0.1f, 7 * dp}, 0));
        }
        setVisibility(t == Passo.Conector.NENHUM ? INVISIBLE : VISIBLE);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (tipo == Passo.Conector.NENHUM) return;
        float x = getWidth() / 2f;
        float dp = getResources().getDisplayMetrics().density;
        canvas.drawLine(x, 3 * dp, x, getHeight() - 3 * dp, tinta);
    }
}
