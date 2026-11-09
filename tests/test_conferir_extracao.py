"""Testes da conferência dos Parquet extraídos.

Precisa de pyarrow (já está em requirements.txt); sem ele o teste é pulado.
"""
import sys
from pathlib import Path

import pandas as pd
import pytest

pytest.importorskip("pyarrow")
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "extracao"))
from conferir_extracao import COLUNAS_ESPERADAS, conferir  # noqa: E402


def _dia(data: str, n: int, duplicar: bool = False) -> pd.DataFrame:
    df = pd.DataFrame({c: ["x"] * n for c in COLUNAS_ESPERADAS})
    df["data"] = data
    df["id_viagem"] = [f"v{i}" for i in range(n)]
    df["datetime_partida"] = pd.Timestamp(f"{data} 08:00")
    df["datetime_chegada"] = pd.Timestamp(f"{data} 09:00")
    if duplicar:
        df.loc[1, "id_viagem"] = "v0"
    return df


def test_conferencia(tmp_path):
    _dia("2026-10-21", 3).to_parquet(tmp_path / "2026-10-21.parquet")
    _dia("2026-10-22", 3, duplicar=True).to_parquet(tmp_path / "2026-10-22.parquet")
    _dia("2026-10-23", 2).to_parquet(tmp_path / "2026-10-23.parquet")
    q0 = pd.DataFrame({"data": ["2026-10-21", "2026-10-22", "2026-10-23"],
                       "viagens": [3, 3, 5]})

    r = conferir(tmp_path, q0, "2026-10-20", "2026-10-23").set_index("data")

    assert r.loc["2026-10-20", "problema"] == ""          # ausente nos dois lados
    assert r.loc["2026-10-21", "problema"] == ""          # tudo certo
    assert "duplicado" in r.loc["2026-10-22", "problema"]
    assert "contagem" in r.loc["2026-10-23", "problema"]  # 2 contra 5
