"""
Métricas de erro (seção 4.9 do projeto) e comparação entre métodos.

Erro com sinal: e = previsto - real (positivo = superestimou).

Comparação de dois métodos nos MESMOS casos:
  - ganho relativo de MAE = (MAE_base - MAE_metodo) / MAE_base
  - teste de Wilcoxon de postos sinalizados sobre os erros absolutos pareados,
    em duas versões: por caso (como no projeto) e por trajeto (erro absoluto
    médio de cada trajeto). Com centenas de milhares de casos correlacionados,
    a versão por caso dá p ~ 0 para diferenças minúsculas; a versão por
    trajeto trata cada trajeto como uma observação e é a que deve ser usada
    para afirmar que uma diferença é significativa.
  - intervalo de confiança de 95% do ganho por bootstrap por TRAJETO:
    viagens do mesmo trajeto são correlacionadas (mesmo trânsito, mesma
    linha), então reamostrar viagens isoladas daria um intervalo estreito
    demais. Reamostram-se trajetos inteiros.
"""

import numpy as np
import pandas as pd
from scipy.stats import wilcoxon


def metricas(prev: pd.Series, real: pd.Series) -> dict:
    e = (prev - real).to_numpy(dtype=float)
    a = np.abs(e)
    return {
        "n": len(e),
        "MAE": a.mean(),
        "MdAE": np.median(a),
        "P90": np.percentile(a, 90),
        "vies": e.mean(),
        "pct_ate_5min": 100 * (a <= 5).mean(),
        "pct_ate_10min": 100 * (a <= 10).mean(),
    }


def tabela_metricas(df: pd.DataFrame, metodos: list[str], real: str,
                    por: str | None = None) -> pd.DataFrame:
    """Uma linha por método (e por estrato, se `por` for dado)."""
    grupos = [("todos", df)] if por is None else df.groupby(por, observed=True)
    linhas = []
    for nome, g in grupos:
        for m in metodos:
            linhas.append({"estrato": nome, "metodo": m,
                           **metricas(g[f"pred_{m}"], g[real])})
    t = pd.DataFrame(linhas)
    if por is None:
        t = t.drop(columns="estrato")
    return t.round(3)


def comparar(df: pd.DataFrame, base: str, metodo: str, real: str,
             cluster: str = "shape_id", n_boot: int = 1000,
             semente: int = 42) -> dict:
    ab = (df[f"pred_{base}"] - df[real]).abs().to_numpy()
    am = (df[f"pred_{metodo}"] - df[real]).abs().to_numpy()
    mae_b, mae_m = ab.mean(), am.mean()
    dif = ab - am
    p = wilcoxon(dif[dif != 0]).pvalue if (dif != 0).sum() > 0 else 1.0

    s = (pd.DataFrame({"c": df[cluster].to_numpy(), "ab": ab, "am": am})
         .groupby("c")[["ab", "am"]].agg(["sum", "mean"]))
    dm = (s[("ab", "mean")] - s[("am", "mean")]).to_numpy()
    p_traj = (wilcoxon(dm[dm != 0]).pvalue
              if (dm != 0).sum() >= 2 else 1.0)
    s = s.xs("sum", axis=1, level=1)
    sb, sm = s["ab"].to_numpy(), s["am"].to_numpy()
    rng = np.random.default_rng(semente)
    idx = rng.integers(0, len(s), size=(n_boot, len(s)))
    g = (sb[idx].sum(1) - sm[idx].sum(1)) / sb[idx].sum(1)
    return {
        "base": base, "metodo": metodo, "n": len(ab),
        "MAE_base": round(mae_b, 3), "MAE_metodo": round(mae_m, 3),
        "ganho_pct": round(100 * (mae_b - mae_m) / mae_b, 2),
        "ic95_inf_pct": round(100 * np.percentile(g, 2.5), 2),
        "ic95_sup_pct": round(100 * np.percentile(g, 97.5), 2),
        "wilcoxon_p_casos": p,
        "n_trajetos": len(s),
        "wilcoxon_p_trajetos": p_traj,
        "pct_trajetos_metodo_melhor": round(100 * (dm > 0).mean(), 1),
        "pct_casos_metodo_melhor": round(100 * (dif > 0).mean(), 1),
    }


def faixas(serie: pd.Series, nomes: list[str]) -> pd.Series:
    """Divide em faixas de mesmo tamanho (tercis, se forem 3 nomes)."""
    return pd.qcut(serie, len(nomes), labels=nomes, duplicates="drop").astype(str)
