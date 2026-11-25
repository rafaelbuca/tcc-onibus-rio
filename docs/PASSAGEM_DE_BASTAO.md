# Passagem de bastão: estado do projeto e como continuar

**Atualizado em 05/11/2026, à noite.** Leia este documento primeiro se você vai
assumir o projeto daqui. Ele diz o que já está pronto, onde cada coisa está e
o que falta, na ordem em que deve ser feito.

Documentos de apoio:
- `docs/COMO_COMECAR.md`: montar o computador do zero (GitHub, Python, dados).
- `docs/relatorio_viabilidade.md`: registro técnico completo, etapa por etapa,
  com todas as decisões e números. É a fonte para o texto da monografia.
- `app/README.md`: abrir, rodar e testar o aplicativo Android.

---

## 1. O projeto em poucas linhas

Aplicativo Android que responde: *"que ônibus direto eu pego daqui até ali e
quanto tempo vou levar?"*. Os tempos não vêm de dados em tempo real, e sim do
**histórico de viagens realizadas** que a Prefeitura do Rio publica
(tabela `viagem_onibus`, no DATA.RIO/BigQuery), combinado com o mapa oficial
das linhas (**GTFS** da SMTR).

A contribuição científica é a **avaliação**: mostramos, com dados reais, que
estimar o tempo por linha, hora e tipo de dia erra bem menos do que os métodos
simples, incluindo o horário oficial da Prefeitura.

Como as peças se ligam:

```
BigQuery (viagens)  +  GTFS (rede)
          │
          ▼
extração → limpeza → padrões de parada → estimativas → avaliação (Exp. 1 e 2)
                                              │
                                              ▼
                              modelo publicado (data/processed/modelo)
                                              │
                                              ▼
                     API de busca no notebook (FastAPI, porta 8000)
                                              │  Wi-Fi
                                              ▼
                              aplicativo Android (Java) no celular
```

Equipe: Giovanna Leal Marques Fortes, Daniel Rubio Caffaro, Kaike Lima da
Silva e Rafael Felippe Curci de Albuquerque. Orientador: Lázaro Pereira de
Oliveira. Universidade Veiga de Almeida.

---

## 2. O que já foi feito

| # | Etapa | Situação | Resultado principal |
|---|---|---|---|
| 1 | Viabilidade dos dados | concluída | 91,8% das viagens são compatíveis com o GTFS (mínimo exigido: 90%) |
| 2 | Extração e limpeza | concluída | 2.569.375 viagens extraídas; 2.289.482 usáveis, em 795 trajetos e 428 linhas |
| 3 | Integração com o GTFS | concluída | sequência de paradas dos 961 trajetos; programação por janela de horário |
| 4 | Estimativas e avaliação | concluída | método proposto erra 6,6 min contra 8,2 a 10,9 min das linhas de base |
| 5 | API de busca | concluída | busca real Central → Copacabana: linha 100, 57 min, em cerca de 0,1 s |
| 6 | Aplicativo Android | **versão funcional validada no celular** | falta aplicar o visual da equipe |
| 7 | Monografia | primeira versão entregue (29/10) | falta o capítulo de resultados e a descrição do sistema |
| 8 | Apresentação | não começou | |

### Etapa 1: viabilidade (29/10)
Antes de construir qualquer coisa, testamos se os dados serviam. A tabela de
viagens é de boa qualidade: não há datas nulas, durações inválidas nem
duplicatas, e os horários se comportam como reais (só 0,18% de sobreposição
entre viagens do mesmo ônibus). Descobertas que viraram regras do projeto:
- o arquivo GTFS "de setembro" é, na verdade, a versão de **03/06/2026**;
- a tabela tem dois sistemas, o **SPPO** e o novo **Sistema Rio**, para o qual
  23 linhas migraram no fim de agosto;
- os dois publicam com atrasos diferentes (o SPPO estava completo só até 23/10);
- o sufixo do `id_viagem` está em horário local num sistema e em UTC no outro,
  por isso usamos só `datetime_partida` e `datetime_chegada`;
- dias atípicos: os dois turnos da eleição (04/10 e 25/10), o ponto facultativo
  de 19/10 e o Sistema Rio em 18/10 (publicação duplicada). Todos excluídos.

### Etapa 2: extração e limpeza (29/10)
Viagens de 15/08 a 23/10/2026, um arquivo por dia. A conferência contra o
BigQuery não encontrou diferença. A limpeza **não apaga** viagens: cada uma
recebe o motivo pelo qual sai do estudo (funil auditável).

### Etapa 3: integração com o GTFS (29/10)
Para cada trajeto, a lista ordenada de paradas e a posição de cada uma no
percurso. As paradas são identificadas pela **ordem** na sequência (resolve
linhas circulares). Achado: o GTFS do Rio distribui o tempo proporcionalmente
à distância, então os "Modelos D e P" do projeto dão o mesmo resultado.

### Etapa 4: estimativas e avaliação (04/11)
Simulamos o uso real: cada dia de teste (8 dias, de 14 a 23/10) foi previsto
só com os 56 dias anteriores (*walk-forward*).

**Experimento 1, duração da viagem (280.867 viagens):**

| Método | Erro médio | Erro até 10 min |
|---|---:|---:|
| B0, tempo único por trajeto | 10,9 min | 61% |
| B1, tempo por período do dia | 8,2 min | 72% |
| B2, tempo programado do GTFS | 9,1 min | 69% |
| **P, proposto** (trajeto, hora e tipo de dia) | **6,6 min** | **80%** |

P é melhor em 93% a 97% dos trajetos, e a faixa "de X a Y minutos" mostrada no
app contém 48,4% das viagens (o ideal é 50%). A exceção é o Sistema Rio (2% das
viagens), onde P não supera B1, provavelmente porque a janela mistura o antes e
o depois da migração.

**Experimento 2, tempo de espera:**
- em linhas frequentes, a fórmula estatística E[W] (G2) é a melhor;
- em linhas pouco frequentes e de madrugada, usar a grade de horários da semana
  anterior (G1) é muito melhor;
- a primeira rodada foi descartada: a simulação punha passageiros em horários
  sem serviço. A correção está registrada no relatório (seção 10).

**Hipóteses:** H1 (tempo varia com o horário), H2 (condicionar reduz o erro) e
H4 (G2 erra menos que G0) confirmadas; H3 (mais erro no pico e em linhas longas)
confirmada em parte (vale para linhas longas e pico da tarde, não para o pico
da manhã). Detalhes nas seções 10 e 11 do relatório.

### Etapa 5: API de busca (04/11)
Recebe origem, destino e horário e devolve as linhas diretas com caminhada,
espera, tempo no ônibus (com faixa), tempo total, próximos horários e o traçado.
Regra de espera, tirada do Experimento 2: linha com intervalo médio até 30 min,
fora da madrugada e operando naquela hora usa a espera estimada; as demais usam
o próximo horário da grade. Validada com dados reais.

### Etapa 6: aplicativo Android (05/11)
Java, com três telas (busca, resultados, detalhe com mapa) e escolha de ponto
no mapa. Testado num **Poco X6 (Android 15)** conectado à API do notebook:
- busca Central → Copacabana às 08:00: as mesmas 5 opções da API (100, 455,
  415, 484, 104), com o trajeto desenhado pelo Aterro do Flamengo;
- às 03:00 aparecem as linhas noturnas e o tempo no ônibus cai para menos da
  metade (é a H1 visível na tela);
- buscar endereço ("praça Saens Pena" → Praça Saenz Peña, Tijuca) e escolher
  no mapa funcionam;
- **modo demonstração**: mostra uma resposta real gravada, sem servidor e sem
  rede. É o plano B da apresentação.

O visual atual é provisório, de propósito.

---

## 3. Como retomar exatamente daqui

**Se é um computador novo:** siga `docs/COMO_COMECAR.md` até o fim (30 min).

**Se o computador já está montado** (por exemplo, o do Kaike, onde tudo foi
validado), faça este teste de 5 minutos para confirmar que está tudo de pé:

1. VS Code, terminal na pasta `tcc-onibus`:
   ```
   .venv\Scripts\Activate.ps1
   git pull
   python -m pytest -q
   python src/api/app.py
   ```
   Os testes devem dar **40 passed**, e a API fica ligada nesse terminal.
2. Num segundo terminal, `ipconfig` e anote o **Endereço IPv4** do Wi-Fi.
3. Android Studio → **File → Open** → pasta `tcc-onibus\app` → aguarde o sync
   → celular conectado pelo USB → **▶ Run 'app'**.
4. No app: campo Servidor `http://SEU_IP:8000` → **Testar** (deve aparecer
   "Conectado. Dados até 2026-10-23, 765 trajetos") → **Preencher exemplo** →
   **Buscar rotas**. A primeira opção deve ser a **linha 100, 57 min**.

Se os quatro passos funcionarem, você está exatamente onde paramos.

---

## 4. O que falta, em ordem de prioridade

Datas: **congelamento de funcionalidades em 12/11** e **entrega em 20/11**.

### 4.1 Visual da equipe no app (conceito "Sinal"), no `main` desde 08/11 (detalhe, modo noturno e baldeação desde 14/11)
O visual novo segue o conceito **"Sinal"** (PDF da equipe). Foi feito no ramo
`visual-sinal` e juntado ao `main` em 08/11, depois de testado no celular com
a API real. Regra combinada: só entra no app o que funciona de verdade; nada
de botão ou tela sem função.

| Tela | Situação |
|---|---|
| Busca (Tela 1) | pronta e testada com a API real |
| Resultados (Tela 2, página 4 do PDF) | pronta e testada com a API real |
| Escolha entre endereços | pronta (rua, bairro e CEP, divisórias azuis) |
| Detalhe com mapa (Tela 3) | pronta (Daniel, 11/11; no `main` desde 14/11) |
| Modo noturno | pronto (Daniel; ⓘ → Aparência) |
| Baldeação (uma troca) | no `main` desde 14/11; aparece **só quando não há linha direta** (ver 4.6). Testada com dados reais pelo Rafael em 14/11: Lins → Galeão mostra opções com troca |
| Ícone do app | pronto (logo "S") |

Também entrou em 08/11 (ver seção 14 do relatório): raio de busca ampliado
para 1.000 m quando não há linha direta a 500 m; posição do GPS válida por 2
minutos; endereço aproximado embaixo de "Minha localização"
(`/v1/endereco`).

Fica de fora até a API ter os dados: janela "costuma passar entre X e Y" e o
aviso "horário irregular". Fontes do conceito (Archivo e Atkinson
Hyperlegible): por ora a condensada do Android; para trocar, colocar os
arquivos em `res/font/`.

Melhoria opcional já discutida: atualizar a posição em segundo plano quando a
pessoa volta ao app (hoje ela é atualizada ao buscar, se tiver mais de 2 min).

As frases mostradas ao usuário ficam em `Texto.java` e a comunicação com a API
em `Api.java`. Depois de mexer: rode no celular e repita o roteiro de teste de
`app/README.md`. **Ao mudar algo em `src/` (API), reinicie a API** (Ctrl+C e
`python src/api/app.py`); `git pull` com a API ligada não a atualiza.

### 4.2 Atualizar a monografia (12 a 17/11)
A primeira versão (`Monografia_v1.docx`, no template da UVA) foi entregue ao
grupo em 29/10. Ela **não está no GitHub**. Peça a quem tem o arquivo. Falta:
- **Resultados:** tabelas dos Experimentos 1 e 2 e estratos (relatório, seções
  10 e 11), com a discussão das hipóteses;
- **Desenvolvimento:** a API (seção 12) e o app (seção 13), com prints das telas;
- **Limitações**, com números: trajetos fora do GTFS de junho (sobretudo no
  Sistema Rio), completude da tabela (só viagens validadas), tempo até paradas
  intermediárias não validado, exceção do Sistema Rio no Experimento 1;
- trocar no texto as partes escritas no futuro ("será avaliado") pelos resultados;
- pendências da primeira versão: titulação do orientador, banca e conferência
  das referências.

### 4.3 Apresentação e demonstração (17 a 19/11)
Roteiro sugerido da demonstração ao vivo:
1. Central → Copacabana às **08:00**: linha 100, 57 min; abrir o mapa.
2. A mesma busca às **03:00**: linhas noturnas, ônibus muito mais rápido
   (mostra a H1 na prática).
3. Buscar um endereço digitado.

Antes de apresentar:
- teste a rede da sala. Redes de faculdade costumam isolar os aparelhos; nesse
  caso, use o roteador do próprio celular, com o notebook conectado nele;
- deixe o **modo demonstração** como plano B, caso a rede falhe;
- deixe a API ligada antes de começar e o IP já testado no app.

### 4.4 Opcionais (só se sobrar tempo)
- **Experimento 1 com janela de 28 dias**, para testar a hipótese do Sistema
  Rio. Um comando, cerca de 1 minuto:
  `python src/avaliacao/experimento1.py --janela 28 --saida data/processed/exp1_n28`
- Script único de atualização diária (extrair → conferir → limpar → publicar).
- Teste de usabilidade (questionário SUS) com alguns usuários.

---

### 4.5 Ideias para depois do TCC (anotadas, fora do escopo atual)

- **Rotas com baldeação** (sugerida por Rafael em 08/11). Exemplo: pegar
  uma linha até um ponto de troca e outra até a Praia Vermelha, quando
  não há linha direta boa. O modelo atual já serve para os dois trechos de
  ônibus e, principalmente, para a espera no ponto de troca, onde a espera
  estimada pelo histórico pesa mais do que em linha direta. O que falta:
  - busca com combinações de linhas (por exemplo, o algoritmo RAPTOR),
    limitada a uma troca e com caminhada curta entre pontos;
  - faixa de chegada somando a incerteza dos dois trechos, com aviso de
    "conexão arriscada" quando a segunda linha é pouco frequente;
  - descarte das combinações piores em tudo; conferir as regras de tempo
    da integração do Bilhete Único.
  Não cabe antes do congelamento (12/11); entra como trabalho futuro na
  monografia e pode ser citado na apresentação.

### 4.6 Ideias da conversa de 14/11 sobre baldeação e busca (Rafael)

Contexto: a baldeação do Daniel (ramo `sinal-detalhe-tema-baldeacao`, no
`main` desde 14/11; detalhes em `docs/MUDANCAS_DETALHE_TEMA_BALDEACAO.md`)
calcula a troca **só quando não há nenhuma linha direta**. Teste real de
14/11: Lins → Av. Vinte de Janeiro (Galeão) mostrou opções com troca; Lins →
Av. Pasteur 436 mostrou só 457 e 455 com 16 min de caminhada final (ponto a
cerca de 920 m, dentro de 1 km), e a troca com o 107 não apareceu.

**Problema encontrado (exemplo real).** Casa (Lins) → UNIRIO (Praia
Vermelha): dá para pegar o 457 até o Rio Sul e andar bastante, ou o 457 até a
Central e trocar para o 107, que para em frente à UNIRIO (troca no mesmo
ponto, quase sem caminhada). Pela regra atual, o app mostra no máximo uma das
duas: se existir alguma direta até 1 km do destino, a troca nem é calculada,
mesmo sendo a opção mais confortável. A regra é de projeto, não um erro de
código. **Primeiro passo: testar esse trajeto com os dados reais.**

**No `main` desde 15/11 (ramo `sinal-listas-baldeacao`).** Baldeação
calculada sempre (trocas piores em tudo que uma direta são descartadas) e
raio de 1,5 km só sem nenhuma opção (item 3). Na tela, depois de testar as
seções do item 1, o Rafael preferiu **uma lista só, diretas e com duas linhas
misturadas e ordenadas pela mais rápida, com um filtro no topo (Todas /
Linhas diretas / Com duas linhas), sempre em "Todas" ao abrir**. Testado com
dados reais em 14 e 15/11: Av. Pasteur 436 (sábado à tarde) mostrou diretas e
trocas juntas; Vista Chinesa ativou o degrau de 1,5 km; Pico da Tijuca deu
"Nenhuma parada a até 1500 m". Ainda não conferidos: tela de detalhe de uma
opção com troca e modo noturno com o filtro.

1. **Listas separadas na tela de resultados** (ideia preferida):
   - "Melhor caminho": o melhor entre todas as opções, pelo chip escolhido
     ("Chega mais cedo" ou "Menos caminhada"), com desempate a favor da linha
     única quando a diferença for pequena (por exemplo, até 5 min);
   - "Um ônibus só": as linhas diretas;
   - "Com uma troca": as opções com baldeação;
   - seção vazia não aparece; os chips reordenam dentro de cada seção.
   - Viável: a API do Daniel já devolve `opcoes` e `opcoes_baldeacao`
     separadas; basta o motor calcular a baldeação sempre, não só sem direta.
     A pessoa vê as duas alternativas (andar mais x trocar) e escolhe.
2. **Alternativa: uma lista só, ordenada com penalidade.** Calcular sempre as
   diretas e as com troca e ordenar juntas, somando alguns minutos por troca
   (e talvez por caminhada longa) só na hora de ordenar; na tela, o tempo
   real. A penalidade precisa ser escolhida e justificada. Os pesos já
   existem em `src/config.py` (`PESO_CAMINHADA`, `PESO_ESPERA`, hoje 1).
3. **Raio em degraus quando não há nenhum resultado.** Hoje: 500 m e, sem
   linha direta, 1.000 m. Proposta: continuar 1.500 m (máximo, decidido em 14/11) só
   quando os degraus anteriores não acharem nada, com aviso claro ("o ponto
   mais próximo com linha útil fica a cerca de 25 min a pé"). Caminhada
   estimada (linha reta x 1,3 a 4,5 km/h): 500 m ≈ 9 min, 1.000 m ≈ 17 min,
   1.500 m ≈ 26 min, 2.000 m ≈ 35 min.
4. **Cuidados comuns às três:** medir o tempo de resposta com os dados reais
   (baldeação em toda busca e raios maiores pesam mais); os experimentos só
   validaram cada trecho isolado, não a soma de dois trechos nem o risco de
   perder a conexão (registrar como limitação); decidir junto com a entrada do
   ramo do Daniel no `main` e passar pelo prof. Lázaro.
5. **Escolher o dia, não só a hora** (Rafael, 15/11). Hoje "Escolher
   horário" muda só a hora; o dia é sempre o de hoje. Num domingo, buscar "às
   8h" busca 8h de domingo: as trocas da Av. Pasteur 436 sumiram porque as
   linhas do segundo trecho quase não operam de manhã no domingo. Proposta
   preferida: manter os dois botões e fazer "Escolher horário" pedir data e
   hora, com a data já em hoje (atalhos Hoje / Amanhã / Outro dia); o botão
   mostra "Sair às 08h00" (hoje) ou "Seg 16/11 às 08h00". A API já aceita data
   e hora no parâmetro `hora`; a mudança é só no app.
   **Feito no ramo `sinal-escolher-dia` (15/11), no `main` desde 15/11** (o `main`
   anterior é o commit `0be6588`, o mesmo do ramo `sinal-listas-baldeacao`): "Escolher horário" pergunta
   o dia (Hoje / Amanhã / Outro dia..., com calendário a partir de hoje) e
   depois a hora; desistir no meio mantém o que estava. O cabeçalho dos
   resultados mostra "Saída seg 16/11 às 08h00" quando não é hoje. Falta
   testar no celular.
   **Raio inicial das linhas diretas: 800 m (15/11).** Com 500 m, um ponto
   logo depois da esquina ficava de fora (o 247 estava a 515 m da casa do
   Rafael). As diretas agora começam com 800 m (cerca de 14 min a pé, o
   mesmo limite do aviso de caminhada longa), depois 1.000 m e 1.500 m. As
   trocas também passaram a começar com 800 m (`RAIO_BUSCA_M`), e a busca de
   trocas avalia 60 pares de linhas em vez de 40. Diretas e trocas ampliam o
   raio cada uma pela sua condição. A caminhada entre os dois ônibus, na
   troca, tem limite próprio: 300 m (`RAIO_BALDEACAO_M`).
6. **Outras ideias já levantadas:** atualizar a localização em segundo plano
   quando a pessoa volta ao app; mapa de fundo mais limpo (CARTO Positron, com
   o crédito "© OpenStreetMap © CARTO"); gravar uma resposta com baldeação para
   o modo demonstração.

## 5. Decisões para validar com o orientador

Mudaram em relação ao planejamento original e precisam do aval do prof. Lázaro:
1. App em **Java nativo** em vez de Flutter (experiência prévia da equipe).
2. **Inclusão do Sistema Rio**, restrita aos trajetos compatíveis com o GTFS.
3. Retirada da comparação entre os Modelos D e P (são equivalentes no GTFS do Rio).
4. **Avaliação feita antes do app**, para garantir a contribuição científica.
5. Limite de 30 min para decidir entre espera estimada e grade de horários.

---

## 6. Cuidados que já custaram tempo

| Situação | O que fazer |
|---|---|
| Os dados não estão no GitHub | A pasta `data` tem que ser copiada (veja abaixo). Sem ela, nada roda além dos testes. |
| O IP do notebook muda de uma rede para outra | Rode `ipconfig` e atualize o campo Servidor no app sempre que trocar de Wi-Fi. |
| Celular não conecta à API | Mesmo Wi-Fi? Firewall do Windows liberou o Python em redes privadas? A rede isola aparelhos? |
| Xiaomi não instala o app | Ligar **Instalar via USB** nas Opções do desenvolvedor (exige Conta Mi) e tocar em **Instalar** na janela que aparece. |
| Sync falha com "Incompatible Gradle JVM version" | Android Studio novo usando Java 25. Em **Settings → Build Tools → Gradle → Gradle JDK**, escolha um JDK 21 (ou baixe em "Download JDK..."). |
| Erro "Task 'prepareKotlinBuildScriptModel' not found in project ':app'" ou aviso "'gradle-wrapper.properties' not found" | O Android Studio ficou apontando para a pasta `app\app`. Feche-o, apague `app\.idea`, `app\app\.idea` e `app\.gradle` e abra de novo a pasta `tcc-onibus\app`. |
| Android Studio não sincroniza ao abrir | Abra a pasta `tcc-onibus\app` (a que tem `settings.gradle.kts`), não a raiz nem a `app\app`, e escolha **Trust Project**. |
| Erro "Duplicate class kotlin..." | Já corrigido no `build.gradle.kts` (linha do `kotlin-bom`). Se reaparecer, confira se essa linha está lá. |
| Barra de título cobrindo a tela (Android 15) | Já corrigido no `themes.xml`. Se o visual novo trocar o tema, mantenha a linha `windowOptOutEdgeToEdgeEnforcement`. |
| Erro 422 na API | Coordenadas sem o sinal de menos, fora do Rio, ou hora em formato errado (`2026-11-05T08:00`). |
| Mudou os dados ou os parâmetros | Rode de novo `python src/estimativas/publicar.py --gtfs data/raw/gtfs_2026_09` e reinicie a API. |
| Quer mudar janela, dias excluídos, raio, limite de 30 min | Tudo fica em `src/config.py`. Mude lá, não no meio do código. |

---

## 7. Onde está cada coisa

| Pasta ou arquivo | O que é |
|---|---|
| `sql/diagnostico_viabilidade.sql` | consultas usadas no BigQuery |
| `src/extracao/` | baixar viagens do BigQuery e conferir |
| `src/limpeza/` | limpeza e funil de exclusões |
| `src/gtfs/` | compatibilidade com o GTFS e padrões de parada |
| `src/estimativas/` | tempos típicos, espera e publicação do modelo da API |
| `src/avaliacao/` | Experimentos 1 e 2 e métricas |
| `src/busca/motor.py` | lógica da busca (paradas próximas, linhas, tempos) |
| `src/api/app.py` | API (FastAPI) |
| `src/config.py` | todos os parâmetros do método |
| `tests/` | 40 testes automáticos |
| `app/` | aplicativo Android (abrir esta pasta no Android Studio) |
| `docs/` | relatório técnico, guias e exemplos de resposta da API |
| `data/` (fora do GitHub) | dados brutos, viagens limpas e modelo publicado |

---

## 8. Informações que ainda faltam registrar

Quem souber, complete aqui e faça commit:
- **Link da pasta do Google Drive com o `data.zip`:** _______________
  (o computador do Kaike tem a pasta `data` completa para continuar; ela deve
  ser compactada e enviada para lá)
- **ID do projeto do Google Cloud** usado na extração: _______________
  (só é necessário para baixar os dados de novo do BigQuery)
- **Quem tem o arquivo da monografia** e onde ele está: _______________
- **Titulação do orientador** para a capa (DSc ou MSc): _______________
- **Banca examinadora:** _______________
