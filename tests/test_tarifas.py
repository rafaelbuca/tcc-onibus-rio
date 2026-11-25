"""Preço das passagens a partir das tarifas do GTFS."""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src" / "busca"))
from tarifas import Tarifas  # noqa: E402


def gtfs(tmp_path):
    (tmp_path / "fare_attributes.txt").write_text(
        "fare_id,price,currency_type,payment_method,transfers,agency_id,transfer_duration\n"
        "BUC_IN,5.00,BRL,0,1,22003,10800\n"
        "EXEC_B_IN,21.65,BRL,0,0,22003,\n"
        "BRT,5.00,BRL,1,,20001,\n")
    (tmp_path / "fare_rules.txt").write_text(
        "fare_id,route_id,agency_id\nBUC_IN,R1,\nBUC_IN,R2,\nEXEC_B_IN,R3,\nBRT,R4,\n")
    (tmp_path / "routes.txt").write_text(
        "route_id,route_short_name\nR1,457\nR2,107\nR3,2342\nR4,10\n")
    return Tarifas(tmp_path)


def test_direta_e_executiva(tmp_path):
    t = gtfs(tmp_path)
    assert t.da_opcao(["457"])["total"] == 5.0
    e = t.da_opcao(["2342"])
    assert e["total"] == 21.65 and e["executiva"] is True


def test_troca_com_bilhete_unico(tmp_path):
    t = gtfs(tmp_path)
    r = t.da_opcao(["457", "107"], ["08:00", "08:40"])
    assert r["integracao"] is True and r["total"] == 5.0 and r["sem_integracao"] == 10.0


def test_troca_sem_integracao(tmp_path):
    t = gtfs(tmp_path)
    assert t.da_opcao(["457", "2342"], ["08:00", "08:30"])["total"] == 26.65   # executiva
    assert t.da_opcao(["457", "10"], ["08:00", "08:30"])["integracao"] is False  # BRT
    fora = t.da_opcao(["457", "107"], ["08:00", "11:30"])                        # > 3 h
    assert fora["integracao"] is False and fora["total"] == 10.0


def test_linha_sem_tarifa_e_aplicar(tmp_path):
    t = gtfs(tmp_path)
    assert t.da_opcao(["999"]) is None
    resp = {"opcoes": [{"linha": "457"}, {"linha": "999"}],
            "opcoes_baldeacao": [{"trechos": [{"linha": "457", "horario_embarque": "08:00"},
                                              {"linha": "107", "horario_embarque": "08:30"}]}]}
    t.aplicar(resp)
    assert resp["opcoes"][0]["tarifa"]["total"] == 5.0 and "tarifa" not in resp["opcoes"][1]
    assert resp["opcoes_baldeacao"][0]["tarifa"]["integracao"] is True


def test_gtfs_do_projeto():
    pasta = Path(__file__).resolve().parents[1] / "data" / "raw" / "gtfs_2026_09"
    if not (pasta / "fare_attributes.txt").exists():
        import pytest
        pytest.skip("sem o GTFS")
    t = Tarifas(pasta)
    assert t.da_linha("457")["preco"] == 5.0 and t.da_linha("457")["integra"]
