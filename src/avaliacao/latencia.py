"""Teste de desempenho da busca (protocolo da monografia, seção de avaliação
do sistema).

Mede o tempo de resposta do motor de busca, o mesmo que a API usa, em
cenários fixos de origem e destino no Rio, em dois horários (dia útil às
08:00 e sábado às 13:00). Cada cenário é repetido várias vezes; a primeira
execução de cada um é descartada (aquecimento).

Saída: tempo de carga do modelo, mediana, percentil 95 e máximo por busca
(em milissegundos) e o número de opções diretas e com troca em cada cenário.

Uso (com o modelo publicado em data/processed/modelo):
    python src/avaliacao/latencia.py
    python src/avaliacao/latencia.py --repeticoes 30 --csv data/processed/latencia.csv
"""
import argparse
import sys
import time
from datetime import datetime
from pathlib import Path

import numpy as np
import pandas as pd

SRC = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(SRC), str(SRC / "busca")]
from motor import Motor  # noqa: E402

# (nome, origem lat/lon, destino lat/lon)
CENARIOS = [
    ("Central -> Copacabana", (-22.9035, -43.1910), (-22.9770, -43.1890)),
    ("Lins -> Av. Pasteur (Urca)", (-22.9083, -43.2830), (-22.9530, -43.1730)),
    ("Lins -> Aeroporto do Galeão", (-22.9083, -43.2830), (-22.8090, -43.2436)),
    ("Tijuca -> Centro", (-22.9244, -43.2330), (-22.9068, -43.1729)),
    ("Madureira -> Botafogo", (-22.8730, -43.3380), (-22.9510, -43.1830)),
    ("Méier -> Barra da Tijuca", (-22.9020, -43.2800), (-22.9998, -43.3577)),
    ("Campo Grande -> Centro", (-22.9020, -43.5600), (-22.9068, -43.1729)),
    ("Vista Chinesa -> Gávea", (-22.9727, -43.2496), (-22.9790, -43.2290)),
]
HORARIOS = [("dia útil 08:00", datetime(2026, 11, 18, 8, 0)),
            ("sábado 13:00", datetime(2026, 11, 21, 13, 0))]


def medir(motor: Motor, cenarios=CENARIOS, horarios=HORARIOS,
          repeticoes: int = 20) -> pd.DataFrame:
    """Uma linha por (cenário, horário, repetição), sem o aquecimento."""
    linhas = []
    for nome, o, d in cenarios:
        for rotulo, quando in horarios:
            motor.rotas(*o, *d, quando)                    # aquecimento
            for i in range(repeticoes):
                t = time.perf_counter()
                r = motor.rotas(*o, *d, quando)
                ms = (time.perf_counter() - t) * 1000
                linhas.append({"cenario": nome, "horario": rotulo, "rep": i,
                               "ms": ms, "diretas": len(r["opcoes"]),
                               "trocas": len(r.get("opcoes_baldeacao", []))})
    return pd.DataFrame(linhas)


def resumo(df: pd.DataFrame) -> pd.DataFrame:
    g = df.groupby(["cenario", "horario"], sort=False)
    return g.agg(mediana_ms=("ms", "median"),
                 p95_ms=("ms", lambda x: float(np.percentile(x, 95))),
                 max_ms=("ms", "max"),
                 diretas=("diretas", "first"),
                 trocas=("trocas", "first")).round(1).reset_index()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--modelo", default=str(SRC.parent / "data/processed/modelo"))
    ap.add_argument("--repeticoes", type=int, default=20)
    ap.add_argument("--csv", default=None)
    a = ap.parse_args()

    t = time.perf_counter()
    motor = Motor.de_pasta(Path(a.modelo))
    carga = time.perf_counter() - t
    df = medir(motor, repeticoes=a.repeticoes)
    pd.set_option("display.width", 140)
    print(f"Carga do modelo: {carga:.2f} s")
    print(resumo(df).to_string(index=False))
    print(f"\nGeral ({len(df)} buscas): mediana {df.ms.median():.0f} ms, "
          f"p95 {np.percentile(df.ms, 95):.0f} ms, máximo {df.ms.max():.0f} ms")
    if a.csv:
        df.to_csv(a.csv, index=False)
        print(f"Medições gravadas em {a.csv}")


if __name__ == "__main__":
    main()
