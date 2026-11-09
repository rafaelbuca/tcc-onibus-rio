"""
Motor de busca de itinerários diretos (seções 7.7 e 7.8 do projeto).

Dados origem O, destino D e instante t0:
  1. Paradas a até 500 m de O e de D (1.000 m se não houver nenhuma).
  2. Candidatos: trajetos que passam por uma parada perto de O e, DEPOIS dela
     na sequência (ordem), por uma parada perto de D. Usar a ordem, e não a
     distância, resolve linhas circulares. Por trajeto, fica o par de paradas
     com menor caminhada total.
  3. Para cada candidato:
       T_acesso, T_egresso = distância em linha reta x 1,3 / 4,5 km/h
       t_parada = t0 + T_acesso
       T_med, p25, p75 = tempo típico do trajeto (tipo de dia e hora, com recuo)
       p_b = t_parada - frac_b x T_med   (horário equivalente no terminal)
       espera:
         - linha frequente (intervalo médio <= 30 min), fora da madrugada e
           que COSTUMA operar na hora de p_b: espera estimada E[W] (G2);
         - senão: próxima saída da grade (G1) depois de p_b; a opção é
           descartada se não houver saída ou se a espera passar de 2 h.
       T_veic = (frac_a - frac_b) x T_med      (Modelo D)
       faixa  = (frac_a - frac_b) x [p25, p75]
       custo  = a x (T_acesso + T_egresso) + b x espera + T_veic
  4. Ordena pelo custo, mantém a melhor opção por linha e sentido e devolve as N
     primeiras.

Este módulo usa só pandas e numpy, para poder ser testado sem a API.
"""

import json
import sys
from datetime import date, datetime, timedelta, timezone
from pathlib import Path

import numpy as np
import pandas as pd

SRC = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(SRC), str(SRC / "estimativas")]
import config  # noqa: E402
from contexto import periodo_de_hora, recuo_hierarquico  # noqa: E402

R_TERRA_M = 6_371_000.0
FUSO = timezone(timedelta(hours=config.UTC_OFFSET_HORAS))
CONFIANCA = {"hora": "alta", "periodo": "media", "dia": "baixa"}


# ------------------------------------------------------------------ utilidades
def haversine_m(lat1, lon1, lat2, lon2):
    """Distância em metros entre coordenadas (aceita arrays)."""
    lat1, lon1, lat2, lon2 = map(np.radians, (lat1, lon1, lat2, lon2))
    a = (np.sin((lat2 - lat1) / 2) ** 2
         + np.cos(lat1) * np.cos(lat2) * np.sin((lon2 - lon1) / 2) ** 2)
    return 2 * R_TERRA_M * np.arcsin(np.sqrt(a))


def minutos_caminhada(dist_m):
    return dist_m * config.FATOR_DESVIO / config.VELOCIDADE_CAMINHADA_MS / 60


def tipo_dia(d: date, feriados: set[str]) -> str:
    if d.isoformat() in feriados or d.weekday() == 6:
        return "Domingo"
    return "Sabado" if d.weekday() == 5 else "Dia Útil"


def hhmm(segundos: float) -> str:
    s = int(round(segundos)) % 86400
    return f"{s // 3600:02d}:{s % 3600 // 60:02d}"


def agora_local() -> datetime:
    return datetime.now(FUSO).replace(tzinfo=None)


# ------------------------------------------------------------------ motor
class Motor:
    def __init__(self, t: dict[str, pd.DataFrame], meta: dict):
        self.meta = meta
        self.feriados = set(meta.get("feriados", []))

        pad = t["padroes"].copy()
        pad["shape_id"] = pad["shape_id"].astype(str)
        self.padroes = pad[["shape_id", "ordem", "stop_id", "s_m", "frac_dist"]]
        self.paradas = (pad.drop_duplicates("stop_id")
                        [["stop_id", "stop_name", "lat", "lon"]]
                        .reset_index(drop=True))
        self._lat = self.paradas["lat"].to_numpy()
        self._lon = self.paradas["lon"].to_numpy()

        self.tempos = {n: t[f"tempos_{n}"] for n in ["hora", "periodo", "dia"]}
        self.espera = {n: t[f"espera_{n}"] for n in ["hora", "periodo", "dia"]}
        d = t["espera_dia"]
        self.intervalo_medio = dict(zip(zip(d["shape_id"], d["tipo_dia"]),
                                        d["media"]))

        h = t["horas_operacao"]
        self.horas_operacao = set(zip(h["shape_id"], h["tipo_dia"], h["hora"]))

        g = t["grades"]
        self._grades = {k: np.sort(v["partida_s"].to_numpy())
                        for k, v in g.groupby(["shape_id", "tipo_dia",
                                               "dia_semana"])}
        recente = (g.drop_duplicates(["shape_id", "tipo_dia", "dia_semana"])
                   .sort_values("data_ref")
                   .drop_duplicates(["shape_id", "tipo_dia"], keep="last"))
        self._grade_recente = dict(zip(zip(recente["shape_id"],
                                           recente["tipo_dia"]),
                                       recente["dia_semana"]))

        self.linhas = t["linhas"].set_index("shape_id").to_dict("index")
        self._geo = {s: (v["lat"].to_numpy(), v["lon"].to_numpy(),
                         v["s_m"].to_numpy())
                     for s, v in t["geometria"].groupby("shape_id")}

    @classmethod
    def de_pasta(cls, pasta: Path) -> "Motor":
        pasta = Path(pasta)
        nomes = ["padroes", "grades", "horas_operacao", "linhas",
                 "geometria"] + [
            f"{x}_{n}" for x in ["tempos", "espera"]
            for n in ["hora", "periodo", "dia"]]
        t = {n: pd.read_parquet(pasta / f"{n}.parquet") for n in nomes}
        meta = json.loads((pasta / "meta.json").read_text(encoding="utf-8"))
        return cls(t, meta)

    # -------------------------------------------------------------- partes
    def paradas_proximas(self, lat: float, lon: float,
                         raio: float | None = None) -> pd.DataFrame:
        """Paradas a até `raio` m (padrão: 500 m, ampliado para 1.000 m se
        não houver nenhuma)."""
        d = haversine_m(lat, lon, self._lat, self._lon)
        raios = (raio,) if raio else (config.RAIO_BUSCA_M, config.RAIO_MAX_M)
        for r_m in raios:
            perto = d <= r_m
            if perto.any():
                r = self.paradas[perto].copy()
                r["dist_m"] = d[perto]
                return r
        return self.paradas.iloc[0:0].assign(dist_m=[])

    def _combinacoes(self, po: pd.DataFrame, pdst: pd.DataFrame) -> pd.DataFrame:
        """Pares (embarque, desembarque) da mesma linha, no sentido certo."""
        b = self.padroes.merge(po[["stop_id", "dist_m"]], on="stop_id")
        a = self.padroes.merge(pdst[["stop_id", "dist_m"]], on="stop_id")
        c = b.merge(a, on="shape_id", suffixes=("_b", "_a"))
        return c[c["ordem_b"] < c["ordem_a"]].copy()

    def grade(self, shape: str, tipo: str, dia_semana: int) -> np.ndarray | None:
        g = self._grades.get((shape, tipo, dia_semana))
        if g is None and (shape, tipo) in self._grade_recente:
            g = self._grades[(shape, tipo, self._grade_recente[(shape, tipo)])]
        return g

    def trecho(self, shape: str, s_b: float, s_a: float, b: dict, a: dict,
               max_pontos: int = 150) -> list[list[float]]:
        lat, lon, s = self._geo.get(shape, (np.array([]),) * 3)
        m = (s >= s_b) & (s <= s_a)
        pts = list(zip(lat[m], lon[m]))
        if len(pts) > max_pontos:
            passo = int(np.ceil(len(pts) / max_pontos))
            pts = pts[::passo]
        pts = [(b["lat"], b["lon"])] + pts + [(a["lat"], a["lon"])]
        return [[round(float(x), 6), round(float(y), 6)] for x, y in pts]

    def _parada(self, stop_id: str) -> dict:
        p = self.paradas[self.paradas["stop_id"] == stop_id].iloc[0]
        return {"stop_id": stop_id, "nome": p["stop_name"],
                "lat": float(p["lat"]), "lon": float(p["lon"])}

    # -------------------------------------------------------------- busca
    def rotas(self, o_lat: float, o_lon: float, d_lat: float, d_lon: float,
              quando: datetime | None = None,
              n: int = config.N_OPCOES) -> dict:
        quando = quando or agora_local()
        tipo = tipo_dia(quando.date(), self.feriados)
        t0 = quando.hour * 3600 + quando.minute * 60 + quando.second
        dist_direta = float(haversine_m(o_lat, o_lon, d_lat, d_lon))
        resp = {
            "gerado_em": datetime.now(FUSO).isoformat(timespec="seconds"),
            "dados_ate": self.meta.get("dados_ate"),
            "consulta": {"hora": quando.isoformat(timespec="minutes"),
                         "tipo_dia": tipo},
            "a_pe_min": round(minutos_caminhada(dist_direta)),
            "opcoes": [],
            "mensagem": None,
        }

        # Primeiro com paradas a até 500 m; se nenhuma linha direta servir,
        # tenta de novo com 1.000 m (caminhadas acima de 800 m saem com aviso).
        # Quem mora a 700 m da linha certa andaria até ela; antes, a busca
        # parava em 500 m sempre que houvesse alguma parada (inútil) por perto.
        for raio in (config.RAIO_BUSCA_M, config.RAIO_MAX_M):
            po = self.paradas_proximas(o_lat, o_lon, raio)
            pdst = self.paradas_proximas(d_lat, d_lon, raio)
            c = (self._combinacoes(po, pdst)
                 if not (po.empty or pdst.empty) else pd.DataFrame())
            if not c.empty:
                break
        if po.empty or pdst.empty:
            onde = "da origem" if po.empty else "do destino"
            resp["mensagem"] = (f"Nenhuma parada a até {config.RAIO_MAX_M} m "
                                f"{onde}.")
            return resp
        if c.empty:
            resp["mensagem"] = "Nenhuma linha direta liga a origem ao destino."
            return resp
        c["acesso"] = minutos_caminhada(c["dist_m_b"])
        c["egresso"] = minutos_caminhada(c["dist_m_a"])
        c = (c.assign(cam=c["acesso"] + c["egresso"])
             .sort_values(["cam", "ordem_a"]).drop_duplicates("shape_id")
             .reset_index(drop=True))

        # tempo típico na hora em que o passageiro chega à parada
        c["t_parada"] = t0 + c["acesso"] * 60
        c["tipo_dia"] = tipo
        c["hora"] = (c["t_parada"] // 3600 % 24).astype(int)
        c["periodo"] = periodo_de_hora(c["hora"])
        tt = recuo_hierarquico(c, self.tempos, config.N_MIN,
                               ["mediana", "p25", "p75"], "T")
        c = pd.concat([c, tt], axis=1)
        c = c[c["mediana_T"].notna()].reset_index(drop=True)
        if c.empty:
            resp["mensagem"] = ("As linhas que ligam esses pontos não operam "
                                f"em {tipo.lower()} segundo o histórico.")
            return resp

        # horário equivalente no terminal e espera estimada (G2) nesse horário
        c["p_b"] = c["t_parada"] - c["frac_dist_b"] * c["mediana_T"] * 60
        c["hora"] = (c["p_b"] // 3600 % 24).astype(int)
        c["periodo"] = periodo_de_hora(c["hora"])
        ew = recuo_hierarquico(c, self.espera, config.N_MIN,
                               ["espera_esperada"], "E")
        c["ew"] = ew["espera_esperada_E"]

        dia_semana = quando.weekday()
        opcoes = []
        for r in c.itertuples():
            frac = r.frac_dist_a - r.frac_dist_b
            desloc = r.frac_dist_b * r.mediana_T * 60     # terminal -> embarque
            grade = self.grade(r.shape_id, tipo, dia_semana)
            seguintes = (grade[np.searchsorted(grade, r.p_b):]
                         if grade is not None else np.array([]))
            intervalo = self.intervalo_medio.get((r.shape_id, tipo))
            opera = (r.shape_id, tipo, r.hora) in self.horas_operacao
            frequente = (opera and intervalo is not None
                         and intervalo <= config.LIMIAR_FREQUENCIA_MIN
                         and r.periodo != "madrugada" and not np.isnan(r.ew))
            if frequente:
                espera, metodo = float(r.ew), "estimada"
            elif len(seguintes):
                espera = max(0.0, (seguintes[0] - r.p_b) / 60)
                metodo = "horario"
            else:
                continue                      # sem mais saídas hoje
            if espera > config.ESPERA_MAX_MIN:
                continue
            t_emb = r.t_parada + espera * 60
            veic = frac * r.mediana_T
            total = r.acesso + espera + veic + r.egresso
            custo = (config.PESO_CAMINHADA * (r.acesso + r.egresso)
                     + config.PESO_ESPERA * espera + veic)
            info = self.linhas.get(r.shape_id, {})
            emb, des = self._parada(r.stop_id_b), self._parada(r.stop_id_a)
            opcoes.append({
                "linha": info.get("servico"),
                "sentido": info.get("sentido"),
                "nome_linha": info.get("nome_linha"),
                "destino_linha": info.get("destino"),
                "shape_id": r.shape_id,
                "embarque": emb,
                "desembarque": des,
                "caminhada_inicial_min": round(r.acesso),
                "caminhada_inicial_m": round(r.dist_m_b),
                "espera_min": round(espera),
                "metodo_espera": metodo,
                "horario_embarque": hhmm(t_emb),
                "tempo_veiculo_min": round(veic),
                "tempo_veiculo_faixa_min": [round(frac * r.p25_T),
                                            round(frac * r.p75_T)],
                "caminhada_final_min": round(r.egresso),
                "caminhada_final_m": round(r.dist_m_a),
                "total_min": round(total),
                "chegada_estimada": hhmm(t0 + total * 60),
                "proximas_saidas": list(dict.fromkeys(
                    hhmm(p + desloc) for p in seguintes[:12]))[:3],
                "confianca": CONFIANCA.get(r.nivel_T, "baixa"),
                "aviso_caminhada": bool(max(r.dist_m_b, r.dist_m_a)
                                        > config.LIMITE_AVISO_CAMINHADA_M),
                "geometria": self.trecho(r.shape_id, r.s_m_b, r.s_m_a, emb, des),
                "_custo": custo,
                "_cam": r.cam,
                "_faixa": frac * (r.p75_T - r.p25_T),
            })

        opcoes.sort(key=lambda o: (o["_custo"], o["_cam"], o["_faixa"]))
        vistos, finais = set(), []
        for o in opcoes:
            chave = (o["linha"], o["sentido"])
            if chave in vistos:
                continue
            vistos.add(chave)
            finais.append({k: v for k, v in o.items() if not k.startswith("_")})
        resp["opcoes"] = finais[:n]
        if not finais:
            resp["mensagem"] = "Não há mais saídas hoje nas linhas encontradas."
        return resp
