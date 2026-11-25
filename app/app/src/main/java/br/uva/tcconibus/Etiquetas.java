package br.uva.tcconibus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Etiquetas dos cartões de resultado: "Mais rápida", "Menos caminhada" e
 * "Sem troca". São calculadas sobre TODAS as opções da busca (diretas e com
 * troca), e não só sobre as visíveis, para a etiqueta não mudar de dono quando
 * o usuário troca o filtro. Nada é inventado: só comparam campos que a API já
 * devolve.
 *
 * Regras:
 * - "Mais rápida": menor tempo total (chega mais cedo, pois todas saem no
 *   mesmo horário). Empates ganham todos.
 * - "Menos caminhada": menor caminhada somada (até o ponto, na troca e até o
 *   destino). Empates ganham todos.
 * - Essas duas só aparecem se houver diferença entre as opções: se todas
 *   empatam, a etiqueta não diz nada e fica de fora.
 * - "Sem troca": linhas diretas, só quando a busca também trouxe opções com
 *   troca (se tudo é direto, a etiqueta seria óbvia).
 */
final class Etiquetas {

    static final String MAIS_RAPIDA = "Mais rápida";
    static final String MENOS_CAMINHADA = "Menos caminhada";
    static final String SEM_TROCA = "Sem troca";

    private Etiquetas() {
    }

    /** Etiquetas de cada opção (por identidade do objeto), na ordem de exibição. */
    static Map<Opcao, List<String>> calcular(List<Opcao> diretas, List<Opcao> trocas) {
        List<Opcao> todas = new ArrayList<>(diretas);
        todas.addAll(trocas);
        Map<Opcao, List<String>> r = new IdentityHashMap<>();
        if (todas.isEmpty()) return r;

        int minTotal = Integer.MAX_VALUE, maxTotal = Integer.MIN_VALUE;
        int minCam = Integer.MAX_VALUE, maxCam = Integer.MIN_VALUE;
        for (Opcao o : todas) {
            minTotal = Math.min(minTotal, o.totalMin);
            maxTotal = Math.max(maxTotal, o.totalMin);
            minCam = Math.min(minCam, o.caminhadaTotalMin());
            maxCam = Math.max(maxCam, o.caminhadaTotalMin());
        }
        boolean misturado = !diretas.isEmpty() && !trocas.isEmpty();

        for (Opcao o : todas) {
            List<String> e = new ArrayList<>(3);
            if (minTotal < maxTotal && o.totalMin == minTotal) e.add(MAIS_RAPIDA);
            if (minCam < maxCam && o.caminhadaTotalMin() == minCam) e.add(MENOS_CAMINHADA);
            if (misturado && !o.baldeacao()) e.add(SEM_TROCA);
            r.put(o, Collections.unmodifiableList(e));
        }
        return r;
    }
}
