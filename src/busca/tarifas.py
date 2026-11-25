"""Preço das passagens, pelas tarifas do GTFS da Prefeitura.

O GTFS traz fare_attributes.txt (preço, quantas integrações, em quanto tempo)
e fare_rules.txt (tarifa de cada linha). No GTFS de set/2026:
- ônibus municipais (Bilhete Único Carioca, tarifas BUC_*): R$ 5,00, com 1
  integração em até 3 h (10.800 s);
- BRT: R$ 5,00 (sem regra de integração com os ônibus no GTFS);
- linhas executivas (EXEC_*): R$ 16,60 a R$ 24,85, sem integração.

Regra usada numa viagem com troca: as duas linhas com tarifa BUC e o 2º
embarque até 3 h depois do 1º -> paga uma passagem só ("com Bilhete Único");
senão, soma as duas. Pela regra atual da Prefeitura, a integração só vale com
o cartão Jaé ou o QR Code; pagando cada ônibus no cartão de crédito/débito,
paga-se a soma (campo sem_integracao).
"""
from __future__ import annotations

from pathlib import Path

import pandas as pd

REFERENCIA = "GTFS da Prefeitura, set/2026"


class Tarifas:
    def __init__(self, pasta_gtfs: Path):
        self.por_linha: dict[str, dict] = {}
        fa, fr, ro = (pasta_gtfs / n for n in ("fare_attributes.txt", "fare_rules.txt", "routes.txt"))
        if not (fa.exists() and fr.exists() and ro.exists()):
            return
        attrs = pd.read_csv(fa, dtype=str)
        regras = pd.read_csv(fr, dtype=str)
        rotas = pd.read_csv(ro, dtype=str, usecols=["route_id", "route_short_name"])
        m = regras.merge(attrs, on="fare_id").merge(rotas, on="route_id")
        for _, r in m.iterrows():
            transf = pd.to_numeric(r.get("transfers"), errors="coerce")
            dur = pd.to_numeric(r.get("transfer_duration"), errors="coerce")
            self.por_linha.setdefault(r["route_short_name"], {
                "fare_id": r["fare_id"],
                "preco": float(r["price"]),
                "integra": r["fare_id"].startswith("BUC") and transf >= 1,
                "janela_s": None if pd.isna(dur) else int(dur),
                "executiva": r["fare_id"].upper().startswith("EXEC"),
            })

    def da_linha(self, linha: str | None) -> dict | None:
        return self.por_linha.get(linha) if linha else None

    def da_opcao(self, linhas: list[str], embarques: list[str] | None = None) -> dict | None:
        """Preço de uma opção (1 ou 2 linhas). None se faltar a tarifa de alguma."""
        ts = [self.da_linha(l) for l in linhas]
        if not ts or any(t is None for t in ts):
            return None
        soma = round(sum(t["preco"] for t in ts), 2)
        integracao = False
        total = soma
        if len(ts) == 2 and ts[0]["integra"] and ts[1]["integra"]:
            janela = min(t["janela_s"] or 0 for t in ts)
            dentro = True
            if embarques and len(embarques) == 2 and janela:
                h0, h1 = (int(x[:2]) * 60 + int(x[3:5]) for x in embarques)
                dif = (h1 - h0) % (24 * 60)
                dentro = dif * 60 <= janela
            if dentro:
                integracao, total = True, max(t["preco"] for t in ts)
        return {"total": total, "sem_integracao": soma, "integracao": integracao,
                "por_trecho": [t["preco"] for t in ts],
                "executiva": any(t["executiva"] for t in ts),
                "referencia": REFERENCIA}

    def aplicar(self, resp: dict) -> dict:
        """Acrescenta "tarifa" a cada opção da resposta de Motor.rotas."""
        for o in resp.get("opcoes", []):
            t = self.da_opcao([o.get("linha")])
            if t:
                o["tarifa"] = t
        for o in resp.get("opcoes_baldeacao", []):
            tr = o.get("trechos", [])
            t = self.da_opcao([x.get("linha") for x in tr],
                              [x.get("horario_embarque", "") for x in tr])
            if t:
                o["tarifa"] = t
        return resp
