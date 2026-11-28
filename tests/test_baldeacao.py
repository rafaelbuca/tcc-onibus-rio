"""Testes da busca com uma troca de ônibus (baldeação).

Ao modelo de brinquedo de conftest.py soma-se a linha 300 (S5), que sai da
parada C2 (150 m a leste de C1) e vai até E (1,3 km a leste de C2):

  A1 ──S1 (100)── C1 ··· 150 m a pé ··· C2 ──S5 (300)── E

C1 e C2 ficam a mais de 1 km de A1, então nem com o raio ampliado existe
linha direta. Contas esperadas para A1 -> E, quarta-feira 04/11/2026 às 08:00:
  S1 + S5: espera 6 (estimada), ônibus 20, chega em C1 às 08:26; caminhada
           150 x 1,3 / 1,25 / 60 = 2,6 min; espera 4 (estimada) em C2 a partir
           de 08:28:36, embarque 08:32:36, ônibus 10 -> 08:42:36 (total 43)
  S3 + S5: S3 é pouco frequente: o ônibus que passa em A1 às 08:00 saiu às
           07:50 e a próxima saída é 08:30 -> espera 40; ônibus 0,75 x 40 = 30,
           chega em C1 às 09:10; mais 2,6 a pé, 4 de espera e 10 -> total 87
"""
from datetime import datetime

import pandas as pd
import pytest

from conftest import PARADAS, modelo_brinquedo
from motor import Motor

A1, C1 = PARADAS["A1"], PARADAS["C1"]
C2 = (C1[0], C1[1] + 150 / 102_470)
E = (C1[0], C2[1] + 1300 / 102_470)
QUARTA_8H = datetime(2026, 11, 4, 8, 0)


def _com_linha_300():
    t, meta = modelo_brinquedo()
    t["padroes"] = pd.concat([t["padroes"], pd.DataFrame([
        {"shape_id": "S5", "ordem": i, "stop_id": p, "s_m": s,
         "frac_dist": s / 1300, "comprimento_total_m": 1300.0,
         "stop_name": f"Parada {p}", "lat": ll[0], "lon": ll[1]}
        for i, (p, s, ll) in enumerate([("C2", 0.0, C2), ("E", 1300.0, E)])])],
        ignore_index=True)
    horas = range(5, 23)
    periodos = ["madrugada", "pico_manha", "entre_picos", "pico_tarde", "noite"]
    for nivel, chave, vals in [("hora", "hora", horas),
                               ("periodo", "periodo", periodos)]:
        t[f"tempos_{nivel}"] = pd.concat([t[f"tempos_{nivel}"], pd.DataFrame(
            [{"shape_id": "S5", "tipo_dia": "Dia Útil", chave: v, "p25": 9,
              "mediana": 10, "p75": 12, "n": 10} for v in vals])],
            ignore_index=True)
        t[f"espera_{nivel}"] = pd.concat([t[f"espera_{nivel}"], pd.DataFrame(
            [{"shape_id": "S5", "tipo_dia": "Dia Útil", chave: v, "n": 10,
              "media": 8, "dp": 0.0, "cv": 0.0, "espera_esperada": 4}
             for v in vals])], ignore_index=True)
    t["tempos_dia"] = pd.concat([t["tempos_dia"], pd.DataFrame(
        [{"shape_id": "S5", "tipo_dia": "Dia Útil", "p25": 9, "mediana": 10,
          "p75": 12, "n": 10}])], ignore_index=True)
    t["espera_dia"] = pd.concat([t["espera_dia"], pd.DataFrame(
        [{"shape_id": "S5", "tipo_dia": "Dia Útil", "n": 10, "media": 8,
          "dp": 0.0, "cv": 0.0, "espera_esperada": 4}])], ignore_index=True)
    t["grades"] = pd.concat([t["grades"], pd.DataFrame(
        [{"shape_id": "S5", "tipo_dia": "Dia Útil", "dia_semana": 2,
          "data_ref": "2026-10-21", "partida_s": h * 3600 + m * 60}
         for h in range(6, 22) for m in range(0, 60, 8)])], ignore_index=True)
    t["horas_operacao"] = pd.concat([t["horas_operacao"], pd.DataFrame(
        [{"shape_id": "S5", "tipo_dia": "Dia Útil", "hora": h}
         for h in range(6, 22)])], ignore_index=True)
    t["linhas"] = pd.concat([t["linhas"], pd.DataFrame(
        {"shape_id": ["S5"], "servico": ["300"], "sentido": ["I"],
         "sistema": "SPPO", "nome_linha": ["Oeste - Leste"],
         "destino": ["Leste"]})], ignore_index=True)
    return Motor(t, meta)


@pytest.fixture
def motor_300():
    return _com_linha_300()


def test_sem_direta_oferece_baldeacao(motor_300):
    r = motor_300.rotas(*A1, *E, QUARTA_8H)
    assert r["opcoes"] == []
    assert r["mensagem"] == "Nenhuma linha direta liga a origem ao destino."
    linhas = [[t["linha"] for t in o["trechos"]] for o in r["opcoes_baldeacao"]]
    assert linhas == [["100", "300"], ["200", "300"]]


def test_tempos_da_baldeacao(motor_300):
    o = motor_300.rotas(*A1, *E, QUARTA_8H)["opcoes_baldeacao"][0]
    t1, t2 = o["trechos"]
    assert (t1["embarque"]["stop_id"], t1["desembarque"]["stop_id"]) == ("A1", "C1")
    assert (t2["embarque"]["stop_id"], t2["desembarque"]["stop_id"]) == ("C2", "E")
    assert (t1["espera_min"], t1["metodo_espera"], t1["horario_embarque"]) == (6, "estimada", "08:06")
    assert (t1["tempo_veiculo_min"], t1["chegada_ponto"]) == (20, "08:26")
    assert o["caminhada_troca_m"] == pytest.approx(150, abs=2)
    assert o["caminhada_troca_min"] == 3
    # a espera no ponto de troca começa quando a pessoa chega lá (08:28:36)
    assert (t2["espera_min"], t2["metodo_espera"], t2["horario_embarque"]) == (4, "estimada", "08:32")
    assert (o["total_min"], o["chegada_estimada"]) == (43, "08:42")
    assert o["confianca"] == "alta"
    assert t1["geometria"][0] == [A1[0], A1[1]]
    assert t2["geometria"][-1] == [round(E[0], 6), round(E[1], 6)]


def test_espera_pela_grade_no_primeiro_trecho(motor_300):
    o = motor_300.rotas(*A1, *E, QUARTA_8H)["opcoes_baldeacao"][1]
    t1 = o["trechos"][0]
    assert (t1["espera_min"], t1["metodo_espera"]) == (40, "horario")
    assert o["total_min"] == 87


def test_troca_pior_em_tudo_que_a_direta_some(motor_300):
    # A1 -> C1: o 100 e o 200 vão direto; qualquer troca chega depois e anda
    # o mesmo ou mais, então não aparece
    r = motor_300.rotas(*A1, *C1, QUARTA_8H)
    assert [o["linha"] for o in r["opcoes"]] == ["100", "200"]
    assert r["opcoes_baldeacao"] == []


def test_direta_com_caminhada_longa_e_troca_aparecem_juntas(motor_300):
    # Como Lins -> Av. Pasteur 436: o 100 para a ~900 m do destino (direta com
    # caminhada longa); trocando para o 300 em C2 anda-se bem menos. Antes a
    # troca nem era calculada; agora as duas aparecem.
    destino = (C1[0], C1[1] + 900 / 102_470)
    r = motor_300.rotas(*A1, *destino, QUARTA_8H)
    diretas = {o["linha"]: o for o in r["opcoes"]}
    assert "100" in diretas and diretas["100"]["aviso_caminhada"]
    trocas = [[t["linha"] for t in o["trechos"]] for o in r["opcoes_baldeacao"]]
    assert ["100", "300"] in trocas
    b = r["opcoes_baldeacao"][trocas.index(["100", "300"])]
    cam_b = b["caminhada_inicial_m"] + b["caminhada_troca_m"] + b["caminhada_final_m"]
    assert cam_b < diretas["100"]["caminhada_final_m"]
    assert r.get("raio_ampliado_m") is None


def test_troca_longe_demais_nao_vale():
    # Com raio de 100 m, C1 e C2 (150 m) não servem como ponto de troca.
    import config
    m = _com_linha_300()
    antes = config.RAIO_BALDEACAO_M
    config.RAIO_BALDEACAO_M = 100
    try:
        r = m.rotas(*A1, *E, QUARTA_8H)
    finally:
        config.RAIO_BALDEACAO_M = antes
    assert r["opcoes_baldeacao"] == []
    # sem a troca, só sobra a linha direta achada no degrau de 1.500 m
    assert all(o["aviso_caminhada"] for o in r["opcoes"])
    assert not r["opcoes"] or r.get("raio_ampliado_m") == 1500


def test_api_devolve_baldeacao(motor_300):
    import sys
    from pathlib import Path
    pytest.importorskip("fastapi")      # como em test_api.py: só onde a API roda
    pytest.importorskip("httpx")
    from fastapi.testclient import TestClient
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "api"))
    import app as api
    api.usar_motor(motor_300)
    r = TestClient(api.app).get("/v1/rotas", params={
        "origem_lat": A1[0], "origem_lon": A1[1], "destino_lat": E[0],
        "destino_lon": E[1], "hora": "2026-11-04T08:00"})
    assert r.status_code == 200
    j = r.json()
    assert j["opcoes"] == [] and len(j["opcoes_baldeacao"]) == 2


def test_troca_com_onibus_curto_demais_some(motor_300, monkeypatch):
    # Troca em que um dos ônibus anda menos que o mínimo não é oferecida
    import config
    assert motor_300.rotas(*A1, *E, QUARTA_8H)["opcoes_baldeacao"]
    monkeypatch.setattr(config, "TRECHO_MIN_BALDEACAO_MIN", 10_000)
    assert motor_300.rotas(*A1, *E, QUARTA_8H)["opcoes_baldeacao"] == []


def test_lista_curta_mantem_a_troca_que_menos_anda(motor_300):
    def cam(o):
        return o["caminhada_inicial_m"] + o["caminhada_troca_m"] + o["caminhada_final_m"]
    todas = motor_300.rotas(*A1, *E, QUARTA_8H, n=10)["opcoes_baldeacao"]
    assert len(todas) >= 2
    uma = motor_300.rotas(*A1, *E, QUARTA_8H, n=1)["opcoes_baldeacao"]
    assert len(uma) == 1 and cam(uma[0]) == min(cam(o) for o in todas)
