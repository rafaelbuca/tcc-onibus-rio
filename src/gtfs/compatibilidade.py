"""
Verificação de compatibilidade entre o GTFS e o histórico viagem_onibus.

Pergunta respondida: para cada trajeto (shape_id) observado no histórico,
o GTFS escolhido descreve o MESMO trajeto?

Um trajeto do histórico é classificado em:
  compativel            shape_id existe no GTFS, pertence à mesma rota e o
                        comprimento do GTFS bate com a distancia_planejada
  comprimento_divergente shape_id existe, mas o comprimento difere além da
                        tolerância (provável mudança de traçado com o mesmo id)
  rota_divergente       shape_id existe, mas no GTFS está ligado a outra rota
  ausente               shape_id não existe no GTFS

Entradas
  --gtfs   pasta com os .txt do GTFS descompactado
  --q3     CSV da consulta Q3 (inventário de shapes do histórico)
  --q9     CSV da consulta Q9 (serviço x sistema), opcional
  --tol    tolerância relativa de comprimento (padrão 0.02 = 2%)
  --saida  pasta onde gravar os resultados

Saídas
  compatibilidade_shapes.csv   uma linha por (servico, sentido, shape_id)
  compatibilidade_resumo.txt   tabelas-resumo impressas também na tela

Execução (na raiz do repositório):
  python src/gtfs/compatibilidade.py --gtfs data/raw/gtfs_2026_09 ^
      --q3 data/raw/bq/Q3.csv --q9 data/raw/bq/Q9.csv --saida data/processed
"""

import argparse
from pathlib import Path

import numpy as np
import pandas as pd


# ---------------------------------------------------------------- leitura GTFS
def carregar_gtfs(pasta: Path) -> dict[str, pd.DataFrame]:
    """Lê só as colunas necessárias, sempre como texto nos identificadores."""
    ids = {"route_id": str, "trip_id": str, "shape_id": str, "service_id": str}
    routes = pd.read_csv(pasta / "routes.txt", dtype=ids,
                         usecols=["route_id", "route_short_name", "route_type"])
    trips = pd.read_csv(pasta / "trips.txt", dtype=ids,
                        usecols=["trip_id", "route_id", "service_id",
                                 "direction_id", "shape_id"])
    shapes = pd.read_csv(pasta / "shapes.txt", dtype=ids,
                         usecols=["shape_id", "shape_pt_sequence",
                                  "shape_dist_traveled"])
    stop_times = pd.read_csv(pasta / "stop_times.txt", dtype=ids,
                             usecols=["trip_id", "stop_sequence",
                                      "shape_dist_traveled"])
    return {"routes": routes, "trips": trips, "shapes": shapes,
            "stop_times": stop_times}


def resumo_por_shape(g: dict[str, pd.DataFrame]) -> pd.DataFrame:
    """Uma linha por shape_id do GTFS com rota(s), tipo e comprimentos."""
    # Comprimento pela geometria: maior distância acumulada do shape (metros)
    comp_shape = (g["shapes"].groupby("shape_id")["shape_dist_traveled"]
                  .max().rename("comp_shape_m"))

    # Comprimento pela última parada: maior shape_dist_traveled em stop_times
    st = g["stop_times"].merge(g["trips"][["trip_id", "shape_id"]], on="trip_id")
    comp_paradas = (st.groupby("shape_id")["shape_dist_traveled"]
                    .max().rename("comp_ultima_parada_m"))
    n_paradas = (st.groupby(["shape_id", "trip_id"]).size()
                 .groupby("shape_id").median().rename("n_paradas"))

    t = g["trips"].merge(g["routes"], on="route_id", how="left")
    rotas = t.groupby("shape_id").agg(
        rotas_gtfs=("route_id", lambda s: ",".join(sorted(s.unique()))),
        route_type=("route_type", "first"),
        n_trips_modelo=("trip_id", "nunique"),
    )
    return rotas.join([comp_shape, comp_paradas, n_paradas]).reset_index()


# ---------------------------------------------------------------- classificação
def classificar(q3: pd.DataFrame, gs: pd.DataFrame, tol: float) -> pd.DataFrame:
    df = q3.merge(gs, on="shape_id", how="left")

    df["no_gtfs"] = df["rotas_gtfs"].notna()
    df["rota_ok"] = df.apply(
        lambda r: r["no_gtfs"] and r["route_id"] in r["rotas_gtfs"].split(","),
        axis=1)

    # distancia_planejada vem em km; usamos a média de min/max da janela
    df["dist_hist_km"] = (df["dist_min"] + df["dist_max"]) / 2
    df["comp_gtfs_km"] = df["comp_ultima_parada_m"] / 1000
    df["dif_rel"] = (df["comp_gtfs_km"] - df["dist_hist_km"]) / df["dist_hist_km"]
    # variação da própria distancia_planejada ao longo da janela
    df["var_hist_rel"] = (df["dist_max"] - df["dist_min"]) / df["dist_min"]

    cond = [
        ~df["no_gtfs"],
        ~df["rota_ok"],
        df["dif_rel"].abs() > tol,
    ]
    escolhas = ["ausente", "rota_divergente", "comprimento_divergente"]
    df["status"] = np.select(cond, escolhas, default="compativel")
    return df


def tabela(df: pd.DataFrame, por: list[str]) -> pd.DataFrame:
    t = df.groupby(por, dropna=False).agg(
        shapes=("shape_id", "nunique"), viagens=("viagens", "sum"))
    t["%_viagens"] = (100 * t["viagens"] / df["viagens"].sum()).round(1)
    return t


# ---------------------------------------------------------------- principal
def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--gtfs", required=True, type=Path)
    ap.add_argument("--q3", required=True, type=Path)
    ap.add_argument("--q9", type=Path)
    ap.add_argument("--tol", type=float, default=0.02)
    ap.add_argument("--saida", type=Path, default=Path("data/processed"))
    a = ap.parse_args()

    g = carregar_gtfs(a.gtfs)
    gs = resumo_por_shape(g)
    q3 = pd.read_csv(a.q3, dtype={"servico": str, "shape_id": str,
                                  "route_id": str},
                     parse_dates=["primeira_data", "ultima_data"])

    df = classificar(q3, gs, a.tol)

    # Sistema (SPPO/RIO): serviços que migraram aparecem nos dois; marcamos
    # como RIO quem tem registro RIO na Q9.
    if a.q9 and a.q9.exists():
        q9 = pd.read_csv(a.q9, dtype={"servico": str})
        rio = set(q9.loc[q9["sistema"] == "RIO", "servico"])
        df["sistema"] = np.where(df["servico"].isin(rio), "RIO", "SPPO")

    a.saida.mkdir(parents=True, exist_ok=True)
    df.to_csv(a.saida / "compatibilidade_shapes.csv", index=False)

    linhas = []
    def p(titulo, obj):
        texto = f"\n=== {titulo}\n{obj}"
        print(texto)
        linhas.append(texto)

    p("GTFS", f"rotas={g['routes'].shape[0]}  trips={g['trips'].shape[0]}  "
              f"shapes={gs.shape[0]}  tipos de rota="
              f"{g['routes'].route_type.value_counts().to_dict()}")
    p("Histórico (Q3)", f"linhas={len(q3)}  shapes={q3.shape_id.nunique()}  "
                        f"viagens={q3.viagens.sum():,}")
    p(f"Status (tolerância de comprimento = {a.tol:.0%})", tabela(df, ["status"]))
    if "sistema" in df:
        p("Status por sistema", tabela(df, ["sistema", "status"]))
    ok = df[df.status != "ausente"]
    p("Diferença relativa de comprimento (shapes presentes no GTFS)",
      ok["dif_rel"].describe(percentiles=[.05, .25, .5, .75, .95]).round(4))
    # Shapes que nasceram depois do início da janela tendem a ser rede nova
    df["inicio"] = np.where(df["primeira_data"] > df["primeira_data"].min()
                            + pd.Timedelta(days=3), "surgiu na janela",
                            "desde o início")
    p("Status x início do shape na janela", tabela(df, ["inicio", "status"]))

    (a.saida / "compatibilidade_resumo.txt").write_text(
        "\n".join(linhas), encoding="utf-8")


if __name__ == "__main__":
    main()
