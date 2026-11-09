"""Testes da limpeza com um conjunto pequeno de viagens inventadas.

Cada viagem foi construída para cair em exatamente um motivo (ou nenhum).
"""
import sys
from pathlib import Path

import pandas as pd

SRC = Path(__file__).resolve().parents[1] / "src"
sys.path.insert(0, str(SRC))
sys.path.insert(0, str(SRC / "limpeza"))
from limpar_viagens import funil, limpar  # noqa: E402

SHAPES = pd.DataFrame({
    "shape_id": ["A"], "rotas_gtfs": ["R1"], "route_type": [700],
    "n_trips_modelo": [1], "comp_shape_m": [10_000],
    "comp_ultima_parada_m": [10_000], "n_paradas": [30],
})


def v(id_viagem, veic, partida, chegada, data="2026-10-21", shape="A",
      rota="R1", dist=10.0):
    return {"data": data, "id_viagem": id_viagem,
            "datetime_partida": pd.Timestamp(partida) if partida else pd.NaT,
            "datetime_chegada": pd.Timestamp(chegada) if chegada else pd.NaT,
            "consorcio": "c", "sistema": "SPPO", "tipo_dia": "Dia Útil",
            "servico": "100", "route_id": rota, "trip_id": "",
            "shape_id": shape, "sentido": "I", "id_veiculo": veic,
            "distancia_planejada": dist}


def montar():
    d = "2026-10-21"
    return pd.DataFrame([
        v("ok1", "X", f"{d} 06:00", f"{d} 07:00"),                 # usável
        v("ok2", "X", f"{d} 07:10", f"{d} 08:00"),                 # usável
        v("neg", "Y", f"{d} 09:00", f"{d} 08:59"),                 # duração <= 0
        v("nul", "Y", None, f"{d} 10:00"),                         # data nula
        v("ele", "Z", "2026-10-25 08:00", "2026-10-25 09:00",
          data="2026-10-25"),                                      # eleição
        v("aus", "W", f"{d} 08:00", f"{d} 09:00", shape="Q"),      # shape fora do GTFS
        v("rot", "W", f"{d} 10:00", f"{d} 11:00", rota="R9"),      # outra rota
        v("dis", "W", f"{d} 12:00", f"{d} 13:00", dist=11.5),      # +15% distância
        v("s1", "K", f"{d} 14:00", f"{d} 15:00"),                  # par sobreposto
        v("s2", "K", f"{d} 14:30", f"{d} 15:30"),                  # par sobreposto
        v("k3", "K", f"{d} 16:00", f"{d} 17:00"),                  # depois do par: ok
    ])


def test_motivos():
    r = limpar(montar(), SHAPES).set_index("id_viagem")["motivo_exclusao"]
    assert r["ok1"] == "" and r["ok2"] == "" and r["k3"] == ""
    assert r["neg"] == r["nul"] == "registro_invalido"
    assert r["ele"] == "dia_excluido"
    assert r["aus"] == r["rot"] == r["dis"] == "trajeto_incompativel"
    assert r["s1"] == r["s2"] == "sobreposicao_veiculo"


def test_colunas_derivadas():
    r = limpar(montar(), SHAPES).set_index("id_viagem")
    assert r.loc["ok1", "duracao_min"] == 60
    assert r.loc["ok1", "periodo"] == "pico_manha"
    assert r.loc["k3", "periodo"] == "pico_tarde"


def test_funil_soma():
    f = funil(limpar(montar(), SHAPES))
    assert f["restantes"].iloc[-1] == 3
    assert f["removidas"].sum() == 11 - 3


def test_exclusao_por_sistema():
    d = "2026-10-18"
    df = pd.DataFrame([v("rio", "A1", f"{d} 08:00", f"{d} 09:00", data=d),
                       v("sppo", "B1", f"{d} 08:00", f"{d} 09:00", data=d)])
    df.loc[0, "sistema"] = "RIO"
    r = limpar(df, SHAPES).set_index("id_viagem")["motivo_exclusao"]
    assert r["rio"] == "dia_excluido" and r["sppo"] == ""
