-- Consultas do diagnóstico de viabilidade (executadas em 29/10/2026).
-- Resultados em data/raw/bq/Q0.csv ... Q9.csv.
-- Antes de rodar, conferir a estimativa de bytes no editor do BigQuery.

-- Q0. Contagem diária desde 2023 (cobertura e dias faltantes)
SELECT data, COUNT(*) AS viagens
FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
WHERE data >= "2023-01-01"
GROUP BY data ORDER BY data;

-- Q1. Cobertura diária por tipo de dia na janela de estudo
SELECT data, tipo_dia, COUNT(*) AS viagens,
       COUNT(DISTINCT servico) AS servicos, COUNT(DISTINCT shape_id) AS shapes
FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
GROUP BY data, tipo_dia ORDER BY data;

-- Q2. Valores das categorias
SELECT modo, sistema, tipo_dia, sentido, COUNT(*) AS viagens
FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
GROUP BY 1, 2, 3, 4 ORDER BY viagens DESC;

-- Q3. Inventário de shapes (entrada de src/gtfs/compatibilidade.py)
SELECT servico, route_id, sentido, shape_id,
       COUNT(*) AS viagens, MIN(data) AS primeira_data, MAX(data) AS ultima_data,
       COUNT(DISTINCT distancia_planejada) AS n_distancias,
       MIN(distancia_planejada) AS dist_min, MAX(distancia_planejada) AS dist_max,
       COUNTIF(trip_id IS NULL OR trip_id = "") AS sem_trip_id
FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
GROUP BY 1, 2, 3, 4;

-- Q4. Qualidade das durações
WITH v AS (
  SELECT *, DATETIME_DIFF(datetime_chegada, datetime_partida, SECOND) / 60 AS dur
  FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
  WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
)
SELECT COUNT(*) AS total,
       COUNTIF(datetime_partida IS NULL OR datetime_chegada IS NULL) AS datas_nulas,
       COUNTIF(dur <= 0) AS duracao_nao_positiva,
       COUNT(*) - COUNT(DISTINCT id_viagem) AS ids_duplicados,
       COUNTIF(DATE(datetime_partida) != data) AS partida_fora_da_data,
       COUNTIF(DATE(datetime_chegada) > DATE(datetime_partida)) AS cruza_meia_noite,
       COUNTIF(ABS(dur - tempo_viagem) > 1) AS diverge_tempo_viagem,
       APPROX_QUANTILES(dur, 100)[OFFSET(1)]  AS p01_min,
       APPROX_QUANTILES(dur, 100)[OFFSET(50)] AS p50_min,
       APPROX_QUANTILES(dur, 100)[OFFSET(99)] AS p99_min
FROM v;

-- Q5. Sufixo do id_viagem contra a partida
WITH v AS (
  SELECT datetime_partida,
         SAFE.PARSE_DATETIME("%Y%m%d%H%M%S",
              REGEXP_EXTRACT(id_viagem, r"_(\d{14})$")) AS sufixo
  FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
  WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
)
SELECT DATETIME_DIFF(sufixo, datetime_partida, MINUTE) AS diferenca_min,
       COUNT(*) AS viagens
FROM v GROUP BY diferenca_min ORDER BY viagens DESC LIMIT 20;

-- Q6. Continuidade por veículo
WITH v AS (
  SELECT id_veiculo, datetime_partida, datetime_chegada,
         LAG(datetime_chegada) OVER (PARTITION BY id_veiculo
                                     ORDER BY datetime_partida) AS chegada_anterior
  FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
  WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
)
SELECT COUNT(chegada_anterior) AS pares,
       COUNTIF(datetime_partida < chegada_anterior) AS sobreposicoes,
       APPROX_QUANTILES(DATETIME_DIFF(datetime_partida, chegada_anterior, MINUTE), 100)[OFFSET(10)] AS folga_p10,
       APPROX_QUANTILES(DATETIME_DIFF(datetime_partida, chegada_anterior, MINUTE), 100)[OFFSET(50)] AS folga_p50,
       APPROX_QUANTILES(DATETIME_DIFF(datetime_partida, chegada_anterior, MINUTE), 100)[OFFSET(90)] AS folga_p90
FROM v;

-- Q7. Completude recente por sistema (repetir alguns dias depois para medir o atraso)
SELECT data, sistema, tipo_dia, COUNT(*) AS viagens, COUNT(DISTINCT servico) AS servicos
FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
WHERE data BETWEEN "2026-10-10" AND "2026-10-29"
GROUP BY 1, 2, 3 ORDER BY 1, 2;

-- Q8. Fuso do sufixo por sistema
WITH v AS (
  SELECT sistema,
         DATETIME_DIFF(SAFE.PARSE_DATETIME("%Y%m%d%H%M%S",
             REGEXP_EXTRACT(id_viagem, r"_(\d{14})$")), datetime_partida, MINUTE) AS dif
  FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
  WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
)
SELECT sistema,
       CASE WHEN dif = 0 THEN "0" WHEN dif = 180 THEN "180" ELSE "outro" END AS diferenca,
       COUNT(*) AS viagens
FROM v GROUP BY 1, 2 ORDER BY 1, 2;

-- Q9. Serviços por sistema (migração SPPO -> RIO)
SELECT servico, sistema, MIN(data) AS primeira_data, MAX(data) AS ultima_data,
       COUNT(*) AS viagens
FROM `datario.transporte_rodoviario_municipal.viagem_onibus`
WHERE data BETWEEN "2026-08-15" AND "2026-10-28"
GROUP BY 1, 2 ORDER BY 1, 2;
