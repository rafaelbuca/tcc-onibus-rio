"""Tempo programado (tabela do GTFS) de um trecho, para o "programado × real"."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "busca"))
from programado import Programado  # noqa: E402


def _gtfs(pasta: Path) -> Path:
    # Trajeto X circular: P1 -> P2 -> P3 -> P1. De manhã (8h, duas viagens) é
    # mais rápido que no fim da tarde (18h).
    (pasta / "trips.txt").write_text(
        "trip_id,route_id,shape_id\nm1,R,X\nm2,R,X\nt1,R,X\n", encoding="utf-8")
    linhas = ["trip_id,stop_sequence,stop_id,arrival_time,departure_time"]
    for trip, ini, tempos in [("m1", "08:00", (0, 5, 12, 20)), ("m2", "08:10", (0, 5, 12, 20)),
                              ("t1", "18:00", (0, 8, 18, 30))]:
        h, m = map(int, ini.split(":"))
        for seq, (stop, t) in enumerate(zip(["P1", "P2", "P3", "P1"], tempos)):
            mm = m + t
            hora = f"{h + mm // 60:02d}:{mm % 60:02d}:00"
            linhas.append(f"{trip},{seq},{stop},{hora},{hora}")
    (pasta / "stop_times.txt").write_text("\n".join(linhas) + "\n", encoding="utf-8")
    return pasta


def test_trecho_programado_por_hora(tmp_path):
    p = Programado(_gtfs(tmp_path))
    assert p.trecho_min("X", "P1", "P3", 8) == 12
    assert p.trecho_min("X", "P1", "P3", 18) == 18
    assert p.trecho_min("X", "P1", "P3", 12) == 12      # hora sem viagem: a mais próxima (8h)
    assert p.trecho_min("X", "P3", "P1", 8) == 8        # circular: P1 depois de P3
    assert p.trecho_min("X", "P3", "P2", 8) is None     # P2 não vem depois de P3
    assert p.trecho_min("Y", "P1", "P3", 8) is None     # trajeto desconhecido


def test_aplicar_poe_tempo_programado_no_trecho(tmp_path):
    p = Programado(_gtfs(tmp_path))
    resp = {"opcoes": [{"shape_id": "X", "horario_embarque": "18:05",
                        "embarque": {"stop_id": "P1"}, "desembarque": {"stop_id": "P3"}}],
            "opcoes_baldeacao": [{"trechos": [
                {"shape_id": "X", "horario_embarque": "08:01",
                 "embarque": {"stop_id": "P2"}, "desembarque": {"stop_id": "P3"}},
                {"shape_id": "Z", "horario_embarque": "08:20",
                 "embarque": {"stop_id": "A"}, "desembarque": {"stop_id": "B"}}]}]}
    p.aplicar(resp)
    assert resp["opcoes"][0]["tempo_programado_min"] == 18
    tr = resp["opcoes_baldeacao"][0]["trechos"]
    assert tr[0]["tempo_programado_min"] == 7 and "tempo_programado_min" not in tr[1]


def test_sem_gtfs_nao_quebra(tmp_path):
    p = Programado(tmp_path)
    assert p.trecho_min("X", "P1", "P3", 8) is None
    assert p.aplicar({"opcoes": []}) == {"opcoes": []}
