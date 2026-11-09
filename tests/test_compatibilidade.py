"""Testes da classificação de compatibilidade com dados de brinquedo.

Executar na raiz do repositório:  python -m pytest -q
"""
import sys
from pathlib import Path

import pandas as pd

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "gtfs"))
from compatibilidade import classificar  # noqa: E402


def _gtfs_resumo():
    # Dois shapes no GTFS: A (10 km, rota R1) e B (20 km, rota R2)
    return pd.DataFrame({
        "shape_id": ["A", "B"],
        "rotas_gtfs": ["R1", "R2"],
        "route_type": [700, 700],
        "n_trips_modelo": [1, 1],
        "comp_shape_m": [10_000, 20_000],
        "comp_ultima_parada_m": [10_000, 20_000],
        "n_paradas": [30, 50],
    })


def _q3(linhas):
    base = {"servico": "1", "sentido": "I", "viagens": 100,
            "primeira_data": pd.Timestamp("2026-08-15"),
            "ultima_data": pd.Timestamp("2026-10-23"),
            "n_distancias": 1, "sem_trip_id": 0}
    return pd.DataFrame([{**base, **l} for l in linhas])


def test_quatro_situacoes():
    q3 = _q3([
        {"route_id": "R1", "shape_id": "A", "dist_min": 10.05, "dist_max": 10.05},  # ok
        {"route_id": "R1", "shape_id": "A", "dist_min": 11.5, "dist_max": 11.5},    # +15%
        {"route_id": "R9", "shape_id": "B", "dist_min": 20.0, "dist_max": 20.0},    # rota
        {"route_id": "R1", "shape_id": "Z", "dist_min": 5.0, "dist_max": 5.0},      # ausente
    ])
    r = classificar(q3, _gtfs_resumo(), tol=0.02)
    assert list(r["status"]) == ["compativel", "comprimento_divergente",
                                 "rota_divergente", "ausente"]


def test_tolerancia_e_limite():
    q3 = _q3([{"route_id": "R1", "shape_id": "A",
               "dist_min": 10.3, "dist_max": 10.3}])            # GTFS 3% menor
    assert classificar(q3, _gtfs_resumo(), 0.05)["status"].iloc[0] == "compativel"
    assert classificar(q3, _gtfs_resumo(), 0.02)["status"].iloc[0] == "comprimento_divergente"
