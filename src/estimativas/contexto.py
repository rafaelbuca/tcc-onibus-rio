"""
Funções compartilhadas pelas estimativas e pelos experimentos.

Convenções:
  - Todas as chaves (shape_id, tipo_dia, periodo) viram texto simples, para
    evitar surpresas de agrupamento com colunas categóricas do pandas.
  - O trajeto (shape_id) é a unidade de todos os métodos, inclusive das
    linhas de base: ele já determina linha, sentido e traçado. Assim os
    métodos diferem SÓ na forma de condicionar (hora, período, tipo de dia),
    e a comparação fica justa.
"""

import sys
from pathlib import Path

import numpy as np
import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import config  # noqa: E402

COLUNAS_USO = ["data", "id_viagem", "datetime_partida", "datetime_chegada",
               "duracao_min", "hora_partida", "periodo", "tipo_dia",
               "shape_id", "servico", "sentido", "sistema",
               "distancia_planejada", "motivo_exclusao"]


def periodo_de_hora(hora: pd.Series | np.ndarray) -> np.ndarray:
    inicios = [h for h, _ in config.PERIODOS]
    nomes = np.array([n for _, n in config.PERIODOS])
    return nomes[np.searchsorted(inicios, np.asarray(hora), side="right") - 1]


def carregar_usaveis(arquivo: Path) -> pd.DataFrame:
    """Lê viagens_limpas.parquet e devolve só as viagens usáveis."""
    df = pd.read_parquet(arquivo, columns=COLUNAS_USO)
    return preparar(df)


def preparar(df: pd.DataFrame) -> pd.DataFrame:
    df = df[df["motivo_exclusao"].astype(str) == ""].copy()
    for c in ["shape_id", "tipo_dia", "periodo", "servico", "sentido", "sistema"]:
        df[c] = df[c].astype(str)
    df["data"] = pd.to_datetime(df["data"]).dt.strftime("%Y-%m-%d")
    df["datetime_partida"] = pd.to_datetime(df["datetime_partida"])
    # segundos desde a meia-noite do dia da viagem
    p = df["datetime_partida"]
    df["partida_s"] = (p - p.dt.normalize()).dt.total_seconds().astype(int)
    return df.drop(columns="motivo_exclusao").reset_index(drop=True)


def janela_treino(df: pd.DataFrame, dia: str,
                  n_dias: int = config.JANELA_DIAS) -> pd.DataFrame:
    """Viagens dos n_dias anteriores a `dia` (o próprio dia fica de fora)."""
    d = pd.Timestamp(dia)
    inicio = (d - pd.Timedelta(days=n_dias)).strftime("%Y-%m-%d")
    return df[(df["data"] >= inicio) & (df["data"] < dia)]


def buscar_janela_gtfs(casos: pd.DataFrame, prog: pd.DataFrame,
                       col_tempo: str = "partida_s") -> pd.DataFrame:
    """Para cada caso (shape_id, tipo_dia, instante em segundos), devolve a
    janela de frequencies.txt correspondente: headway_s, tempo_programado_s e
    gtfs_exato (True se o instante cai dentro da janela; False se foi usada a
    janela mais próxima, quando o GTFS não prevê serviço naquele horário).

    Janelas do GTFS podem passar de 24h (ex.: 22:00 a 29:00); por isso o
    instante é testado como t e como t + 24h.
    """
    c = casos[["shape_id", "tipo_dia", col_tempo]].copy()
    c["_i"] = np.arange(len(c))
    c["service_id"] = c["tipo_dia"].map(config.SERVICO_GTFS)
    m = c.merge(prog, on=["shape_id", "service_id"], how="inner")
    t = m[col_tempo].to_numpy()
    ini, fim = m["inicio_s"].to_numpy(), m["fim_s"].to_numpy()

    def distancia(x):
        return np.where(x < ini, ini - x, np.where(x >= fim, x - fim + 1, 0))

    m["dist"] = np.minimum(distancia(t), distancia(t + 86400))
    m = m.sort_values(["_i", "dist", "inicio_s"]).drop_duplicates("_i")
    m["gtfs_exato"] = m["dist"] == 0
    r = (c[["_i"]].merge(m[["_i", "headway_s", "tempo_programado_s",
                            "gtfs_exato"]], on="_i", how="left"))
    r.index = casos.index
    return r.drop(columns="_i")


def recuo_hierarquico(casos: pd.DataFrame, tabelas: dict, n_min: int,
                      valores: list[str], sufixo: str) -> pd.DataFrame:
    """Busca cada caso nas tabelas por nível (hora -> periodo -> dia) e usa o
    primeiro nível com n >= n_min. Devolve os `valores` com `sufixo` e o nível
    usado (vazio se o trajeto não tem nenhuma viagem na janela)."""
    chaves = {"hora": ["shape_id", "tipo_dia", "hora"],
              "periodo": ["shape_id", "tipo_dia", "periodo"],
              "dia": ["shape_id", "tipo_dia"]}
    saida = pd.DataFrame(index=casos.index)
    for v in valores:
        saida[f"{v}_{sufixo}"] = np.nan
    saida[f"nivel_{sufixo}"] = ""
    falta = pd.Series(True, index=casos.index)
    for nivel in ["hora", "periodo", "dia"]:
        if not falta.any():
            break
        t = tabelas[nivel]
        t = t[t["n"] >= n_min]
        sub = casos.loc[falta, chaves[nivel]].merge(
            t, on=chaves[nivel], how="left")
        sub.index = casos.index[falta]
        ok = sub["n"].notna()
        idx = sub.index[ok]
        for v in valores:
            saida.loc[idx, f"{v}_{sufixo}"] = sub.loc[ok, v]
        saida.loc[idx, f"nivel_{sufixo}"] = nivel
        falta.loc[idx] = False
    return saida
