"""
Experimento 1: erro da previsão da DURAÇÃO da viagem completa (seção 9.2).

Walk-forward: para cada dia de teste D (config.DIAS_TESTE), todas as
estimativas usam só as viagens dos 56 dias anteriores a D. A unidade de teste
é cada viagem usável realizada em D; o alvo é a duração real.

Métodos: B0, B1, B2 (linhas de base) e P (proposto), ver estimativas/tempos.py.
A comparação usa só as viagens em que TODOS os métodos têm previsão
(conjunto comum); a cobertura de cada método é reportada à parte.

Uso (na raiz do repositório):
  python src/avaliacao/experimento1.py

Saídas em data/processed/exp1/:
  predicoes.parquet   uma linha por viagem de teste com todas as previsões
  cobertura.csv       % de viagens com previsão, por método
  metricas.csv        MAE, MdAE, P90, viés, % até 5 e 10 min, por método
  comparacoes.csv     P contra cada linha de base: ganho, IC 95%, Wilcoxon
  estratos.csv        métricas por período, tipo de dia, extensão, sistema
  por_dia.csv         tamanho do treino e outliers removidos em cada dia
  variacao_horaria.csv  evidência para H1 (variação entre horas do dia)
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
from metricas import comparar, faixas, tabela_metricas  # noqa: E402
from tempos import (prever_linhas_base, prever_proposto,  # noqa: E402
                    remover_outliers, tabelas_tempo)

METODOS = ["B0", "B1", "B2", "P"]


def rodar(df: pd.DataFrame, prog: pd.DataFrame,
          dias: list[str] = config.DIAS_TESTE,
          janela: int = config.JANELA_DIAS,
          n_min: int = config.N_MIN) -> tuple[pd.DataFrame, pd.DataFrame]:
    partes, log = [], []
    for dia in dias:
        t0 = time.time()
        bruto = janela_treino(df, dia, janela)
        treino, n_out = remover_outliers(bruto)
        tabelas = tabelas_tempo(treino)
        casos = df[df["data"] == dia]
        if casos.empty:
            print(f"  {dia}: sem viagens, pulado")
            continue
        p = prever_proposto(casos, tabelas, n_min)
        b = prever_linhas_base(casos, treino, prog)
        partes.append(pd.concat([casos, p, b], axis=1))
        log.append({"dia": dia, "dias_no_treino": bruto["data"].nunique(),
                    "viagens_treino": len(bruto), "outliers_removidos": n_out,
                    "viagens_teste": len(casos),
                    "segundos": round(time.time() - t0, 1)})
        print(f"  {dia}: treino {len(bruto):,} ({n_out:,} outliers), "
              f"teste {len(casos):,}  [{time.time() - t0:.1f}s]")
    return pd.concat(partes, ignore_index=True), pd.DataFrame(log)


def variacao_horaria(df: pd.DataFrame, dia: str, n_min: int) -> pd.DataFrame:
    """H1: em dia útil, quanto a mediana de cada trajeto muda entre as horas."""
    treino, _ = remover_outliers(janela_treino(df, dia))
    h = tabelas_tempo(treino)["hora"]
    h = h[(h["tipo_dia"] == "Dia Útil") & (h["n"] >= n_min)]
    r = h.groupby("shape_id")["mediana"].agg(["min", "max", "size"])
    r = r[r["size"] >= 6]
    r["razao_max_min"] = r["max"] / r["min"]
    r["amplitude_min"] = r["max"] - r["min"]
    return r.reset_index()


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--viagens", type=Path,
                    default=Path("data/processed/viagens_limpas.parquet"))
    ap.add_argument("--prog", type=Path,
                    default=Path("data/processed/programacao_gtfs.parquet"))
    ap.add_argument("--saida", type=Path, default=Path("data/processed/exp1"))
    ap.add_argument("--janela", type=int, default=config.JANELA_DIAS)
    ap.add_argument("--n-min", type=int, default=config.N_MIN)
    a = ap.parse_args()

    print("Lendo dados...")
    df = carregar_usaveis(a.viagens)
    prog = pd.read_parquet(a.prog)
    print(f"{len(df):,} viagens usáveis de {df['data'].min()} a {df['data'].max()}")

    print(f"\nWalk-forward (janela {a.janela} dias, n_min {a.n_min}):")
    pred, log = rodar(df, prog, janela=a.janela, n_min=a.n_min)

    cob = pd.DataFrame({m: [100 * pred[f"pred_{m}"].notna().mean()]
                        for m in METODOS}).round(2)
    cob["B2_janela_exata"] = round(100 * pred["gtfs_exato_B2"].mean(), 2)
    comum = pred.dropna(subset=[f"pred_{m}" for m in METODOS]).copy()
    comum["extensao"] = faixas(comum["distancia_planejada"],
                               ["curta", "media", "longa"])
    comum["dentro_p25_p75"] = comum["duracao_min"].between(
        comum["p25_P"], comum["p75_P"])

    met = tabela_metricas(comum, METODOS, "duracao_min")
    comp = pd.DataFrame([comparar(comum, b, "P", "duracao_min")
                         for b in ["B0", "B1", "B2"]])
    est = pd.concat([
        tabela_metricas(comum, METODOS, "duracao_min", por=c).assign(dimensao=c)
        for c in ["periodo", "tipo_dia", "extensao", "sistema", "nivel_P"]])
    var = variacao_horaria(df, config.DIAS_TESTE[0], a.n_min)

    a.saida.mkdir(parents=True, exist_ok=True)
    pred.to_parquet(a.saida / "predicoes.parquet", index=False)
    cob.to_csv(a.saida / "cobertura.csv", index=False)
    met.to_csv(a.saida / "metricas.csv", index=False)
    comp.to_csv(a.saida / "comparacoes.csv", index=False)
    est.to_csv(a.saida / "estratos.csv", index=False)
    log.to_csv(a.saida / "por_dia.csv", index=False)
    var.to_csv(a.saida / "variacao_horaria.csv", index=False)

    pd.set_option("display.width", 140)
    print(f"\n=== Cobertura (% das {len(pred):,} viagens de teste com previsão)")
    print(cob.to_string(index=False))
    print(f"\n=== Métricas no conjunto comum ({len(comum):,} viagens), em minutos")
    print(met.to_string(index=False))
    print(f"\nCobertura da faixa [p25, p75] de P: "
          f"{100 * comum['dentro_p25_p75'].mean():.1f}% (ideal ≈ 50%)")
    print("Nível de recuo de P: " + ", ".join(
        f"{k} {v:.1f}%" for k, v in
        (100 * comum["nivel_P"].value_counts(normalize=True)).items()))
    print("\n=== P contra as linhas de base")
    print(comp.to_string(index=False))
    print("\n=== MAE por período do dia")
    mae = est[est["dimensao"] == "periodo"].pivot(
        index="estrato", columns="metodo", values="MAE")
    print(mae.reindex([n for _, n in config.PERIODOS]).to_string())
    print(f"\n=== H1: variação da mediana entre horas (dia útil, "
          f"{len(var)} trajetos)")
    print(f"razão máx/mín: mediana {var['razao_max_min'].median():.2f}; "
          f"amplitude: mediana {var['amplitude_min'].median():.1f} min")


if __name__ == "__main__":
    main()
