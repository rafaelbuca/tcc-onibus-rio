package br.uva.tcconibus;

import java.util.Collections;
import java.util.List;

/**
 * Uma viagem do histórico: a opção em que a pessoa tocou "Estou no ônibus"
 * (tela de detalhe) para ir a um destino.
 *
 * Classe sem Android nem org.json, para as regras do Sinalzinho poderem ser
 * testadas fora do celular. Quem lê e grava em arquivo é a classe Historico.
 */
final class Viagem {
    /** Quando a viagem foi marcada (milissegundos desde 1970). */
    final long em;
    final String origemNome, destinoNome;
    final double dlat, dlon;
    /** Linhas na ordem da viagem: ["457"] ou ["457", "552"]. */
    final List<String> linhas;
    final int totalMin, esperaMin, caminhadaMin;
    /** Passagem total estimada; negativa quando não se sabe. */
    final double tarifa;
    /** JSON da opção e dados da busca, para reabrir o detalhe. Opacos aqui. */
    final String opcaoJson, buscaJson;

    Viagem(long em, String origemNome, String destinoNome, double dlat, double dlon,
           List<String> linhas, int totalMin, int esperaMin, int caminhadaMin, double tarifa,
           String opcaoJson, String buscaJson) {
        this.em = em;
        this.origemNome = origemNome == null ? "" : origemNome;
        this.destinoNome = destinoNome == null ? "" : destinoNome;
        this.dlat = dlat;
        this.dlon = dlon;
        this.linhas = Collections.unmodifiableList(linhas);
        this.totalMin = totalMin;
        this.esperaMin = esperaMin;
        this.caminhadaMin = caminhadaMin;
        this.tarifa = tarifa;
        this.opcaoJson = opcaoJson;
        this.buscaJson = buscaJson;
    }

    /** "457" ou "457 + 552". */
    String linhasTexto() {
        return String.join(" + ", linhas);
    }

    /** Distância aproximada em metros (equirretangular; basta para algumas centenas de metros). */
    static double distanciaM(double lat1, double lon1, double lat2, double lon2) {
        double r = 6_371_000;
        double x = Math.toRadians(lon2 - lon1) * Math.cos(Math.toRadians((lat1 + lat2) / 2));
        double y = Math.toRadians(lat2 - lat1);
        return Math.sqrt(x * x + y * y) * r;
    }
}
