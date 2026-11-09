"""
Limpeza das viagens extraídas: gera data/processed/viagens_limpas.parquet.

Nenhuma viagem é apagada. Cada uma recebe a coluna `motivo_exclusao`:
vazia = viagem usável; preenchida = primeiro motivo (na ordem abaixo) que a
tira do estudo. Assim o funil de exclusões fica auditável e vai para o texto.

Motivos, nesta ordem:
  1. registro_invalido     datas nulas, duração <= 0 ou id_viagem repetido
  2. dia_excluido          dias de config.DIAS_EXCLUIDOS (eleições, 19/10) e
                           pares (dia, sistema) de config.DIAS_SISTEMA_EXCLUIDOS
  3. trajeto_incompativel  shape fora do GTFS, ligado a outra rota no GTFS, ou
                           distancia_planejada da VIAGEM diferente do
                           comprimento do GTFS além da tolerância
  4. sobreposicao_veiculo  o veículo começa uma viagem antes de terminar a
                           anterior; as duas viagens do par saem, pois não há
                           como saber qual horário está errado

O que a limpeza NÃO faz, de propósito:
  - Remoção de outliers (Tukey). Ela depende da janela de treino de cada dia
    de teste; feita aqui, usaria dados do período de teste (vazamento). Fica
    para a etapa de estimativas.

A compatibilidade aqui é por viagem, não por shape: um mesmo shape_id pode ter
distância compatível num período e não em outro (caso do 72jl, que mudou ao
passar do SPPO para o RIO).

Uso (na raiz do repositório):
  python src/limpeza/limpar_viagens.py --gtfs data/raw/gtfs_2026_09
"""

import argparse
import sys
from pathlib import Path

import numpy as np
import pandas as pd

try:
    # Registra o tipo "dbdate" que a biblioteca do BigQuery grava no Parquet
    # (em algumas versões); sem isso o pandas não consegue ler os arquivos.
    import db_dtypes  # noqa: F401
except ImportError:
    pass

SRC = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SRC))
import config  # noqa: E402
from gtfs.compatibilidade import carregar_gtfs, resumo_por_shape  # noqa: E402

COLUNAS = [
    "data", "id_viagem", "datetime_partida", "datetime_chegada", "consorcio",
    "sistema", "tipo_dia", "servico", "route_id", "trip_id", "shape_id",
    "sentido", "id_veiculo", "distancia_planejada",
]
CATEGORICAS = ["consorcio", "sistema", "tipo_dia", "servico", "route_id",
               "shape_id", "sentido", "id_veiculo"]
MOTIVOS = ["registro_invalido", "dia_excluido", "trajeto_incompativel",
           "sobreposicao_veiculo"]


# ------------------------------------------------------------------ leitura
def carregar_viagens(pasta: Path, inicio: str, fim: str) -> pd.DataFrame:
    arquivos = [pasta / f"{d}.parquet"
                for d in pd.date_range(inicio, fim).strftime("%Y-%m-%d")]
    partes = [pd.read_parquet(a, columns=COLUNAS) for a in arquivos if a.exists()]
    return pd.concat(partes, ignore_index=True)


# ------------------------------------------------------------------ etapas
def padronizar(df: pd.DataFrame) -> pd.DataFrame:
    df = df.copy()
    df["data"] = pd.to_datetime(df["data"]).dt.strftime("%Y-%m-%d")
    df["datetime_partida"] = pd.to_datetime(df["datetime_partida"])
    df["datetime_chegada"] = pd.to_datetime(df["datetime_chegada"])
    df["duracao_min"] = (df["datetime_chegada"]
                         - df["datetime_partida"]).dt.total_seconds() / 60
    df["trip_id"] = df["trip_id"].replace("", pd.NA)
    df["hora_partida"] = df["datetime_partida"].dt.hour
    inicios = [h for h, _ in config.PERIODOS]
    nomes = [n for _, n in config.PERIODOS]
    df["periodo"] = pd.cut(df["hora_partida"], bins=inicios + [24],
                           labels=nomes, right=False)
    for c in CATEGORICAS:
        df[c] = df[c].astype("category")
    return df


def marcar_invalidos(df: pd.DataFrame) -> pd.Series:
    return (df["datetime_partida"].isna() | df["datetime_chegada"].isna()
            | ~(df["duracao_min"] > 0)
            | df["id_viagem"].duplicated(keep=False))


def marcar_dias(df: pd.DataFrame, dias: dict,
                dias_sistema: dict | None = None) -> pd.Series:
    flag = df["data"].isin(list(dias))
    for (data, sistema) in (dias_sistema or {}):
        flag |= (df["data"] == data) & (df["sistema"].astype(str) == sistema)
    return flag


def marcar_incompativeis(df: pd.DataFrame, shapes_gtfs: pd.DataFrame,
                         tol: float) -> pd.Series:
    g = shapes_gtfs.set_index("shape_id")
    sid = df["shape_id"].astype(str)
    comp_km = sid.map(g["comp_ultima_parada_m"]) / 1000
    rotas = sid.map(g["rotas_gtfs"])
    no_gtfs = rotas.notna()
    rota_ok = pd.Series(
        [isinstance(r, str) and rid in r.split(",")
         for rid, r in zip(df["route_id"].astype(str), rotas)],
        index=df.index)
    dif = (comp_km - df["distancia_planejada"]) / df["distancia_planejada"]
    return ~(no_gtfs & rota_ok & (dif.abs() <= tol))


def marcar_sobreposicoes(df: pd.DataFrame) -> pd.Series:
    """Marca as duas viagens de cada par sobreposto do mesmo veículo."""
    o = df[["id_veiculo", "datetime_partida", "datetime_chegada"]].sort_values(
        ["id_veiculo", "datetime_partida"])
    mesmo = o["id_veiculo"].astype(str).eq(o["id_veiculo"].astype(str).shift())
    sobrepoe = mesmo & (o["datetime_partida"] < o["datetime_chegada"].shift())
    # a viagem anterior do par também fica marcada
    anterior = sobrepoe.shift(-1, fill_value=False)
    return (sobrepoe | anterior).reindex(df.index)


def limpar(df: pd.DataFrame, shapes_gtfs: pd.DataFrame,
           dias: dict = config.DIAS_EXCLUIDOS,
           dias_sistema: dict = config.DIAS_SISTEMA_EXCLUIDOS,
           tol: float = config.TOL_COMPRIMENTO) -> pd.DataFrame:
    df = padronizar(df)
    flags = {
        "registro_invalido": marcar_invalidos(df),
        "dia_excluido": marcar_dias(df, dias, dias_sistema),
        "trajeto_incompativel": marcar_incompativeis(df, shapes_gtfs, tol),
        "sobreposicao_veiculo": marcar_sobreposicoes(df),
    }
    for m in MOTIVOS:
        df[f"flag_{m}"] = flags[m].astype(bool)
    df["motivo_exclusao"] = np.select(
        [df[f"flag_{m}"] for m in MOTIVOS], MOTIVOS, default="")
    return df


# ------------------------------------------------------------------ relatórios
def funil(df: pd.DataFrame) -> pd.DataFrame:
    """Viagens restantes após cada motivo, na ordem de aplicação."""
    linhas = [("extraídas", len(df), 0)]
    restante = len(df)
    for m in MOTIVOS:
        n = int((df["motivo_exclusao"] == m).sum())
        restante -= n
        linhas.append((m, restante, n))
    t = pd.DataFrame(linhas, columns=["etapa", "restantes", "removidas"])
    t["%_restantes"] = (100 * t["restantes"] / len(df)).round(2)
    return t


def por_dia_sistema(df: pd.DataFrame) -> pd.DataFrame:
    t = pd.crosstab([df["data"], df["sistema"].astype(str)],
                    df["motivo_exclusao"].replace("", "usavel"))
    return t.reset_index()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--viagens", type=Path, default=Path("data/raw/viagens"))
    ap.add_argument("--gtfs", type=Path, required=True)
    ap.add_argument("--saida", type=Path, default=Path("data/processed"))
    ap.add_argument("--inicio", default=config.INICIO)
    ap.add_argument("--fim", default=config.FIM)
    a = ap.parse_args()

    print("Lendo viagens...")
    bruto = carregar_viagens(a.viagens, a.inicio, a.fim)
    print(f"{len(bruto):,} viagens em {bruto['data'].nunique()} dias.")
    print("Lendo GTFS...")
    shapes = resumo_por_shape(carregar_gtfs(a.gtfs))

    df = limpar(bruto, shapes)

    a.saida.mkdir(parents=True, exist_ok=True)
    df.to_parquet(a.saida / "viagens_limpas.parquet", index=False)
    f = funil(df)
    f.to_csv(a.saida / "limpeza_funil.csv", index=False)
    pds = por_dia_sistema(df)
    pds.to_csv(a.saida / "limpeza_por_dia_sistema.csv", index=False)

    print("\n=== Funil de limpeza")
    print(f.to_string(index=False))
    print("\n=== Sobreposições por sistema")
    print(df.groupby(df["sistema"].astype(str))["flag_sobreposicao_veiculo"]
          .agg(["sum", "mean"]).rename(columns={"sum": "viagens",
                                                "mean": "proporcao"}))
    print("\n=== Dias com mais sobreposições")
    top = (df[df["flag_sobreposicao_veiculo"]]
           .groupby(["data", df["sistema"].astype(str)]).size()
           .sort_values(ascending=False).head(8))
    print(top.to_string())
    usaveis = df[df["motivo_exclusao"] == ""]
    print(f"\nUsáveis: {len(usaveis):,} viagens, "
          f"{usaveis['shape_id'].nunique()} shapes, "
          f"{usaveis['servico'].nunique()} serviços.")


if __name__ == "__main__":
    main()
