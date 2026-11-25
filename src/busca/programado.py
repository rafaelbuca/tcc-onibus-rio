"""Tempo PROGRAMADO de um trecho, pela tabela da Prefeitura (GTFS), para
comparar com o tempo REAL estimado pelo histórico ("programado × real").

O stop_times.txt do GTFS da SMTR traz, para cada viagem-modelo, o horário
previsto em cada parada. Para cada trajeto (shape) e hora de saída da viagem,
calcula-se o "perfil": quanto tempo depois do início a viagem passa por cada
parada (mediana entre as viagens daquela hora). O tempo programado de um
trecho é a diferença entre o perfil no desembarque e no embarque.

Escolhas:
- hora: usa o perfil das viagens que SAEM do início na mesma hora do
  embarque; sem viagens nessa hora, a hora mais próxima que tiver;
- parada repetida (linha circular): o desembarque é a primeira ocorrência
  DEPOIS do embarque, como na busca;
- custo: ler o stop_times (~1 milhão de linhas) leva poucos segundos; é feito
  uma vez, na primeira consulta (ou em segundo plano ao ligar a API).

Usa só pandas e numpy.
"""
from __future__ import annotations

import threading
from pathlib import Path

import numpy as np
import pandas as pd

REFERENCIA = "tabela horária do GTFS da Prefeitura"


class Programado:
    def __init__(self, pasta_gtfs: Path):
        self.pasta = Path(pasta_gtfs)
        self._perfis: dict[str, dict[int, tuple[dict[str, list[int]], np.ndarray]]] | None = None
        self._trava = threading.Lock()

    # ------------------------------------------------------------ carga
    def _carregar(self) -> None:
        with self._trava:
            if self._perfis is not None:
                return
            self._perfis = {}
            st_txt, tr_txt = self.pasta / "stop_times.txt", self.pasta / "trips.txt"
            if not (st_txt.exists() and tr_txt.exists()):
                return
            st = pd.read_csv(st_txt, usecols=["trip_id", "stop_sequence", "stop_id",
                                              "arrival_time"],
                             dtype={"trip_id": "category", "stop_id": str,
                                    "arrival_time": str, "stop_sequence": "int32"})
            self._perfis = perfis(st, pd.read_csv(tr_txt, usecols=["trip_id", "shape_id"],
                                                  dtype=str))

    def carregar_em_segundo_plano(self) -> None:
        threading.Thread(target=self._carregar, daemon=True).start()

    # ------------------------------------------------------------ consulta
    def trecho_min(self, shape: str, stop_b: str, stop_a: str, hora: int | None = None) -> float | None:
        """Minutos programados entre o embarque e o desembarque; None se não der."""
        self._carregar()
        por_hora = self._perfis.get(str(shape)) if self._perfis else None
        if not por_hora:
            return None
        horas = sorted(por_hora)
        h = hora if hora in por_hora else (
            min(horas, key=lambda x: min(abs(x - hora), 24 - abs(x - hora)))
            if hora is not None else horas[len(horas) // 2])
        idx, el = por_hora[h]
        for ib in idx.get(stop_b, []):
            depois = [ia for ia in idx.get(stop_a, []) if ia > ib]
            if depois:
                return float(el[depois[0]] - el[ib]) / 60
        return None

    def aplicar(self, resp: dict) -> dict:
        """Põe "tempo_programado_min" em cada trecho das opções (quando houver).
        Se a tabela ainda está sendo lida em segundo plano, não espera: a
        resposta sai sem o campo (o app simplesmente não mostra a comparação)."""
        if self._perfis is None and self._trava.locked():
            return resp
        for o in resp.get("opcoes", []) + resp.get("opcoes_baldeacao", []):
            for t in o.get("trechos", [o]):
                try:
                    hora = int(str(t.get("horario_embarque", ""))[:2]) % 24
                except ValueError:
                    hora = None
                emb, des = t.get("embarque") or {}, t.get("desembarque") or {}
                m = self.trecho_min(t.get("shape_id"), emb.get("stop_id"), des.get("stop_id"), hora)
                if m is not None and m > 0:
                    t["tempo_programado_min"] = round(m)
        return resp


def perfis(stop_times: pd.DataFrame, trips: pd.DataFrame) -> dict:
    """{shape: {hora: ({stop_id: [posições]}, segundos desde o início)}}."""
    st = stop_times.copy()
    hms = st["arrival_time"].str.split(":", expand=True).astype("int32")
    st["s"] = hms[0] * 3600 + hms[1] * 60 + hms[2]
    st["shape_id"] = st["trip_id"].astype(str).map(dict(zip(trips["trip_id"], trips["shape_id"])))
    st = st.dropna(subset=["shape_id"])
    inicio = st.groupby("trip_id", observed=True)["s"].transform("min")
    st["el"] = st["s"] - inicio
    st["hora"] = (inicio // 3600 % 24).astype(int)
    p = (st.groupby(["shape_id", "hora", "stop_sequence"], observed=True)
         .agg(stop_id=("stop_id", "first"), el=("el", "median"))
         .reset_index().sort_values(["shape_id", "hora", "stop_sequence"]))
    r: dict = {}
    for (shape, hora), g in p.groupby(["shape_id", "hora"], sort=False):
        idx: dict[str, list[int]] = {}
        for i, s in enumerate(g["stop_id"]):
            idx.setdefault(s, []).append(i)
        r.setdefault(str(shape), {})[int(hora)] = (idx, g["el"].to_numpy())
    return r
