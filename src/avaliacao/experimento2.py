"""
Experimento 2: erro da previsão do TEMPO DE ESPERA no terminal (seção 9.3).

Em cada dia de teste D, simulam-se passageiros chegando ao terminal de cada
trajeto a cada 10 minutos, da primeira à última partida do dia, só nas horas
em que o trajeto costuma operar (definidas pelo treino, sem olhar D). A espera real
é o tempo até a próxima partida realizada. As previsões G0, G1 e G2 usam só
dados anteriores a D (ver estimativas/espera.py).

Uso (na raiz do repositório):
  python src/avaliacao/experimento2.py

Saídas em data/processed/exp2/:
  predicoes.parquet, cobertura.csv, metricas.csv, comparacoes.csv,
  estratos.csv (por período, tipo de dia, regularidade, frequência e sistema)
"""

import argparse
import sys
import time
from pathlib import Path

import pandas as pd

SRC = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(SRC), str(SRC / "estimativas"), str(SRC / "avaliacao")]
import config  # noqa: E402
from contexto import carregar_usaveis, janela_treino  # noqa: E402
from espera import (horas_operacao, intervalos, passageiros,  # noqa: E402
                    prever_espera, tabelas_espera)
from metricas import comparar, faixas, tabela_metricas  # noqa: E402

METODOS = ["G0", "G1", "G2"]


def rodar(df: pd.DataFrame, prog: pd.DataFrame,
          dias: list[str] = config.DIAS_TESTE,
          janela: int = config.JANELA_DIAS,
          n_min: int = config.N_MIN) -> pd.DataFrame:
    partes = []
    sistema = df.groupby("shape_id")["sistema"].agg(lambda s: s.mode().iat[0])
    for dia in dias:
        t0 = time.time()
        treino = janela_treino(df, dia, janela)
        hoje = df[df["data"] == dia]
        if hoje.empty:
            print(f"  {dia}: sem viagens, pulado")
            continue
        todos = len(passageiros(hoje))
        pax = passageiros(hoje, horas_op=horas_operacao(treino))
        prev = prever_espera(pax, treino, prog, n_min)
        # regularidade (CV) e frequência (intervalo médio) do trajeto no treino
        cv = (tabelas_espera(intervalos(treino))["dia"]
              [["shape_id", "tipo_dia", "cv", "media"]]
              .rename(columns={"media": "intervalo_medio"}))
        r = pd.concat([pax, prev], axis=1).merge(
            cv, on=["shape_id", "tipo_dia"], how="left")
        r["sistema"] = r["shape_id"].map(sistema)
        partes.append(r)
        print(f"  {dia}: {len(pax):,} passageiros simulados em "
              f"{pax['shape_id'].nunique()} trajetos ({todos - len(pax):,} "
              f"fora das horas de operação)  [{time.time() - t0:.1f}s]")
    return pd.concat(partes, ignore_index=True)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--viagens", type=Path,
                    default=Path("data/processed/viagens_limpas.parquet"))
    ap.add_argument("--prog", type=Path,
                    default=Path("data/processed/programacao_gtfs.parquet"))
    ap.add_argument("--saida", type=Path, default=Path("data/processed/exp2"))
    a = ap.parse_args()

    print("Lendo dados...")
    df = carregar_usaveis(a.viagens)
    prog = pd.read_parquet(a.prog)

    print("\nWalk-forward:")
    pred = rodar(df, prog)

    cob = pd.DataFrame({m: [100 * pred[f"pred_{m}"].notna().mean()]
                        for m in METODOS}).round(2)
    cob["G0_janela_exata"] = round(100 * pred["gtfs_exato_G0"].mean(), 2)
    comum = pred.dropna(subset=[f"pred_{m}" for m in METODOS] + ["cv"]).copy()
    comum["regularidade"] = faixas(comum["cv"],
                                   ["regular", "intermediaria", "irregular"])
    comum["frequencia"] = faixas(comum["intervalo_medio"],
                                 ["alta", "media", "baixa"])

    met = tabela_metricas(comum, METODOS, "espera_real")
    comp = pd.DataFrame([comparar(comum, b, m, "espera_real")
                         for b, m in [("G0", "G1"), ("G0", "G2"), ("G1", "G2")]])
    est = pd.concat([
        tabela_metricas(comum, METODOS, "espera_real", por=c).assign(dimensao=c)
        for c in ["periodo", "tipo_dia", "regularidade", "frequencia",
                  "sistema"]])

    a.saida.mkdir(parents=True, exist_ok=True)
    pred.to_parquet(a.saida / "predicoes.parquet", index=False)
    cob.to_csv(a.saida / "cobertura.csv", index=False)
    met.to_csv(a.saida / "metricas.csv", index=False)
    comp.to_csv(a.saida / "comparacoes.csv", index=False)
    est.to_csv(a.saida / "estratos.csv", index=False)

    pd.set_option("display.width", 140)
    print(f"\n=== Cobertura (% dos {len(pred):,} passageiros com previsão)")
    print(cob.to_string(index=False))
    print(f"\n=== Métricas no conjunto comum ({len(comum):,}), em minutos")
    print(met.to_string(index=False))
    print(f"Espera real: média {comum['espera_real'].mean():.1f} min, "
          f"mediana {comum['espera_real'].median():.1f} min")
    print("\n=== Comparações (ganho do método sobre a base)")
    print(comp.to_string(index=False))
    for dim, ordem, titulo in [
            ("regularidade", ["regular", "intermediaria", "irregular"],
             "regularidade dos intervalos (CV)"),
            ("frequencia", ["alta", "media", "baixa"],
             "frequência (intervalo médio no treino)")]:
        print(f"\n=== MAE por {titulo}")
        print(est[est["dimensao"] == dim].pivot(
            index="estrato", columns="metodo", values="MAE")
            .reindex(ordem).to_string())
    faixa = comum.groupby("frequencia")["intervalo_medio"].agg(["min", "max"])
    print("Faixas de intervalo médio (min): " + ", ".join(
        f"{k} {v['min']:.0f}-{v['max']:.0f}" for k, v in
        faixa.reindex(["alta", "media", "baixa"]).iterrows()))
    print("\n=== Correlação entre CV e intervalo médio (por trajeto): "
          f"{comum.groupby('shape_id')[['cv', 'intervalo_medio']].mean().corr().iloc[0, 1]:.2f}")


if __name__ == "__main__":
    main()
