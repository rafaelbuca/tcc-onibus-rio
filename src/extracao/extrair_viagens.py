"""
Extração de viagens da tabela viagem_onibus (BigQuery) para Parquet, um
arquivo por dia: data/raw/viagens/AAAA-MM-DD.parquet

Decisões:
  - Uma única consulta para o intervalo inteiro, dividida por dia localmente.
    Se a tabela não for particionada por data, consultas dia a dia leriam a
    tabela inteira várias vezes; uma consulta só lê uma vez.
  - Idempotente: o arquivo de um dia é sempre substituído por inteiro
    (grava em .tmp e troca de nome), nunca acrescentado.
  - Dias sem nenhuma viagem não geram arquivo (ex.: 20/10/2026), para que
    possam ser extraídos de novo quando forem publicados.
  - Dias já existentes são pulados, a menos que --forcar seja usado. Use
    --forcar para reextrair dias recentes que ainda estavam incompletos.

Pré-requisitos (uma vez):
  gcloud auth application-default login

Uso (na raiz do repositório, no Windows use ^ para quebrar linhas):
  # 1) só estimar o custo, sem baixar nada
  python src/extracao/extrair_viagens.py --projeto SEU_PROJETO ^
      --inicio 2026-08-15 --fim 2026-10-23 --dry-run
  # 2) extrair de verdade
  python src/extracao/extrair_viagens.py --projeto SEU_PROJETO ^
      --inicio 2026-08-15 --fim 2026-10-23
"""

import argparse
import os
from datetime import date
from pathlib import Path

import pandas as pd
from google.cloud import bigquery

TABELA = "datario.transporte_rodoviario_municipal.viagem_onibus"

COLUNAS = [
    "data", "id_viagem", "datetime_partida", "datetime_chegada",
    "modo", "consorcio", "sistema", "tipo_dia", "servico", "route_id",
    "trip_id", "shape_id", "sentido", "id_veiculo",
    "distancia_planejada", "tempo_viagem",
]

CONSULTA = f"""
SELECT {", ".join(COLUNAS)}
FROM `{TABELA}`
WHERE data BETWEEN @inicio AND @fim
"""


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--projeto", required=True,
                    help="ID do projeto do Google Cloud que paga a consulta")
    ap.add_argument("--inicio", required=True, type=date.fromisoformat)
    ap.add_argument("--fim", required=True, type=date.fromisoformat)
    ap.add_argument("--saida", type=Path, default=Path("data/raw/viagens"))
    ap.add_argument("--forcar", action="store_true",
                    help="substitui arquivos de dias que já existem")
    ap.add_argument("--dry-run", action="store_true",
                    help="só mostra quantos bytes a consulta leria")
    a = ap.parse_args()

    cliente = bigquery.Client(project=a.projeto)
    cfg = bigquery.QueryJobConfig(
        query_parameters=[
            bigquery.ScalarQueryParameter("inicio", "DATE", a.inicio),
            bigquery.ScalarQueryParameter("fim", "DATE", a.fim),
        ],
        dry_run=a.dry_run,
        use_query_cache=not a.dry_run,
    )
    job = cliente.query(CONSULTA, job_config=cfg)

    if a.dry_run:
        gb = job.total_bytes_processed / 1e9
        print(f"A consulta leria {gb:.2f} GB ({a.inicio} a {a.fim}).")
        return

    print(f"Consultando {a.inicio} a {a.fim}...")
    df = job.to_dataframe()
    # grava a data como texto "AAAA-MM-DD": algumas versões da biblioteca usam
    # o tipo "dbdate", que o pandas só lê com o pacote db-dtypes importado
    df["data"] = df["data"].astype(str)
    print(f"{len(df):,} viagens recebidas.")

    a.saida.mkdir(parents=True, exist_ok=True)
    gravados, pulados = 0, 0
    for dia, parte in df.groupby("data"):
        destino = a.saida / f"{dia}.parquet"
        if destino.exists() and not a.forcar:
            pulados += 1
            continue
        tmp = destino.with_suffix(".parquet.tmp")
        parte.reset_index(drop=True).to_parquet(tmp, index=False)
        os.replace(tmp, destino)          # troca atômica: nunca fica pela metade
        gravados += 1
        print(f"  {dia}: {len(parte):>6,} viagens")

    dias_pedidos = (a.fim - a.inicio).days + 1
    dias_com_dados = df["data"].nunique()
    print(f"\nGravados: {gravados}  pulados (já existiam): {pulados}")
    if dias_com_dados < dias_pedidos:
        faltam = sorted(set(
            str(d.date()) for d in pd.date_range(a.inicio, a.fim)
        ) - set(map(str, df["data"].unique())))
        print(f"Atenção: dias sem nenhuma viagem na tabela: {faltam}")


if __name__ == "__main__":
    main()
