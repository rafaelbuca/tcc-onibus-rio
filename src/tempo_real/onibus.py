"""Próximo ônibus de um trajeto até um ponto, pela posição GPS em tempo real.

A posição vem do feed GTFS-Realtime da SMTR; o tempo até o ponto vem do
histórico do projeto. Para cada ônibus da linha e do sentido certos:

1. projeta a posição no traçado do trajeto (ponto do traçado mais próximo) e
   descarta quem está longe do traçado ou já passou do ponto;
2. distância no traçado até o ponto -> minutos, pela velocidade REAL do
   próprio ônibus nos últimos minutos (quanto ele andou no traçado entre as
   posições GPS guardadas). Enquanto há pouca observação dele, mistura com a
   velocidade típica do histórico na hora (só histórico com menos de 90 s,
   só GPS a partir de 3 min); a velocidade real fica entre 30% e 200% da
   típica, para um ônibus parado num sinal não dar tempo infinito. Desconta
   a idade da posição;
3. o mais próximo é o "próximo ônibus"; se a pessoa só chega ao ponto daqui a
   `apos_min` minutos (2º ônibus, na troca), vale o primeiro que chega depois.

Qual ônibus é de qual trajeto: pelo trip_id (se existir no GTFS do projeto)
ou pelo route_id + direction_id, com a projeção no traçado confirmando.
"""
from __future__ import annotations

import sys
import time
from datetime import datetime
from pathlib import Path
from typing import Callable

import numpy as np
import pandas as pd

SRC = Path(__file__).resolve().parents[1]
sys.path[:0] = [str(SRC), str(SRC / "busca"), str(SRC / "tempo_real")]
import config  # noqa: E402
import gtfs_rt  # noqa: E402
from motor import FUSO, Motor, tipo_dia  # noqa: E402

M_POR_GRAU = 111_195.0


def _projetar(x, y, s, px: float, py: float) -> tuple[float, float]:
    """Distância (m) do ponto ao traçado e posição no traçado (s, em m),
    projetando nos segmentos entre pontos consecutivos."""
    if len(x) == 1:
        return float(np.hypot(x[0] - px, y[0] - py)), float(s[0])
    ax, ay, bx, by = x[:-1], y[:-1], x[1:], y[1:]
    dx, dy = bx - ax, by - ay
    l2 = np.where(dx * dx + dy * dy == 0, 1.0, dx * dx + dy * dy)
    t = np.clip(((px - ax) * dx + (py - ay) * dy) / l2, 0.0, 1.0)
    d = np.hypot(ax + t * dx - px, ay + t * dy - py)
    i = int(np.argmin(d))
    return float(d[i]), float(s[i] + t[i] * (s[i + 1] - s[i]))


def baixar_feed(url: str = config.URL_POSICOES_ONIBUS) -> bytes:
    import httpx
    r = httpx.get(url, timeout=15, follow_redirects=True)
    r.raise_for_status()
    return r.content


class TempoReal:
    def __init__(self, motor: Motor, pasta_gtfs: Path | None,
                 baixar: Callable[[], bytes] = baixar_feed,
                 relogio: Callable[[], float] = time.time):
        self.motor, self._baixar, self._relogio = motor, baixar, relogio
        self._cache: tuple[float, list[dict]] | None = None
        # posições recentes de cada ônibus: veiculo -> [(timestamp, lat, lon), ...]
        self._trilhas: dict[str, list[tuple[int, float, float]]] = {}
        self.trip_shape: dict[str, str] = {}
        self.shape_rota: dict[str, tuple[str, int | None]] = {}
        if pasta_gtfs is not None and (pasta_gtfs / "trips.txt").exists():
            tr = pd.read_csv(pasta_gtfs / "trips.txt", dtype=str,
                             usecols=["trip_id", "route_id", "direction_id", "shape_id"])
            self.trip_shape = dict(zip(tr["trip_id"], tr["shape_id"]))
            g = tr.groupby("shape_id").agg(route_id=("route_id", "first"),
                                            direction_id=("direction_id", "first"))
            self.shape_rota = {s: (r.route_id, None if pd.isna(r.direction_id)
                                   else int(r.direction_id))
                               for s, r in g.iterrows()}

    # ------------------------------------------------------------ feed
    def posicoes(self) -> list[dict]:
        agora = self._relogio()
        if self._cache is None or agora - self._cache[0] > config.CACHE_POSICOES_S:
            _, lista = gtfs_rt.posicoes(self._baixar())
            self._cache = (agora, lista)
            self._guardar_trilhas(lista, agora)
        return self._cache[1]

    def _guardar_trilhas(self, lista: list[dict], agora: float) -> None:
        limite = agora - config.JANELA_VELOCIDADE_S - 60
        for v in lista:
            t = self._trilhas.setdefault(v["veiculo"], [])
            if not t or t[-1][0] != v["timestamp"]:          # posição nova do ônibus
                t.append((v["timestamp"], v["lat"], v["lon"]))
        for k in list(self._trilhas):
            self._trilhas[k] = [p for p in self._trilhas[k] if p[0] >= limite]
            if not self._trilhas[k]:
                del self._trilhas[k]

    # ------------------------------------------------------------ cálculo
    def _do_trajeto(self, shape: str, lista: list[dict]) -> list[dict]:
        rota = self.shape_rota.get(shape)
        out = []
        for v in lista:
            if v["trip_id"] and v["trip_id"] in self.trip_shape:
                if self.trip_shape[v["trip_id"]] == shape:
                    out.append(v)
            elif rota and v["route_id"] == rota[0] and (
                    v["direction_id"] is None or rota[1] is None
                    or v["direction_id"] == rota[1]):
                out.append(v)
        return out

    def _velocidade_real(self, veiculo: str, agora: float, proj) -> tuple[float, float] | None:
        """(metros por minuto no traçado, segundos de observação) nas últimas
        posições do ônibus; None sem observação suficiente ou andando para trás."""
        pts = [p for p in self._trilhas.get(veiculo, [])
               if p[0] >= agora - config.JANELA_VELOCIDADE_S]
        if len(pts) < 2:
            return None
        (t0, la0, lo0), (t1, la1, lo1) = pts[0], pts[-1]
        dt = t1 - t0
        if dt < config.MIN_OBSERVACAO_S:
            return None
        d0, s0 = proj(la0, lo0)
        d1, s1 = proj(la1, lo1)
        if max(d0, d1) > config.DIST_MAX_TRAJETO_M or s1 < s0 - 50:
            return None
        return max(0.0, s1 - s0) / (dt / 60), dt

    def _min_por_metro(self, shape: str, quando: datetime) -> float:
        m = self.motor
        lat, lon, s = m._geo[shape]
        comp = float(s.max() - s.min()) or 1.0
        tipo = tipo_dia(quando.date(), m.feriados)
        med = m._med_hora.get((shape, tipo, quando.hour))
        if med is None:                       # hora sem dados: média das horas do trajeto
            vals = [v for (sh, tp, _), v in m._med_hora.items() if sh == shape and tp == tipo]
            med = float(np.mean(vals)) if vals else comp / (15 / 3.6) / 60   # ~15 km/h
        return med / comp

    def caminho(self, shape: str, s_de: float, s_ate: float,
                max_pontos: int = 200) -> list[list[float]]:
        """Traçado do trajeto entre duas posições (m), para o rastro no mapa."""
        lat, lon, s = self.motor._geo[shape]
        m = (s > s_de) & (s < s_ate)
        pts = list(zip(lat[m], lon[m]))
        if len(pts) > max_pontos:
            pts = pts[::int(np.ceil(len(pts) / max_pontos))]
        ini = (float(np.interp(s_de, s, lat)), float(np.interp(s_de, s, lon)))
        fim = (float(np.interp(s_ate, s, lat)), float(np.interp(s_ate, s, lon)))
        return [[round(a, 6), round(b, 6)] for a, b in [ini, *pts, fim]]

    def proximo(self, shape: str, stop_id: str, apos_min: float = 0.0,
                quando: datetime | None = None, veiculo: str | None = None,
                com_caminho: bool = False) -> dict:
        """Próximo ônibus do trajeto até o ponto. Com `veiculo`, acompanha esse
        ônibus (status passou / perdido se ele já passou ou sumiu do GPS).
        Com `com_caminho`, devolve também o rastro do ônibus até o ponto."""
        m = self.motor
        if shape not in m._geo:
            return {"status": "indisponivel", "motivo": "trajeto sem traçado"}
        pad = m.padroes[(m.padroes["shape_id"] == shape) & (m.padroes["stop_id"] == stop_id)]
        if pad.empty:
            return {"status": "indisponivel", "motivo": "ponto fora do trajeto"}
        s_ponto = float(pad["s_m"].iloc[0])
        try:
            lista = self.posicoes()
        except Exception as e:                # feed fora do ar, sem internet...
            return {"status": "indisponivel", "motivo": f"feed: {type(e).__name__}"}

        agora = self._relogio()
        quando = quando or datetime.fromtimestamp(agora, FUSO).replace(tzinfo=None)
        lat, lon, s = m._geo[shape]
        lat0, lon0 = float(lat.mean()), float(lon.mean())
        cos = np.cos(np.radians(lat0))
        x, y = (lon - lon0) * M_POR_GRAU * cos, (lat - lat0) * M_POR_GRAU   # metros
        mpm = self._min_por_metro(shape, quando)

        def proj(la, lo):
            return _projetar(x, y, s, (lo - lon0) * M_POR_GRAU * cos, (la - lat0) * M_POR_GRAU)

        achados = []
        for v in self._do_trajeto(shape, lista):
            idade = agora - v["timestamp"]
            if idade > config.IDADE_MAX_POSICAO_S:
                continue
            dist, s_bus = proj(v["lat"], v["lon"])
            if dist > config.DIST_MAX_TRAJETO_M:
                continue
            falta = s_ponto - s_bus
            if falta < -config.DIST_NO_PONTO_M / 2:          # já passou do ponto
                if veiculo and v["veiculo"] == veiculo:
                    return {"status": "passou", "veiculo": veiculo}
                continue
            # velocidade: típica do histórico, trocada aos poucos pela real do ônibus
            v_tipica = 1 / mpm                                  # metros por minuto
            vel, base = v_tipica, "historico"
            real = self._velocidade_real(v["veiculo"], agora, proj)
            if real is not None:
                v_real = min(max(real[0], config.VEL_REAL_MIN_FATOR * v_tipica),
                             config.VEL_REAL_MAX_FATOR * v_tipica)
                w = min(1.0, real[1] / config.PESO_TOTAL_REAL_S)
                vel = w * v_real + (1 - w) * v_tipica
                base = "gps" if w >= 1 else "gps_e_historico"
            minutos = max(0.0, max(falta, 0.0) / vel - max(0.0, idade) / 60)
            achados.append({"veiculo": v["veiculo"], "falta_m": round(max(falta, 0.0)),
                            "minutos": minutos, "idade_s": round(max(idade, 0.0)),
                            "lat": v["lat"], "lon": v["lon"], "velocidade": base,
                            "s_bus": s_bus, "vel_m_min": vel})
        achados.sort(key=lambda a: a["minutos"])
        if veiculo:                                           # acompanhando um ônibus
            achados = [a for a in achados if a["veiculo"] == veiculo]
            if not achados:
                return {"status": "perdido", "veiculo": veiculo}
        elif apos_min > 0:
            achados = [a for a in achados if a["minutos"] >= apos_min - 1]
        if not achados:
            return {"status": "nenhum", "onibus_vistos": len(self._do_trajeto(shape, lista))}
        a = achados[0]
        chega = datetime.fromtimestamp(agora + a["minutos"] * 60, FUSO)
        no_ponto = a["falta_m"] <= config.DIST_NO_PONTO_M and (apos_min <= 0 or veiculo)
        r = {"status": "no_ponto" if no_ponto else "a_caminho",
             "minutos": round(a["minutos"]), "horario": chega.strftime("%H:%M"),
             "falta_m": a["falta_m"], "idade_s": a["idade_s"],
             "veiculo": a["veiculo"], "lat": a["lat"], "lon": a["lon"],
             "velocidade": a["velocidade"],
             # velocidade usada no cálculo (m/min), para o app animar o ícone
             "vel_m_min": round(a["vel_m_min"], 1)}
        if com_caminho:
            r["caminho"] = self.caminho(shape, a["s_bus"], s_ponto)
            p = m._parada(stop_id)
            r["ponto"] = {"nome": p["nome"], "lat": p["lat"], "lon": p["lon"]}
        return r
