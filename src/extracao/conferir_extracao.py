"""
Confere os Parquet extraídos contra a contagem diária do BigQuery (Q0.csv).

Para cada dia do intervalo, compara o número de linhas do arquivo com o
número de viagens da Q0 e verifica colunas, nulos e duplicatas. Termina com
código de saída 1 se houver qualquer divergência (útil na atualização diária).

Uso (na raiz do repositório):
  python src/extracao/conferir_extracao.py --q0 data/raw/bq/Q0.csv ^
      --inicio 2026-08-15 --fim 2026-10-23
"""

import argparse
import sys
from pathlib import Path

import pandas as pd

try:
    # Registra o tipo "dbdate" que a biblioteca do BigQuery grava no Parquet
    # (em algumas versões); sem isso o pandas não consegue ler os arquivos.
    import db_dtypes  # noqa: F401
except ImportError:
    pass

COLUNAS_ESPERADAS = {
    "data", "id_viagem", "datetime_partida", "datetime_chegada", "modo",
    "consorcio", "sistema", "tipo_dia", "servico", "route_id", "trip_id",
    "shape_id", "sentido", "id_veiculo", "distancia_planejada", "tempo_viagem",
}


def conferir(pasta: Path, q0: pd.DataFrame, inicio: str, fim: str) -> pd.DataFrame:
    esperado = q0.set_index("data")["viagens"]
    linhas = []
    for dia in pd.date_range(inicio, fim).strftime("%Y-%m-%d"):
        arq = pasta / f"{dia}.parquet"
        r = {"data": dia, "esperado": int(esperado.get(dia, 0)),
             "arquivo": arq.exists(), "obtido": 0, "problema": ""}
        if arq.exists():
            df = pd.read_parquet(arq)
            r["obtido"] = len(df)
            faltando = COLUNAS_ESPERADAS - set(df.columns)
            if faltando:
                r["problema"] += f"colunas ausentes {sorted(faltando)}; "
            if df["id_viagem"].duplicated().any():
                r["problema"] += "id_viagem duplicado; "
            if df[["datetime_partida", "datetime_chegada"]].isna().any().any():
                r["problema"] += "datas nulas; "
            if (df["data"].astype(str) != dia).any():
                r["problema"] += "linhas de outro dia; "
        if r["obtido"] != r["esperado"]:
            r["problema"] += "contagem diferente da Q0; "
        linhas.append(r)
    return pd.DataFrame(linhas)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--pasta", type=Path, default=Path("data/raw/viagens"))
    ap.add_argument("--q0", type=Path, required=True)
    ap.add_argument("--inicio", required=True)
    ap.add_argument("--fim", required=True)
    a = ap.parse_args()

    q0 = pd.read_csv(a.q0, dtype={"data": str})
    res = conferir(a.pasta, q0, a.inicio, a.fim)

    print(f"Dias no intervalo:      {len(res)}")
    print(f"Arquivos encontrados:   {res['arquivo'].sum()}")
    print(f"Viagens esperadas (Q0): {res['esperado'].sum():,}")
    print(f"Viagens nos arquivos:   {res['obtido'].sum():,}")
    prob = res[res["problema"] != ""]
    if prob.empty:
        print("OK: nenhuma divergência.")
        return
    print("\nDivergências:")
    print(prob.to_string(index=False))
    sys.exit(1)


if __name__ == "__main__":
    main()
