package br.uva.tcconibus;

import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sinalzinho, o assistente do app, feito por REGRAS (sem IA generativa).
 *
 * Duas partes:
 * 1. entender(): transforma a frase digitada numa Pergunta (o que a pessoa
 *    quer + o lugar, o período e o horário citados). Funciona por palavras-
 *    chave depois de normalizar o texto (minúsculas, sem acento, "pra" vira
 *    "para" etc.).
 * 2. responder(): responde as perguntas sobre o HISTÓRICO (viagens que a
 *    pessoa marcou com "Estou no ônibus"). As perguntas de ROTA são respondidas pela tela,
 *    que chama a API de busca e mostra os cartões.
 *
 * Nada é inventado: toda resposta sai do histórico guardado no celular ou da
 * mesma busca que o app já faz. Sem Android aqui, para poder testar fora do
 * celular.
 */
final class Sinalzinho {

    private Sinalzinho() {
    }

    enum Tipo {
        AJUDA, OI, OBRIGADO,
        /** Apagar o histórico guardado no celular (a tela confirma antes). */
        APAGAR,
        /** Rota para um lugar (consulta a API). */
        ROTA,
        HIST_RAPIDA, HIST_DEMORADA, CONTAR, LINHA_MAIS, DESTINO_MAIS, TEMPO_MEDIO, ULTIMA, GASTO,
        /** Resumo das viagens de um período ("como foi meu mês?"). */
        RESUMO,
        /** Onde está / quanto falta para o ônibus (GPS em tempo real; a tela consulta a API). */
        TEMPO_REAL,
        NAO_ENTENDI
    }

    /** Qual opção de rota escolher. */
    enum Criterio { GERAL, RAPIDA, MENOS_CAMINHADA, DEMORADA, MAIOR_ESPERA, MENOR_ESPERA, PRECO,
        /** Melhor horário do dia para ir (tempo no ônibus hora a hora). */
        MELHOR_HORA,
        /** "Preciso chegar às 8h": hora de sair com folga (busca "chegar até"). */
        CHEGAR,
        /** A opção mais previsível (regularidade dos ônibus e variação do tempo). */
        CONFIAVEL,
        /** Programado × real: tabela da Prefeitura contra o histórico. */
        PROGRAMADO }

    /** Intervalo [inicio, fim) em milissegundos, com o nome para a frase ("em setembro"). */
    static final class Periodo {
        final long inicio, fim;
        final String nome;

        Periodo(long inicio, long fim, String nome) {
            this.inicio = inicio;
            this.fim = fim;
            this.nome = nome;
        }

        boolean contem(long t) {
            return t >= inicio && t < fim;
        }
    }

    static final class Pergunta {
        final Tipo tipo;
        final Criterio criterio;
        /** Lugar de destino citado (normalizado, sem acento), ou null. */
        final String destino;
        /** Lugar de origem citado, ou null (= localização atual). */
        final String origem;
        /** Período citado, ou null (= todo o histórico). */
        final Periodo periodo;
        /** Horário citado ("às 18h"), ou -1 (= agora). */
        final int hora, minuto;
        /** "amanhã" na frase (só para rotas). */
        final boolean amanha;
        /** Linha citada ("onde está o 457?"), ou null. */
        final String linha;

        Pergunta(Tipo tipo, Criterio criterio, String destino, String origem, Periodo periodo,
                 int hora, int minuto, boolean amanha, String linha) {
            this.tipo = tipo;
            this.criterio = criterio;
            this.destino = destino;
            this.origem = origem;
            this.periodo = periodo;
            this.hora = hora;
            this.minuto = minuto;
            this.amanha = amanha;
            this.linha = linha;
        }

        Pergunta comDestino(String d) {
            return new Pergunta(tipo, criterio, d, origem, periodo, hora, minuto, amanha, linha);
        }
    }

    /** Lugar salvo pela pessoa ("Casa", "Trabalho"...). */
    static final class Salvo {
        final String nome;
        final double lat, lon;

        Salvo(String nome, double lat, double lon) {
            this.nome = nome;
            this.lat = lat;
            this.lon = lon;
        }
    }

    /** Resposta de texto, com um cartão de viagem ou um resumo opcionais. */
    static final class Resposta {
        final String texto;
        final Viagem cartao;
        final Resumo resumo;

        Resposta(String texto, Viagem cartao) {
            this(texto, cartao, null);
        }

        Resposta(String texto, Viagem cartao, Resumo resumo) {
            this.texto = texto;
            this.cartao = cartao;
            this.resumo = resumo;
        }
    }

    /** Números do cartão "Suas viagens este mês". */
    static final class Resumo {
        final String titulo;
        final int viagens, minutos, mediaMin;
        /** Soma das passagens; negativa se nenhuma viagem tem preço. */
        final double gasto;
        final String linha, destino;
        final int vezesLinha, vezesDestino;

        Resumo(String titulo, int viagens, int minutos, int mediaMin, double gasto, String linha,
               int vezesLinha, String destino, int vezesDestino) {
            this.titulo = titulo;
            this.viagens = viagens;
            this.minutos = minutos;
            this.mediaMin = mediaMin;
            this.gasto = gasto;
            this.linha = linha;
            this.vezesLinha = vezesLinha;
            this.destino = destino;
            this.vezesDestino = vezesDestino;
        }
    }

    /** Raio para considerar que um destino é um lugar salvo (ex.: "Casa"). */
    static final double RAIO_LUGAR_M = 300;

    /** A única sugestão visível de início: abre a lista completa. */
    static final String PERGUNTA_AJUDA = "Quais perguntas posso fazer ao Sinalzinho?";

    /** Perguntas sugeridas na tela, em grupos. */
    static final String[] SUGESTOES_ROTA = {
            "Preciso chegar no Centro às 8h. Que horas saio?",
            "Como chego mais rápido em casa?",
            "Qual linha é mais confiável para o Centro?",
            "Quanto a Prefeitura diz que leva até o Centro?",
            "Quanto falta pro meu ônibus?",
            "Qual o melhor horário para ir ao Centro?",
            "Como chego em Copacabana andando menos?",
            "Qual ônibus mais demorado para o Centro?",
            "Qual opção tem a maior espera para o Centro?",
            "Quanto custa ir para o Maracanã?",
    };
    static final String[] SUGESTOES_HISTORICO = {
            "Como foi meu mês?",
            "Qual o ônibus mais rápido que já peguei para casa?",
            "Quantas viagens fiz este mês?",
            "Qual linha eu mais pego?",
            "Para onde eu mais vou?",
            "Qual foi minha última viagem?",
            "Quanto gastei de passagem este mês?",
    };

    // ================================================================ entender

    static final String[] MESES = {"janeiro", "fevereiro", "marco", "abril", "maio", "junho",
            "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"};
    private static final String[] MESES_NOME = {"janeiro", "fevereiro", "março", "abril", "maio",
            "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro"};

    private static final Pattern P_MES = Pattern.compile(
            "\\b(?:(?:no|em|durante|de|do)\\s+)?(?:(?:o\\s+)?mes\\s+de\\s+)?("
                    + String.join("|", MESES) + ")(?:\\s+de\\s+(\\d{4}))?\\b");
    private static final Pattern P_MES_PASSADO =
            Pattern.compile("\\b(?:(?:no|do|o)\\s+)?mes\\s+passado\\b");
    private static final Pattern P_ESTE_MES =
            Pattern.compile("\\b(?:neste|nesse|este|esse|deste|desse)\\s+mes\\b");
    private static final Pattern P_SEMANA_PASSADA =
            Pattern.compile("\\b(?:(?:na|da)\\s+)?semana\\s+passada\\b");
    private static final Pattern P_ESTA_SEMANA =
            Pattern.compile("\\b(?:nesta|nessa|esta|essa|desta|dessa)\\s+semana\\b");
    private static final Pattern P_ESTE_ANO =
            Pattern.compile("\\b(?:neste|nesse|este|esse|deste|desse)\\s+ano\\b");
    private static final Pattern P_HOJE = Pattern.compile("\\bhoje\\b");
    private static final Pattern P_ONTEM = Pattern.compile("\\bontem\\b");
    private static final Pattern P_AMANHA = Pattern.compile("\\bamanha\\b");
    /** Número de linha: "457", "sv319", "2336", "552a". */
    private static final Pattern P_LINHA = Pattern.compile("\\b([a-z]{0,4}\\d{2,4}[a-z]?)\\b");
    /** "às 18h", "18h30", "18:30", "as 7 horas". */
    private static final Pattern P_HORA = Pattern.compile(
            "\\b(?:(?:para\\s+as|as|a)\\s+)?(\\d{1,2})\\s*(?:h|horas?|:)\\s*(\\d{2})?\\b");
    /** "de X para Y" / "saindo de X até Y". */
    private static final Pattern P_DE_PARA = Pattern.compile(
            "\\b(?:(?:saindo|partindo)\\s+)?(?:de|do|da|dos|das)\\s+(.+?)\\s+"
                    + "(?:para|ate|ao|aos|a)\\s+(.+)$");
    private static final Pattern P_MARCADOR =
            Pattern.compile("\\b(?:para|ate|ao|aos|a|em|no|na|nos|nas)\\s+");

    /** Expressões que não fazem parte do nome do lugar (tiradas antes de achá-lo). */
    private static final String[] ENCHIMENTO = {
            "o mais rapido possivel", "mais rapido possivel", "em menos tempo", "em pouco tempo",
            "com menos caminhada", "andando menos", "andar menos", "caminhando menos",
            "caminhar menos", "menos caminhada", "menor caminhada", "andando pouco", "andar pouco",
            "maior tempo de demora", "menor tempo de demora", "maior tempo de espera",
            "menor tempo de espera", "tempo de espera", "tempo de demora", "maior demora",
            "de forma", "de maneira", "de um jeito", "do jeito", "da forma",
            "de onibus", "de viagem", "de passagem", "por favor",
            "mais rapidos", "mais rapidas", "mais rapido", "mais rapida",
            "mais demorados", "mais demoradas", "mais demorado", "mais demorada",
            "mais lentos", "mais lento", "mais lenta", "mais tempo", "menos tempo",
            "maior espera", "menor espera", "mais espera", "menos espera",
            "qual o melhor horario", "o melhor horario", "melhor horario", "melhor hora",
            "pior horario", "devo sair", "devo ir",
            "a tempo", "no horario", "com folga", "que horas saio", "que horas eu saio",
            "a que horas saio", "que hora saio",
            "mais confiavel", "mais confiaveis", "mais pontual", "mais regular", "menos atrasa",
            "que nao atrasa", "nao atrasa", "menos varia", "varia menos", "mais previsivel",
            "mais certinho", "a tabela da prefeitura", "tabela da prefeitura", "a prefeitura diz que leva",
            "a prefeitura diz que demora", "a prefeitura diz", "a prefeitura promete",
            "segundo a prefeitura", "pela tabela", "oficialmente", "programado",
            "mais barato", "mais barata", "rapidinho", "agora", "amanha", "de novo",
            "melhor rota", "melhor caminho", "melhor opcao", "melhor onibus", "melhor linha",
    };
    /** Palavras que encerram o nome do lugar ("copacabana QUE..."). */
    private static final Set<String> FIM_DO_LUGAR = new HashSet<>(Arrays.asList(
            "que", "com", "sem", "eu", "saindo", "partindo", "usando", "pegando", "gastando",
            "andando", "caminhando", "mais", "menos", "qual", "quais", "quanto", "quantas",
            "rapido", "rapida", "logo", "depressa", "ja"));
    /** Palavras soltas no começo do trecho que não são o lugar ("para IR para casa"). */
    private static final Set<String> INICIO_DESCARTAVEL = new HashSet<>(Arrays.asList(
            "o", "a", "os", "as", "um", "uma", "minha", "meu", "minhas", "meus",
            "ir", "chegar", "voltar", "vou", "chego", "volto", "ida", "indo", "voltando",
            "para", "ate", "ao", "aos", "em", "no", "na", "nos", "nas",
            "linha", "linhas", "onibus", "opcao", "opcoes", "rota", "viagem", "viagens",
            "passagem", "vez", "vezes", "melhor", "melhores", "pior", "boa", "estar", "leva",
            "demora", "tempo"));
    /** Nomes típicos de lugar salvo: sem o lugar salvo, o app não sabe onde é. */
    private static final Set<String> NOMES_DE_LUGAR_SALVO = new HashSet<>(Arrays.asList(
            "casa", "trabalho", "faculdade", "escola", "academia", "servico", "estagio",
            "uva", "universidade", "colegio"));

    /** Minúsculas, sem acento nem pontuação, gírias de digitação trocadas. */
    static String normalizar(String s) {
        if (s == null) return "";
        String t = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        t = t.replaceAll("[^a-z0-9:]+", " ").trim().replaceAll("\\s+", " ");
        t = t.replaceAll("\\bpras\\b", "para as").replaceAll("\\bpros\\b", "para os")
                .replaceAll("\\bpra\\b", "para").replaceAll("\\bpro\\b", "para o")
                .replaceAll("\\bvc\\b", "voce").replaceAll("\\bq\\b", "que")
                .replaceAll("\\b(?:busao|buzao|onibu)\\b", "onibus")
                .replaceAll("\\b(?:qnts|qts|qntas)\\b", "quantas")
                .replaceAll("\\b(?:qnto|qto)\\b", "quanto")
                .replaceAll("\\bmt\\b", "muito").replaceAll("\\btb\\b|\\btbm\\b", "tambem")
                .replaceAll("\\bmes de\\b", "mes de");
        return t;
    }

    /** Contém o trecho começando numa palavra (o fim pode ser parcial: "rapid"). */
    private static boolean tem(String t, String... trechos) {
        String s = " " + t + " ";
        for (String x : trechos) if (s.contains(" " + x)) return true;
        return false;
    }

    static Pergunta entender(String texto, Calendar agora) {
        String t = normalizar(texto);

        // 1. período e horário (tirados do texto para não confundir o lugar)
        Periodo periodo = null;
        Matcher m;
        if ((m = P_MES_PASSADO.matcher(t)).find()) {
            Calendar c = inicioDoMes(agora);
            c.add(Calendar.MONTH, -1);
            periodo = mes(c, agora);
            t = remover(t, m);
        } else if ((m = P_ESTE_MES.matcher(t)).find()) {
            periodo = new Periodo(inicioDoMes(agora).getTimeInMillis(), fimDoMes(inicioDoMes(agora)),
                    "este mês");
            t = remover(t, m);
        } else if ((m = P_MES.matcher(t)).find()) {
            int mes = Arrays.asList(MESES).indexOf(m.group(1));
            Calendar c = inicioDoMes(agora);
            c.set(Calendar.MONTH, mes);
            if (m.group(2) != null) {
                c.set(Calendar.YEAR, Integer.parseInt(m.group(2)));
            } else if (mes > agora.get(Calendar.MONTH)) {
                c.add(Calendar.YEAR, -1);            // "setembro" em março = o do ano passado
            }
            periodo = mes(c, agora);
            t = remover(t, m);
        } else if ((m = P_SEMANA_PASSADA.matcher(t)).find()) {
            Calendar c = inicioDaSemana(agora);
            long fim = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, -7);
            periodo = new Periodo(c.getTimeInMillis(), fim, "na semana passada");
            t = remover(t, m);
        } else if ((m = P_ESTA_SEMANA.matcher(t)).find()) {
            Calendar c = inicioDaSemana(agora);
            long ini = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, 7);
            periodo = new Periodo(ini, c.getTimeInMillis(), "esta semana");
            t = remover(t, m);
        } else if ((m = P_ESTE_ANO.matcher(t)).find()) {
            Calendar c = inicioDoMes(agora);
            c.set(Calendar.MONTH, Calendar.JANUARY);
            long ini = c.getTimeInMillis();
            c.add(Calendar.YEAR, 1);
            periodo = new Periodo(ini, c.getTimeInMillis(), "este ano");
            t = remover(t, m);
        } else if ((m = P_ONTEM.matcher(t)).find()) {
            Calendar c = inicioDoDia(agora);
            long fim = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, -1);
            periodo = new Periodo(c.getTimeInMillis(), fim, "ontem");
            t = remover(t, m);
        } else if ((m = P_HOJE.matcher(t)).find()) {
            Calendar c = inicioDoDia(agora);
            long ini = c.getTimeInMillis();
            c.add(Calendar.DAY_OF_MONTH, 1);
            periodo = new Periodo(ini, c.getTimeInMillis(), "hoje");
            t = remover(t, m);
        }
        int hora = -1, minuto = 0;
        if ((m = P_HORA.matcher(t)).find()) {
            int h = Integer.parseInt(m.group(1));
            int mi = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (h <= 23 && mi <= 59) {
                hora = h;
                minuto = mi;
                t = remover(t, m);
            }
        }

        boolean amanha = P_AMANHA.matcher(t).find();
        String linha = null;
        if ((m = P_LINHA.matcher(t)).find()) linha = m.group(1);

        // 2. o que a pessoa quer
        Tipo tipo = classificar(t);
        Criterio criterio = criterio(t);

        // "chegar ... às 8h" é a hora de CHEGADA (não de saída)
        if (hora >= 0 && criterio == Criterio.GERAL && tem(t, "chegar", "estar ")
                && !tem(t, "sair", "saindo", "partindo")) {
            criterio = Criterio.CHEGAR;
        }

        // 3. o lugar
        String destino = null, origem = null;
        String resto = semEnchimento(t);
        boolean dePara = (m = P_DE_PARA.matcher(resto)).find();
        if (tipo == Tipo.NAO_ENTENDI && dePara
                && t.matches("^(?:saindo|partindo|de|da|do|dos|das)\\b.*")) {
            tipo = Tipo.ROTA;                         // "saindo da Tijuca até o Centro"
        }
        if (tipo == Tipo.ROTA && dePara) {
            origem = limparLugar(m.group(1));
            destino = limparLugar(m.group(2));
            if (origem == null || destino == null) origem = null;
        }
        if (destino == null) destino = acharDestino(resto);
        if (tipo == Tipo.NAO_ENTENDI && destino != null && pareceSoLugar(t)) {
            tipo = Tipo.ROTA;                         // "para Copacabana", "ir pra casa"
        }
        if (tipo != Tipo.ROTA && tipo != Tipo.NAO_ENTENDI && !usaLugar(tipo)) destino = null;
        if (tipo == Tipo.NAO_ENTENDI || tipo == Tipo.TEMPO_REAL) destino = null;
        if (tipo == Tipo.RESUMO && periodo == null) {           // "como foi meu mês?" = este mês
            Calendar c = inicioDoMes(agora);
            periodo = new Periodo(c.getTimeInMillis(), fimDoMes(c), "este mês");
        }
        if (tipo != Tipo.TEMPO_REAL) linha = null;
        return new Pergunta(tipo, criterio, destino, origem, periodo, hora, minuto, amanha, linha);
    }

    private static boolean usaLugar(Tipo t) {
        return t == Tipo.HIST_RAPIDA || t == Tipo.HIST_DEMORADA || t == Tipo.CONTAR
                || t == Tipo.LINHA_MAIS || t == Tipo.TEMPO_MEDIO || t == Tipo.GASTO;
    }

    /** Frase curta só com movimento + lugar: "para casa", "quero ir pra Lapa". */
    private static boolean pareceSoLugar(String t) {
        return t.startsWith("para ") || t.startsWith("ate ") || tem(t, "ir para", "ir ate", "ir ao",
                "ir a ", "ir em", "ir no", "ir na", "vou para", "vou ao", "vou a ", "chegar");
    }

    private static Tipo classificar(String t) {
        if (t.isEmpty()) return Tipo.NAO_ENTENDI;
        if (tem(t, "ajuda", "help", "o que voce sabe", "o que voce faz", "o que voce pode",
                "o que posso perguntar", "que perguntas", "quais perguntas", "como funciona",
                "como voce funciona", "quem e voce", "quem e o sinalzinho", "o que e o sinalzinho",
                "comandos")) {
            return Tipo.AJUDA;
        }
        if (tem(t, "apagar historico", "apaga historico", "apague historico", "limpar historico",
                "limpa historico", "apagar meu historico", "apaga meu historico",
                "limpar meu historico", "apagar minhas viagens", "apagar as viagens",
                "esquecer minhas viagens", "esqueca minhas viagens")) {
            return Tipo.APAGAR;
        }
        if (t.matches("(?:oi+|ola|opa|eai|e ai|salve|hey|bom dia|boa tarde|boa noite)"
                + "(?: sinalzinho)?(?: tudo bem| tudo bom| beleza)?")) {
            return Tipo.OI;
        }
        if (t.matches("(?:muito )?(?:obrigad[oa]|brigad[oa]|valeu|vlw|obg|thanks)(?: .*)?")) {
            return Tipo.OBRIGADO;
        }
        boolean passado = tem(t, "peguei", "ja peguei", "fiz", "ja fiz", "fui", "ja fui", "usei",
                "escolhi", "tive", "andei", "viajei", "minhas viagens", "minha viagem",
                "meu historico", "historico", "ja fiz");
        if (tem(t, "como foi meu", "como foi o meu", "como foi minha", "como foram minhas",
                "como foram as minhas", "resumo", "retrospectiva",
                "estatisticas", "meus numeros", "balanco", "meu mes")) {
            return Tipo.RESUMO;
        }
        if (tem(t, "gastei", "gasto", "gastar", "gastando", "gastos")) return Tipo.GASTO;
        if (tem(t, "quanto falta", "onde esta o", "onde ta o", "onde esta meu", "onde ta meu",
                "cade o", "cade meu", "ja passou", "esta chegando", "ta chegando", "tempo real",
                "vai chegar", "vai passar", "demora pra passar", "demora para passar",
                "quando passa", "quando chega o", "proximo onibus", "meu onibus",
                "onde esta a linha", "onde ta a linha", "localizacao do onibus")) {
            return Tipo.TEMPO_REAL;
        }
        if (tem(t, "ultima viagem", "ultima vez", "ultimo onibus", "ultima linha",
                "viagem mais recente")) {
            return Tipo.ULTIMA;
        }
        if (tem(t, "tempo medio", "em media", "media de tempo", "media das", "media de minhas",
                "media de viagem", "media")) {
            return Tipo.TEMPO_MEDIO;
        }
        boolean mais = tem(t, "mais pego", "mais uso", "mais usei", "mais peguei", "mais escolho",
                "mais escolhi", "mais frequente", "mais vezes", "costumo", "favorita", "preferida",
                "mais vou", "mais fui", "mais viajo", "mais ando", "mais comum");
        if (mais && tem(t, "linha", "onibus")) return Tipo.LINHA_MAIS;
        if (mais && tem(t, "onde", "lugar", "destino", "aonde")) return Tipo.DESTINO_MAIS;
        if (tem(t, "quantas viagens", "quantas vezes", "quantas idas", "quanto viajei",
                "quantas corridas", "numero de viagens", "quantos onibus peguei",
                "quantas linhas peguei")) {
            return Tipo.CONTAR;
        }
        Criterio c = criterio(t);
        if (passado && (c == Criterio.RAPIDA)) return Tipo.HIST_RAPIDA;
        if (passado && (c == Criterio.DEMORADA)) return Tipo.HIST_DEMORADA;
        if (c != Criterio.GERAL) return Tipo.ROTA;
        if (tem(t, "como chego", "como chegar", "como vou", "como ir", "como faco", "como eu chego",
                "como eu vou", "como eu faco", "quero ir", "preciso ir", "tenho que ir",
                "qual onibus", "que onibus", "quais onibus", "qual linha", "que linha",
                "quais linhas", "qual rota", "melhor rota", "melhor caminho", "melhor onibus",
                "me leva", "me levar", "rota para", "caminho para", "onibus para",
                "onibus ate", "linha para")) {
            return Tipo.ROTA;
        }
        return Tipo.NAO_ENTENDI;
    }

    private static Criterio criterio(String t) {
        if (tem(t, "preciso chegar", "tenho que chegar", "quero chegar", "preciso estar",
                "tenho que estar", "quero estar", "chegar a tempo", "chegar no horario",
                "chegar com folga")) {
            return Criterio.CHEGAR;
        }
        if (tem(t, "confiavel", "confiaveis", "pontual", "mais regular", "menos atrasa",
                "nao atrasa", "menos varia", "varia menos", "previsivel", "mais certinho")) {
            return Criterio.CONFIAVEL;
        }
        if (tem(t, "tabela da prefeitura", "horario oficial", "tempo oficial", "programado",
                "prefeitura diz", "prefeitura promete", "prefeitura fala", "deveria demorar",
                "deveria levar", "tempo previsto", "oficialmente", "segundo a prefeitura",
                "pela tabela")) {
            return Criterio.PROGRAMADO;
        }
        if (tem(t, "melhor horario", "melhor hora", "que horas devo", "que hora devo",
                "qual horario", "que horario", "horario bom", "horario com menos",
                "quando e melhor", "melhor momento", "pior horario", "hora de pico")) {
            return Criterio.MELHOR_HORA;
        }
        if (tem(t, "menor espera", "menos espera", "esperar menos", "espera menos",
                "menor tempo de espera")) {
            return Criterio.MENOR_ESPERA;
        }
        if (tem(t, "espera", "esperar", "esperando")) return Criterio.MAIOR_ESPERA;
        if (tem(t, "andando menos", "andar menos", "menos caminhada", "caminhar menos",
                "menos a pe", "andar pouco", "andando pouco", "menos andar", "caminhando menos",
                "menor caminhada", "caminhada menor", "anda menos")) {
            return Criterio.MENOS_CAMINHADA;
        }
        if (tem(t, "mais demor", "mais lent", "mais tempo", "maior tempo", "maior demora",
                "demora mais", "demore mais", "mais long", "pior opcao", "mais devagar")) {
            return Criterio.DEMORADA;
        }
        if (tem(t, "mais rapid", "menos tempo", "mais cedo", "rapidinho", "mais curt",
                "menor tempo", "mais depressa", "chegar rapido", "chego rapido", "rapido",
                "rapida", "demora menos", "demore menos")) {
            return Criterio.RAPIDA;
        }
        if (tem(t, "quanto custa", "quanto e a passagem", "quanto fica", "quanto sai",
                "preco", "valor", "tarifa", "passagem", "custa", "custo", "mais barat")) {
            return Criterio.PRECO;
        }
        return Criterio.GERAL;
    }

    private static String semEnchimento(String t) {
        String s = " " + t + " ";
        for (String e : ENCHIMENTO) s = s.replace(" " + e + " ", " ");
        return s.trim().replaceAll("\\s+", " ");
    }

    /** O primeiro trecho depois de "para/até/em/no/..." que forme um nome de lugar. */
    static String acharDestino(String resto) {
        Matcher m = P_MARCADOR.matcher(resto);
        while (m.find()) {
            String l = limparLugar(resto.substring(m.end()));
            if (l != null) return l;
        }
        return null;
    }

    /** Usado quando o Sinalzinho perguntou "para onde?" e a pessoa respondeu só o lugar. */
    static String comoDestino(String resposta) {
        String t = semEnchimento(normalizar(resposta));
        String l = acharDestino(t);
        return l != null ? l : limparLugar(t);
    }

    /** Tira palavras soltas do começo e corta no que já não é o lugar. */
    private static String limparLugar(String trecho) {
        List<String> p = new ArrayList<>(Arrays.asList(trecho.trim().split(" ")));
        while (!p.isEmpty() && INICIO_DESCARTAVEL.contains(p.get(0))) p.remove(0);
        for (int i = 0; i < p.size(); i++) {
            if (FIM_DO_LUGAR.contains(p.get(i))) {
                p = new ArrayList<>(p.subList(0, i));
                break;
            }
        }
        // "para" no fim ("...que eu pego para") não é lugar
        while (!p.isEmpty() && INICIO_DESCARTAVEL.contains(p.get(p.size() - 1))
                && p.get(p.size() - 1).length() <= 4) {
            p.remove(p.size() - 1);
        }
        String l = String.join(" ", p).trim();
        return l.length() >= 2 && !l.matches("\\d+") ? l : null;
    }

    private static String remover(String t, Matcher m) {
        return (t.substring(0, m.start()) + " " + t.substring(m.end())).trim().replaceAll("\\s+", " ");
    }

    // ------------------------------------------------------------ calendário
    private static Calendar inicioDoDia(Calendar agora) {
        Calendar c = (Calendar) agora.clone();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    private static Calendar inicioDoMes(Calendar agora) {
        Calendar c = inicioDoDia(agora);
        c.set(Calendar.DAY_OF_MONTH, 1);
        return c;
    }

    private static long fimDoMes(Calendar inicio) {
        Calendar c = (Calendar) inicio.clone();
        c.add(Calendar.MONTH, 1);
        return c.getTimeInMillis();
    }

    /** Semana começando na segunda-feira. */
    private static Calendar inicioDaSemana(Calendar agora) {
        Calendar c = inicioDoDia(agora);
        int dow = c.get(Calendar.DAY_OF_WEEK);            // domingo = 1
        int voltar = (dow + 5) % 7;                       // segunda = 0
        c.add(Calendar.DAY_OF_MONTH, -voltar);
        return c;
    }

    private static Periodo mes(Calendar inicio, Calendar agora) {
        int mes = inicio.get(Calendar.MONTH);
        String nome = "em " + MESES_NOME[mes];
        if (inicio.get(Calendar.YEAR) != agora.get(Calendar.YEAR)) {
            nome += " de " + inicio.get(Calendar.YEAR);
        }
        return new Periodo(inicio.getTimeInMillis(), fimDoMes(inicio), nome);
    }

    // ================================================================ responder (histórico)

    static final String SEM_HISTORICO = "Ainda não tenho viagens suas. Quando pegar um ônibus, "
            + "abra a opção no app e toque em \"Estou no ônibus\": eu guardo a viagem aqui no "
            + "celular e depois consigo responder esse tipo de pergunta.";

    static Resposta responder(Pergunta p, List<Viagem> todas, List<Salvo> salvos) {
        switch (p.tipo) {
            case AJUDA:
                return new Resposta("Pode me perguntar sobre rotas e sobre as suas viagens. "
                        + "Toque numa pergunta para experimentar, escreva do seu jeito ou fale "
                        + "no microfone 🎤. "
                        + "\"Casa\" e \"trabalho\" valem se você salvou esses lugares; o histórico "
                        + "fica só no seu celular (para apagar, diga \"apagar meu histórico\").",
                        null);
            case OI:
                return new Resposta("Oi! Eu sou o Sinalzinho 👋 Pergunte sobre rotas ou "
                        + "sobre as suas viagens.", null);
            case OBRIGADO:
                return new Resposta("De nada! Boa viagem 🚌", null);
            case NAO_ENTENDI:
            case ROTA:
            case APAGAR:
            case TEMPO_REAL:
                return new Resposta("Não entendi 😅 Eu respondo perguntas sobre rotas e sobre "
                        + "as suas viagens no app.", null);
            default:
                break;
        }
        if (todas.isEmpty()) return new Resposta(SEM_HISTORICO, null);

        // Filtro do lugar
        String nomeLugar = null;
        List<Viagem> vs = new ArrayList<>(todas);
        if (p.destino != null) {
            Salvo s = salvo(p.destino, salvos);
            if (s == null && NOMES_DE_LUGAR_SALVO.contains(p.destino)) {
                return new Resposta("Para eu saber onde fica \"" + titulo(p.destino) + "\", salve "
                        + "esse lugar em ★ Lugares salvos, na tela inicial.", null);
            }
            nomeLugar = s != null ? s.nome : titulo(p.destino);
            vs = paraDestino(vs, p.destino, s);
        }
        // Filtro do período
        if (p.periodo != null) {
            List<Viagem> f = new ArrayList<>();
            for (Viagem v : vs) if (p.periodo.contem(v.em)) f.add(v);
            vs = f;
        }
        String onde = nomeLugar == null ? "" : " para " + nomeLugar;
        String quando = p.periodo == null ? "" : " " + p.periodo.nome;

        if (vs.isEmpty()) {
            if (p.tipo == Tipo.CONTAR) {
                return new Resposta(maiuscula((quando.isEmpty() ? "" : p.periodo.nome + ", ")
                        + "não encontrei viagens" + onde + " no seu histórico."), null);
            }
            return new Resposta("Não encontrei viagens" + onde + quando + " no seu histórico.",
                    null);
        }

        switch (p.tipo) {
            case CONTAR: {
                String n = plural(vs.size(), "viagem", "viagens");
                String base = p.periodo == null
                        ? "Você já fez " + n + onde + "."
                        : maiuscula(p.periodo.nome) + ", você fez " + n + onde + ".";
                if (nomeLugar == null && vs.size() > 1) {
                    Map.Entry<String, Integer> top = topo(contarDestinos(vs, salvos));
                    if (top != null && top.getValue() > 1) {
                        base += " A maioria para " + top.getKey() + " (" + top.getValue() + ").";
                    }
                }
                return new Resposta(base, null);
            }
            case HIST_RAPIDA:
            case HIST_DEMORADA: {
                boolean rapida = p.tipo == Tipo.HIST_RAPIDA;
                Viagem melhor = null;
                for (Viagem v : vs) {
                    if (melhor == null || (rapida ? v.totalMin < melhor.totalMin
                            : v.totalMin > melhor.totalMin)
                            || (v.totalMin == melhor.totalMin && v.em > melhor.em)) {
                        melhor = v;
                    }
                }
                String txt = "Das " + plural(vs.size(), "viagem", "viagens")
                        + " que você fez" + onde + quando + ", a mais "
                        + (rapida ? "rápida" : "demorada") + " foi com "
                        + linhaFrase(melhor) + ": " + melhor.totalMin + " min, em "
                        + data(melhor.em) + ".";
                if (vs.size() == 1) {
                    txt = "Você só fez uma viagem" + onde + quando + ": " + linhaFrase(melhor)
                            + ", " + melhor.totalMin + " min, em " + data(melhor.em) + ".";
                }
                return new Resposta(txt, melhor);
            }
            case LINHA_MAIS: {
                Map<String, Integer> c = new LinkedHashMap<>();
                for (Viagem v : vs) {
                    for (String l : new HashSet<>(v.linhas)) c.put(l, c.getOrDefault(l, 0) + 1);
                }
                List<Map.Entry<String, Integer>> ord = ordenar(c);
                Map.Entry<String, Integer> a = ord.get(0);
                String txt = "A linha que você mais pega" + onde + quando + " é a " + a.getKey()
                        + ": aparece em " + a.getValue() + " de " + plural(vs.size(), "viagem",
                        "viagens") + ".";
                if (ord.size() > 1) {
                    Map.Entry<String, Integer> b = ord.get(1);
                    txt += " Depois vem a " + b.getKey() + " (" + b.getValue() + ").";
                }
                return new Resposta(txt, null);
            }
            case DESTINO_MAIS: {
                List<Map.Entry<String, Integer>> ord = ordenar(contarDestinos(vs, salvos));
                Map.Entry<String, Integer> a = ord.get(0);
                String txt = "Você mais vai para " + a.getKey() + quando + ": " + a.getValue()
                        + " de " + plural(vs.size(), "viagem", "viagens") + ".";
                if (ord.size() > 1) {
                    Map.Entry<String, Integer> b = ord.get(1);
                    txt += " Depois vem " + b.getKey() + " (" + b.getValue() + ").";
                }
                return new Resposta(txt, null);
            }
            case TEMPO_MEDIO: {
                int soma = 0, min = Integer.MAX_VALUE, max = 0;
                for (Viagem v : vs) {
                    soma += v.totalMin;
                    min = Math.min(min, v.totalMin);
                    max = Math.max(max, v.totalMin);
                }
                int media = Math.round((float) soma / vs.size());
                String txt = (nomeLugar == null ? "Suas viagens" : "Suas viagens" + onde) + quando
                        + " levam em média " + media + " min";
                txt += vs.size() == 1 ? " (só 1 viagem)." : " (" + vs.size() + " viagens, de "
                        + min + " a " + max + " min).";
                return new Resposta(txt, null);
            }
            case ULTIMA: {
                Viagem u = vs.get(0);
                for (Viagem v : vs) if (v.em > u.em) u = v;
                return new Resposta("Sua última viagem" + onde + quando + " foi em "
                        + dataHora(u.em) + ", para " + nomeDestino(u, salvos) + ", com "
                        + linhaFrase(u) + " (" + u.totalMin + " min).", u);
            }
            case RESUMO: {
                int minutos = 0;
                double gasto = 0;
                int comPreco = 0;
                for (Viagem v : vs) {
                    minutos += v.totalMin;
                    if (v.tarifa >= 0) {
                        gasto += v.tarifa;
                        comPreco++;
                    }
                }
                Map<String, Integer> cl = new LinkedHashMap<>();
                for (Viagem v : vs) {
                    for (String l : new HashSet<>(v.linhas)) cl.put(l, cl.getOrDefault(l, 0) + 1);
                }
                Map.Entry<String, Integer> lin = topo(cl);
                Map.Entry<String, Integer> des = topo(contarDestinos(vs, salvos));
                Resumo r = new Resumo("Suas viagens" + quando, vs.size(), minutos,
                        Math.round((float) minutos / vs.size()), comPreco == 0 ? -1 : gasto,
                        lin.getKey(), lin.getValue(), des.getKey(), des.getValue());
                return new Resposta("Aqui está o seu resumo:", null, r);
            }
            case GASTO: {
                double soma = 0;
                int com = 0;
                for (Viagem v : vs) {
                    if (v.tarifa >= 0) {
                        soma += v.tarifa;
                        com++;
                    }
                }
                if (com == 0) {
                    return new Resposta("As viagens" + onde + quando + " não têm o preço "
                            + "guardado, então não consigo somar.", null);
                }
                String txt = maiuscula((quando.isEmpty() ? "" : p.periodo.nome + ", ")
                        + "somando a passagem das " + plural(com, "viagem", "viagens")
                        + " que você fez" + onde + ", dá cerca de " + reais(soma) + ".");
                if (com < vs.size()) {
                    int sem = vs.size() - com;
                    txt += " " + plural(sem, "viagem ficou", "viagens ficaram")
                            + " de fora por não ter o preço.";
                }
                txt += " É uma estimativa pela tarifa de cada viagem.";
                return new Resposta(txt, null);
            }
            default:
                return new Resposta("Não entendi 😅", null);
        }
    }

    // ================================================================ rotina

    /**
     * Viagem de rotina para agora: entre as viagens no mesmo tipo de dia
     * (segunda a sexta, ou fim de semana) e a até `janelaMin` da hora atual,
     * o destino que aparece mais vezes (pelo menos 2). Devolve a viagem mais
     * recente desse destino, ou null. Com janelaMin < 0 ignora dia e hora
     * (modo demonstração).
     */
    static Viagem rotina(List<Viagem> vs, Calendar agora, List<Salvo> salvos, int janelaMin) {
        int minAgora = agora.get(Calendar.HOUR_OF_DAY) * 60 + agora.get(Calendar.MINUTE);
        boolean fds = fimDeSemana(agora);
        Map<String, List<Viagem>> grupos = new LinkedHashMap<>();
        for (Viagem v : vs) {
            if (janelaMin >= 0) {
                Calendar c = (Calendar) agora.clone();
                c.setTimeInMillis(v.em);
                int m = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
                int dif = Math.abs(m - minAgora);
                if (fimDeSemana(c) != fds || Math.min(dif, 1440 - dif) > janelaMin) continue;
            }
            grupos.computeIfAbsent(normalizar(nomeDestino(v, salvos)), k -> new ArrayList<>()).add(v);
        }
        List<Viagem> melhor = null;
        for (List<Viagem> g : grupos.values()) {
            if (g.size() < 2) continue;
            if (melhor == null || g.size() > melhor.size()
                    || (g.size() == melhor.size() && maisRecente(g).em > maisRecente(melhor).em)) {
                melhor = g;
            }
        }
        return melhor == null ? null : maisRecente(melhor);
    }

    private static boolean fimDeSemana(Calendar c) {
        int d = c.get(Calendar.DAY_OF_WEEK);
        return d == Calendar.SATURDAY || d == Calendar.SUNDAY;
    }

    private static Viagem maisRecente(List<Viagem> g) {
        Viagem r = g.get(0);
        for (Viagem v : g) if (v.em > r.em) r = v;
        return r;
    }

    /** "casa", "trabalho"...: só dá para responder se a pessoa salvou esse lugar. */
    static boolean precisaSalvar(String destino) {
        return destino != null && NOMES_DE_LUGAR_SALVO.contains(destino);
    }

    /** Lugar salvo com esse nome ("casa" casa com "Casa" ou "Minha casa"). */
    static Salvo salvo(String destino, List<Salvo> salvos) {
        if (destino == null) return null;
        for (Salvo s : salvos) if (normalizar(s.nome).equals(destino)) return s;
        for (Salvo s : salvos) {
            String n = normalizar(s.nome);
            if (n.endsWith(" " + destino) || n.startsWith(destino + " ")) return s;
        }
        return null;
    }

    private static List<Viagem> paraDestino(List<Viagem> vs, String destino, Salvo s) {
        List<Viagem> r = new ArrayList<>();
        for (Viagem v : vs) {
            boolean ok = s != null
                    ? Viagem.distanciaM(v.dlat, v.dlon, s.lat, s.lon) <= RAIO_LUGAR_M
                    : normalizar(v.destinoNome).contains(destino);
            if (ok) r.add(v);
        }
        return r;
    }

    /** Nome do destino para a frase: o lugar salvo, se estiver perto; senão o 1º trecho do nome. */
    static String nomeDestino(Viagem v, List<Salvo> salvos) {
        for (Salvo s : salvos) {
            if (Viagem.distanciaM(v.dlat, v.dlon, s.lat, s.lon) <= RAIO_LUGAR_M) return s.nome;
        }
        String n = v.destinoNome.split(",")[0].trim();
        return n.isEmpty() ? "o destino" : n;
    }

    private static Map<String, Integer> contarDestinos(List<Viagem> vs, List<Salvo> salvos) {
        Map<String, Integer> c = new LinkedHashMap<>();
        Map<String, String> exibir = new LinkedHashMap<>();
        for (Viagem v : vs) {
            String nome = nomeDestino(v, salvos);
            String k = normalizar(nome);
            exibir.putIfAbsent(k, nome);
            c.put(k, c.getOrDefault(k, 0) + 1);
        }
        Map<String, Integer> r = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : c.entrySet()) r.put(exibir.get(e.getKey()), e.getValue());
        return r;
    }

    private static List<Map.Entry<String, Integer>> ordenar(Map<String, Integer> c) {
        List<Map.Entry<String, Integer>> l = new ArrayList<>(c.entrySet());
        Collections.sort(l, (a, b) -> b.getValue() - a.getValue());   // estável: empate fica na ordem
        return l;
    }

    private static Map.Entry<String, Integer> topo(Map<String, Integer> c) {
        List<Map.Entry<String, Integer>> l = ordenar(c);
        return l.isEmpty() ? null : l.get(0);
    }

    // ------------------------------------------------------------ texto
    private static String linhaFrase(Viagem v) {
        return v.linhas.size() > 1 ? "as linhas " + String.join(" e ", v.linhas)
                : "a linha " + v.linhasTexto();
    }

    static String plural(int n, String um, String varios) {
        return n + " " + (n == 1 ? um : varios);
    }

    static String titulo(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            boolean pequena = Arrays.asList("de", "da", "do", "das", "dos", "e").contains(w);
            b.append(pequena && b.length() > 0 ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return b.toString();
    }

    private static String maiuscula(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static final Locale BR = Locale.forLanguageTag("pt-BR");

    static String data(long t) {
        return new SimpleDateFormat("dd/MM", BR).format(new Date(t));
    }

    static String dataHora(long t) {
        return new SimpleDateFormat("dd/MM 'às' HH'h'mm", BR).format(new Date(t));
    }

    static String reais(double v) {
        return String.format(BR, "R$ %.2f", v);
    }
}
