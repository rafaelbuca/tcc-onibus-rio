"""Modelo de brinquedo compartilhado pelos testes da busca e da API.

Três paradas em linha reta, de norte a sul: A1 -> B -> C1 (cerca de 1,1 km).
  S1  linha 100 ida   : A1, B, C1          frequente (intervalo médio 10 min)
  S2  linha 100 volta : C1, B, A1          sentido contrário: nunca serve A1 -> C1
  S3  linha 200 circ. : C1, A1, B, C1      circular, pouco frequente (60 min)
Tempos típicos (dia útil): S1 = 20 min, S3 = 40 min.
"""
import sys
from pathlib import Path

import pandas as pd
import pytest

SRC = Path(__file__).resolve().parents[1] / "src"
sys.path[:0] = [str(SRC), str(SRC / "busca"), str(SRC / "estimativas")]

PARADAS = {"A1": (-22.9000, -43.2000), "B": (-22.9050, -43.2000),
           "C1": (-22.9100, -43.2000)}


def _padrao(shape, seq, s):
    tot = s[-1]
    return [{"shape_id": shape, "ordem": i, "stop_id": p, "s_m": si,
             "frac_dist": si / tot, "comprimento_total_m": tot,
             "stop_name": f"Parada {p}", "lat": PARADAS[p][0],
             "lon": PARADAS[p][1]} for i, (p, si) in enumerate(zip(seq, s))]


def _tempo(shape, med, p25, p75, chave, valores):
    return [{"shape_id": shape, "tipo_dia": "Dia Útil", chave: v,
             "p25": p25, "mediana": med, "p75": p75, "n": 10} for v in valores]


def modelo_brinquedo():
    pad = pd.DataFrame(_padrao("S1", ["A1", "B", "C1"], [0, 1000, 2000])
                       + _padrao("S2", ["C1", "B", "A1"], [0, 1000, 2000])
                       + _padrao("S3", ["C1", "A1", "B", "C1"], [0, 1000, 2000, 4000]))
    horas = range(5, 23)
    periodos = ["madrugada", "pico_manha", "entre_picos", "pico_tarde", "noite"]
    tempos = {}
    for nivel, chave, vals in [("hora", "hora", horas),
                               ("periodo", "periodo", periodos)]:
        tempos[nivel] = pd.DataFrame(
            _tempo("S1", 20, 18, 24, chave, vals) + _tempo("S2", 20, 18, 24, chave, vals)
            + _tempo("S3", 40, 36, 48, chave, vals))
    tempos["dia"] = tempos["periodo"].drop(columns="periodo").drop_duplicates("shape_id")

    def esp(shape, ew, media, chave=None, vals=(None,)):
        return [{"shape_id": shape, "tipo_dia": "Dia Útil",
                 **({chave: v} if chave else {}), "n": 10, "media": media,
                 "dp": 0.0, "cv": 0.0, "espera_esperada": ew} for v in vals]
    espera = {
        "hora": pd.DataFrame(esp("S1", 6, 10, "hora", horas)
                             + esp("S3", 35, 60, "hora", horas)),
        "periodo": pd.DataFrame(esp("S1", 6, 10, "periodo", periodos)
                                + esp("S3", 35, 60, "periodo", periodos)),
        "dia": pd.DataFrame(esp("S1", 6, 10) + esp("S3", 35, 60)),
    }
    grade_s1 = [h * 3600 + m * 60 for h in range(6, 22) for m in range(0, 60, 10)]
    grades = pd.DataFrame(
        [{"shape_id": "S1", "tipo_dia": "Dia Útil", "dia_semana": 2,
          "data_ref": "2026-10-21", "partida_s": p} for p in grade_s1]
        + [{"shape_id": "S3", "tipo_dia": "Dia Útil", "dia_semana": 2,
            "data_ref": "2026-10-21", "partida_s": p}
           for p in (7 * 3600 + 40 * 60, 8 * 3600 + 30 * 60)])
    linhas = pd.DataFrame({"shape_id": ["S1", "S2", "S3"],
                           "servico": ["100", "100", "200"],
                           "sentido": ["I", "V", "C"], "sistema": "SPPO",
                           "nome_linha": ["Norte - Sul", "Norte - Sul", "Circular"],
                           "destino": ["Sul", "Norte", "Circular"]})
    geo = pd.DataFrame([{"shape_id": "S1", "lat": -22.900 - 0.00125 * i,
                         "lon": -43.2, "s_m": 250.0 * i} for i in range(9)])
    horas_op = pd.DataFrame(
        [{"shape_id": "S1", "tipo_dia": "Dia Útil", "hora": h} for h in range(6, 22)]
        + [{"shape_id": "S3", "tipo_dia": "Dia Útil", "hora": h} for h in (7, 8)])
    t = {"padroes": pad, "grades": grades, "horas_operacao": horas_op,
         "linhas": linhas, "geometria": geo}
    for nivel in ["hora", "periodo", "dia"]:
        t[f"tempos_{nivel}"] = tempos[nivel]
        t[f"espera_{nivel}"] = espera[nivel]
    return t, {"dados_ate": "2026-10-23", "feriados": ["2026-11-02"],
               "trajetos": 3, "paradas": 3}


@pytest.fixture
def motor_brinquedo():
    from motor import Motor
    t, meta = modelo_brinquedo()
    return Motor(t, meta)
