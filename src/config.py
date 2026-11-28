"""Parâmetros do projeto em um só lugar (decisões em docs/relatorio_viabilidade.md)."""

# Janela de dados extraída
INICIO = "2026-08-15"
FIM = "2026-10-23"

# Dias fora do treino e do teste, com o motivo (o dia 20/10 não existe na base)
DIAS_EXCLUIDOS = {
    "2026-10-04": "eleição (1º turno)",
    "2026-10-25": "eleição (2º turno)",
    "2026-10-19": "ponto facultativo com classificação inconsistente",
}

# Exclusões que valem só para um sistema: (data, sistema) -> motivo
DIAS_SISTEMA_EXCLUIDOS = {
    ("2026-10-18", "RIO"): "volume ~2x o normal com 45% das viagens sobrepostas "
                           "(provável duplicação na publicação)",
}

# Compatibilidade de trajeto com o GTFS: diferença relativa máxima de comprimento
TOL_COMPRIMENTO = 0.02

# Períodos do dia (hora de partida inicial de cada período)
PERIODOS = [
    (0, "madrugada"),
    (6, "pico_manha"),
    (10, "entre_picos"),
    (16, "pico_tarde"),
    (20, "noite"),
]

# ------------------------------------------------------------ estimativas
# Janela móvel de treino (dias corridos antes do dia previsto)
JANELA_DIAS = 56
# Mínimo de viagens para usar um contexto; abaixo disso recua hora -> período -> dia
N_MIN = 5
# Tukey: remove do treino durações fora de [p25 - K*IQR, p75 + K*IQR]
K_TUKEY = 3.0
# Tipo de dia do histórico -> service_id do GTFS
SERVICO_GTFS = {"Dia Útil": "U_REG", "Sabado": "S_REG", "Domingo": "D_REG"}

# ------------------------------------------------------------ avaliação
# Dias de teste: 14/10 a 23/10, sem 19/10 (excluído) e 20/10 (inexistente)
DIAS_TESTE = ["2026-10-14", "2026-10-15", "2026-10-16", "2026-10-17",
              "2026-10-18", "2026-10-21", "2026-10-22", "2026-10-23"]
# Experimento 2: um passageiro simulado chega ao terminal a cada X minutos
INTERVALO_CHEGADA_MIN = 10
# Experimento 2: só se simulam passageiros nas horas em que o trajeto costuma
# operar (partidas naquela hora em >= esta fração dos dias do mesmo tipo no treino)
FRACAO_HORA_OPERACAO = 0.5
# Intervalos acima disto (min) são interrupção de serviço, não irregularidade,
# e ficam fora do cálculo de E[W] (G2) e da regularidade (CV)
INTERVALO_MAX_MIN = 120

# ------------------------------------------------------------ busca (seção 7.7 e 7.8)
RAIO_BUSCA_M = 800             # paradas a até 800 m da origem/destino nas trocas de ônibus...
RAIO_DIRETA_M = 800            # ...e nas linhas diretas (decisão de 15/11; antes 500 m, que
                               # deixava de fora pontos logo depois da esquina)...
RAIO_MAX_M = 1000              # ...ampliado para 1.000 m se não houver nenhuma linha direta
RAIO_EXTRA_M = 1500            # ...e para 1.500 m só se não houver nenhuma opção (direta ou com troca)
FATOR_DESVIO = 1.3             # distância em linha reta x 1,3 aproxima as ruas
VELOCIDADE_CAMINHADA_MS = 1.25  # 4,5 km/h
LIMITE_AVISO_CAMINHADA_M = 800  # caminhadas maiores são sinalizadas ao usuário
PESO_CAMINHADA = 1.0           # pesos do custo generalizado (caso-base: tempo total)
PESO_ESPERA = 1.0
N_OPCOES = 5
# Espera no app: linhas com intervalo médio até este valor usam a espera
# estimada (G2); acima dele, ou de madrugada, usam a grade de horários (G1).
# Valor redondo fixado ANTES de qualquer teste, a partir do Experimento 2.
LIMIAR_FREQUENCIA_MIN = 30
# Fuso de Brasília (sem horário de verão desde 2019); fixo para não depender
# do banco de fusos do Windows
UTC_OFFSET_HORAS = -3
# Opções com espera acima disto (min) não são sugeridas
ESPERA_MAX_MIN = 120
# Regularidade dos intervalos (CV = desvio-padrão / média dos intervalos na hora).
# Pela equação da espera, E[W] = (H/2)(1 + CV²): com CV <= 0,5 a espera fica no
# máximo 25% acima da de ônibus perfeitamente espaçados ("regular"); com CV > 1
# ela passa do dobro ("irregular"); entre os dois, "pouco regular".
CV_REGULAR = 0.5
CV_IRREGULAR = 1.0
# Variabilidade do tempo no ônibus: largura relativa da faixa típica,
# (p75 - p25) / mediana, comparada com a de todos os trajetos e horas do modelo.
# Os 25% mais estreitos da rede são "estável"; os 25% mais largos, "alta"
# (só se a faixa do trecho tiver pelo menos VARIACAO_MIN_ALTA_MIN minutos, para
# não alarmar por 2 ou 3 minutos em trechos curtos). O resto não ganha rótulo.
QUANTIL_VARIABILIDADE = 0.25
VARIACAO_MIN_ALTA_MIN = 5

# "Dia ruim" (para chegar com folga): tempo no ônibus no percentil 90 do
# histórico. Se o modelo publicado ainda não tem p90, aproxima pela
# distribuição normal: p90 ~ mediana + 1,9 x (p75 - mediana)  (z90/z75 = 1,28/0,67).
FATOR_P90_PELO_P75 = 1.9
# Espera num dia ruim: percentil 90 da espera de quem chega ao acaso no ponto.
# Ônibus em intervalos iguais (CV = 0): espera uniforme, p90 = 0,9 H = 1,8 x E[W].
# Chegadas ao acaso (CV = 1): espera exponencial, p90 = ln(10) E[W] = 2,3 x E[W].
# Entre os dois, interpola pelo CV^2 da linha naquela hora.
FATOR_ESPERA_P90_REGULAR = 1.8
FATOR_ESPERA_P90_ALEATORIO = 2.3
# "Chegar até": a 1ª busca sai este tanto antes da hora de chegada; a 2ª,
# já com o tempo da melhor opção.
CHEGAR_ATE_PRIMEIRA_BUSCA_MIN = 60

# ------------------------------------------------------------ baldeação (uma troca)
# Só é procurada quando não há nenhuma linha direta.
RAIO_BALDEACAO_M = 300         # distância máxima a pé entre o ponto onde se desce e o próximo
# Troca só vale se cada ônibus andar pelo menos isso: pegar um ônibus por 1 ponto
# (1 min) e depois andar é pior que descer do 1º e ir a pé (visto no teste de 28/11).
TRECHO_MIN_BALDEACAO_MIN = 3
N_CANDIDATOS_BALDEACAO = 60    # pares de linhas avaliados em detalhe (após a pré-seleção; 40 até 15/11)
# ...mais estes pares que MENOS ANDAM (a pré-seleção só por tempo deixava de fora
# trocas que andam bem menos mas demoram mais, ex.: 247 -> 107 até a UNIRIO)
N_CANDIDATOS_BALDEACAO_CAMINHADA = 20
VELOCIDADE_ONIBUS_PRE_MS = 4.2  # ~15 km/h, só para a pré-seleção (não aparece ao usuário)

# ------------------------------------------------------------ tempo real
# Feed GTFS-Realtime de posição dos ônibus da SMTR (beta, sem chave, CC BY 4.0).
URL_POSICOES_ONIBUS = "https://dados.mobilidade.rio/gtfs/realtime/onibus/vehicle-positions"
CACHE_POSICOES_S = 20          # no máximo 3 consultas por minuto ao feed (limite: 60)
IDADE_MAX_POSICAO_S = 180      # posição mais velha que isso é ignorada
DIST_MAX_TRAJETO_M = 80        # ônibus a mais disso do traçado não está nesse trajeto
DIST_NO_PONTO_M = 100          # a menos disso do ponto: "Está no ponto"
JANELA_VELOCIDADE_S = 300      # velocidade real do ônibus: o que ele andou nos últimos 5 min
MIN_OBSERVACAO_S = 90          # com menos que isso de observação, usa só a velocidade típica
PESO_TOTAL_REAL_S = 180        # a partir de 3 min de observação, usa só a velocidade real
VEL_REAL_MIN_FATOR = 0.3       # a velocidade real fica entre 30% e 200% da típica
VEL_REAL_MAX_FATOR = 2.0       # (evita tempo "infinito" com o ônibus parado num sinal)

