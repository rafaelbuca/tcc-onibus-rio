"""
Tempo de espera no terminal (seção 7.6 do projeto) e simulação do
Experimento 2.

Intervalos (headways): para cada trajeto e dia, ordenam-se as partidas
(datetime_partida) e calculam-se as diferenças entre partidas consecutivas.
Cada intervalo é atribuído à hora da partida que o FECHA: é o ônibus que um
passageiro chegando naquele intervalo vai pegar.

Métodos de previsão da espera:
  G0  metade do headway programado no GTFS (frequencies.txt) na janela do
      instante de chegada
  G1  grade do mesmo dia da semana anterior (ou, se o trajeto não rodou nesse
      dia, do dia anterior mais recente do mesmo tipo): espera = próxima
      saída da grade após o horário de chegada
  G2  espera esperada pelos intervalos observados na janela de treino:
          E[W] = E[H²] / (2 E[H]) = (E[H]/2)(1 + CV²)
      com o mesmo recuo hora -> período -> dia de G2 que o tempo de viagem

Passageiros simulados: um a cada 10 minutos, mas só nas horas em que o
trajeto COSTUMA operar (horas_operacao, calculado com o treino). Sem esse
filtro, a simulação punha passageiros nos vãos sem serviço (madrugada, linhas
que só rodam no pico) e criava esperas de várias horas que nenhum passageiro
real teria.

Intervalos acima de config.INTERVALO_MAX_MIN são tratados como interrupção de
serviço e não entram em E[W] nem no CV.

Espera "real" de um passageiro simulado = próxima partida realizada naquele
dia - instante de chegada. Limitação (seção 11 do projeto): a "realidade" vem
da mesma tabela, que só contém viagens validadas.
"""

import numpy as np
import pandas as pd

from contexto import buscar_janela_gtfs, periodo_de_hora, recuo_hierarquico

import config


# ------------------------------------------------------------------ intervalos
def intervalos(viagens: pd.DataFrame,
               max_min: float = config.INTERVALO_MAX_MIN) -> pd.DataFrame:
    """Um intervalo por par de partidas consecutivas do mesmo trajeto e dia,
    descartando os maiores que max_min (interrupção de serviço)."""
    v = viagens[["shape_id", "tipo_dia", "data", "partida_s"]].sort_values(
        ["shape_id", "data", "partida_s"])
    mesmo = (v["shape_id"].eq(v["shape_id"].shift())
             & v["data"].eq(v["data"].shift()))
    h = (v["partida_s"] - v["partida_s"].shift()) / 60
    r = v[mesmo].assign(h_min=h[mesmo])
    r = r[(r["h_min"] > 0) & (r["h_min"] <= max_min)]   # mesmo minuto não conta
    r["hora"] = r["partida_s"] // 3600
    r["periodo"] = periodo_de_hora(r["hora"])
    return r


def _resumo_esp(h: pd.DataFrame, chaves: list[str]) -> pd.DataFrame:
    g = h.assign(h2=h["h_min"] ** 2).groupby(chaves)
    r = g.agg(n=("h_min", "size"), soma=("h_min", "sum"), soma2=("h2", "sum"),
              media=("h_min", "mean"), dp=("h_min", "std"))
    r["cv"] = r["dp"] / r["media"]
    r["espera_esperada"] = r["soma2"] / (2 * r["soma"])
    return r.drop(columns=["soma", "soma2"]).reset_index()


def tabelas_espera(h: pd.DataFrame) -> dict[str, pd.DataFrame]:
    return {
        "hora": _resumo_esp(h, ["shape_id", "tipo_dia", "hora"]),
        "periodo": _resumo_esp(h, ["shape_id", "tipo_dia", "periodo"]),
        "dia": _resumo_esp(h, ["shape_id", "tipo_dia"]),
    }


# ------------------------------------------------------------------ simulação
def horas_operacao(treino: pd.DataFrame,
                   fracao: float = config.FRACAO_HORA_OPERACAO) -> pd.DataFrame:
    """(shape_id, tipo_dia, hora) em que o trajeto teve partidas em pelo menos
    `fracao` dos dias em que rodou com aquele tipo de dia, na janela de treino."""
    t = treino.assign(hora=treino["partida_s"] // 3600)
    dias = t.groupby(["shape_id", "tipo_dia"])["data"].nunique().rename("dias")
    com = (t.groupby(["shape_id", "tipo_dia", "hora"])["data"].nunique()
           .rename("dias_com").reset_index().join(dias, on=["shape_id", "tipo_dia"]))
    return com.loc[com["dias_com"] >= fracao * com["dias"],
                   ["shape_id", "tipo_dia", "hora"]].reset_index(drop=True)


def passageiros(dia_teste: pd.DataFrame,
                passo_min: int = config.INTERVALO_CHEGADA_MIN,
                horas_op: pd.DataFrame | None = None) -> pd.DataFrame:
    """Passageiros chegando ao terminal a cada `passo_min`, do primeiro
    instante da grade (múltiplo do passo) até a última partida do dia de cada
    trajeto. A espera real é o tempo até a próxima partida realizada.
    Se `horas_op` for dado, ficam só as chegadas em horas de operação típica."""
    passo = passo_min * 60
    linhas = []
    for (shape, data, tipo), g in dia_teste.groupby(
            ["shape_id", "data", "tipo_dia"], sort=False):
        partidas = np.sort(g["partida_s"].to_numpy())
        inicio = (partidas[0] // passo) * passo
        chegadas = np.arange(inicio, partidas[-1] + 1, passo)
        prox = partidas[np.searchsorted(partidas, chegadas, side="left")]
        linhas.append(pd.DataFrame({
            "shape_id": shape, "data": data, "tipo_dia": tipo,
            "chegada_s": chegadas, "espera_real": (prox - chegadas) / 60}))
    p = pd.concat(linhas, ignore_index=True)
    p["hora"] = p["chegada_s"] // 3600
    p["periodo"] = periodo_de_hora(p["hora"])
    if horas_op is not None:
        p = p.merge(horas_op, on=["shape_id", "tipo_dia", "hora"], how="inner")
    return p


def dia_referencia(dias_rodados: list[str], dia: str) -> str | None:
    """Mesmo dia da semana anterior, se o trajeto rodou nele com o mesmo tipo
    de dia; senão o dia anterior mais recente do mesmo tipo.
    `dias_rodados`: datas (AAAA-MM-DD) em que o trajeto rodou com esse tipo."""
    anteriores = [d for d in dias_rodados if d < dia]
    if not anteriores:
        return None
    semana = (pd.Timestamp(dia) - pd.Timedelta(days=7)).strftime("%Y-%m-%d")
    return semana if semana in anteriores else max(anteriores)


def prever_espera(pax: pd.DataFrame, treino: pd.DataFrame,
                  prog: pd.DataFrame, n_min: int = config.N_MIN) -> pd.DataFrame:
    r = pd.DataFrame(index=pax.index)

    # G0: metade do headway programado
    g0 = buscar_janela_gtfs(pax, prog, "chegada_s")
    r["pred_G0"] = g0["headway_s"] / 60 / 2
    r["gtfs_exato_G0"] = g0["gtfs_exato"]

    # G1: grade do dia de referência
    r["pred_G1"] = np.nan
    r["dia_ref_G1"] = ""
    grades = {(s, d): np.sort(g["partida_s"].to_numpy())
              for (s, d), g in treino.groupby(["shape_id", "data"], sort=False)}
    dias_rodados = (treino[["shape_id", "tipo_dia", "data"]].drop_duplicates()
                    .groupby(["shape_id", "tipo_dia"])["data"].agg(list).to_dict())
    for (shape, data, tipo), idx in pax.groupby(
            ["shape_id", "data", "tipo_dia"], sort=False).groups.items():
        ref = dia_referencia(dias_rodados.get((shape, tipo), []), data)
        if ref is None:
            continue
        grade = grades[(shape, ref)]
        cheg = pax.loc[idx, "chegada_s"].to_numpy()
        pos = np.searchsorted(grade, cheg, side="left")
        ok = pos < len(grade)
        esp = np.full(len(cheg), np.nan)
        esp[ok] = (grade[pos[ok]] - cheg[ok]) / 60
        r.loc[idx, "pred_G1"] = esp
        r.loc[idx, "dia_ref_G1"] = ref

    # G2: espera esperada pelos intervalos observados, com recuo
    tab = tabelas_espera(intervalos(treino))
    g2 = recuo_hierarquico(pax, tab, n_min, ["espera_esperada"], "G2")
    r["pred_G2"] = g2["espera_esperada_G2"]
    r["nivel_G2"] = g2["nivel_G2"]
    return r
