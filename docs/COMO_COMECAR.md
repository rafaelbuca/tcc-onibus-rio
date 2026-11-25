# Como começar a trabalhar no projeto

Guia para um integrante que vai usar um computador novo (Windows) e continuar
do ponto em que o projeto está. Leva uns 30 minutos.

## Onde estamos (atualizado em 05/11/2026)

| Etapa | Situação |
|---|---|
| 1. Viabilidade dos dados | concluída |
| 2. Extração e limpeza | concluída: 2.289.482 viagens usáveis |
| 3. Integração com o GTFS | concluída |
| 4. Estimativas e avaliação (Experimentos 1 e 2) | concluída, resultados em `docs/relatorio_viabilidade.md` (seções 10 e 11) |
| 5. Serviço de busca (API) | concluída e validada com dados reais |
| 6. Aplicativo Android (Java) | versão funcional validada no celular; ver `app/README.md` |
| 7. Atualização diária e sensibilidade | se houver tempo |

Datas: congelamento de funcionalidades em 12/11, entrega em 20/11.

Para saber o que falta e por onde continuar, leia `docs/PASSAGEM_DE_BASTAO.md`.

Para entender o projeto, leia nesta ordem: `README.md`,
`docs/relatorio_viabilidade.md` (todas as decisões e resultados, seção por
seção).

---

## 1. Acesso ao GitHub

O repositório é privado. Peça a quem administra a conta **giofortes234** para
convidar a sua conta do GitHub:

- giofortes234 abre o repositório, vai em **Settings → Collaborators → Add
  people** e digita o seu nome de usuário;
- você aceita o convite pelo e-mail ou em
  https://github.com/giofortes234/TCC-Ci-ncias-da-Computa-o/invitations

Sem isso, o `git clone` responde **"Repository not found"** (o GitHub diz "não
encontrado" em vez de "sem permissão").

## 2. Instalar as ferramentas (uma vez por computador)

- **Python 3.12 ou 3.13** em python.org. Na primeira tela do instalador,
  marque **"Add python.exe to PATH"**.
- **Git** em git-scm.com, com as opções padrão.
- **VS Code** (opcional) com a extensão **Python** da Microsoft.

Depois, **desligue o atalho do Python da Microsoft Store**. Em Configurações,
pesquise "alias de execução de aplicativo" e desligue `python.exe` e
`python3.exe`. Se não fizer isso, o comando `python` pode abrir a Store ou uma
janela "Como deseja abrir?" em vez de rodar.

Feche e abra o terminal e confira:

```
python --version
git --version
```

## 3. Baixar o código e montar o ambiente

No terminal (PowerShell), rode **um comando de cada vez**:

```
cd ~
git clone https://github.com/giofortes234/TCC-Ci-ncias-da-Computa-o.git tcc-onibus
cd tcc-onibus
python -m venv .venv
.venv\Scripts\Activate.ps1
pip install -r requirements.txt
python -m pytest -q
```

- O navegador abre para você entrar no GitHub no primeiro `clone`.
- Depois do `Activate.ps1`, o começo da linha deve mostrar `(.venv)`. Se der
  "execução de scripts desabilitada", rode
  `Set-ExecutionPolicy -Scope CurrentUser RemoteSigned`, responda `S` e repita.
- O último comando deve terminar com **40 passed**. Os testes usam dados
  inventados, então funcionam antes mesmo de você ter os dados.

Configure seu nome para os commits:

```
git config --global user.name "Seu Nome"
git config --global user.email "email-da-sua-conta-github@exemplo.com"
```

## 4. Trazer os dados

**Os dados não ficam no GitHub** (são grandes e reproduzíveis). Eles ficam na
pasta `data`, que deve estar dentro de `tcc-onibus`, ao lado de `src` e
`tests`:

```
tcc-onibus\
    data\
        raw\
            bq\              CSVs das consultas Q0 a Q9
            gtfs_2026_09\    arquivos .txt do GTFS (versão de 03/06/2026)
        processed\
            viagens_limpas.parquet   resultado da limpeza (o mais importante)
            padroes_parada.parquet   gerado pela etapa 3
            programacao_gtfs.parquet gerado pela etapa 3
            modelo\                  gerado pelo publicar.py, usado pela API
    src\
    tests\
```

Peça o `data.zip` da pasta compartilhada do grupo (Google Drive) e extraia
dentro de `tcc-onibus`. **Atenção ao destino da extração**: o Windows sugere
`...\tcc-onibus\data`, o que cria `data\data`. Apague o `\data` do final e
deixe só `...\tcc-onibus`.

Confira:

```
dir data\raw\gtfs_2026_09\trips.txt
dir data\processed\viagens_limpas.parquet
```

Os dois arquivos precisam aparecer.

**Se o `data.zip` vier incompleto**, há duas saídas:
- Para continuar daqui, basta ter `data\processed\viagens_limpas.parquet` e a
  pasta `data\raw\gtfs_2026_09`. O resto se gera com os comandos da seção 5.
- Para refazer tudo do zero a partir do BigQuery, veja a seção 7.

## 5. Gerar o que falta e conferir

Se a pasta `data\processed` não tiver `programacao_gtfs.parquet` ou a pasta
`modelo`, rode (cada um termina com uma mensagem de "OK" ou "publicado"):

```
python src/gtfs/padroes_parada.py --gtfs data/raw/gtfs_2026_09
python src/estimativas/publicar.py --gtfs data/raw/gtfs_2026_09
```

Para refazer os experimentos (opcional, cerca de 1 e 3 minutos):

```
python src/avaliacao/experimento1.py
python src/avaliacao/experimento2.py
```

Os números devem bater com os das seções 10 e 11 do relatório (por exemplo,
MAE de P = 6,597 min no Experimento 1).

## 6. Ligar a API e testar

```
python src/api/app.py
```

Se o Windows perguntar sobre o firewall, **permita em redes privadas** (o
celular vai precisar). Com o servidor ligado, abra http://localhost:8000/docs,
clique em `/v1/rotas` → **Try it out** e teste Central → Copacabana:

| Campo | Valor |
|---|---|
| origem_lat | `-22.9035` |
| origem_lon | `-43.1910` |
| destino_lat | `-22.9770` |
| destino_lon | `-43.1890` |
| hora | `2026-11-05T08:00` |

Use o **hífen do teclado** para o sinal de menos: latitude e longitude do Rio
são negativas. A resposta esperada começa pela linha **100** (embarque na
Central do Brasil, cerca de 57 min no total), seguida de 455 e 415.

Para desligar o servidor: **Ctrl+C** no terminal.

**Testar pelo celular:** na mesma rede Wi-Fi, rode `ipconfig` no notebook, pegue
o "Endereço IPv4" (algo como `192.168.0.10`) e abra
`http://ESSE_IP:8000/v1/saude` no navegador do celular. Deve aparecer
`"status": "ok"`.

## 7. (Só se precisar) Refazer os dados do zero pelo BigQuery

1. Instale o **Google Cloud CLI**, feche e abra o terminal e rode
   `gcloud auth application-default login` com a conta Google do projeto.
2. Peça ao grupo o **ID do projeto do Google Cloud** usado na extração (ou crie
   um em console.cloud.google.com; o BigQuery tem uso gratuito).
3. Rode, nesta ordem (os comandos estão também no `README.md`):

```
python src/extracao/extrair_viagens.py --projeto ID_DO_PROJETO --inicio 2026-08-15 --fim 2026-10-23 --dry-run
python src/extracao/extrair_viagens.py --projeto ID_DO_PROJETO --inicio 2026-08-15 --fim 2026-10-23
python src/extracao/conferir_extracao.py --q0 data/raw/bq/Q0.csv --inicio 2026-08-15 --fim 2026-10-23
python src/limpeza/limpar_viagens.py --gtfs data/raw/gtfs_2026_09
```

O `--dry-run` deve estimar cerca de 0,45 GB. A conferência deve terminar com
"OK: nenhuma divergência" e a limpeza com **2,289,482 viagens usáveis**. Se
esse número bater, os dados são idênticos aos usados nos resultados.

## 8. Rotina de trabalho com o Git

```
git pull                 # SEMPRE antes de começar, para pegar o que os outros fizeram
python -m pytest -q      # depois de mudar código: tudo tem que passar
git add -A
git commit -m "Descreva o que mudou"
git push
```

- Nunca vão para o GitHub: a pasta `data`, arquivos `.parquet` e arquivos
  `.json` com credenciais. O `.gitignore` já cuida disso.
- Parâmetros do método (janela de 56 dias, dias excluídos, raio de busca,
  limite de 30 min etc.) ficam todos em `src/config.py`.

## 9. Problemas comuns (todos já aconteceram)

| Sintoma | Causa e solução |
|---|---|
| `Repository not found` no `git clone` | Sua conta não foi convidada (seção 1). Se já aceitou, apague a credencial `git:https://github.com` no Gerenciador de Credenciais do Windows e tente de novo. |
| `python` abre a Microsoft Store ou "Como deseja abrir?" | Atalho da Store ligado ou Python fora do PATH (seção 2). Alternativa: use `py` no lugar de `python` para criar o ambiente. |
| `Não foi possível carregar o módulo '.venv'` | O ambiente não foi criado (veja a linha acima) ou você não está dentro de `tcc-onibus`. Rode `dir` e confira se aparece `requirements.txt`. |
| `No module named ...` | Ambiente não ativado (falta o `(.venv)`) ou faltou `pip install -r requirements.txt` depois de um `git pull`. |
| `No such file or directory: 'data\\...'` | Pasta `data` ausente, incompleta ou em `data\data` (seção 4). |
| `422` na API | Coordenada sem o sinal de menos, fora do Rio, ou hora com caractere a mais (o formato é `2026-11-05T08:00`). |
| Avisos `A new release of pip is available` | Não é erro; pode ignorar. |
