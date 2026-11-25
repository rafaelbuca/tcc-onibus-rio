package br.uva.tcconibus;

/** Um passo da viagem na tela de detalhe (caminhar, pegar o ônibus, descer...). */
final class Passo {
    /** O que liga este passo ao seguinte: nada, caminhada (pontilhado) ou ônibus (barra). */
    enum Conector { NENHUM, APE, ONIBUS }

    final int icone;
    /** Título; pode ter negrito em HTML (<b>). */
    final String tituloHtml;
    final String detalhe;
    final Conector conector;
    /** Trecho de ônibus deste passo ("Pegue a linha..."), para o tempo real; null nos outros. */
    final Trecho trecho;
    /** Índice do trecho na opção (0 = 1º ônibus, 1 = 2º ônibus, na troca). */
    final int indiceTrecho;

    Passo(int icone, String tituloHtml, String detalhe, Conector conector) {
        this(icone, tituloHtml, detalhe, conector, null, -1);
    }

    Passo(int icone, String tituloHtml, String detalhe, Conector conector,
          Trecho trecho, int indiceTrecho) {
        this.icone = icone;
        this.tituloHtml = tituloHtml;
        this.detalhe = detalhe;
        this.conector = conector;
        this.trecho = trecho;
        this.indiceTrecho = indiceTrecho;
    }
}
