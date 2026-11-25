# Sinal: tela de detalhe, modo noturno e baldeação

**Data:** 09/11/2026 · **Ramo:** `sinal-detalhe-tema-baldeacao` (enviado em 11/11; juntado ao `main` em 14/11)

Três entregas no app e na API:

1. a **tela de detalhe** no visual Sinal;
2. o **modo noturno** (tema escuro);
3. a **baldeação**: busca com uma troca de ônibus quando não há linha direta.

O app compila, os 49 testes Python passam e as telas foram conferidas num emulador Android, nos temas claro e escuro. A `main` não foi alterada.

---

## 1. Situação

| Item | Estado |
|---|---|
| Código | No ramo local `sinal-detalhe-tema-baldeacao`, sem commit |
| Testes Python | 49 passam (43 que já existiam + 6 novos de baldeação) |
| Build Android | `assembleDebug` sem erros |
| Teste visual | Emulador Android 16, modo demonstração, temas claro e escuro |
| Baldeação com dados reais | **Não testada**: a pasta `data` não está no GitHub |
| Baldeação na tela | **Não vista no emulador**: a resposta gravada do modo demonstração só tem linhas diretas |

---

## 2. Tela de detalhe (visual Sinal)

Antes era um mapa com um bloco de texto simples embaixo, nas cores padrão do Android. Agora segue o conceito Sinal:

- **Mapa em tela cheia**, com dois botões redondos: voltar e "mostrar o trajeto inteiro".
- **Trajeto do ônibus** em linha cheia na cor primária, com contorno para destacar das ruas.
- **Caminhadas** em pontilhado cinza: até o ponto, entre pontos na baldeação e até o destino.
- **Marcadores:** origem = anel, destino = quadrado, embarque e desembarque = círculo, cada um com o nome do ponto sempre visível (não depende de tocar).
- **Folha arrastável embaixo do mapa**, com:
  - placa da linha (número amarelo no fundo escuro) e selo **Estimado**;
  - "Chega ao destino por volta de **08h57**" e "Cerca de 57 min de porta a porta";
  - aviso de caminhada longa (mais de 800 m) e, na baldeação, aviso de que a chegada é mais incerta;
  - **passo a passo** com ícones e conectores (pontilhado = a pé, barra cheia = ônibus);
  - confiança da estimativa e a data dos dados ("Estimativa com dados até 23/10...").
- **Linguagem de estimativa:** "costuma passar por volta de", "chega por volta de". Nunca "chega em 5 min" nem "próximo ônibus às".
- Para linhas pouco frequentes, o primeiro passo diz até quando sair ("saia até por volta de 07h58").

**Ficou de fora**, pela regra de não ter botão sem função:

- "Salvar trajeto": o app ainda não tem tela de salvos.
- "Dê sinal depois do ponto Y" e número de pontos: a API não devolve esses dados.

---

## 3. Modo noturno

- **Padrão:** o app segue o tema do celular.
- **Escolha manual:** botão **ⓘ → Aparência**, com três opções: "Seguir o celular", "Sempre claro (melhor no sol)" e "Sempre escuro (melhor à noite)". A escolha fica salva no aparelho e vale ao fechar a janela.
- O tema **não** muda sozinho pela hora do dia.
- **Cores escuras do conceito:** fundo azul-noite (`#0F1821`, não preto puro), superfícies mais claras que o fundo (elevação por tom, não por sombra) e primária clara (`#8CC8EA`). O botão principal inverte: fundo claro com texto escuro.
- **Contraste de texto** (WCAG AA, mínimo 4,5:1): texto principal 15:1, secundário 7:1, primária 9:1, avisos 6:1.
- **Mapa escuro:** filtro de cor sobre o mapa do OpenStreetMap que inverte o brilho e mantém a água azul e os parques verdes.
- **Ajustes para o escuro:** a placa da linha ganhou borda para não sumir no fundo; o "S" do logo continua escuro sobre o amarelo; as barras do sistema acompanham o tema.

**Como foi feito:** as cores ficam em `values/colors.xml` (claro) e `values-night/colors.xml` (escuro), com os mesmos nomes, e o Android escolhe sozinho. As telas usam sempre `@color/...`, nunca um código de cor solto. Para mudar uma cor, basta mexer nesses dois arquivos.

---

## 4. Baldeação (uma troca de ônibus)

Exemplo: não existe ônibus direto entre A e B, mas dá para pegar o 305 até um ponto e trocar para o 130.

**Regra combinada:** a baldeação **só aparece quando não há nenhuma linha direta**. Com linha direta, o resultado é exatamente o de antes.

### No motor (`src/busca/motor.py`)

1. **Primeiro ônibus:** linhas com parada perto da origem (a mais próxima de cada linha).
2. **Segundo ônibus:** linhas com parada perto do destino.
3. **Ponto de troca:** uma parada do 1º ônibus **depois** do embarque e uma do 2º **antes** do desembarque, a até **300 m** uma da outra (pode ser o mesmo ponto). Como na busca direta, o que vale é a ordem das paradas, o que resolve as linhas circulares.
4. **Pré-seleção:** para não calcular milhares de combinações, cada par de linhas fica com a troca de menor tempo aproximado (ônibus a ~15 km/h + caminhadas), e só os **40 melhores pares** seguem para o cálculo completo.
5. **Cálculo completo, com o mesmo modelo de tempos da busca direta:** o 2º trecho começa quando a pessoa **chega ao ponto de troca** (desembarque do 1º + caminhada). Assim a espera pelo 2º ônibus usa o horário certo (espera estimada para linha frequente, grade de horários para as outras).
6. Não vale trocar para a **mesma linha** (ex.: 100 ida → 100 volta).
7. Ordem pelo custo (tempo total), sem repetir o mesmo par de linhas. A confiança da combinação é a do trecho menos confiável.

**Refatoração:** o cálculo de um trecho (tempo típico, espera, tempo no ônibus) saiu de dentro de `rotas()` para `_avaliar()`, reaproveitado pela busca direta e pelos dois trechos da baldeação. O comportamento da busca direta não mudou: os 43 testes antigos continuam passando.

**Parâmetros novos** em `src/config.py`:

| Parâmetro | Valor | O que faz |
|---|---|---|
| `RAIO_BALDEACAO_M` | 300 | Distância máxima a pé entre o ponto onde se desce e o próximo |
| `N_CANDIDATOS_BALDEACAO` | 40 | Pares de linhas avaliados em detalhe |
| `VELOCIDADE_ONIBUS_PRE_MS` | 4,2 (~15 km/h) | Só para a pré-seleção; não aparece para o usuário |

**Testes novos** (`tests/test_baldeacao.py`), com um cenário fictício: linha 100 de A1 até C1, troca a pé de 150 m até C2 e linha 300 até E.

- sem linha direta, devolve as duas combinações na ordem certa (100+300 antes de 200+300);
- tempos conferidos à mão: espera, embarque, chegada ao ponto de troca, espera no 2º ponto e total;
- espera pela grade de horários no 1º trecho (linha pouco frequente);
- com linha direta, `opcoes_baldeacao` vem vazia;
- troca mais longe que o raio não vale;
- a API (`/v1/rotas`) devolve o campo novo.

### No app

- **Cartão de resultado:** duas placas ("305 › 130"), "troca em [ponto]", barra com os dois trechos de ônibus e a caminhada da troca, e a linha "Troca de ônibus: desça em X e ande 2 min até Y".
- **Aviso no topo da lista:** "Nenhuma linha direta liga esses dois lugares. Estas opções têm uma troca de ônibus no caminho."
- **Detalhe:** os dois trajetos no mapa, a caminhada entre os pontos e um passo a passo com "Desça para trocar no ponto X", "Caminhe até o ponto Y" (ou "No mesmo ponto, pegue a linha...") e o 2º ônibus.
- **Ordenação** por "Menos caminhada" soma as três caminhadas.

---

## 5. Mudanças na API (`GET /v1/rotas`)

As mudanças são **compatíveis**: só foram acrescentados campos. Uma versão antiga do app continua funcionando e simplesmente ignora o que não conhece.

| Campo | Onde | O que é |
|---|---|---|
| `opcoes_baldeacao` | raiz da resposta | Lista de combinações com uma troca. Sempre presente; vazia quando há linha direta |
| `chegada_ponto` | cada opção direta e cada trecho | Hora estimada de chegada ao ponto de desembarque ("08:51") |
| `trechos` | cada item de `opcoes_baldeacao` | Os dois trechos de ônibus, com os mesmos campos de uma opção direta (`linha`, `embarque`, `desembarque`, `espera_min`, `horario_embarque`, `tempo_veiculo_min`, `geometria`...) |
| `caminhada_troca_min`, `caminhada_troca_m` | cada item de `opcoes_baldeacao` | Caminhada entre o ponto onde se desce e o próximo (0 se é o mesmo ponto) |
| `caminhada_inicial_*`, `caminhada_final_*`, `total_min`, `chegada_estimada`, `confianca`, `aviso_caminhada` | cada item de `opcoes_baldeacao` | Iguais aos da opção direta, para a viagem inteira |

`mensagem` continua "Nenhuma linha direta liga a origem ao destino." quando não há direta, mesmo que existam combinações com troca.

---

## 6. Arquivos alterados

| Área | Arquivos |
|---|---|
| Motor e API (Python) | `src/busca/motor.py`, `src/config.py`, `tests/test_baldeacao.py` (novo) |
| Modelo do app: um ou dois ônibus | `Opcao.java`, `Resposta.java`, `Trecho.java` (novo) |
| Tela de detalhe | `DetalheActivity.java`, `Passo.java` (novo), `Conector.java` (novo), `Placa.java` (novo), `activity_detalhe.xml`, `item_passo.xml` (novo) |
| Resultados com baldeação | `ResultadosActivity.java`, `OpcaoAdapter.java`, `item_opcao.xml`, `cabecalho_resultados.xml` |
| Frases mostradas ao usuário | `Texto.java` |
| Modo noturno | `Aparencia.java` (novo), `SinalApp.java` (novo), `Mapa.java`, `MainActivity.java`, `dialog_config.xml`, `themes.xml`, `values/colors.xml`, `values-night/colors.xml` (novo), `values/bools.xml` e `values-night/bools.xml` (novos), `AndroidManifest.xml` |
| Desenhos (drawables) | `bg_folha`, `bg_alca`, `bg_botao_mapa`, `bg_icone_passo`, `bg_info`, `ic_parada`, `ic_enquadrar` (novos); `bg_letreiro`, `bg_barra_ape`, `ic_origem`, `ic_destino` (ajustados para o escuro) |

Os arquivos Java ficam em `app/app/src/main/java/br/uva/tcconibus/` e os de layout, cores e desenhos em `app/app/src/main/res/`.

---

## 7. Como testar

**Emulador ou celular, sem servidor (modo demonstração)**

1. Abrir a pasta `app` no Android Studio e rodar no emulador ou no celular.
2. Em **ⓘ**, ligar o **Modo demonstração**.
3. **Buscar linhas** → conferir os cartões → tocar num cartão → conferir a tela de detalhe (arrastar a folha, botão de enquadrar).
4. Em **ⓘ → Aparência**, escolher **Sempre escuro**, fechar e repetir o passo 3.

Nesse modo não aparecem a baldeação nem o horário de "Desça no ponto", porque a resposta gravada é anterior a essas mudanças.

**Teste completo, com a API e os dados reais** (computador com a pasta `data`)

1. Reiniciar a API: `python src/api/app.py` (`git pull` com a API ligada não a atualiza).
2. Rodar os testes: `python -m pytest -q` (devem dar **49 passed**).
3. No app, apontar o servidor para o IP do notebook e buscar:
   - **Central → Copacabana às 08h00:** deve continuar dando a linha 100 em 1º lugar, 57 min, sem baldeação;
   - **dois lugares sem ônibus direto:** devem aparecer as opções com troca;
   - abrir uma opção com troca e conferir o mapa e o passo a passo.

---

## 8. Pendências e decisões para a equipe

- [ ] **Validar a baldeação com dados reais** no computador do Kaike (tempo de resposta e se as combinações fazem sentido).
- [ ] **Decidir se a baldeação entra antes do congelamento (12/11).** Ela mexe no motor da API e o `PASSAGEM_DE_BASTAO.md` a tratava como trabalho para depois do TCC. Vale passar pelo prof. Lázaro, como as outras mudanças de escopo da seção 5 do documento.
- [ ] **Testar no celular de verdade** (Poco X6), no sol (claro) e à noite (escuro).
- [ ] **Decidir se o código vai para a `main`** e quem faz o commit e o push.
- [ ] Opcional: gravar uma resposta de exemplo com baldeação para o modo demonstração (plano B da apresentação), a partir de uma busca real.
- [ ] Atualizar a monografia: a baldeação, se entrar, vai para o capítulo do sistema; senão, fica como trabalho futuro, já implementado e testado.

**Avisos técnicos**

- O Gradle instalou sozinho o pacote **Build-Tools 34** no Android SDK do computador onde o app foi compilado.
- Os parâmetros da baldeação (300 m e 40 pares) foram escolhidos por bom senso, não por experimento. Se a equipe quiser, dá para justificá-los com alguns testes com dados reais.
