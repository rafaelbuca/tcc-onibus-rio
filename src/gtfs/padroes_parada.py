"""
Etapa 3: padrões de parada por trajeto (shape_id) e programação do GTFS.

Gera em data/processed/:

  padroes_parada.parquet   uma linha por (shape_id, ordem)
      shape_id, ordem (0..n-1), stop_id, stop_name, lat, lon,
      s_m (shape_dist_traveled, metros), frac_dist (s_m / comprimento),
      comprimento_total_m
      -> base do Modelo D (tempo até uma parada intermediária) e da busca:
         embarque antes do desembarque <=> ordem_embarque < ordem_desembarque

  programacao_gtfs.parquet uma linha por janela de frequencies.txt
      shape_id, route_id, service_id (U_REG/S_REG/D_REG), inicio_s, fim_s,
      headway_s, tempo_programado_s (última parada - primeira)
      -> linha de base B2 (tempo programado) e G0 (headway/2), escolhendo a
         janela que contém o horário de partida

  padroes_resumo.csv       uma linha por shape, com as verificações

Por que "ordem" e não stop_sequence nem stop_id: em 879 viagens-modelo a
primeira e a última parada são a mesma (linhas circulares) e em 60 uma parada
se repete no meio do trajeto. stop_id sozinho não identifica a posição; a
ordem 0..n-1 identifica.

Verificações (a etapa falha se alguma não passar):
  - todas as viagens-modelo de um shape têm a mesma sequência de paradas
  - shape_dist_traveled nunca diminui ao longo da viagem e começa em ~0
  - horários programados nunca diminuem

Uso (na raiz do repositório):
  python src/gtfs/padroes_parada.py --gtfs data/raw/gtfs_2026_09
"""

import argparse
from pathlib import Path

import numpy as np
import pandas as pd


def hhmmss_para_s(serie: pd.Series) -> pd.Series:
    """'25:10:00' -> 90600. O GTFS permite horas >= 24 (depois da meia-noite)."""
    p = serie.str.split(":", expand=True).astype(int)
    return p[0] * 3600 + p[1] * 60 + p[2]


def carregar(pasta: Path) -> dict[str, pd.DataFrame]:
    txt = {"trip_id": str, "stop_id": str, "shape_id": str, "route_id": str,
           "service_id": str}
    return {
        "trips": pd.read_csv(pasta / "trips.txt", dtype=txt,
                             usecols=["trip_id", "route_id", "service_id",
                                      "shape_id"]),
        "stop_times": pd.read_csv(pasta / "stop_times.txt", dtype=txt,
                                  usecols=["trip_id", "stop_sequence", "stop_id",
                                           "arrival_time",
                                           "shape_dist_traveled"]),
        "stops": pd.read_csv(pasta / "stops.txt", dtype=txt,
                             usecols=["stop_id", "stop_name", "stop_lat",
                                      "stop_lon"]),
        "frequencies": pd.read_csv(pasta / "frequencies.txt", dtype=txt,
                                   usecols=["trip_id", "start_time", "end_time",
                                            "headway_secs"]),
    }


def preparar_stop_times(g: dict) -> pd.DataFrame:
    st = g["stop_times"].merge(g["trips"][["trip_id", "shape_id"]], on="trip_id")
    st = st.sort_values(["trip_id", "stop_sequence"]).reset_index(drop=True)
    st["ordem"] = st.groupby("trip_id").cumcount()
    st["chegada_s"] = hhmmss_para_s(st["arrival_time"])
    return st


def verificar(st: pd.DataFrame) -> pd.DataFrame:
    """Uma linha por shape com o resultado de cada verificação."""
    por_trip = st.groupby("trip_id")
    st = st.assign(
        ds=por_trip["shape_dist_traveled"].diff(),
        dt=por_trip["chegada_s"].diff(),
    )
    seq = por_trip["stop_id"].agg(tuple).rename("seq")
    trip_shape = st.drop_duplicates("trip_id").set_index("trip_id")["shape_id"]
    t = pd.concat([seq, trip_shape], axis=1)

    r = pd.DataFrame({
        "n_trips_modelo": t.groupby("shape_id").size(),
        "n_sequencias": t.groupby("shape_id")["seq"].nunique(),
        "s_decresce": st.groupby("shape_id")["ds"].apply(lambda x: (x < 0).any()),
        "tempo_decresce": st.groupby("shape_id")["dt"].apply(lambda x: (x < 0).any()),
        "s_inicial_m": st[st["ordem"] == 0].groupby("shape_id")[
            "shape_dist_traveled"].max(),
    })
    r["ok"] = ((r["n_sequencias"] == 1) & ~r["s_decresce"] & ~r["tempo_decresce"]
               & (r["s_inicial_m"] < 1.0))
    return r


def construir_padroes(st: pd.DataFrame, stops: pd.DataFrame) -> pd.DataFrame:
    # Todas as viagens-modelo do shape têm a mesma sequência (verificado), então
    # qualquer uma serve de representante; usamos a de menor trip_id, para
    # o resultado ser reprodutível.
    rep = st.groupby("shape_id")["trip_id"].min()
    p = st[st["trip_id"].isin(rep)][["shape_id", "ordem", "stop_id",
                                     "shape_dist_traveled"]]
    p = p.rename(columns={"shape_dist_traveled": "s_m"})
    p["comprimento_total_m"] = p.groupby("shape_id")["s_m"].transform("max")
    p["frac_dist"] = p["s_m"] / p["comprimento_total_m"]
    p = p.merge(stops.rename(columns={"stop_lat": "lat", "stop_lon": "lon"}),
                on="stop_id", how="left")
    return p.sort_values(["shape_id", "ordem"]).reset_index(drop=True)


def construir_programacao(st: pd.DataFrame, g: dict) -> pd.DataFrame:
    tempo = st.groupby("trip_id")["chegada_s"].agg(lambda x: x.iloc[-1] - x.iloc[0])
    f = g["frequencies"].merge(g["trips"], on="trip_id")
    f["tempo_programado_s"] = f["trip_id"].map(tempo)
    f["inicio_s"] = hhmmss_para_s(f["start_time"])
    f["fim_s"] = hhmmss_para_s(f["end_time"])
    cols = ["shape_id", "route_id", "service_id", "inicio_s", "fim_s",
            "headway_secs", "tempo_programado_s"]
    return (f[cols].rename(columns={"headway_secs": "headway_s"})
            .sort_values(["shape_id", "service_id", "inicio_s"])
            .reset_index(drop=True))


def perfil_tempo_vs_distancia(st: pd.DataFrame) -> pd.Series:
    """Diferença entre a fração de TEMPO programado e a fração de DISTÂNCIA em
    cada parada. Se for ~0, o perfil do GTFS é velocidade constante e o
    Modelo P (perfil programado) coincide com o Modelo D (distância)."""
    por_trip = st.groupby("trip_id")
    tempo = st["chegada_s"] - por_trip["chegada_s"].transform("first")
    frac_t = tempo / por_trip["chegada_s"].transform(lambda x: x.iloc[-1] - x.iloc[0])
    frac_d = st["shape_dist_traveled"] / por_trip["shape_dist_traveled"].transform("last")
    return (frac_t - frac_d).abs()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--gtfs", type=Path, required=True)
    ap.add_argument("--saida", type=Path, default=Path("data/processed"))
    a = ap.parse_args()

    g = carregar(a.gtfs)
    st = preparar_stop_times(g)

    v = verificar(st)
    padroes = construir_padroes(st, g["stops"])
    prog = construir_programacao(st, g)
    dif = perfil_tempo_vs_distancia(st)

    resumo = v.join(padroes.groupby("shape_id").agg(
        n_paradas=("ordem", "size"),
        comprimento_m=("comprimento_total_m", "first"),
        primeira=("stop_id", "first"), ultima=("stop_id", "last"),
        repeticoes=("stop_id", lambda x: int(x.duplicated().sum())),
    ))
    resumo["circular"] = resumo["primeira"] == resumo["ultima"]

    a.saida.mkdir(parents=True, exist_ok=True)
    padroes.to_parquet(a.saida / "padroes_parada.parquet", index=False)
    prog.to_parquet(a.saida / "programacao_gtfs.parquet", index=False)
    resumo.to_csv(a.saida / "padroes_resumo.csv")

    print(f"Shapes: {len(resumo)}  paradas nos padrões: {len(padroes):,}  "
          f"janelas de programação: {len(prog):,}")
    print(f"Paradas por shape: mediana {resumo['n_paradas'].median():.0f}, "
          f"mín {resumo['n_paradas'].min()}, máx {resumo['n_paradas'].max()}")
    print(f"Circulares (1ª parada = última): {resumo['circular'].sum()}  "
          f"com parada repetida: {(resumo['repeticoes'] > 0).sum()}")
    print(f"|fração de tempo - fração de distância|: mediana "
          f"{dif.median():.5f}, máx {dif.max():.5f}")
    razao = prog.groupby("shape_id")["tempo_programado_s"].agg(
        lambda x: x.max() / x.min())
    print(f"Tempo programado máx/mín entre janelas do mesmo shape: mediana "
          f"{razao.median():.2f}, máx {razao.max():.2f}")
    falhas = resumo[~resumo["ok"]]
    if len(falhas):
        print(f"\nFALHA: {len(falhas)} shapes não passaram nas verificações:")
        print(falhas.head(20).to_string())
        raise SystemExit(1)
    print("\nOK: todas as verificações passaram.")


if __name__ == "__main__":
    main()
