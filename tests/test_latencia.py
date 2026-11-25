"""O script de latência roda sobre o modelo de brinquedo e resume certo."""
from conftest import PARADAS
from latencia import medir, resumo


def test_medir_e_resumir(motor_brinquedo):
    cen = [("A1 -> C1", PARADAS["A1"], PARADAS["C1"])]
    df = medir(motor_brinquedo, cenarios=cen, repeticoes=3)
    assert len(df) == 3 * 2                          # 3 repetições x 2 horários
    assert (df["ms"] > 0).all()
    r = resumo(df)
    assert list(r["cenario"]) == ["A1 -> C1", "A1 -> C1"]
    assert {"mediana_ms", "p95_ms", "max_ms", "diretas", "trocas"} <= set(r.columns)
