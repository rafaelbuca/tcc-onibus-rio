"""
Tempo típico de viagem (seção 7.5 do projeto) e linhas de base do
Experimento 1.

Fluxo para prever um dia D:
  1. treino = viagens usáveis dos 56 dias anteriores a D
  2. remover_outliers(treino): Tukey k=3 por (trajeto, tipo de dia, período).
     Feito AQUI, e não na limpeza, porque depende da janela de cada D: assim
     nenhuma informação do dia previsto entra no treino.
  3. tabelas_tempo(treino): mediana, p25, p75 e n por contexto, em três
     níveis: hora, período e dia inteiro.
  4. prever_proposto(casos, tabelas): usa o nível mais fino com n >= N_MIN.

Linhas de base (mesmo treino limpo, mesmo trajeto):
  B0  mediana do trajeto em toda a janela (sem hora nem tipo de dia)
  B1  mediana do trajeto por período do dia (sem tipo de dia)
  B2  tempo programado no GTFS para a janela de horário da partida
"""

import pandas as pd

from contexto import buscar_janela_gtfs, recuo_hierarquico

import config

# p90: "dia ruim", usado no "chegar com folga" do app
QUANTIS = [0.25, 0.5, 0.75, 0.9]


def remover_outliers(treino: pd.DataFrame, k: float = config.K_TUKEY,
                     n_min_grupo: int = 4) -> tuple[pd.DataFrame, int]:
    """Remove durações fora de [p25 - k*IQR, p75 + k*IQR] por contexto.
    Grupos com menos de n_min_grupo viagens ficam intactos (quartis instáveis)."""
    chaves = ["shape_id", "tipo_dia", "periodo"]
    g = treino.groupby(chaves)["duracao_min"]
    q = g.quantile([0.25, 0.75]).unstack()
    q.columns = ["q1", "q3"]
    q["n"] = g.size()
    m = treino[chaves].merge(q.reset_index(), on=chaves, how="left")
    q1, q3, n = (m[c].to_numpy() for c in ["q1", "q3", "n"])
    d = treino["duracao_min"].to_numpy()
    iqr = q3 - q1
    manter = ((d >= q1 - k * iqr) & (d <= q3 + k * iqr)) | (n < n_min_grupo)
    manter = pd.Series(manter, index=treino.index)
    return treino[manter], int((~manter).sum())


def _resumo(treino: pd.DataFrame, chaves: list[str]) -> pd.DataFrame:
    g = treino.groupby(chaves)["duracao_min"]
    q = g.quantile(QUANTIS).unstack()
    q.columns = ["p25", "mediana", "p75", "p90"]
    q["n"] = g.size()
    return q.reset_index()


def tabelas_tempo(treino: pd.DataFrame) -> dict[str, pd.DataFrame]:
    t = treino.rename(columns={"hora_partida": "hora"})
    return {
        "hora": _resumo(t, ["shape_id", "tipo_dia", "hora"]),
        "periodo": _resumo(t, ["shape_id", "tipo_dia", "periodo"]),
        "dia": _resumo(t, ["shape_id", "tipo_dia"]),
    }


def prever_proposto(casos: pd.DataFrame, tabelas: dict,
                    n_min: int = config.N_MIN) -> pd.DataFrame:
    c = casos.rename(columns={"hora_partida": "hora"})
    r = recuo_hierarquico(c, tabelas, n_min, ["mediana", "p25", "p75"], "P")
    return r.rename(columns={"mediana_P": "pred_P"})


def prever_linhas_base(casos: pd.DataFrame, treino: pd.DataFrame,
                       prog: pd.DataFrame) -> pd.DataFrame:
    b0 = treino.groupby("shape_id")["duracao_min"].median().rename("pred_B0")
    b1 = (treino.groupby(["shape_id", "periodo"])["duracao_min"].median()
          .rename("pred_B1"))
    r = pd.DataFrame(index=casos.index)
    r["pred_B0"] = casos["shape_id"].map(b0)
    r["pred_B1"] = (casos[["shape_id", "periodo"]]
                    .merge(b1.reset_index(), on=["shape_id", "periodo"], how="left")
                    ["pred_B1"].to_numpy())
    g = buscar_janela_gtfs(casos, prog, "partida_s")
    r["pred_B2"] = g["tempo_programado_s"] / 60
    r["gtfs_exato_B2"] = g["gtfs_exato"]
    return r
