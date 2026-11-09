"""Testes das estimativas (tempos e espera) e das métricas, com dados de
brinquedo em que a resposta certa é conhecida de antemão."""
import sys
from pathlib import Path

import numpy as np
import pandas as pd
import pytest

SRC = Path(__file__).resolve().parents[1] / "src"
sys.path[:0] = [str(SRC), str(SRC / "estimativas"), str(SRC / "avaliacao")]
from contexto import (buscar_janela_gtfs, janela_treino,  # noqa: E402
                      periodo_de_hora)
from espera import (dia_referencia, horas_operacao, intervalos,  # noqa: E402
                    passageiros, tabelas_espera)
from metricas import comparar, metricas  # noqa: E402
from tempos import (prever_linhas_base, prever_proposto,  # noqa: E402
                    remover_outliers, tabelas_tempo)


def viagem(hora, dur, data="2026-10-07", tipo="Dia Útil", shape="S", minuto=0):
    return {"shape_id": shape, "tipo_dia": tipo, "data": data,
            "hora_partida": hora, "periodo": periodo_de_hora([hora])[0],
            "duracao_min": float(dur), "partida_s": hora * 3600 + minuto * 60}


# ------------------------------------------------------------ contexto
def test_periodos():
    assert list(periodo_de_hora([0, 5, 6, 9, 10, 16, 19, 20, 23])) == [
        "madrugada", "madrugada", "pico_manha", "pico_manha", "entre_picos",
        "pico_tarde", "pico_tarde", "noite", "noite"]


def test_janela_nao_inclui_o_dia_previsto():
    df = pd.DataFrame({"data": ["2026-08-18", "2026-08-19", "2026-10-13",
                                "2026-10-14"]})
    j = janela_treino(df, "2026-10-14", 56)
    assert list(j["data"]) == ["2026-08-19", "2026-10-13"]


def test_janela_gtfs_dentro_madrugada_e_mais_proxima():
    prog = pd.DataFrame({"shape_id": "S", "service_id": "U_REG",
                         "inicio_s": [6 * 3600, 22 * 3600],
                         "fim_s": [9 * 3600, 29 * 3600],      # 22h às 05h
                         "headway_s": [600, 3600],
                         "tempo_programado_s": [3000, 2000]})
    casos = pd.DataFrame({"shape_id": "S", "tipo_dia": "Dia Útil",
                          "partida_s": [7 * 3600, 2 * 3600, 12 * 3600]})
    r = buscar_janela_gtfs(casos, prog)
    assert list(r["headway_s"]) == [600, 3600, 600]   # 12h usa a mais próxima
    assert list(r["gtfs_exato"]) == [True, True, False]


# ------------------------------------------------------------ tempos
def test_outlier_extremo_sai_do_treino():
    t = pd.DataFrame([viagem(7, d) for d in [50, 52, 48, 51, 49, 300]])
    limpo, n = remover_outliers(t)
    assert n == 1 and limpo["duracao_min"].max() == 52


def test_recuo_hora_periodo_dia():
    treino = pd.DataFrame(
        [viagem(7, 50) for _ in range(6)]          # hora 7: n=6
        + [viagem(8, 70) for _ in range(2)]        # hora 8: n=2 (pouco)
        + [viagem(12, 30) for _ in range(3)])      # entre picos: n=3
    tab = tabelas_tempo(treino)
    casos = pd.DataFrame([viagem(7, 0), viagem(8, 0), viagem(12, 0),
                          viagem(7, 0, tipo="Sabado")])
    r = prever_proposto(casos, tab, n_min=5)
    assert list(r["nivel_P"]) == ["hora", "periodo", "dia", ""]
    assert r["pred_P"].iloc[0] == 50
    assert r["pred_P"].iloc[1] == 50          # mediana das 8 viagens do pico
    assert r["pred_P"].iloc[2] == 50          # mediana das 11 viagens do dia
    assert np.isnan(r["pred_P"].iloc[3])      # sábado sem histórico


def test_linhas_base():
    treino = pd.DataFrame([viagem(7, 60)] * 3 + [viagem(12, 30)] * 2)
    prog = pd.DataFrame({"shape_id": ["S"], "service_id": ["U_REG"],
                         "inicio_s": [0], "fim_s": [86400], "headway_s": [600],
                         "tempo_programado_s": [2700]})
    casos = pd.DataFrame([viagem(7, 0), viagem(12, 0)])
    r = prever_linhas_base(casos, treino, prog)
    assert list(r["pred_B0"]) == [60, 60]
    assert list(r["pred_B1"]) == [60, 30]
    assert list(r["pred_B2"]) == [45, 45]


# ------------------------------------------------------------ espera
def test_espera_esperada_pela_formula():
    # regular: intervalos 10, 10 -> E[W] = 5; irregular: 5, 15 -> 250/40 = 6.25
    v = pd.DataFrame([viagem(7, 0, minuto=m) for m in [0, 10, 20]]
                     + [viagem(7, 0, shape="T", minuto=m) for m in [0, 5, 20]])
    t = tabelas_espera(intervalos(v))["hora"].set_index("shape_id")
    assert t.loc["S", "espera_esperada"] == pytest.approx(5.0)
    assert t.loc["T", "espera_esperada"] == pytest.approx(6.25)
    assert t.loc["S", "cv"] == 0


def test_passageiros_simulados():
    hoje = pd.DataFrame([viagem(6, 0, minuto=m) for m in [0, 20]])
    p = passageiros(hoje, passo_min=10)
    assert list(p["chegada_s"] // 60 - 360) == [0, 10, 20]
    assert list(p["espera_real"]) == [0, 10, 0]


def test_dia_de_referencia():
    dias = ["2026-10-07", "2026-10-08", "2026-10-13"]
    assert dia_referencia(dias, "2026-10-14") == "2026-10-07"   # semana anterior
    assert dia_referencia(dias, "2026-10-16") == "2026-10-13"   # mais recente
    assert dia_referencia([], "2026-10-16") is None


# ------------------------------------------------------------ métricas
def test_metricas_e_comparacao():
    df = pd.DataFrame({"shape_id": list("aabb"), "real": [10.0, 20, 30, 40],
                       "pred_X": [12.0, 18, 36, 34], "pred_Y": [11.0, 19, 31, 41]})
    m = metricas(df["pred_X"], df["real"])
    assert m["MAE"] == 4 and m["vies"] == 0 and m["pct_ate_5min"] == 50
    c = comparar(df, "X", "Y", "real", n_boot=200)
    assert c["ganho_pct"] == 75.0 and c["pct_casos_metodo_melhor"] == 100.0


def test_intervalo_longo_e_interrupcao():
    # 06:00, 06:10 e depois só 17:00: o vão de quase 11 h não é irregularidade
    v = pd.DataFrame([viagem(6, 0, minuto=0), viagem(6, 0, minuto=10),
                      viagem(17, 0)])
    h = intervalos(v, max_min=120)
    assert list(h["h_min"]) == [10]


def test_horas_de_operacao_tipicas():
    # 4 dias de treino: horas 6 e 7 em todos; hora 23 em só 1 dia
    dias = ["2026-10-06", "2026-10-07", "2026-10-08", "2026-10-09"]
    linhas = [viagem(h, 0, data=d) for d in dias for h in (6, 7)]
    linhas.append(viagem(23, 0, data=dias[0]))
    op = horas_operacao(pd.DataFrame(linhas), fracao=0.5)
    assert sorted(op["hora"]) == [6, 7]


def test_passageiros_so_nas_horas_de_operacao():
    # partidas 06:00 e 09:00; só a hora 6 é de operação típica
    hoje = pd.DataFrame([viagem(6, 0), viagem(9, 0)])
    op = pd.DataFrame({"shape_id": ["S"], "tipo_dia": ["Dia Útil"], "hora": [6]})
    p = passageiros(hoje, passo_min=10, horas_op=op)
    assert set(p["hora"]) == {6} and len(p) == 6
