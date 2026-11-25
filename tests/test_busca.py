"""Testes do motor de busca com o modelo de brinquedo de conftest.py.

Contas esperadas para A1 -> C1, quarta-feira 04/11/2026 às 08:00:
  S1 (frequente): caminhada 0, espera estimada 6, ônibus 1,0 x 20 = 20 -> 26 min
  S3 (circular, pouco frequente): A1 está a 25% do trajeto, então o ônibus que
     passa em A1 às 08:00 teria saído às 07:50; a próxima saída da grade
     depois disso é 08:30 -> espera 40; ônibus 0,75 x 40 = 30 -> 70 min
  S2 vai no sentido contrário e não pode aparecer.
"""
from datetime import date, datetime

import pandas as pd
import pytest

from conftest import PARADAS
from motor import haversine_m, hhmm, minutos_caminhada, tipo_dia

A1, C1 = PARADAS["A1"], PARADAS["C1"]
QUARTA_8H = datetime(2026, 11, 4, 8, 0)


def test_haversine_e_caminhada():
    d = haversine_m(-22.90, -43.20, -22.91, -43.20)
    assert d == pytest.approx(1111.95, abs=0.5)        # 0,01 grau de latitude
    assert minutos_caminhada(500) == pytest.approx(500 * 1.3 / 1.25 / 60)


def test_tipo_de_dia_com_feriado():
    f = {"2026-11-02"}
    assert tipo_dia(date(2026, 11, 4), f) == "Dia Útil"
    assert tipo_dia(date(2026, 11, 7), f) == "Sabado"
    assert tipo_dia(date(2026, 11, 8), f) == "Domingo"
    assert tipo_dia(date(2026, 11, 2), f) == "Domingo"     # feriado


def test_hhmm_passa_da_meia_noite():
    assert hhmm(8 * 3600 + 6 * 60) == "08:06"
    assert hhmm(24 * 3600 + 15 * 60) == "00:15"


def test_ordem_sentido_e_circular(motor_brinquedo):
    r = motor_brinquedo.rotas(*A1, *C1, QUARTA_8H)
    linhas = [(o["linha"], o["sentido"]) for o in r["opcoes"]]
    assert linhas == [("100", "I"), ("200", "C")]          # S2 (volta) fora
    s1, s3 = r["opcoes"]
    assert (s1["espera_min"], s1["metodo_espera"]) == (6, "estimada")
    assert (s1["tempo_veiculo_min"], s1["total_min"]) == (20, 26)
    assert s1["tempo_veiculo_faixa_min"] == [18, 24]
    assert (s1["horario_embarque"], s1["chegada_estimada"]) == ("08:06", "08:26")
    assert (s3["espera_min"], s3["metodo_espera"]) == (40, "horario")
    assert (s3["tempo_veiculo_min"], s3["total_min"]) == (30, 70)
    assert s3["proximas_saidas"] == ["08:40"]   # sai 08:30, passa em A1 08:40
    assert s3["embarque"]["stop_id"] == "A1" and s3["desembarque"]["stop_id"] == "C1"
    assert r["consulta"]["tipo_dia"] == "Dia Útil" and r["mensagem"] is None


def test_geometria_vai_do_embarque_ao_desembarque(motor_brinquedo):
    g = motor_brinquedo.rotas(*A1, *C1, QUARTA_8H)["opcoes"][0]["geometria"]
    assert g[0] == [A1[0], A1[1]] and g[-1] == [C1[0], C1[1]]
    assert len(g) >= 3


def test_sem_mais_saidas_da_linha_pouco_frequente(motor_brinquedo):
    r = motor_brinquedo.rotas(*A1, *C1, datetime(2026, 11, 4, 9, 0))
    assert [o["linha"] for o in r["opcoes"]] == ["100"]    # S3 já não sai mais


def test_feriado_sem_historico_de_domingo(motor_brinquedo):
    r = motor_brinquedo.rotas(*A1, *C1, datetime(2026, 11, 2, 8, 0))
    assert r["opcoes"] == [] and "domingo" in r["mensagem"]


def test_origem_sem_parada_por_perto(motor_brinquedo):
    r = motor_brinquedo.rotas(-22.95, -43.20, *C1, QUARTA_8H)
    assert r["opcoes"] == [] and "origem" in r["mensagem"]


def test_caminhada_ate_a_parada(motor_brinquedo):
    # origem 300 m ao norte de A1: caminhada de 300 x 1,3 / 1,25 / 60 = 5,2 min
    r = motor_brinquedo.rotas(A1[0] + 300 / 111195, A1[1], *C1, QUARTA_8H)
    s1 = r["opcoes"][0]
    assert s1["caminhada_inicial_m"] == pytest.approx(300, abs=1)
    assert s1["caminhada_inicial_min"] == 5
    assert s1["aviso_caminhada"] is False


def test_linha_frequente_fora_do_horario_de_operacao(motor_brinquedo):
    # 23:00: S1 é frequente, mas não costuma operar nessa hora e a grade acaba
    # às 21:50; S3 também não sai mais -> nenhuma opção
    r = motor_brinquedo.rotas(*A1, *C1, datetime(2026, 11, 4, 23, 0))
    assert r["opcoes"] == [] and r["mensagem"]


def test_proximas_saidas_sem_repeticao(motor_brinquedo):
    from motor import Motor
    from conftest import modelo_brinquedo
    t, meta = modelo_brinquedo()
    g = t["grades"]
    t["grades"] = pd.concat([g, g[g["shape_id"] == "S1"]])   # tudo duplicado
    r = Motor(t, meta).rotas(*A1, *C1, QUARTA_8H)
    prox = r["opcoes"][0]["proximas_saidas"]
    assert prox == ["08:00", "08:10", "08:20"]


def test_amplia_raio_quando_nao_ha_linha_direta():
    # Destino a 55 m de uma parada D que só é servida por uma linha que
    # começa nela (inútil saindo de A1) e a ~500 m de C1. Com 500 m não há
    # linha direta; com 1.000 m a linha 100 (S1) chega a C1.
    from motor import Motor
    from conftest import modelo_brinquedo
    t, meta = modelo_brinquedo()
    d_lat, d_lon = -22.9150, -43.2000
    t["padroes"] = pd.concat([t["padroes"], pd.DataFrame([
        {"shape_id": "S4", "ordem": 0, "stop_id": "D", "s_m": 0.0,
         "frac_dist": 0.0, "comprimento_total_m": 600.0, "stop_name": "Parada D",
         "lat": d_lat, "lon": d_lon},
        {"shape_id": "S4", "ordem": 1, "stop_id": "C1", "s_m": 600.0,
         "frac_dist": 1.0, "comprimento_total_m": 600.0, "stop_name": "Parada C1",
         "lat": C1[0], "lon": C1[1]}])], ignore_index=True)
    destino = (-22.91455, -43.2000)        # ~505 m de C1, ~50 m de D
    r = Motor(t, meta).rotas(*A1, *destino, QUARTA_8H)
    assert [o["linha"] for o in r["opcoes"]][0] == "100"
    s1 = r["opcoes"][0]
    assert s1["desembarque"]["stop_id"] == "C1"
    assert 500 < s1["caminhada_final_m"] < 520
    assert r["mensagem"] is None


def test_raio_de_1500_so_sem_nenhuma_opcao(motor_brinquedo):
    # destino 1.300 m ao sul de C1 (a última parada): nada a 1.000 m; no degrau de 1.500 m
    # aparece o 100 (com aviso de caminhada longa)
    destino = (C1[0] - 1300 / 111195, C1[1])
    r = motor_brinquedo.rotas(*A1, *destino, QUARTA_8H)
    assert r["raio_ampliado_m"] == 1500
    assert r["opcoes"][0]["linha"] == "100"
    assert r["opcoes"][0]["aviso_caminhada"]
    # 2.000 m: passa do último degrau
    longe = (C1[0] - 2000 / 111195, C1[1])
    r = motor_brinquedo.rotas(*A1, *longe, QUARTA_8H)
    assert r["opcoes"] == [] and "1500 m do destino" in r["mensagem"]
    # busca normal não ganha o campo
    assert "raio_ampliado_m" not in motor_brinquedo.rotas(*A1, *C1, QUARTA_8H)



def test_sem_parada_explica_cobertura_municipal(motor_brinquedo):
    # sem parada a 1.500 m: a mensagem lembra que só a rede municipal está nos dados
    longe = (C1[0] - 2000 / 111195, C1[1])
    r = motor_brinquedo.rotas(*A1, *longe, QUARTA_8H)
    assert r["opcoes"] == [] and r["opcoes_baldeacao"] == []
    assert r["mensagem"].startswith("Nenhuma parada de ônibus municipal a até 1500 m do destino.")
    assert "só os ônibus municipais do Rio de Janeiro" in r["mensagem"]
    r = motor_brinquedo.rotas(*longe, *A1, QUARTA_8H)
    assert "1500 m da origem" in r["mensagem"]


def test_padrao_da_linha(motor_brinquedo):
    # S1: intervalo de 10 min (6 ônibus/h) das 6h às 21h, CV 0 -> regular
    r = motor_brinquedo.rotas(*A1, *C1, QUARTA_8H)
    p = r["opcoes"][0]["padrao_linha"]
    assert p["regularidade"] == "regular" and p["intervalo_min"] == 10
    assert p["hora"] == 8          # hora de referência da regularidade (saída do início da linha)
    assert len(p["onibus_por_hora"]) == 24
    assert p["onibus_por_hora"][8] == 6 and p["onibus_por_hora"][3] == 0
    assert p["onibus_por_hora"][21] == 6 and p["onibus_por_hora"][22] == 0  # fora da operação


def test_padrao_da_linha_classifica_pelo_cv(motor_brinquedo):
    m = motor_brinquedo
    for cv, esperado in [(0.5, "regular"), (0.8, "pouco_regular"), (1.3, "irregular")]:
        m._esp_hora[("S1", "Dia Útil", 8)] = (10.0, cv)
        assert m.padrao_linha("S1", "Dia Útil", 8)["regularidade"] == esperado
    # hora sem observações suficientes: sem classificação, mas com o perfil do dia
    p = m.padrao_linha("S1", "Dia Útil", 3)
    assert p["regularidade"] is None and any(p["onibus_por_hora"])
    assert m.padrao_linha("S2", "Dia Útil", 8) is None      # S2 sem dados de intervalo


def test_variabilidade_do_tempo(motor_brinquedo):
    m = motor_brinquedo
    m._lim_var = (0.2, 0.5)                       # quartis fixos para o teste
    assert m.variabilidade(20, 19, 22, 3) == "estavel"      # faixa 15% da mediana
    assert m.variabilidade(20, 16, 24, 8) == "normal"       # 40%
    assert m.variabilidade(20, 14, 26, 12) == "alta"        # 60% e 12 min de faixa
    assert m.variabilidade(20, 14, 26, 3) == "normal"       # 60%, mas só 3 min no trecho
    r = m.rotas(*A1, *C1, QUARTA_8H)
    assert r["opcoes"][0]["variabilidade"] in {"estavel", "normal", "alta"}


def test_tempo_no_onibus_por_hora(motor_brinquedo):
    r = motor_brinquedo.rotas(*A1, *C1, QUARTA_8H)
    op = r["opcoes"][0]                      # opção direta: campos do trecho no próprio item
    t = op["padrao_linha"]["tempo_por_hora"]
    assert len(t) == 24
    assert t[8] is not None and abs(t[8] - op["tempo_veiculo_min"]) <= 1   # mesma hora, mesmo tempo
    assert t[3] is None                                               # sem viagens às 3h


def test_tempo_com_folga_aproxima_p90_pelo_p75(motor_brinquedo):
    # S1 inteiro: mediana 20, p75 24 -> p90 ~ 20 + 1,9 x 4 = 27,6 no ônibus;
    # espera estimada 6 com CV 0 (ônibus regulares) -> 1,8 x 6 = 10,8 num dia ruim
    s1 = motor_brinquedo.rotas(*A1, *C1, QUARTA_8H)["opcoes"][0]
    assert s1["total_min"] == 26
    assert s1["tempo_veiculo_folga_min"] == 28
    assert s1["espera_folga_min"] == 11
    assert s1["total_folga_min"] == 38


def test_tempo_com_folga_usa_p90_real_quando_publicado():
    from motor import Motor
    from conftest import modelo_brinquedo
    t, meta = modelo_brinquedo()
    for n in ("hora", "periodo", "dia"):
        t[f"tempos_{n}"] = t[f"tempos_{n}"].assign(p90=30.0)
    s1 = Motor(t, meta).rotas(*A1, *C1, QUARTA_8H)["opcoes"][0]
    assert s1["tempo_veiculo_folga_min"] == 30
    assert s1["total_folga_min"] == 41          # 10,8 + 30


def test_chegar_ate_da_hora_de_sair(motor_brinquedo):
    alvo = datetime(2026, 11, 4, 9, 0)
    r = motor_brinquedo.chegar_ate(*A1, *C1, alvo)
    assert r["consulta"]["chegar_ate"] == "2026-11-04T09:00"
    s1 = next(o for o in r["opcoes"] if o["linha"] == "100")
    assert s1["sair_com_folga"] == "08:22"      # 09:00 - 38 min
    assert s1["sair_tipico"] == "08:34"         # 09:00 - 26 min
    folgas = [o["total_folga_min"] for o in r["opcoes"]]
    assert folgas == sorted(folgas)             # quem deixa sair mais tarde vem primeiro
