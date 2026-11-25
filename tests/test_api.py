"""Testes da API. Precisam de fastapi e httpx (requirements.txt); sem eles,
são pulados."""
import sys
from pathlib import Path

import pytest

pytest.importorskip("fastapi")
pytest.importorskip("httpx")
from fastapi.testclient import TestClient  # noqa: E402

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "api"))
import app as api  # noqa: E402

from conftest import PARADAS  # noqa: E402


@pytest.fixture
def cliente(motor_brinquedo):
    api.usar_motor(motor_brinquedo)
    return TestClient(api.app)


def test_saude(cliente):
    r = cliente.get("/v1/saude")
    assert r.status_code == 200 and r.json()["dados_ate"] == "2026-10-23"


def test_rotas(cliente):
    (olat, olon), (dlat, dlon) = PARADAS["A1"], PARADAS["C1"]
    r = cliente.get("/v1/rotas", params={
        "origem_lat": olat, "origem_lon": olon, "destino_lat": dlat,
        "destino_lon": dlon, "hora": "2026-11-04T08:00"})
    assert r.status_code == 200
    assert [o["linha"] for o in r.json()["opcoes"]] == ["100", "200"]


def test_hora_com_fuso_e_convertida(cliente):
    # 11:00 UTC = 08:00 em Brasília
    (olat, olon), (dlat, dlon) = PARADAS["A1"], PARADAS["C1"]
    r = cliente.get("/v1/rotas", params={
        "origem_lat": olat, "origem_lon": olon, "destino_lat": dlat,
        "destino_lon": dlon, "hora": "2026-11-04T11:00+00:00"})
    assert r.json()["opcoes"][0]["horario_embarque"] == "08:06"


def test_coordenada_fora_do_rio(cliente):
    r = cliente.get("/v1/rotas", params={
        "origem_lat": -23.55, "origem_lon": -46.63,      # São Paulo
        "destino_lat": -22.91, "destino_lon": -43.20})
    assert r.status_code == 422


def test_resumo_endereco():
    d = {"address": {"road": "Rua Barata Ribeiro", "house_number": "391",
                     "suburb": "Copacabana", "city": "Rio de Janeiro"},
         "display_name": "391, Rua Barata Ribeiro, Copacabana, Rio de Janeiro"}
    assert api.resumo_endereco(d) == "Rua Barata Ribeiro, 391, Copacabana"
    assert api.resumo_endereco({"address": {"suburb": "Méier"}}) == "Méier"
    assert api.resumo_endereco({"display_name": "Praça XV, Centro, Rio"}) == "Praça XV, Centro"


def test_endereco_usa_cache(cliente, monkeypatch):
    chamadas = []

    def falso(url):
        chamadas.append(url)
        return {"address": {"road": "Rua Dias da Cruz", "suburb": "Méier"}}

    monkeypatch.setattr(api, "_nominatim", falso)
    api._cache.clear()
    for _ in range(2):
        r = cliente.get("/v1/endereco", params={"lat": -22.9021, "lon": -43.2799})
        assert r.status_code == 200 and r.json()["endereco"] == "Rua Dias da Cruz, Méier"
    assert len(chamadas) == 1


def test_tempo_real_sem_feed(cliente, tmp_path):
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "tempo_real"))
    from onibus import TempoReal

    def falha():
        raise OSError("sem rede")
    api.usar_tempo_real(TempoReal(api.motor(), tmp_path, baixar=falha))
    r = cliente.get("/v1/tempo-real/proximo", params={"shape_id": "S1", "stop_id": "B"})
    assert r.status_code == 200
    assert r.json()["status"] == "indisponivel" and "SMTR" in r.json()["fonte"]
