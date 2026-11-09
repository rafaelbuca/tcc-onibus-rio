# Relatório de viabilidade dos dados

Data: 29/10/2026. Consultas em `sql/diagnostico_viabilidade.sql`; resultados em
`data/raw/bq/`; cruzamento com o GTFS em `src/gtfs/compatibilidade.py`.

**Conclusão: viável.** 91,8% das viagens do período (2.404.001 de 2.618.372)
usam trajetos compatíveis com o GTFS de referência, acima do limite de 90%.
A janela de estudo cabe no desenho walk-forward com N = 56 dias.

## 1. Fontes

| Fonte | Versão / período |
|---|---|
| GTFS | arquivo recebido como "setembro de 2026", mas todos os arquivos internos são de **03/06/2026** e as contagens são idênticas às da versão de junho (494 rotas, 17.361 trips, 961 shapes). `feed_info` não traz versão; validade 01/01/2024 a 31/12/2026. É tratado como **GTFS de 03/06/2026**. |
| viagem_onibus | 15/08/2026 a 28/10/2026, 2.618.372 viagens |

## 2. Qualidade (Q4, Q6)

- Sem datas nulas, durações ≤ 0, `id_viagem` duplicado, partida fora da `data`
  ou divergência > 1 min entre a duração recalculada e `tempo_viagem`.
- Duração: p01 = 15,8 min; mediana = 63,9 min; p99 = 149,0 min.
- 1,3% das viagens cruzam a meia-noite.
- Continuidade por veículo: 0,18% de sobreposições (4.664 de 2.614.391 pares);
  folga entre viagens p10 = 2, p50 = 12, p90 = 123 min. Coerente com horários
  efetivos (a fonte `viagem_completa` é definida por GPS).

## 3. Cobertura temporal (Q0, Q1, Q7)

- Desde 01/01/2023 falta apenas **20/10/2026**.
- **Atraso de publicação diferente por sistema** (posição em 29/10):
  - Sistema RIO: completo até 28/10 (≈ 1 dia de atraso).
  - SPPO: completo até 23/10; 24/10 ausente; 25/10 presente. Atraso ≥ 6 dias e
    irregular. A atualização diária deve usar o "último dia completo", não
    "o dia anterior".
- Dias atípicos: 04/10 e 25/10 (domingos com ≈ 40 mil viagens, contra ≈ 23 mil
  num domingo normal; coincidem com os turnos eleitorais); 07/09 e 12/10
  (feriados classificados como Domingo, coerente com `calendar_dates` do GTFS);
  19/10 (Ponto Facultativo no SPPO; no RIO o dia aparece dividido entre
  "Dia Útil" e "Ponto Facultativo").
- RIO em 18/10: 3.271 viagens, quase o dobro de um domingo típico do RIO
  (≈ 1.700). Investigar possíveis duplicatas com ids diferentes na limpeza.

## 4. Categorias (Q2, Q8, Q9)

- `sistema`: SPPO (95,6%) e RIO (4,4%). 23 serviços (família 8xx e
  SN821/825/840/893/898) migraram do SPPO para o RIO entre 24/08 e 30/08.
- `sentido`: I, V e **C (circular, 5,7%)**.
- `tipo_dia`: Dia Útil, Sabado, Domingo, Ponto Facultativo.
- Sufixo do `id_viagem`: horário **local** no SPPO (diferença 0 em 99,96%) e
  **UTC** no RIO (+180 min em 97,4%). Correção da seção 6.3 do projeto: o sufixo
  não é uniforme; usam-se só `datetime_partida` e `datetime_chegada`.
- `trip_id` vazio em 18,1% das viagens.

## 5. Compatibilidade com o GTFS (Q3 × GTFS)

Critério: `shape_id` existe no GTFS, pertence à mesma `route_id`, e o
comprimento até a última parada difere da `distancia_planejada` em no máximo
**2%**. Justificativa da tolerância: entre os shapes presentes, a mediana da
diferença é 0,09% e o percentil 95 é 0,21%; acima de 2% trata-se de traçado
diferente com o mesmo identificador (ex.: `72jl`, 10,3 km no GTFS; 10,3 km no
SPPO até 29/08 e 11,5 km no RIO a partir de 30/08).

| Status | Shapes | Viagens | % |
|---|---:|---:|---:|
| compatível | 782 | 2.404.001 | 91,8 |
| comprimento divergente | 31 | 107.615 | 4,1 |
| ausente do GTFS | 423 | 105.441 | 4,0 |
| rota divergente | 1 | 1.315 | 0,1 |

- Com tolerância de 5%: 93,3% compatível (sensibilidade).
- Por sistema (serviço marcado como RIO se teve viagens no RIO): SPPO ≈ 94% compatível; **RIO ≈ 51%** (o GTFS de junho é anterior
  à migração).
- Shapes ainda ativos no fim da janela (última viagem em 21/10 ou depois): 92,8% das viagens compatíveis.
- 395 de 446 serviços têm ≥ 90% das viagens compatíveis. 19 serviços não têm
  nenhum trajeto compatível (entre eles LECD152 a LECD158, 807, 833, 842, 868,
  892 e SV774); ficam fora do aplicativo e da avaliação.
- Shapes ausentes concentram-se nos que surgiram dentro da janela (300 shapes,
  mas só 39,8 mil viagens).

## 6. Decisões

1. GTFS de referência: feed de 03/06/2026, para todo o período.
2. Escopo: viagens com status "compatível", dos dois sistemas (SPPO e RIO);
   `sistema` mantido como atributo. Viagens e serviços excluídos são reportados.
3. Excluídos do treino e do teste: 04/10, 25/10 (eleições), 19/10 (ponto
   facultativo e classificação inconsistente). 20/10 não existe na base.
4. Janela: dados de 15/08 a 23/10/2026. Teste: 14/10 a 23/10, exceto 19 e 20/10
   (8 dias: 6 úteis, 1 sábado, 1 domingo). Treino walk-forward com N = 56 dias
   antes de cada dia de teste (o primeiro começa em 19/08).
5. Sentido C incluído; a ligação continua por `shape_id`.
6. Na limpeza: excluir as sobreposições por veículo e o RIO em 18/10 (seção 7).
7. Atualização diária: processar até o último dia completo, verificado pelo
   volume em relação ao mesmo dia da semana anterior.

## 7. Resultado da limpeza (29/10/2026)

Funil (`src/limpeza/limpar_viagens.py`), primeira execução:

| Etapa | Removidas | Restantes |
|---|---:|---:|
| extraídas (15/08 a 23/10) | | 2.569.375 |
| registro inválido | 0 | 2.569.375 |
| dia excluído (04/10 e 19/10; 25/10 está fora da janela extraída) | 76.429 | 2.492.946 |
| trajeto incompatível com o GTFS | 199.616 | 2.293.330 |
| sobreposição de veículo | 3.749 | 2.289.581 |

**RIO em 18/10.** 3.271 viagens, cerca do dobro de um domingo normal do RIO
(≈ 1.600). Dessas, 1.708 foram incompatíveis com o GTFS (proporção normal para
o RIO), 1.464 ficaram sobrepostas e só 99 sobraram. Quase todas as viagens
compatíveis do dia colidem com outra viagem do mesmo veículo, o padrão de uma
publicação duplicada. Como as 99 restantes são justamente as que não colidiram
por acaso, não há como confiar nelas: o par (18/10, RIO) passa a ser excluído
inteiro (`config.DIAS_SISTEMA_EXCLUIDOS`). O SPPO de 18/10 continua no estudo.

Efeito esperado na segunda execução: cerca de 3.271 viagens migram para "dia
excluído" (≈ 79,7 mil), "trajeto incompatível" cai para ≈ 197,9 mil,
"sobreposição" para ≈ 2,3 mil e as usáveis ficam em ≈ 2.289.482.

## 8. Integração com o GTFS: padrões de parada (etapa 3)

`src/gtfs/padroes_parada.py`, executado sobre o GTFS de 03/06/2026:

- 961 shapes, 54.514 paradas nos padrões (mediana de 56 por shape, de 2 a 161)
  e 17.275 janelas de programação.
- Todas as viagens-modelo de um mesmo shape têm a **mesma sequência de
  paradas**; não há variantes a escolher (a regra "sequência mais frequente"
  da seção 7.4 do projeto não chega a ser usada).
- `shape_dist_traveled` e os horários nunca diminuem e sempre começam em zero.
- 41 shapes circulares (primeira parada = última) e 47 com alguma parada
  repetida. Por isso as posições são identificadas pela `ordem` (0..n-1), não
  pelo `stop_id`.
- Os 795 shapes usáveis após a limpeza são compatíveis por construção, logo
  todos têm padrão de parada.

**Achado 1: o perfil de tempo do GTFS é velocidade constante.** Em cada
parada, a fração do tempo programado decorrido e a fração da distância
percorrida diferem no máximo 0,0011 (mediana 0,00006). Ou seja, o GTFS do Rio
distribui o tempo de viagem proporcionalmente à distância, e o **Modelo P
(perfil programado) é numericamente igual ao Modelo D (distância)**.
Consequência: o Modelo P sai do Experimento 3, e o texto registra essa
evidência no lugar da comparação. Validar o tempo até paradas intermediárias
continua exigindo GPS (limitação já prevista).

**Achado 2: o tempo programado muda ao longo do dia.** Entre as janelas de
um mesmo shape, o tempo total programado varia (razão máximo/mínimo com
mediana de 1,52 e máximo de 2,66). A linha de base B2 usa, portanto, o tempo
programado da janela que contém o horário de partida. Isso torna B2 uma base
mais forte do que um "tempo programado único", e a comparação com o método
proposto fica mais exigente.

## 9. Estimativas e avaliação (etapa 4): decisões de implementação

Código em `src/estimativas/` (tempos e espera) e `src/avaliacao/`
(métricas e experimentos). Parâmetros em `src/config.py`.

- **Unidade comum:** todos os métodos, inclusive as linhas de base, estimam
  por trajeto (`shape_id`), que já determina linha, sentido e traçado. Os
  métodos diferem só no condicionamento, o que torna a comparação justa.
  - B0: mediana do trajeto na janela inteira.
  - B1: mediana do trajeto por período do dia.
  - B2: tempo programado da janela de `frequencies.txt` que contém a partida
    (ou a mais próxima, se o GTFS não prevê serviço naquele horário).
  - P: mediana por trajeto, tipo de dia e hora, com recuo para período e
    dia inteiro quando n < 5.
- **Outliers:** Tukey com k = 3 por (trajeto, tipo de dia, período), aplicado
  só ao treino de cada dia de teste. As viagens de teste nunca são filtradas.
- **Espera:** cada intervalo entre partidas é atribuído à hora da partida que o
  fecha. G2 usa E[W] = E[H²]/(2E[H]), com o mesmo recuo de P. G1 usa a grade
  do mesmo dia da semana anterior ou, se o trajeto não rodou nele, a do dia
  mais recente do mesmo tipo.
- **Simulação do Experimento 2:** um passageiro a cada 10 minutos, do primeiro
  múltiplo de 10 minutos antes da primeira partida até a última partida do dia.
- **Conjunto comum:** cada comparação usa só os casos em que todos os métodos
  têm previsão; a cobertura de cada método é reportada separadamente.
- **Significância:** além do Wilcoxon por caso previsto no projeto, calcula-se
  o Wilcoxon por trajeto (erro médio de cada trajeto) e um intervalo de
  confiança de 95% do ganho por bootstrap de trajetos. Motivo: viagens do
  mesmo trajeto são correlacionadas e, com centenas de milhares de casos, o
  teste por caso dá p ≈ 0 mesmo para diferenças irrelevantes. Num teste com
  dados sintéticos, o Wilcoxon por caso deu p ≈ 0 para uma diferença cujo
  intervalo de confiança ia de −6% a +9%.
- **Validação do código:** 10 testes unitários com respostas conhecidas e
  execução de ponta a ponta sobre 2,87 milhões de viagens sintéticas geradas
  a partir da programação real do GTFS (Experimento 1 em ≈ 40 s; Experimento 2
  em ≈ 1,5 min). Os números sintéticos validam o código, não são resultados.

## 10. Primeiros resultados reais e correção do Experimento 2 (04/11/2026)

**Experimento 1 (duração), 280.867 viagens de teste em 738 trajetos:**

| Método | MAE (min) | MdAE | P90 | Viés | ≤ 5 min | ≤ 10 min |
|---|---:|---:|---:|---:|---:|---:|
| B0 (único por trajeto) | 10,90 | 7,48 | 24,53 | −1,02 | 36,7% | 60,5% |
| B1 (por período) | 8,21 | 5,52 | 18,10 | −0,82 | 46,4% | 72,4% |
| B2 (programado GTFS) | 9,10 | 6,18 | 19,80 | −3,07 | 42,1% | 69,1% |
| **P (proposto)** | **6,60** | **4,43** | **14,08** | **−0,37** | **54,6%** | **80,4%** |

- Ganho de P: 39,5% sobre B0 (IC 95%: 38,6 a 40,5), 19,7% sobre B1 (18,9 a
  20,4) e 27,5% sobre B2 (25,8 a 29,3). P é melhor em 97,0%, 92,7% e 95,5%
  dos trajetos, respectivamente; Wilcoxon por trajeto com p < 1e-100 nos três.
- Faixa [p25, p75] de P cobre 48,4% das viagens (ideal ≈ 50%).
- P usou o nível "hora" em 99,9% dos casos.
- H1 (variação entre horas): em dia útil, a mediana do mesmo trajeto varia
  com razão máx/mín mediana de 1,88 e amplitude mediana de 38,1 min
  (689 trajetos).
- O GTFS subestima a duração real em 3,1 min em média (viés de B2).

**Experimento 2 (espera): primeira execução descartada.** A espera real média
deu 109 min, com P90 de 417 min. A simulação punha passageiros também nos vãos
sem serviço (madrugada, linhas que só operam no pico), gerando esperas de
várias horas. Os vãos também inflavam o G2, porque o intervalo de horas era
atribuído à hora do primeiro ônibus da manhã. Correções, ambas usando só o
treino (sem vazamento):

1. passageiros simulados só nas horas em que o trajeto teve partidas em pelo
   menos 50% dos dias do mesmo tipo na janela (`FRACAO_HORA_OPERACAO`);
2. intervalos acima de 120 min tratados como interrupção de serviço e fora de
   E[W] e do CV (`INTERVALO_MAX_MIN`).

Nos terços "regular" e "intermediário", onde o problema não aparecia, os três
métodos já ficavam próximos (MAE entre 10,6 e 12,0 min).

**Experimento 2 corrigido, 496.850 passageiros simulados em 735 trajetos**
(cerca de 15 mil chegadas por dia ficaram fora das horas de operação típicas):

| Método | MAE (min) | MdAE | P90 | Viés | ≤ 5 min | ≤ 10 min |
|---|---:|---:|---:|---:|---:|---:|
| G0 (headway programado / 2) | 16,79 | 7,30 | 25,87 | −5,52 | 37,5% | 61,6% |
| G1 (grade da semana anterior) | **11,86** | **5,37** | 25,80 | **+0,30** | **48,1%** | **67,4%** |
| G2 (E[W] dos intervalos) | 15,94 | 6,94 | **22,27** | −6,18 | 38,1% | 64,7% |

- Espera real: média 21,6 min, mediana 10,7 min (cauda longa).
- H4 confirmada, com ganho modesto: G2 reduz o MAE de G0 em 5,0% (IC 95%: 4,4
  a 5,8) e é melhor em 77,4% dos trajetos.
- G1 tem o menor MAE (29,4% abaixo de G0; IC 24,9 a 33,7) e é praticamente
  não viesado, mas é melhor que G0 em só 56,6% dos trajetos: o ganho se
  concentra em parte dos trajetos.
- G1 contra G2: no agregado G1 erra 34% menos, mas G2 é melhor em 55,5% dos
  trajetos. Interpretação: a grade da semana anterior acerta muito em
  trajetos com padrões de saída estáveis e lacunas recorrentes, que dominam o
  MAE; nos demais, a média de E[W] é ligeiramente melhor.
- G0 e G2 subestimam a espera em 5 a 6 min. Possíveis causas, que esses dados
  não permitem separar: irregularidade, frequência realizada abaixo da
  programada e viagens ausentes da tabela (só viagens validadas são
  publicadas).
- Nos terços de CV, as linhas "regulares" tiveram o maior erro. Hipótese:
  linhas regulares tendem a ser de baixa frequência, em que todo erro é maior
  em minutos. O estrato por frequência foi adicionado para verificar.

## 11. Estratos e fechamento das hipóteses (04/11/2026)

**Experimento 1, MAE (min) por estrato:**

| Estrato | B0 | B1 | B2 | P |
|---|---:|---:|---:|---:|
| madrugada | 15,25 | 6,74 | 7,13 | **4,86** |
| pico da manhã | 9,12 | 8,37 | 8,85 | **6,62** |
| entre picos | 8,64 | 7,73 | 9,09 | **6,75** |
| pico da tarde | 13,07 | 10,81 | 11,04 | **8,10** |
| noite | 12,39 | 6,21 | 8,34 | **5,35** |
| trajeto curto | 6,78 | 5,19 | 6,19 | **4,34** |
| trajeto médio | 11,39 | 8,54 | 9,64 | **6,88** |
| trajeto longo | 14,58 | 10,93 | 11,51 | **8,59** |
| dia útil | 10,79 | 7,60 | 9,05 | **6,54** |
| sábado | 10,84 | 10,25 | 9,57 | **7,01** |
| domingo | 12,35 | 12,66 | 9,04 | **6,71** |
| SPPO (274.308 viagens) | 10,95 | 8,22 | 9,12 | **6,56** |
| Sistema Rio (6.559 viagens) | 9,10 | **7,93** | 8,28 | 8,18 |

- **H3:** o erro cresce com a extensão (4,3 → 6,9 → 8,6 min) e é máximo no
  pico da tarde (8,1). O pico da manhã (6,6) fica igual ao entre picos (6,7).
  Confirmada para extensão e pico da tarde, não para o pico da manhã.
- B1, que ignora o tipo de dia, piora muito no fim de semana (viés de +8,5
  min no domingo, porque usa medianas dominadas por dias úteis). P não tem
  esse problema.
- **Exceção: Sistema Rio.** P não supera B1 (8,18 contra 7,93) e superestima
  em 4,5 min. Hipótese: os serviços migraram para o Sistema Rio entre 24 e
  30/08, então a janela de 56 dias mistura dois regimes de operação. A amostra
  é pequena (2,3% das viagens). Teste natural: janela de 28 dias (Exp. 3).
- Recuo para período ou dia foi usado em só 385 viagens (0,1%).

**Experimento 2, MAE (min) por frequência do trajeto (intervalo médio no
treino):**

| Frequência | G0 | G1 | G2 |
|---|---:|---:|---:|
| alta (4 a 17 min) | 7,33 | 6,92 | **6,77** |
| média (17 a 27 min) | 12,16 | 11,08 | **11,05** |
| baixa (27 a 83 min) | 30,90 | **17,58** | 30,02 |
| madrugada (período) | 53,67 | **17,16** | 52,62 |

- **O paradoxo da regularidade era frequência.** As linhas "regulares" (CV
  baixo) são majoritariamente de baixa frequência, e por isso tiveram o maior
  erro. O estrato por frequência mostra o mecanismo diretamente.
- **A vantagem agregada de G1 vem quase toda das linhas de baixa frequência e
  da madrugada.** Nelas, G0 e G2 subestimam a espera em cerca de 15 min: com
  ônibus a cada 30 a 80 min, quem sabe o horário de saída leva grande
  vantagem, e a suposição de chegada aleatória da fórmula E[W] (seção 4.5 do
  projeto) deixa de valer.
- **Nas linhas de alta e média frequência, G2 é o melhor método**, com o menor
  P90 (11,2 min contra 14,2 de G0 e 15,3 de G1 na alta frequência).
- **H4 confirmada de forma consistente:** G2 erra menos que G0 em todos os
  estratos de frequência, período e tipo de dia, com ganhos pequenos (3% a 16%).
- Implicação para o aplicativo: em linhas frequentes, mostrar a espera
  esperada (G2); em linhas de baixa frequência e na madrugada, mostrar os
  próximos horários da grade (G1). Um método híbrido com esse critério só
  pode ser avaliado sem viés se o limiar for fixado antes de olhar o teste
  (por exemplo, um valor redondo como 30 min) ou escolhido numa janela de
  validação separada.

## 12. Serviço de busca (etapa 5)

- `src/estimativas/publicar.py` gera o modelo da API com os 56 dias mais
  recentes: tempos e esperas por contexto, horas de operação típicas, grades
  de horários por dia da semana, nomes das linhas e geometria dos trajetos.
- `src/busca/motor.py` implementa a busca da seção 7.8 só com pandas e numpy.
  Regras de espera:
  - linha com intervalo médio de até 30 min, fora da madrugada e que costuma
    operar naquela hora: espera estimada (G2);
  - caso contrário: próxima saída da grade de horários (G1);
  - opções com espera acima de 2 h não são sugeridas.
  O limiar de 30 min é um valor redondo fixado a partir do Experimento 2,
  antes de qualquer novo teste.
- `src/api/app.py` expõe `/v1/saude`, `/v1/rotas` e `/v1/geocodificar`
  (Nominatim, com cache e no máximo 1 requisição por segundo) e a página
  `/docs` do FastAPI.
- Validação: 11 testes do motor com um modelo de brinquedo (inclui linha
  circular, sentido contrário, feriado, linha fora do horário de operação) e 4
  testes da API. Em teste com o GTFS real e viagens sintéticas, o modelo foi
  publicado em 17 s, carrega em 0,9 s e cada busca leva cerca de 0,1 s.
- Esse teste revelou e corrigiu dois problemas: linhas frequentes no dia
  sugeridas em horários em que não operam, e horários repetidos nas próximas
  saídas.

## 13. Aplicativo Android (etapa 6), 05/11/2026

- Projeto em `app/`, Java, com `appcompat` e `osmdroid`; rede com
  `HttpURLConnection` e JSON com `org.json`.
- Três telas (busca, resultados, detalhe com mapa) e escolha de ponto no
  mapa. Lógica de dados separada das telas, para aplicar o visual da equipe
  trocando só os layouts.
- Modo demonstração com uma resposta real gravada (Central → Copacabana),
  como contingência para a apresentação sem rede.
- Ajustes descobertos na primeira execução: conflito de versões do Kotlin
  (resolvido com o `kotlin-bom`) e barra de título cobrindo o conteúdo no
  Android 15 (resolvido com `windowOptOutEdgeToEdgeEnforcement`).
- Validação: no Poco X6 (Android 15), pela rede Wi-Fi, o app conectou à API
  do notebook e a busca Central do Brasil → Copacabana às 08:00 devolveu as
  mesmas cinco opções da API (linha 100 em primeiro, 57 min), com o trajeto
  desenhado pelo Aterro do Flamengo.

## 14. Visual "Sinal", ajustes da busca e reprodução dos dados (07 e 08/11/2026)

- **Visual.** O app passou ao conceito visual "Sinal" da equipe: paleta (Azul
  Baía, Amarelo Sinal, Tinta), origem sempre círculo e destino sempre
  quadrado, número da linha como letreiro, chegada em destaque e barra a
  pé/ônibus/a pé. Regra seguida: só entrou o que funciona com os dados que a
  API já devolve; nenhum botão ou tela sem função. Telas de busca e de
  resultados no novo visual; a tela de detalhe ainda no visual anterior.
  Ícone do app com o logo.
- **Raio de busca.** Antes, as paradas a até 500 m só eram ampliadas para
  1.000 m quando não havia nenhuma parada a 500 m. Um teste real (Lins de
  Vasconcelos → Rua Barata Ribeiro) mostrou o problema: havia paradas
  próximas, mas nenhuma com linha direta, e a busca respondia "nenhuma linha
  direta" mesmo com uma linha útil um pouco mais longe. Agora, sem linha
  direta a 500 m, a busca tenta com 1.000 m; caminhadas acima de 800 m saem
  com aviso. Teste novo no motor cobre o caso.
- **"Minha localização".** A posição do GPS passou a valer por 2 minutos: ao
  buscar com uma posição mais antiga, o app pede a atual (quem mudou de lugar
  sem tocar na mira buscava a partir do lugar antigo). Embaixo do campo, o app
  mostra o endereço aproximado e a precisão ("Perto de Rua X, Bairro ·
  precisão de 30 m"), via novo endpoint `/v1/endereco` (Nominatim reverso,
  com cache).
- **Reprodução dos dados.** Um integrante refez a extração do zero em
  08/11/2026 com os mesmos comandos e o mesmo intervalo (15/08 a 23/10).
  De 15/08 a 30/09 as contagens foram idênticas dia a dia; o dia 20/10, que
  não existia na base em 29/10, passou a existir (39.857 viagens), e os dias
  de outubro ganharam algumas dezenas de viagens cada. Total: 2.609.962
  viagens extraídas e 2.326.913 usáveis (contra 2.569.375 e 2.289.482), com
  os mesmos 795 trajetos e 428 serviços. Conclusão: **a base pública é
  revisada depois de publicada**, o que justifica fixar e registrar a data
  da extração. Os resultados dos Experimentos 1 e 2 (seções 10 e 11)
  continuam sendo os da extração de 29/10. A busca Central → Copacabana às
  08:00 deu as mesmas cinco opções com os mesmos tempos nas duas extrações.
- **Leitura dos dados.** Versões recentes da biblioteca do BigQuery gravam a
  coluna `data` com o tipo `dbdate`, que o pandas só lê com o pacote
  `db-dtypes` carregado. A limpeza e a conferência passaram a carregá-lo, e a
  extração grava a data como texto.

