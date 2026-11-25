"""Próximo ônibus em tempo real, com um feed GTFS-RT montado no teste."""
import sys
from datetime import datetime
from pathlib import Path

import pandas as pd

sys.path[:0] = [str(Path(__file__).resolve().parents[1] / "src" / "tempo_real")]
import gtfs_rt  # noqa: E402
from onibus import TempoReal  # noqa: E402

AGORA = datetime(2026, 11, 18, 8, 0).timestamp()      # quarta, 8h (fuso da máquina)
QUANDO = datetime(2026, 11, 18, 8, 0)


def feed(onibus):
    m = gtfs_rt.FeedMessage()
    m.header.timestamp = int(AGORA)
    for i, (rota, sentido, lat, lon, idade) in enumerate(onibus):
        e = m.entity.add(id=str(i))
        v = e.vehicle
        v.trip.route_id = rota
        if sentido is not None:
            v.trip.direction_id = sentido
        v.position.latitude, v.position.longitude = lat, lon
        v.timestamp = int(AGORA - idade)
        v.vehicle.id = f"B{i}"
    return m.SerializeToString()


def tempo_real(motor, onibus, tmp_path):
    (tmp_path / "trips.txt").write_text(
        "trip_id,route_id,direction_id,shape_id\n"
        "t1,R100,0,S1\nt2,R200,0,S2\nt3,R300,0,S3\n")
    return TempoReal(motor, tmp_path, baixar=lambda: feed(onibus), relogio=lambda: AGORA)


def lat_s1(s_m):
    """Latitude do traçado de S1 a s_m metros do início (traçado norte -> sul;
    no traçado de brinquedo, 0,00125 grau a cada 250 m)."""
    return -22.900 - 0.00125 * s_m / 250


def test_proximo_a_caminho(motor_brinquedo, tmp_path):
    lon = float(motor_brinquedo._geo["S1"][1][0])
    tr = tempo_real(motor_brinquedo, [("R100", 0, lat_s1(500), lon, 0),     # 500 m antes de B
                                      ("R100", 0, lat_s1(1500), lon, 0),    # já passou de B
                                      ("R999", 0, lat_s1(900), lon, 0)], tmp_path)  # outra linha
    r = tr.proximo("S1", "B", quando=QUANDO)
    assert r["status"] == "a_caminho" and r["veiculo"] == "B0"
    assert r["falta_m"] == 500
    assert 4 <= r["minutos"] <= 6              # 500 m de 2000 m em 20 min ≈ 5 min
    assert 90 <= r["vel_m_min"] <= 110          # ~100 m/min, a velocidade típica de S1


def test_no_ponto_e_nenhum(motor_brinquedo, tmp_path):
    lon = float(motor_brinquedo._geo["S1"][1][0])
    tr = tempo_real(motor_brinquedo, [("R100", 0, lat_s1(950), lon, 10)], tmp_path)
    assert tr.proximo("S1", "B", quando=QUANDO)["status"] == "no_ponto"
    # posição velha demais é ignorada
    tr = tempo_real(motor_brinquedo, [("R100", 0, lat_s1(500), lon, 600)], tmp_path)
    assert tr.proximo("S1", "B", quando=QUANDO)["status"] == "nenhum"


def test_segundo_onibus_depois_que_a_pessoa_chega(motor_brinquedo, tmp_path):
    lon = float(motor_brinquedo._geo["S1"][1][0])
    tr = tempo_real(motor_brinquedo, [("R100", 0, lat_s1(800), lon, 0),     # ~2 min de B
                                      ("R100", 0, lat_s1(100), lon, 0)], tmp_path)  # ~9 min de B
    r = tr.proximo("S1", "B", apos_min=5, quando=QUANDO)
    assert r["veiculo"] == "B1" and r["status"] == "a_caminho"


def test_feed_fora_do_ar(motor_brinquedo, tmp_path):
    def falha():
        raise OSError("sem rede")
    tr = TempoReal(motor_brinquedo, tmp_path, baixar=falha, relogio=lambda: AGORA)
    assert tr.proximo("S1", "B")["status"] == "indisponivel"


def test_projecao_no_meio_do_segmento(motor_brinquedo, tmp_path):
    lon = float(motor_brinquedo._geo["S1"][1][0])
    tr = tempo_real(motor_brinquedo, [("R100", 0, lat_s1(625), lon, 0)], tmp_path)
    assert tr.proximo("S1", "B", quando=QUANDO)["falta_m"] == 375   # entre os pontos 500 e 750


def test_sentido_errado_fica_de_fora(motor_brinquedo, tmp_path):
    lon = float(motor_brinquedo._geo["S1"][1][0])
    tr = tempo_real(motor_brinquedo, [("R100", 1, lat_s1(500), lon, 0)], tmp_path)
    assert tr.proximo("S1", "B", quando=QUANDO)["status"] == "nenhum"


def test_velocidade_real_do_onibus(motor_brinquedo, tmp_path):
    """Ônibus que andou 200 m em 4 min (50 m/min, bem mais lento que os 100 m/min
    típicos de S1) passa a ter o tempo calculado pela velocidade real."""
    lon = float(motor_brinquedo._geo["S1"][1][0])
    relogio = {"t": AGORA - 240}
    pos = {"s": 300}

    def baixar():
        m = gtfs_rt.FeedMessage()
        m.header.timestamp = int(relogio["t"])
        e = m.entity.add(id="1")
        e.vehicle.trip.route_id, e.vehicle.trip.direction_id = "R100", 0
        e.vehicle.position.latitude, e.vehicle.position.longitude = lat_s1(pos["s"]), lon
        e.vehicle.timestamp, e.vehicle.vehicle.id = int(relogio["t"]), "B0"
        return m.SerializeToString()

    (tmp_path / "trips.txt").write_text("trip_id,route_id,direction_id,shape_id\nt1,R100,0,S1\n")
    tr = TempoReal(motor_brinquedo, tmp_path, baixar=baixar, relogio=lambda: relogio["t"])
    r0 = tr.proximo("S1", "B", quando=QUANDO)               # 1ª vez: só histórico
    assert r0["velocidade"] == "historico" and 6 <= r0["minutos"] <= 8   # 700 m a 100 m/min
    for _ in range(8):                                       # 4 min, posições a cada 30 s
        relogio["t"] += 30
        pos["s"] += 25
        tr.proximo("S1", "B", quando=QUANDO)
    r = tr.proximo("S1", "B", quando=QUANDO)
    assert r["velocidade"] == "gps"
    assert r["falta_m"] == 500 and 9 <= r["minutos"] <= 11    # 500 m a 50 m/min


def test_onibus_parado_nao_da_tempo_infinito(motor_brinquedo, tmp_path):
    lon = float(motor_brinquedo._geo["S1"][1][0])
    relogio = {"t": AGORA - 240}

    def baixar():
        m = gtfs_rt.FeedMessage()
        e = m.entity.add(id="1")
        e.vehicle.trip.route_id, e.vehicle.trip.direction_id = "R100", 0
        e.vehicle.position.latitude, e.vehicle.position.longitude = lat_s1(500), lon
        e.vehicle.timestamp, e.vehicle.vehicle.id = int(relogio["t"]), "B0"
        return m.SerializeToString()

    (tmp_path / "trips.txt").write_text("trip_id,route_id,direction_id,shape_id\nt1,R100,0,S1\n")
    tr = TempoReal(motor_brinquedo, tmp_path, baixar=baixar, relogio=lambda: relogio["t"])
    for _ in range(9):
        tr.proximo("S1", "B", quando=QUANDO)
        relogio["t"] += 30
    r = tr.proximo("S1", "B", quando=QUANDO)
    assert r["status"] == "a_caminho" and r["minutos"] <= 17   # 500 m a 30 m/min no mínimo


def test_acompanhar_um_onibus_e_caminho(motor_brinquedo, tmp_path):
    lon = float(motor_brinquedo._geo["S1"][1][0])
    tr = tempo_real(motor_brinquedo, [("R100", 0, lat_s1(300), lon, 0),
                                      ("R100", 0, lat_s1(800), lon, 0)], tmp_path)
    r = tr.proximo("S1", "B", quando=QUANDO, veiculo="B0", com_caminho=True)
    assert r["veiculo"] == "B0" and r["falta_m"] == 700        # segue B0, não o mais próximo
    assert r["ponto"]["nome"] and len(r["caminho"]) >= 2
    assert abs(r["caminho"][0][0] - lat_s1(300)) < 1e-5        # rastro começa no ônibus
    assert abs(r["caminho"][-1][0] - lat_s1(1000)) < 1e-5      # e termina no ponto B
    tr2 = tempo_real(motor_brinquedo, [("R100", 0, lat_s1(1500), lon, 0)], tmp_path)
    assert tr2.proximo("S1", "B", quando=QUANDO, veiculo="B0")["status"] == "passou"
    tr3 = tempo_real(motor_brinquedo, [], tmp_path)
    assert tr3.proximo("S1", "B", quando=QUANDO, veiculo="B9")["status"] == "perdido"
