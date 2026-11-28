package br.uva.tcconibus;

import android.text.TextUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * Frases mostradas ao usuário a partir de uma Opcao.
 * Ficam separadas das telas para que o visual possa mudar sem mexer nelas.
 *
 * Linguagem de estimativa: "costuma passar por volta de", "chega por volta de".
 * Nunca "chega em 5 min" nem "próximo ônibus às": os horários vêm do histórico,
 * não de tempo real.
 */
final class Texto {
    private Texto() { }

    // ------------------------------------------------------------ cartão (resultados)
    static String sentido(Trecho t) {
        if (!t.destinoLinha.isEmpty()) return t.destinoLinha;
        return t.nomeLinha.isEmpty() ? "—" : t.nomeLinha;
    }

    /** Linha do cartão sobre quando o (primeiro) ônibus passa no ponto (pode ter negrito). */
    static String passagemHtml(Opcao o) {
        Trecho t = o.primeiro();
        String ponto = pontoHtml(t.embarque.nome);
        if (t.frequente()) {
            return "Passa com frequência no " + ponto + " · espera típica de "
                    + t.esperaMin + " min";
        }
        return "Costuma passar no " + ponto + " por volta de <b>" + hora(t.horarioEmbarque) + "</b>";
    }

    /** "Troca no ponto X" / "Troca entre X e Y (2 min a pé)" para o cartão de baldeação. */
    static String trocaHtml(Opcao o) {
        Trecho a = o.primeiro(), b = o.ultimo();
        if (mesmoPonto(a.desembarque, b.embarque)) {
            return "Troca de ônibus no " + pontoHtml(a.desembarque.nome);
        }
        return "Troca de ônibus: desça em " + negrito(a.desembarque.nome) + " e ande "
                + minutos(o.caminhadaTrocaMin) + " até " + negrito(b.embarque.nome);
    }

    static String resumoDiretas(int n, boolean porChegada) {
        return n + (n == 1 ? " linha direta" : " linhas diretas")
                + " · " + (porChegada ? "pela chegada" : "pela caminhada");
    }

    static String resumoBaldeacoes(int n, boolean porChegada) {
        return n + (n == 1 ? " opção" : " opções") + " com uma troca de ônibus"
                + " · " + (porChegada ? "pela chegada" : "pela caminhada");
    }

    static final String AVISO_SEM_DIRETA =
            "Nenhuma linha direta liga esses dois lugares. Estas opções têm uma troca "
                    + "de ônibus no caminho.";

    static final String RODAPE_DIRETAS =
            "Horários estimados com o histórico de viagens da Prefeitura (DATA.RIO), "
                    + "não em tempo real.";

    static final String FILTRO_TODAS = "Todas";
    static final String FILTRO_DIRETAS = "Linhas diretas";
    static final String FILTRO_DUAS_LINHAS = "Com duas linhas";

    /** "5 opções: 3 diretas e 2 com duas linhas · pela chegada" (o que houver). */
    static String resumoLista(int diretas, int trocas, boolean porChegada) {
        String ordem = " · " + (porChegada ? "pela chegada" : "pela caminhada");
        if (trocas == 0) return resumoDiretas(diretas, porChegada);
        if (diretas == 0) return resumoBaldeacoes(trocas, porChegada);
        return (diretas + trocas) + " opções: " + diretas
                + (diretas == 1 ? " direta" : " diretas") + " e " + trocas
                + " com duas linhas" + ordem;
    }

    static String avisoRaio(int raioM) {
        return "Não há ônibus perto. Ampliamos a busca para pontos a até "
                + (raioM % 1000 == 0 ? (raioM / 1000) + " km"
                   : String.format(java.util.Locale.ROOT, "%.1f", raioM / 1000.0).replace('.', ',') + " km")
                + " de distância, então a caminhada é longa.";
    }

    static final String RODAPE_BALDEACAO =
            "Na troca de ônibus, a espera pelo segundo ônibus também é estimada, então a "
                    + "chegada fica mais incerta. Confira com folga. Horários estimados com o "
                    + "histórico de viagens da Prefeitura (DATA.RIO), não em tempo real.";

    // ------------------------------------------------------------ detalhe
    static String linhaDoPlaca(Trecho t) {
        return "Linha " + t.linha;
    }

    static String subtituloDetalhe(Opcao o) {
        if (!o.baldeacao()) return "sentido " + sentido(o.primeiro());
        Trecho a = o.primeiro(), b = o.ultimo();
        String onde = mesmoPonto(a.desembarque, b.embarque)
                ? a.desembarque.nome : a.desembarque.nome + " → " + b.embarque.nome;
        return "Uma troca de ônibus, em " + onde;
    }

    static String duracao(Opcao o) {
        return "Cerca de " + o.totalMin + " min de porta a porta";
    }

    static String rodapeDetalhe(String dadosAte) {
        String dia = diaMes(dadosAte);
        return (dia.isEmpty() ? "Estimativa" : "Estimativa com dados até " + dia)
                + ", a partir do histórico de viagens da Prefeitura (DATA.RIO). "
                + "Não é tempo real: trânsito, chuva e imprevistos do dia não entram.";
    }

    static String confianca(Opcao o) {
        String c = o.confianca.isEmpty() ? o.primeiro().confianca : o.confianca;
        return c.isEmpty() ? "" : "Confiança da estimativa: " + c;
    }

    /** Passo a passo da viagem, para um ou dois ônibus. */
    static List<Passo> passos(Opcao o) {
        List<Passo> p = new ArrayList<>();
        Trecho primeiro = o.primeiro();
        p.add(new Passo(R.drawable.ic_ape,
                "Caminhe até o " + pontoHtml(primeiro.embarque.nome),
                caminhada(o.caminhadaInicialMin, o.caminhadaInicialM)
                        + saiaAte(primeiro, o.caminhadaInicialMin),
                Passo.Conector.APE));
        for (int i = 0; i < o.trechos.size(); i++) {
            Trecho t = o.trechos.get(i);
            boolean ultimo = i == o.trechos.size() - 1;
            if (i > 0) {
                Trecho antes = o.trechos.get(i - 1);
                if (!mesmoPonto(antes.desembarque, t.embarque)) {
                    p.add(new Passo(R.drawable.ic_ape,
                            "Caminhe até o " + pontoHtml(t.embarque.nome),
                            caminhada(o.caminhadaTrocaMin, o.caminhadaTrocaM),
                            Passo.Conector.APE));
                }
            }
            String titulo = (i > 0 && mesmoPonto(o.trechos.get(i - 1).desembarque, t.embarque)
                    ? "No mesmo ponto, pegue a linha " : "Pegue a linha ")
                    + negrito(t.linha) + " sentido " + negrito(sentido(t));
            p.add(new Passo(R.drawable.ic_onibus, titulo, onibus(t), Passo.Conector.ONIBUS, t, i));
            String desca = ultimo || o.trechos.size() == 1 ? "Desça no " : "Desça para trocar no ";
            String chega = t.chegadaPonto.isEmpty() ? "" : "Por volta de " + hora(t.chegadaPonto);
            p.add(new Passo(R.drawable.ic_parada, desca + pontoHtml(t.desembarque.nome), chega,
                    Passo.Conector.APE));
        }
        p.add(new Passo(R.drawable.ic_ape, "Caminhe até o destino",
                caminhada(o.caminhadaFinalMin, o.caminhadaFinalM), Passo.Conector.APE));
        p.add(new Passo(R.drawable.ic_destino, "Chegada ao destino",
                "Por volta de " + hora(o.chegadaEstimada), Passo.Conector.NENHUM));
        return p;
    }

    private static String onibus(Trecho t) {
        String passa = t.frequente()
                ? "Passa com frequência: espera típica de " + t.esperaMin + " min."
                : "Costuma passar por volta de " + hora(t.horarioEmbarque) + "."
                        + depoisDesse(t);
        String varia = "estavel".equals(t.variabilidade) ? "; tempo estável nesse horário"
                : "alta".equals(t.variabilidade) ? "; costuma variar bastante nesse horário"
                : "";
        String faixa = t.veiculoMinFaixa == t.veiculoMaxFaixa ? ""
                : " (entre " + t.veiculoMinFaixa + " e " + t.veiculoMaxFaixa + varia + ")";
        return passa + " Cerca de " + t.veiculoMin + " min no ônibus" + faixa + "."
                + programadoReal(t);
    }

    /**
     * Programado × real: " Pela tabela da Prefeitura: 30 min; na prática,
     * cerca de 12 min a mais." Vazio sem o tempo programado.
     */
    static String programadoReal(Trecho t) {
        if (t.tempoProgramadoMin <= 0) return "";
        int dif = t.veiculoMin - t.tempoProgramadoMin;
        String s = " Pela tabela da Prefeitura: " + t.tempoProgramadoMin + " min";
        if (Math.abs(dif) < 3) return s + ", parecido com o real.";
        return s + "; na prática, cerca de " + Math.abs(dif) + " min a "
                + (dif > 0 ? "mais" : "menos") + ".";
    }

    /**
     * Linha pouco frequente: os horários seguintes ao do embarque, para quem
     * perder o ônibus (" Depois desse: 22h20 e 23h20."). Vazio se não houver.
     */
    static String depoisDesse(Trecho t) {
        List<String> seg = new ArrayList<>();
        for (String p : t.proximasSaidas) {
            if (!p.equals(t.horarioEmbarque)) seg.add(hora(p));
        }
        if (seg.isEmpty()) return "";
        String lista = seg.size() == 1 ? seg.get(0)
                : String.join(", ", seg.subList(0, seg.size() - 1)) + " e " + seg.get(seg.size() - 1);
        return " Depois desse: " + lista + ".";
    }

    /** Para linhas pouco frequentes, até quando sair para pegar o horário. */
    private static String saiaAte(Trecho t, int caminhadaMin) {
        if (t.frequente()) return "";
        String s = menosMinutos(t.horarioEmbarque, caminhadaMin);
        return s.isEmpty() ? "" : " · saia até por volta de " + hora(s);
    }

    private static String caminhada(int min, int metros) {
        return minutos(min) + (metros > 0 ? " · " + metros + " m" : "");
    }

    /**
     * Resumo em texto puro para compartilhar (WhatsApp, e-mail). Termina com o
     * aviso de que os horários são estimativas pelo histórico, não tempo real.
     */
    static String resumoCompartilhar(Opcao o, String origem, String destino) {
        StringBuilder s = new StringBuilder("Viagem de ônibus");
        boolean temOrigem = origem != null && !origem.isEmpty();
        boolean temDestino = destino != null && !destino.isEmpty();
        if (temOrigem || temDestino) {
            s.append(": ").append(temOrigem ? origem : "origem")
                    .append(" → ").append(temDestino ? destino : "destino");
        }
        s.append("\n\n");
        for (int i = 0; i < o.trechos.size(); i++) {
            Trecho t = o.trechos.get(i);
            int andar = i == 0 ? o.caminhadaInicialMin : o.caminhadaTrocaMin;
            s.append(i == 0 ? "1º ônibus" : "Troca: 2º ônibus").append(" — linha ").append(t.linha)
                    .append(" (sentido ").append(sentido(t)).append(")\n")
                    .append("Embarque no ").append(ponto(t.embarque.nome));
            if (andar > 0) s.append(" (").append(minutos(andar)).append(" a pé)");
            s.append(t.frequente()
                    ? ". Passa com frequência: espera típica de " + t.esperaMin + " min."
                    : ". Costuma passar por volta de " + hora(t.horarioEmbarque) + ".");
            s.append("\nDesça em ").append(t.desembarque.nome).append(".\n\n");
        }
        if (o.caminhadaFinalMin > 0) {
            s.append("Depois, ").append(minutos(o.caminhadaFinalMin)).append(" a pé até o destino.\n");
        }
        s.append("Chegada por volta de ").append(hora(o.chegadaEstimada))
                .append(" (").append(duracaoTotal(o.totalMin)).append(").\n");
        if (o.tarifaTotal >= 0) {
            s.append("Passagem: ").append(reais(o.tarifaTotal))
                    .append(o.baldeacao() && o.tarifaIntegracao ? " com o Bilhete Único" : "")
                    .append(".\n");
        }
        s.append("\n")
                .append("Horários estimados pelo histórico de viagens da Prefeitura do Rio; ")
                .append("não é tempo real.");
        return s.toString();
    }

    // ------------------------------------------------------------ padrão da linha
    /** Texto do link discreto no detalhe. Só chama atenção quando é irregular. */
    static String linkPadrao(Trecho t) {
        return "irregular".equals(t.regularidade)
                ? "Linha " + t.linha + ": intervalos irregulares nesse horário"
                : "Como a linha " + t.linha + " costuma passar";
    }

    /**
     * Explicação da regularidade na hora da viagem, em linguagem simples.
     * Linha frequente: a espera é estimada pelos intervalos, então a frase fala
     * da espera. Linha que passa pouco: o app usa o horário em que ela costuma
     * passar, então a frase fala de chegar perto desse horário.
     */
    static String regularidade(Trecho t) {
        String cada = t.intervaloMin > 0 ? " (em média, um a cada " + t.intervaloMin + " min)" : "";
        boolean freq = t.frequente();
        switch (t.regularidade) {
            case "regular":
                return freq
                        ? "Nesse horário os ônibus costumam vir bem espaçados" + cada
                                + ". A espera fica perto da metade do intervalo."
                        : "Nesse horário a linha passa pouco" + cada + ", mas com intervalos "
                                + "regulares: chegando ao ponto perto do horário indicado, "
                                + "a espera tende a ser curta.";
            case "pouco_regular":
                return freq
                        ? "Nesse horário os intervalos variam um pouco" + cada
                                + ": às vezes dois ônibus vêm próximos e depois demora mais. "
                                + "A espera estimada já leva isso em conta."
                        : "Nesse horário a linha passa pouco" + cada + " e os horários variam "
                                + "um pouco de um dia para outro. Chegue ao ponto alguns "
                                + "minutos antes do horário indicado.";
            case "irregular":
                return freq
                        ? "Nesse horário os intervalos são irregulares" + cada
                                + ": é comum os ônibus virem agrupados e depois um buraco longo. "
                                + "A espera estimada já leva isso em conta, mas saia com folga."
                        : "Nesse horário a linha passa pouco" + cada + " e os horários variam "
                                + "bastante de um dia para outro. Chegue com folga ao ponto.";
            default:
                return "Não há viagens suficientes nesse horário para dizer se os "
                        + "intervalos são regulares.";
        }
    }

    /** Linha abaixo do gráfico, sobre a barra em azul. */
    static String onibusNaHora(Trecho t, int hora) {
        if (hora < 0 || t.onibusPorHora == null) return "";
        int n = t.onibusPorHora[hora];
        return n == 0
                ? "Na hora da sua viagem (em azul) a linha costuma não ter saídas regulares."
                : "Na hora da sua viagem (em azul): cerca de " + n + " ônibus por hora.";
    }

    /** Quantas horas do dia têm tempo no ônibus calculado (o gráfico só aparece com 3+). */
    static int horasComTempo(Trecho t) {
        int n = 0;
        if (t.tempoPorHora != null) for (int v : t.tempoPorHora) if (v > 0) n++;
        return n;
    }

    /** Frase acima do gráfico: o tempo na hora da viagem (em azul). */
    static String tempoNoDia(Trecho t, int hora) {
        int[] v = t.tempoPorHora;
        int min = Integer.MAX_VALUE, max = 0;
        for (int x : v) if (x > 0) { min = Math.min(min, x); max = Math.max(max, x); }
        String agora = hora >= 0 && v[hora] > 0
                ? "Na hora da sua viagem (em azul): cerca de " + v[hora] + " min no ônibus." : "";
        if (max > 0 && max - min < 3) {
            return (agora + " O tempo quase não muda ao longo do dia.").trim();
        }
        return agora;
    }

    /**
     * Melhor hora de um período (de/ate, inclusive): a de menor tempo no
     * ônibus, "10h · 24 min"; empate fica com a mais cedo. "—" sem dados.
     */
    static String melhorHora(Trecho t, int de, int ate) {
        int melhor = -1;
        for (int h = de; h <= ate; h++) {
            int x = t.tempoPorHora[h];
            if (x > 0 && (melhor < 0 || x < t.tempoPorHora[melhor])) melhor = h;
        }
        return melhor < 0 ? "sem viagens" : melhor + "h · " + t.tempoPorHora[melhor] + " min";
    }

    // ------------------------------------------------------------ tempo real
    /** Linha pequena abaixo: idade da posição e fonte. */
    static String tempoRealFonte(org.json.JSONObject r) {
        if (!r.has("idade_s")) return "GPS da Prefeitura";
        int s = r.optInt("idade_s");
        String base = "gps".equals(r.optString("velocidade"))
                ? " · tempo pela velocidade do ônibus agora"
                : "gps_e_historico".equals(r.optString("velocidade"))
                ? " · tempo pela velocidade do ônibus e o histórico" : "";
        return "Posição de " + (s < 60 ? s + " s" : (s / 60) + " min") + " atrás · GPS da Prefeitura"
                + base;
    }

    /** Hora (0-23) de um "HH:MM"; -1 se não der para ler. */
    static int horaDe(String hhmm) {
        try {
            return Integer.parseInt(hhmm.substring(0, 2)) % 24;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------ passagem
    static String reais(double v) {
        return String.format(java.util.Locale.forLanguageTag("pt-BR"), "R$ %.2f", v);
    }

    /**
     * Preço curto para o cartão, discreto: "R$ 5,00"; na troca integrada,
     * "R$ 5,00 com integração"; linha executiva em negrito, porque foge do comum.
     * Vazio se a API não mandou a tarifa.
     */
    static String precoCartaoHtml(Opcao o) {
        if (o.tarifaTotal < 0) return "";
        String v = reais(o.tarifaTotal);
        if (o.tarifaExecutiva) return "<b>" + v + " · executivo</b>";
        if (o.baldeacao()) {
            if (!o.tarifaIntegracao) return "<b>" + v + "</b>";
            // "R$ 10,00 (R$ 5,00 com integração)": espaços inseparáveis dentro de cada
            // parte, para que, se não couber numa linha, a quebra fique antes do "("
            String nb = "\u00A0";
            return reais(o.tarifaSemIntegracao).replace(" ", nb) + " ("
                    + (v + " com integração)").replace(" ", nb);
        }
        return v;
    }

    /** Explicação da passagem no detalhe da viagem. */
    static String precoDetalhe(Opcao o) {
        if (o.tarifaTotal < 0) return "";
        String s;
        if (o.baldeacao() && o.tarifaIntegracao) {
            s = "Passagem: " + reais(o.tarifaTotal) + " com o Bilhete Único (cartão Jaé ou QR Code), "
                    + "que vale para os dois ônibus. Pagando cada ônibus no cartão de crédito ou "
                    + "débito: " + reais(o.tarifaSemIntegracao) + ".";
        } else if (o.baldeacao()) {
            StringBuilder partes = new StringBuilder();
            for (int i = 0; i < o.tarifaPorTrecho.size(); i++) {
                if (i > 0) partes.append(" + ");
                partes.append(reais(o.tarifaPorTrecho.get(i)));
            }
            s = "Passagem: " + reais(o.tarifaTotal) + " (" + partes + "; essas linhas não têm "
                    + "integração entre si).";
        } else if (o.tarifaExecutiva) {
            s = "Passagem: " + reais(o.tarifaTotal) + " (linha executiva).";
        } else {
            s = "Passagem: " + reais(o.tarifaTotal) + ".";
        }
        return s + "\nTarifa de set/2026, pelo GTFS da Prefeitura.";
    }

    /** Duração total da viagem para o cartão: "52 min de viagem", "1 h 15 min de viagem". */
    static String duracaoTotal(int min) {
        if (min < 60) return minutos(min) + " de viagem";
        int h = min / 60, m = min % 60;
        return h + " h" + (m > 0 ? " " + m + " min" : "") + " de viagem";
    }

    private static String minutos(int min) {
        return min < 1 ? "menos de 1 min" : min + " min";
    }

    /**
     * "ponto X", sem repetir a palavra quando o nome já começa com ela
     * (ex.: "Ponto Final: Saens Peña" vira só "Ponto Final: Saens Peña").
     */
    static String ponto(String nome) {
        return comecaComPonto(nome) ? nome : "ponto " + nome;
    }

    /** O mesmo, com o nome em negrito (para textos em HTML). */
    static String pontoHtml(String nome) {
        return comecaComPonto(nome) ? negrito(nome) : "ponto " + negrito(nome);
    }

    private static boolean comecaComPonto(String nome) {
        return nome != null && nome.regionMatches(true, 0, "ponto ", 0, 6);
    }

    static boolean mesmoPonto(Parada a, Parada b) {
        return a.stopId.equals(b.stopId);
    }

    private static String negrito(String s) {
        return "<b>" + TextUtils.htmlEncode(s == null ? "" : s) + "</b>";
    }

    /** "08:04" menos 3 min -> "08:01" ("" se o formato não for HH:MM). */
    static String menosMinutos(String hhmm, int min) {
        try {
            int t = Integer.parseInt(hhmm.substring(0, 2)) * 60
                    + Integer.parseInt(hhmm.substring(3, 5)) - min;
            t = ((t % 1440) + 1440) % 1440;
            return String.format(java.util.Locale.US, "%02d:%02d", t / 60, t % 60);
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** "2026-10-23" -> "23/10". */
    static String diaMes(String data) {
        return data != null && data.length() >= 10
                ? data.substring(8, 10) + "/" + data.substring(5, 7) : "";
    }

    // ------------------------------------------------------------ formatos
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

    // ------------------------------------------------------------ dia da saída
    private static final String[] DIA_SEMANA = {"dom", "seg", "ter", "qua", "qui", "sex", "sáb"};

    /** Hoje à meia-noite. */
    static java.util.Calendar diaDeHoje() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c;
    }

    static boolean ehHoje(java.util.Calendar c) {
        java.util.Calendar h = diaDeHoje();
        return c.get(java.util.Calendar.YEAR) == h.get(java.util.Calendar.YEAR)
                && c.get(java.util.Calendar.DAY_OF_YEAR) == h.get(java.util.Calendar.DAY_OF_YEAR);
    }

    /** "seg 16/11" */
    static String diaCurto(java.util.Calendar c) {
        return DIA_SEMANA[c.get(java.util.Calendar.DAY_OF_WEEK) - 1]
                + String.format(java.util.Locale.US, " %02d/%02d",
                c.get(java.util.Calendar.DAY_OF_MONTH), c.get(java.util.Calendar.MONTH) + 1);
    }

    /** Texto do botão: "Sair às 08h00" (hoje), "Amanhã às 08h00" ou "Seg 16/11 às 08h00". */
    static String botaoSaida(java.util.Calendar dia, int h, int m) {
        String hm = String.format(java.util.Locale.US, "%02dh%02d", h, m);
        if (dia == null || ehHoje(dia)) return "Sair às " + hm;
        java.util.Calendar amanha = diaDeHoje();
        amanha.add(java.util.Calendar.DAY_OF_MONTH, 1);
        if (dia.get(java.util.Calendar.YEAR) == amanha.get(java.util.Calendar.YEAR)
                && dia.get(java.util.Calendar.DAY_OF_YEAR) == amanha.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "Amanhã às " + hm;
        }
        String d = diaCurto(dia);
        return Character.toUpperCase(d.charAt(0)) + d.substring(1) + " às " + hm;
    }

    /**
     * Cabeçalho dos resultados a partir da consulta da API ("2026-11-16T08:00"):
     * "Saída às 08h00" hoje, "Saída seg 16/11 às 08h00" em outro dia.
     */
    /** "Chegar às 09h00" / "Chegar amanhã às 09h00" (busca "chegar até"). */
    static String chegadaDaConsulta(String iso) {
        return saidaDaConsulta(iso).replace("Saída às ", "Chegar às ").replace("Saída ", "Chegar ");
    }

    /** Botão da busca "chegar até": "Chegar às 09h00", "Amanhã, chegar 09h00". */
    static String botaoChegada(java.util.Calendar dia, int h, int m) {
        String s = botaoSaida(dia, h, m);
        return s.startsWith("Sair às ") ? s.replace("Sair às ", "Chegar às ")
                : s.replace(" às ", ", chegar ");
    }

    static String saidaDaConsulta(String iso) {
        String hm = horaDaConsulta(iso);
        if (iso == null || iso.length() < 10) return "Saída às " + hm;
        try {
            java.util.Calendar c = diaDeHoje();
            c.set(Integer.parseInt(iso.substring(0, 4)), Integer.parseInt(iso.substring(5, 7)) - 1,
                    Integer.parseInt(iso.substring(8, 10)));
            return ehHoje(c) ? "Saída às " + hm : "Saída " + diaCurto(c) + " às " + hm;
        } catch (RuntimeException e) {
            return "Saída às " + hm;
        }
    }
}
