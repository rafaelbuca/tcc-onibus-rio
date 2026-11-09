package br.uva.tcconibus;

import android.text.TextUtils;

/**
 * Frases mostradas ao usuário a partir de uma Opcao.
 * Ficam separadas das telas para que o visual possa mudar sem mexer nelas.
 */
final class Texto {
    private Texto() { }

    static String titulo(Opcao o) {
        String destino = o.destinoLinha.isEmpty() ? "" : " → " + o.destinoLinha;
        return "Linha " + o.linha + destino + "   " + o.totalMin + " min";
    }

    static String embarque(Opcao o) {
        return "Embarque: " + o.embarque.nome + " (" + o.caminhadaInicialMin + " min a pé)";
    }

    static String espera(Opcao o) {
        if ("estimada".equals(o.metodoEspera)) {
            return "Espera estimada: cerca de " + o.esperaMin + " min (embarque ~" + o.horarioEmbarque + ")";
        }
        return "Próximo ônibus previsto às " + o.horarioEmbarque + " (espera de " + o.esperaMin + " min)";
    }

    static String tempos(Opcao o) {
        return "No ônibus: " + o.veiculoMin + " min (entre " + o.veiculoMinFaixa + " e "
                + o.veiculoMaxFaixa + ") até " + o.desembarque.nome
                + ", depois " + o.caminhadaFinalMin + " min a pé";
    }

    static String chegada(Opcao o) {
        String aviso = o.avisoCaminhada ? " · atenção: caminhada longa" : "";
        return "Chegada estimada " + o.chegadaEstimada + " · confiança " + o.confianca + aviso;
    }

    static String detalhe(Opcao o) {
        StringBuilder s = new StringBuilder();
        s.append(o.nomeLinha.isEmpty() ? "Linha " + o.linha : o.nomeLinha).append("\n\n");
        s.append("1. Caminhe ").append(o.caminhadaInicialMin).append(" min (")
                .append(o.caminhadaInicialM).append(" m) até ").append(o.embarque.nome).append(".\n");
        s.append("2. ").append(espera(o)).append(".\n");
        s.append("3. Fique no ônibus por ").append(o.veiculoMin).append(" min (provavelmente entre ")
                .append(o.veiculoMinFaixa).append(" e ").append(o.veiculoMaxFaixa)
                .append(") e desça em ").append(o.desembarque.nome).append(".\n");
        s.append("4. Caminhe ").append(o.caminhadaFinalMin).append(" min (")
                .append(o.caminhadaFinalM).append(" m) até o destino.\n\n");
        s.append("Total: ").append(o.totalMin).append(" min · chegada estimada ")
                .append(o.chegadaEstimada).append("\n");
        if (!o.proximasSaidas.isEmpty()) {
            s.append("Próximos ônibus previstos nesta parada: ")
                    .append(TextUtils.join(", ", o.proximasSaidas)).append("\n");
        }
        s.append("Confiança da estimativa: ").append(o.confianca).append("\n\n");
        s.append("Tempos estimados a partir do histórico de viagens (DATA.RIO); "
                + "não refletem o trânsito em tempo real.");
        return s.toString();
    }

    /** "08:57" -> "08h57" (formato do conceito Sinal). */
    static String hora(String hhmm) {
        if (hhmm == null || hhmm.length() < 5 || hhmm.charAt(2) != ':') return hhmm == null ? "" : hhmm;
        return hhmm.substring(0, 2) + "h" + hhmm.substring(3, 5);
    }

    /** "2026-11-05T08:00" -> "08h00". */
    static String horaDaConsulta(String isoDataHora) {
        int t = isoDataHora == null ? -1 : isoDataHora.indexOf('T');
        return t < 0 ? "" : hora(isoDataHora.substring(t + 1));
    }

    /** "Dia Útil" / "Sabado" / "Domingo" da API -> texto para o usuário. */
    static String tipoDia(String api) {
        if (api == null) return "";
        if (api.startsWith("Dia")) return "dia útil";
        if (api.startsWith("Sab")) return "sábado";
        if (api.startsWith("Dom")) return "domingo ou feriado";
        return api.toLowerCase();
    }

    static String sentido(Opcao o) {
        if (!o.destinoLinha.isEmpty()) return o.destinoLinha;
        return o.nomeLinha.isEmpty() ? "—" : o.nomeLinha;
    }

    /** Linha do cartão sobre quando o ônibus passa no ponto (pode ter negrito). */
    static String passagemHtml(Opcao o) {
        String ponto = "<b>" + TextUtils.htmlEncode(o.embarque.nome) + "</b>";
        if ("estimada".equals(o.metodoEspera)) {
            return "Passa com frequência no ponto " + ponto + " · espera típica de "
                    + o.esperaMin + " min";
        }
        return "Costuma passar no ponto " + ponto + " por volta de <b>" + hora(o.horarioEmbarque) + "</b>";
    }

    /**
     * Nome completo do OpenStreetMap -> {título, detalhe}. Ex.:
     * "391, Rua Barata Ribeiro, Bairro Peixoto, Copacabana, Rio de Janeiro,
     *  Região Sudeste, 22031-011, Brasil"
     *  -> {"Rua Barata Ribeiro, 391", "Bairro Peixoto, Copacabana · CEP 22031-011"}
     */
    static String[] endereco(String nome) {
        java.util.List<String> partes = new java.util.ArrayList<>();
        String cep = "";
        for (String bruto : (nome == null ? "" : nome).split(",")) {
            String p = bruto.trim();
            if (p.isEmpty() || p.equals("Brasil") || p.startsWith("Região ")
                    || p.equals("Rio de Janeiro")) continue;
            if (p.matches("\\d{5}-?\\d{3}")) { cep = p; continue; }
            partes.add(p);
        }
        if (partes.isEmpty()) return new String[]{nome == null ? "" : nome, ""};
        String titulo = partes.remove(0);
        if (titulo.matches("\\d+[A-Za-z]?") && !partes.isEmpty()) {
            titulo = partes.remove(0) + ", " + titulo;      // "391, Rua X" -> "Rua X, 391"
        }
        String detalhe = TextUtils.join(", ", partes.subList(0, Math.min(2, partes.size())));
        if (!cep.isEmpty()) detalhe += (detalhe.isEmpty() ? "" : " · ") + "CEP " + cep;
        return new String[]{titulo, detalhe};
    }
}
