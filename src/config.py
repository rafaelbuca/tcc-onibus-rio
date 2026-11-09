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
RAIO_BUSCA_M = 500             # paradas a até 500 m da origem/destino...
RAIO_MAX_M = 1000              # ...ampliado para 1.000 m se não houver nenhuma linha direta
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
