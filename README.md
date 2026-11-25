# tcc-onibus

Planejamento de viagens de ônibus no Rio de Janeiro com tempos estimados a
partir do histórico aberto de viagens (`viagem_onibus`) e da rede GTFS.

**Vai assumir o projeto? Leia `docs/PASSAGEM_DE_BASTAO.md` (estado atual e o que falta).**
**Computador novo? Siga `docs/COMO_COMECAR.md`.**

## Estado atual

| Etapa | Situação |
|---|---|
| 1. Viabilidade dos dados | concluída, ver `docs/relatorio_viabilidade.md` |
| 2. Extração e limpeza | extração validada (69 dias, 2.569.375 viagens); concluída: 2.289.482 viagens usáveis, 795 shapes, 428 serviços |
| 3. Integração com o GTFS | concluída (`src/gtfs/padroes_parada.py`) |
| 4. Estimativas e avaliação | concluída: resultados em `docs/relatorio_viabilidade.md` (seções 10 e 11) |
| 5. Serviço de busca (API) | concluída e validada com dados reais (`src/busca/`, `src/api/`) |
| 6. Aplicativo Android (Java) | validado no celular com a API real; visual "Sinal" nas três telas, modo noturno e baldeação (uma troca) misturada às linhas diretas, com filtro |
| 7. Atualização diária e sensibilidade | se houver tempo |

## Ambiente (Windows)

```
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
gcloud auth application-default login
```

## Dados que não vão para o repositório

- `data/raw/gtfs_2026_09/`: descompactar aqui o .zip do GTFS.
- `data/raw/bq/`: CSVs das consultas de `sql/diagnostico_viabilidade.sql`
  (nomes `Q0.csv` … `Q9.csv`).
- `data/raw/viagens/`: gerado pela extração.

## Comandos

```
:: testes
python -m pytest -q

:: compatibilidade GTFS x histórico
python src/gtfs/compatibilidade.py --gtfs data/raw/gtfs_2026_09 --q3 data/raw/bq/Q3.csv --q9 data/raw/bq/Q9.csv --saida data/processed

:: extração (primeiro só a estimativa de custo)
python src/extracao/extrair_viagens.py --projeto SEU_PROJETO --inicio 2026-08-15 --fim 2026-10-23 --dry-run
python src/extracao/extrair_viagens.py --projeto SEU_PROJETO --inicio 2026-08-15 --fim 2026-10-23

:: conferência da extração contra a contagem diária (Q0)
python src/extracao/conferir_extracao.py --q0 data/raw/bq/Q0.csv --inicio 2026-08-15 --fim 2026-10-23

:: limpeza (gera data/processed/viagens_limpas.parquet e o funil de exclusões)
python src/limpeza/limpar_viagens.py --gtfs data/raw/gtfs_2026_09

:: padrões de parada e programação do GTFS
python src/gtfs/padroes_parada.py --gtfs data/raw/gtfs_2026_09

:: Experimento 1: duração da viagem (≈ 1 min)
python src/avaliacao/experimento1.py

:: Experimento 2: tempo de espera (≈ 3 min)
python src/avaliacao/experimento2.py

:: publicar o modelo usado pela API (≈ 30 s)
python src/estimativas/publicar.py --gtfs data/raw/gtfs_2026_09

:: subir a API e abrir http://localhost:8000/docs
python src/api/app.py
```

Exemplos de resposta de `/v1/rotas` para desenvolver o app sem a API:
`docs/exemplo_resposta_rotas.json` e `docs/exemplo_resposta_vazia.json`.

Parâmetros (dias excluídos, tolerância, períodos do dia, janela, n_min, Tukey,
dias de teste) ficam em `src/config.py`.
