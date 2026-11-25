"""
Publica o "modelo" usado pela API: as tabelas de estimativas calculadas com os
56 dias mais recentes de dados, mais o que a busca precisa do GTFS.

É o mesmo cálculo do walk-forward da avaliação, só que para "amanhã": a janela
termina no último dia com dados. Rodar de novo depois de atualizar os dados é
o passo "recalcular" da atualização diária (seção 7.9 do projeto).

Gera em data/processed/modelo/:
  tempos_{hora,periodo,dia}.parquet   mediana, p25, p75, p90 e n por contexto
  espera_{hora,periodo,dia}.parquet   E[W], intervalo médio, CV e n
  horas_operacao.parquet  (trajeto, tipo de dia, hora) em que a linha costuma
                      operar (partidas em >= 50% dos dias do mesmo tipo)
  grades.parquet      partidas do dia mais recente de cada (trajeto, tipo de
                      dia, dia da semana): a "grade" de G1
  linhas.parquet      nome, número, sentido e destino de cada trajeto
  padroes.parquet     sequência de paradas (só trajetos com estimativa)
  geometria.parquet   pontos do traçado (para desenhar no mapa)
  meta.json           data dos dados, janela, feriados e parâmetros

Uso (na raiz do repositório):
  python src/estimativas/publicar.py --gtfs data/raw/gtfs_2026_09
"""

import argparse
import json
import sys
from pathlib import Path

import pandas as pd

SRC = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(SRC), str(SRC / "estimativas")]
import config  # noqa: E402
from contexto import carregar_usaveis, janela_treino  # noqa: E402
from espera import horas_operacao, intervalos, tabelas_espera  # noqa: E402
from tempos import remover_outliers, tabelas_tempo  # noqa: E402


def grades(treino: pd.DataFrame) -> pd.DataFrame:
    """Partidas do dia mais recente de cada (trajeto, tipo de dia, dia da semana)."""
    t = treino[["shape_id", "tipo_dia", "data", "partida_s"]].copy()
    t["dia_semana"] = pd.to_datetime(t["data"]).dt.weekday
    ultimo = (t.groupby(["shape_id", "tipo_dia", "dia_semana"])["data"].max()
              .rename("data_ref").reset_index())
    g = t.merge(ultimo, on=["shape_id", "tipo_dia", "dia_semana"])
    g = g[g["data"] == g["data_ref"]].drop(columns="data")
    return g.sort_values(["shape_id", "tipo_dia", "dia_semana", "partida_s"]) \
            .reset_index(drop=True)


def linhas(treino: pd.DataFrame, pasta_gtfs: Path) -> pd.DataFrame:
    """Uma linha por trajeto, com o que o app mostra ao usuário."""
    moda = lambda s: s.mode().iat[0]  # noqa: E731
    h = treino.groupby("shape_id").agg(servico=("servico", moda),
                                        sentido=("sentido", moda),
                                        sistema=("sistema", moda))
    ids = {"route_id": str, "shape_id": str}
    trips = pd.read_csv(pasta_gtfs / "trips.txt", dtype=ids,
                        usecols=["route_id", "shape_id", "trip_headsign"])
    routes = pd.read_csv(pasta_gtfs / "routes.txt", dtype=ids,
                         usecols=["route_id", "route_short_name",
                                  "route_long_name"])
    g = (trips.merge(routes, on="route_id").groupby("shape_id")
         .agg(nome_linha=("route_long_name", "first"),
              destino=("trip_headsign", moda)))
    return h.join(g, how="left").reset_index()


def geometria(pasta_gtfs: Path, shapes: set[str]) -> pd.DataFrame:
    g = pd.read_csv(pasta_gtfs / "shapes.txt", dtype={"shape_id": str})
    g = g[g["shape_id"].isin(shapes)]
    return (g.rename(columns={"shape_pt_lat": "lat", "shape_pt_lon": "lon",
                              "shape_dist_traveled": "s_m"})
            .sort_values(["shape_id", "shape_pt_sequence"])
            [["shape_id", "lat", "lon", "s_m"]].reset_index(drop=True))


def feriados(pasta_gtfs: Path) -> list[str]:
    """Datas em que o GTFS manda operar com o serviço de domingo."""
    c = pd.read_csv(pasta_gtfs / "calendar_dates.txt", dtype=str)
    f = c[(c["service_id"] == "D_REG") & (c["exception_type"] == "1")]["date"]
    return sorted(pd.to_datetime(f).dt.strftime("%Y-%m-%d"))


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--viagens", type=Path,
                    default=Path("data/processed/viagens_limpas.parquet"))
    ap.add_argument("--padroes", type=Path,
                    default=Path("data/processed/padroes_parada.parquet"))
    ap.add_argument("--gtfs", type=Path, required=True)
    ap.add_argument("--saida", type=Path, default=Path("data/processed/modelo"))
    a = ap.parse_args()

    df = carregar_usaveis(a.viagens)
    ultimo = df["data"].max()
    amanha = (pd.Timestamp(ultimo) + pd.Timedelta(days=1)).strftime("%Y-%m-%d")
    bruto = janela_treino(df, amanha)
    treino, n_out = remover_outliers(bruto)
    print(f"Janela: {bruto['data'].min()} a {ultimo} "
          f"({bruto['data'].nunique()} dias, {len(bruto):,} viagens, "
          f"{n_out:,} outliers fora das medianas)")

    tt = tabelas_tempo(treino)
    te = tabelas_espera(intervalos(bruto))
    gr = grades(bruto)
    ho = horas_operacao(bruto)
    shapes = set(tt["dia"]["shape_id"])
    li = linhas(bruto, a.gtfs)
    li = li[li["shape_id"].isin(shapes)]
    pad = pd.read_parquet(a.padroes)
    pad = pad[pad["shape_id"].isin(shapes)]
    geo = geometria(a.gtfs, shapes)

    a.saida.mkdir(parents=True, exist_ok=True)
    for nivel in ["hora", "periodo", "dia"]:
        tt[nivel].to_parquet(a.saida / f"tempos_{nivel}.parquet", index=False)
        te[nivel].to_parquet(a.saida / f"espera_{nivel}.parquet", index=False)
    gr.to_parquet(a.saida / "grades.parquet", index=False)
    ho.to_parquet(a.saida / "horas_operacao.parquet", index=False)
    li.to_parquet(a.saida / "linhas.parquet", index=False)
    pad.to_parquet(a.saida / "padroes.parquet", index=False)
    geo.to_parquet(a.saida / "geometria.parquet", index=False)
    meta = {
        "dados_ate": ultimo,
        "janela_inicio": bruto["data"].min(),
        "janela_dias": config.JANELA_DIAS,
        "viagens_na_janela": int(len(bruto)),
        "trajetos": len(shapes),
        "paradas": int(pad["stop_id"].nunique()),
        "feriados": feriados(a.gtfs),
        "n_min": config.N_MIN,
        "limiar_frequencia_min": config.LIMIAR_FREQUENCIA_MIN,
    }
    (a.saida / "meta.json").write_text(json.dumps(meta, indent=2,
                                                  ensure_ascii=False),
                                       encoding="utf-8")
    print(f"Modelo publicado em {a.saida}: {len(shapes)} trajetos, "
          f"{meta['paradas']:,} paradas, {len(gr):,} partidas nas grades.")


if __name__ == "__main__":
    main()
