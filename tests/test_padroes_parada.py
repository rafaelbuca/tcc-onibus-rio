"""Testes dos padrões de parada com um GTFS de brinquedo.

Shape C é circular (começa e termina na parada P1), com duas viagens-modelo
em janelas diferentes: o tempo total muda, a sequência não.
"""
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "gtfs"))
from padroes_parada import (construir_padroes, construir_programacao,  # noqa: E402
                            hhmmss_para_s, perfil_tempo_vs_distancia,
                            preparar_stop_times, verificar)


def gtfs(s_decrescente=False):
    trips = pd.DataFrame({"trip_id": ["t1", "t2"], "route_id": ["R", "R"],
                          "service_id": ["U_REG", "U_REG"],
                          "shape_id": ["C", "C"]})
    s = [0.0, 1000.0, 2500.0, 4000.0]
    if s_decrescente:
        s = [0.0, 1000.0, 900.0, 4000.0]
    linhas = []
    for trip, total in [("t1", 40), ("t2", 60)]:      # minutos
        for i, (stop, si) in enumerate(zip(["P1", "P2", "P3", "P1"], s)):
            seg = int(total * 60 * si / 4000)
            linhas.append({"trip_id": trip, "stop_sequence": i + 1,
                           "stop_id": stop, "shape_dist_traveled": si,
                           "arrival_time": f"{6 + seg // 3600:02d}:"
                                           f"{seg % 3600 // 60:02d}:{seg % 60:02d}"})
    stops = pd.DataFrame({"stop_id": ["P1", "P2", "P3"],
                          "stop_name": ["a", "b", "c"],
                          "stop_lat": [0.0, 0.0, 0.0], "stop_lon": [0.0, 0.0, 0.0]})
    freq = pd.DataFrame({"trip_id": ["t1", "t2"],
                         "start_time": ["05:00:00", "07:00:00"],
                         "end_time": ["07:00:00", "09:00:00"],
                         "headway_secs": [900, 600]})
    return {"trips": trips, "stop_times": pd.DataFrame(linhas),
            "stops": stops, "frequencies": freq}


def test_horas_alem_de_24():
    assert list(hhmmss_para_s(pd.Series(["25:10:00", "00:00:30"]))) == [90600, 30]


def test_padrao_circular_usa_ordem():
    g = gtfs()
    p = construir_padroes(preparar_stop_times(g), g["stops"])
    assert list(p["ordem"]) == [0, 1, 2, 3]
    assert list(p["stop_id"]) == ["P1", "P2", "P3", "P1"]   # P1 duas vezes
    assert p["frac_dist"].iloc[-1] == 1.0
    assert p["comprimento_total_m"].iloc[0] == 4000.0


def test_programacao_por_janela():
    g = gtfs()
    prog = construir_programacao(preparar_stop_times(g), g)
    assert list(prog["tempo_programado_s"]) == [2400, 3600]
    assert list(prog["headway_s"]) == [900, 600]
    assert list(prog["inicio_s"]) == [5 * 3600, 7 * 3600]


def test_perfil_proporcional_a_distancia():
    st = preparar_stop_times(gtfs())
    assert perfil_tempo_vs_distancia(st).max() < 0.01


def test_verificacao_acusa_s_decrescente():
    assert verificar(preparar_stop_times(gtfs()))["ok"].all()
    assert not verificar(preparar_stop_times(gtfs(s_decrescente=True)))["ok"].all()
