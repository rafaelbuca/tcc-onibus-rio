"""
Motor de busca de itinerários diretos (seções 7.7 e 7.8 do projeto).

Dados origem O, destino D e instante t0:
  1. Paradas a até 800 m de O e de D, para diretas e para trocas
     (1.000 m se não houver linha direta;
     1.500 m só se não houver nenhuma opção, direta ou com troca).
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
  5. Sempre, procura também combinações com UMA troca de ônibus (ver
     Motor._baldeacoes) e as devolve em "opcoes_baldeacao", sem as que são
     piores em tudo (chegam depois e andam mais) que alguma linha direta.
  6. Sem nenhuma opção, repete 1-5 com paradas a até 1.500 m e marca
     "raio_ampliado_m" na resposta.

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
# Escopo dos dados: só a rede municipal (SPPO e Sistema Rio).
AVISO_COBERTURA = ("O app cobre só os ônibus municipais do Rio de Janeiro; "
                   "linhas intermunicipais, como as da Baixada, não estão nos dados.")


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
        # Limites da variabilidade: quartis da largura relativa da faixa típica
        # em toda a rede (horas com observações suficientes)
        th = self.tempos["hora"]
        th = th[(th["n"] >= config.N_MIN) & (th["mediana"] > 0)]
        rel = ((th["p75"] - th["p25"]) / th["mediana"]).to_numpy()
        q = config.QUANTIL_VARIABILIDADE
        self._lim_var = ((float(np.quantile(rel, q)), float(np.quantile(rel, 1 - q)))
                         if len(rel) else None)
        self.espera = {n: t[f"espera_{n}"] for n in ["hora", "periodo", "dia"]}
        d = t["espera_dia"]
        self.intervalo_medio = dict(zip(zip(d["shape_id"], d["tipo_dia"]),
                                        d["media"]))

        h = t["horas_operacao"]
        self.horas_operacao = set(zip(h["shape_id"], h["tipo_dia"], h["hora"]))

        # Intervalo médio e CV por hora, para o padrão da linha (regularidade
        # e ônibus por hora), só onde houve observações suficientes.
        eh = t["espera_hora"]
        eh = eh[eh["n"] >= config.N_MIN]
        self._esp_hora = {(a, b, int(c)): (float(m), float(v))
                          for a, b, c, m, v in zip(eh["shape_id"], eh["tipo_dia"],
                                                   eh["hora"], eh["media"], eh["cv"])}
        self._perfis: dict = {}
        # Mediana da duração por hora de saída do trajeto inteiro, para o
        # gráfico "tempo no ônibus ao longo do dia" (só horas com n suficiente)
        th = self.tempos["hora"]
        th = th[th["n"] >= config.N_MIN]
        self._med_hora = {(a, b, int(c)): float(m)
                          for a, b, c, m in zip(th["shape_id"], th["tipo_dia"],
                                                th["hora"], th["mediana"])}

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

    # -------------------------------------------------------------- trechos
    def _avaliar(self, c: pd.DataFrame, tipo: str,
                 dia_semana: int) -> tuple[list[dict | None], bool]:
        """Tempos de um trecho de ônibus para cada linha de `c`.

        `c` precisa de shape_id, frac_dist_b (embarque), frac_dist_a
        (desembarque) e t_parada (segundos do dia em que a pessoa chega ao
        ponto). Devolve uma lista alinhada com as linhas de `c`: um dicionário
        com espera, embarque e tempo no ônibus, ou None quando a linha não tem
        tempo típico, não tem mais saídas ou a espera passa do limite. O
        segundo valor diz se ALGUMA linha tinha tempo típico (para a mensagem
        de "não opera nesse tipo de dia").
        """
        c = c.reset_index(drop=True).copy()
        res: list[dict | None] = [None] * len(c)
        if c.empty:
            return res, False
        c["tipo_dia"] = tipo
        c["hora"] = (c["t_parada"] // 3600 % 24).astype(int)
        c["periodo"] = periodo_de_hora(c["hora"])
        # p90 só existe em modelos publicados depois desta versão; sem ele,
        # o "dia ruim" é aproximado pelo p75 (ver config.FATOR_P90_PELO_P75)
        tem_p90 = "p90" in self.tempos["hora"].columns
        cols = ["mediana", "p25", "p75"] + (["p90"] if tem_p90 else [])
        tt = recuo_hierarquico(c, self.tempos, config.N_MIN, cols, "T")
        c = pd.concat([c, tt], axis=1)
        c = c[c["mediana_T"].notna()].copy()
        if c.empty:
            return res, False

        # horário equivalente no terminal e espera estimada (G2) nesse horário
        c["p_b"] = c["t_parada"] - c["frac_dist_b"] * c["mediana_T"] * 60
        c["hora"] = (c["p_b"] // 3600 % 24).astype(int)
        c["periodo"] = periodo_de_hora(c["hora"])
        ew = recuo_hierarquico(c, self.espera, config.N_MIN,
                               ["espera_esperada"], "E")
        c["ew"] = ew["espera_esperada_E"]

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
            p90 = (r.p90_T if tem_p90 and not np.isnan(r.p90_T)
                   else r.mediana_T + config.FATOR_P90_PELO_P75 * max(0.0, r.p75_T - r.mediana_T))
            if metodo == "estimada":
                cv = self._esp_hora.get((r.shape_id, tipo, int(r.hora)), (None, 1.0))[1]
                f = (config.FATOR_ESPERA_P90_REGULAR
                     + (config.FATOR_ESPERA_P90_ALEATORIO - config.FATOR_ESPERA_P90_REGULAR)
                     * min(1.0, cv * cv))
                espera_folga = espera * f
            else:
                espera_folga = espera          # saída da grade: já é um horário
            res[r.Index] = {
                "espera": espera,
                "metodo": metodo,
                "t_emb": r.t_parada + espera * 60,
                "veic": frac * r.mediana_T,
                "faixa": (frac * r.p25_T, frac * r.p75_T),
                "veic_folga": frac * max(p90, r.mediana_T),
                "espera_folga": espera_folga,
                "p90_real": bool(tem_p90 and not np.isnan(r.p90_T)),
                "proximas": list(dict.fromkeys(
                    hhmm(p + desloc) for p in seguintes[:12]))[:3],
                "nivel": r.nivel_T,
                "tipo": tipo,
                "hora_ref": int(r.hora),
                "frac": float(frac),
                "variabilidade": self.variabilidade(
                    r.mediana_T, r.p25_T, r.p75_T, frac * (r.p75_T - r.p25_T)),
            }
        return res, True

    def variabilidade(self, mediana: float, p25: float, p75: float,
                      largura_trecho_min: float) -> str:
        """"estavel", "alta" ou "normal": a faixa típica do tempo no ônibus
        comparada com a do resto da rede (ver config.QUANTIL_VARIABILIDADE)."""
        if self._lim_var is None or not mediana or np.isnan(p25) or np.isnan(p75):
            return "normal"
        rel = (p75 - p25) / mediana
        if rel <= self._lim_var[0]:
            return "estavel"
        if rel >= self._lim_var[1] and largura_trecho_min >= config.VARIACAO_MIN_ALTA_MIN:
            return "alta"
        return "normal"

    def onibus_por_hora(self, shape: str, tipo: str) -> list[int]:
        """Ônibus por hora (0h a 23h) que a linha costuma ter, pelo intervalo
        médio observado em cada hora de operação típica; 0 fora dela."""
        k = (shape, tipo)
        if k not in self._perfis:
            v = [0] * 24
            for h in range(30):                  # partidas depois da meia-noite: h >= 24
                e = self._esp_hora.get((shape, tipo, h))
                if e and e[0] > 0 and (shape, tipo, h) in self.horas_operacao:
                    v[h % 24] = max(v[h % 24], round(60 / e[0]))
            self._perfis[k] = v
        return self._perfis[k]

    def tempo_por_hora(self, shape: str, tipo: str, frac: float) -> list:
        """Minutos no ônibus no trecho (fração frac do trajeto) para cada hora
        de saída, 0h a 23h, pela mediana histórica; None onde não há dados."""
        v: list = [None] * 24
        for h in range(30):                      # saídas depois da meia-noite: h >= 24
            m = self._med_hora.get((shape, tipo, h))
            if m is not None and v[h % 24] is None:
                v[h % 24] = max(1, round(frac * m))
        return v

    def padrao_linha(self, shape: str, tipo: str, hora: int,
                     frac: float | None = None) -> dict | None:
        """Como a linha costuma passar: regularidade dos intervalos na hora da
        viagem (pelo CV), ônibus por hora ao longo do dia e, se frac for dado,
        o tempo no ônibus no trecho em cada hora. None sem dados."""
        por_hora = self.onibus_por_hora(shape, tipo)
        if not any(por_hora):
            return None
        e = self._esp_hora.get((shape, tipo, hora))
        regularidade = intervalo = None
        if e and not np.isnan(e[1]):
            intervalo = round(e[0])
            regularidade = ("regular" if e[1] <= config.CV_REGULAR
                            else "irregular" if e[1] > config.CV_IRREGULAR
                            else "pouco_regular")
        r = {"hora": hora % 24, "intervalo_min": intervalo,
             "regularidade": regularidade, "onibus_por_hora": por_hora}
        if frac is not None:
            r["tempo_por_hora"] = self.tempo_por_hora(shape, tipo, frac)
        return r

    def _trecho_json(self, shape: str, stop_b: str, stop_a: str,
                     s_b: float, s_a: float, t: dict) -> dict:
        """Campos de um trecho de ônibus na resposta (comuns a direta e baldeação)."""
        info = self.linhas.get(shape, {})
        emb, des = self._parada(stop_b), self._parada(stop_a)
        return {
            "linha": info.get("servico"),
            "sentido": info.get("sentido"),
            "nome_linha": info.get("nome_linha"),
            "destino_linha": info.get("destino"),
            "shape_id": shape,
            "embarque": emb,
            "desembarque": des,
            "espera_min": round(t["espera"]),
            "metodo_espera": t["metodo"],
            "horario_embarque": hhmm(t["t_emb"]),
            "tempo_veiculo_min": round(t["veic"]),
            "tempo_veiculo_faixa_min": [round(t["faixa"][0]),
                                        round(t["faixa"][1])],
            # "dia ruim" (percentil 90): base do "chegar com folga"
            "tempo_veiculo_folga_min": round(t["veic_folga"]),
            "espera_folga_min": round(t["espera_folga"]),
            "chegada_ponto": hhmm(t["t_emb"] + t["veic"] * 60),
            "proximas_saidas": t["proximas"],
            "confianca": CONFIANCA.get(t["nivel"], "baixa"),
            "padrao_linha": self.padrao_linha(shape, t["tipo"], t["hora_ref"], t["frac"]),
            "variabilidade": t["variabilidade"],
            "geometria": self.trecho(shape, s_b, s_a, emb, des),
        }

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
            # Combinações com uma troca de ônibus (calculadas sempre).
            "opcoes_baldeacao": [],
            "mensagem": None,
        }

        # 1) Linhas diretas: paradas a até 800 m; se nenhuma linha direta
        #    servir, tenta com 1.000 m (caminhadas acima de 800 m saem com aviso).
        # 2) Baldeação (uma troca): calculada SEMPRE, não só sem linha direta.
        #    Uma direta com caminhada longa não esconde mais uma troca curta
        #    que deixa na porta (caso real: Lins -> Av. Pasteur, 457 x 457+107).
        #    O app mostra as duas listas e, no topo, a mais rápida de todas.
        # 3) Só se nada for encontrado: tenta de novo com paradas a até 1.500 m.
        finais, bald, sem_parada = self._buscar(
            o_lat, o_lon, d_lat, d_lon, t0, tipo, quando.weekday(), n, resp,
            (config.RAIO_DIRETA_M, config.RAIO_MAX_M), None)
        if not finais and not bald:
            msg_antes = resp["mensagem"]
            finais, bald, sem_parada = self._buscar(
                o_lat, o_lon, d_lat, d_lon, t0, tipo, quando.weekday(), n,
                resp, (config.RAIO_EXTRA_M,), config.RAIO_EXTRA_M)
            if finais or bald:
                resp["raio_ampliado_m"] = config.RAIO_EXTRA_M
            elif not sem_parada:
                resp["mensagem"] = msg_antes or resp["mensagem"]
        if sem_parada:
            # Sem parada por perto quase sempre é ponto fora da rede municipal
            # (ex.: Baixada Fluminense, servida por linhas intermunicipais que
            # não estão nos dados da Prefeitura); a mensagem diz isso.
            resp["mensagem"] = (f"Nenhuma parada de ônibus municipal a até "
                                f"{config.RAIO_EXTRA_M} m {sem_parada}. {AVISO_COBERTURA}")
            return resp
        resp["opcoes"] = finais[:n]
        resp["opcoes_baldeacao"] = bald
        return resp

    def chegar_ate(self, o_lat: float, o_lon: float, d_lat: float, d_lon: float,
                   alvo: datetime, n: int = config.N_OPCOES) -> dict:
        """Opções para CHEGAR até `alvo`, com a hora de sair de cada uma.

        1. Busca saindo CHEGAR_ATE_PRIMEIRA_BUSCA_MIN antes do alvo.
        2. Busca de novo saindo "alvo - tempo com folga da melhor opção", para
           os tempos (espera, trânsito da hora) serem os da hora certa.
        3. Em cada opção: "sair_com_folga" = alvo - total_folga_min (chega a
           tempo mesmo num dia ruim: espera e trânsito no percentil 90) e
           "sair_tipico" = alvo - total_min (chega a tempo num dia típico).
        As opções vêm da que deixa sair mais tarde com folga para a que exige
        sair mais cedo. Aproximação: a espera de linhas com horário fixo é a
        da hora da 2ª busca.
        """
        def todas(r):
            return r["opcoes"] + r["opcoes_baldeacao"]

        r = self.rotas(o_lat, o_lon, d_lat, d_lon,
                       alvo - timedelta(minutes=config.CHEGAR_ATE_PRIMEIRA_BUSCA_MIN), n)
        if todas(r):
            folga = min(o["total_folga_min"] for o in todas(r))
            r2 = self.rotas(o_lat, o_lon, d_lat, d_lon, alvo - timedelta(minutes=folga), n)
            if todas(r2):
                r = r2
        alvo_s = alvo.hour * 3600 + alvo.minute * 60
        for o in todas(r):
            o["sair_com_folga"] = hhmm(alvo_s - o["total_folga_min"] * 60)
            o["sair_tipico"] = hhmm(alvo_s - o["total_min"] * 60)
        r["opcoes"].sort(key=lambda o: o["total_folga_min"])
        r["opcoes_baldeacao"].sort(key=lambda o: o["total_folga_min"])
        r["consulta"]["chegar_ate"] = alvo.isoformat(timespec="minutes")
        return r

    def _buscar(self, o_lat, o_lon, d_lat, d_lon, t0, tipo, dia_semana, n,
                resp, raios, raio_bald):
        """Diretas (tentando cada raio em ordem) e baldeações para um nível de
        raio. Devolve (diretas, baldeações, onde_falta_parada)."""
        po = pdst = None
        c = pd.DataFrame()
        for raio in raios:
            po = self.paradas_proximas(o_lat, o_lon, raio)
            pdst = self.paradas_proximas(d_lat, d_lon, raio)
            c = (self._combinacoes(po, pdst)
                 if not (po.empty or pdst.empty) else pd.DataFrame())
            if not c.empty:
                break
        if po.empty or pdst.empty:
            return [], [], ("da origem" if po.empty else "do destino")
        finais = self._diretas(c, t0, tipo, dia_semana, resp)
        bald = self._baldeacoes(
            self.paradas_proximas(o_lat, o_lon, raio_bald),
            self.paradas_proximas(d_lat, d_lon, raio_bald),
            t0, tipo, dia_semana, 3 * n)     # sobra para o filtro abaixo
        # descarta a troca que é pior em tudo (chega depois E anda mais ou
        # igual) do que alguma linha direta: ela não seria escolhida
        def cam(o):
            return (o["caminhada_inicial_m"] + o["caminhada_final_m"]
                    + o.get("caminhada_troca_m", 0))
        bald = [b for b in bald
                if not any(d["total_min"] <= b["total_min"] and cam(d) <= cam(b)
                           for d in finais)]
        # as n de menor custo, mas sempre com a troca que MENOS ANDA (quem quer
        # caminhar pouco aceita demorar mais; casa com "Menos caminhada" no app)
        if len(bald) > n:
            menos = min(bald, key=lambda o: (cam(o), o["total_min"]))
            bald = bald[:n] if menos in bald[:n] else bald[:n - 1] + [menos]
        return finais, bald, None

    def _diretas(self, c: pd.DataFrame, t0: float, tipo: str,
                 dia_semana: int, resp: dict) -> list[dict]:
        """Opções de linha direta, já ordenadas e sem repetir linha e sentido.
        Quando não sobra nenhuma, deixa o motivo em resp["mensagem"]."""
        if c.empty:
            resp["mensagem"] = "Nenhuma linha direta liga a origem ao destino."
            return []
        c["acesso"] = minutos_caminhada(c["dist_m_b"])
        c["egresso"] = minutos_caminhada(c["dist_m_a"])
        c = (c.assign(cam=c["acesso"] + c["egresso"])
             .sort_values(["cam", "ordem_a"]).drop_duplicates("shape_id")
             .reset_index(drop=True))

        # tempo típico na hora em que o passageiro chega à parada
        c["t_parada"] = t0 + c["acesso"] * 60
        aval, tem_tempo = self._avaliar(c, tipo, dia_semana)
        if not tem_tempo:
            resp["mensagem"] = ("As linhas que ligam esses pontos não operam "
                                f"em {tipo.lower()} segundo o histórico.")
            return []

        opcoes = []
        for r, t in zip(c.itertuples(), aval):
            if t is None:
                continue
            total = r.acesso + t["espera"] + t["veic"] + r.egresso
            folga = r.acesso + t["espera_folga"] + t["veic_folga"] + r.egresso
            custo = (config.PESO_CAMINHADA * (r.acesso + r.egresso)
                     + config.PESO_ESPERA * t["espera"] + t["veic"])
            o = self._trecho_json(r.shape_id, r.stop_id_b, r.stop_id_a,
                                  r.s_m_b, r.s_m_a, t)
            o.update({
                "caminhada_inicial_min": round(r.acesso),
                "caminhada_inicial_m": round(r.dist_m_b),
                "caminhada_final_min": round(r.egresso),
                "caminhada_final_m": round(r.dist_m_a),
                "total_min": round(total),
                "total_folga_min": round(folga),
                "chegada_estimada": hhmm(t0 + total * 60),
                "aviso_caminhada": bool(max(r.dist_m_b, r.dist_m_a)
                                        > config.LIMITE_AVISO_CAMINHADA_M),
                "_custo": custo,
                "_cam": r.cam,
                "_faixa": t["faixa"][1] - t["faixa"][0],
            })
            opcoes.append(o)

        finais = _melhores(opcoes, lambda o: (o["linha"], o["sentido"]))
        if not finais:
            resp["mensagem"] = "Não há mais saídas hoje nas linhas encontradas."
        return finais

    # -------------------------------------------------------------- baldeação
    def _baldeacoes(self, po: pd.DataFrame, pdst: pd.DataFrame, t0: float,
                    tipo: str, dia_semana: int, n: int) -> list[dict]:
        """Combinações de duas linhas com uma troca de ônibus.

        1. 1º ônibus: trajetos com parada perto da origem (a mais próxima de
           cada trajeto). 2º ônibus: trajetos com parada perto do destino.
        2. Ponto de troca: uma parada do 1º trajeto DEPOIS do embarque e uma
           do 2º ANTES do desembarque, a até RAIO_BALDEACAO_M uma da outra
           (pode ser a mesma parada). A ordem na sequência, como na busca
           direta, resolve as linhas circulares.
        3. Pré-seleção barata: por par de trajetos, a troca com menor tempo
           aproximado (distância percorrida no ônibus a ~15 km/h + caminhadas);
           ficam os N_CANDIDATOS_BALDEACAO melhores pares.
        4. Para esses, os tempos de verdade, com o mesmo modelo da busca
           direta: o 2º trecho começa quando a pessoa chega ao ponto de troca
           (desembarque do 1º + caminhada), então a espera no ponto de troca
           usa o horário certo.
        """
        if po.empty or pdst.empty:
            return []
        pad = self.padroes
        b = (pad.merge(po[["stop_id", "dist_m"]], on="stop_id")
             .sort_values(["dist_m", "ordem"]).drop_duplicates("shape_id")
             .rename(columns={"dist_m": "dist_m_b"}))
        a = (pad.merge(pdst[["stop_id", "dist_m"]], on="stop_id")
             .sort_values(["dist_m", "ordem"]).drop_duplicates("shape_id")
             .rename(columns={"dist_m": "dist_m_a"}))
        if b.empty or a.empty:
            return []

        # paradas do 1º trajeto depois do embarque e do 2º antes do desembarque
        x = pad.merge(b, on="shape_id", suffixes=("_x", "_b"))
        x = x[x["ordem_x"] > x["ordem_b"]]
        y = pad.merge(a, on="shape_id", suffixes=("_y", "_a"))
        y = y[y["ordem_y"] < y["ordem_a"]]
        if x.empty or y.empty:
            return []

        pares = self._paradas_vizinhas(x["stop_id_x"].unique(),
                                       y["stop_id_y"].unique(),
                                       config.RAIO_BALDEACAO_M)
        if pares.empty:
            return []
        c = (x.merge(pares, on="stop_id_x")
             .merge(y, on="stop_id_y", suffixes=("_1", "_2")))
        c = c[c["shape_id_1"] != c["shape_id_2"]]
        servico = {s: v.get("servico") for s, v in self.linhas.items()}
        c = c[c["shape_id_1"].map(servico) != c["shape_id_2"].map(servico)]
        if c.empty:
            return []

        c = c.assign(
            acesso=minutos_caminhada(c["dist_m_b"]),
            troca=minutos_caminhada(c["dist_troca_m"]),
            egresso=minutos_caminhada(c["dist_m_a"]))
        # cada ônibus precisa andar um mínimo (TRECHO_MIN_BALDEACAO_MIN à
        # velocidade da pré-seleção): sem isso, "linha boa + outro ônibus por 1
        # ponto" parece ótimo na conta rápida e toma as vagas das trocas de verdade
        trecho_min_m = (config.TRECHO_MIN_BALDEACAO_MIN * 60
                        * config.VELOCIDADE_ONIBUS_PRE_MS)
        c = c[((c["s_m_x"] - c["s_m_b"]) >= trecho_min_m)
              & ((c["s_m_a"] - c["s_m_y"]) >= trecho_min_m)]
        if c.empty:
            return []
        no_onibus_m = ((c["s_m_x"] - c["s_m_b"]) + (c["s_m_a"] - c["s_m_y"]))
        c["pre"] = (no_onibus_m / config.VELOCIDADE_ONIBUS_PRE_MS / 60
                    + c["acesso"] + c["troca"] + c["egresso"])
        c = c.sort_values("pre").drop_duplicates(["shape_id_1", "shape_id_2"])
        c["cam_pre"] = c["acesso"] + c["troca"] + c["egresso"]
        rapidas = c.head(config.N_CANDIDATOS_BALDEACAO)
        andam_menos = (c.drop(rapidas.index).sort_values(["cam_pre", "pre"])
                       .head(config.N_CANDIDATOS_BALDEACAO_CAMINHADA))
        c = pd.concat([rapidas, andam_menos]).reset_index(drop=True)

        # 1º trecho: da origem ao ponto de troca
        t1 = pd.DataFrame({"shape_id": c["shape_id_1"],
                           "frac_dist_b": c["frac_dist_b"],
                           "frac_dist_a": c["frac_dist_x"],
                           "t_parada": t0 + c["acesso"] * 60})
        aval1, _ = self._avaliar(t1, tipo, dia_semana)
        ok = [i for i, t in enumerate(aval1) if t is not None]
        if not ok:
            return []
        c = c.loc[ok].reset_index(drop=True)
        aval1 = [aval1[i] for i in ok]

        # 2º trecho: começa quando a pessoa chega ao segundo ponto
        chega_troca = [t["t_emb"] + t["veic"] * 60 for t in aval1]
        t2 = pd.DataFrame({"shape_id": c["shape_id_2"],
                           "frac_dist_b": c["frac_dist_y"],
                           "frac_dist_a": c["frac_dist_a"],
                           "t_parada": np.array(chega_troca) + c["troca"] * 60})
        aval2, _ = self._avaliar(t2, tipo, dia_semana)

        opcoes = []
        for r, p, s in zip(c.itertuples(), aval1, aval2):
            if s is None or min(p["veic"], s["veic"]) < config.TRECHO_MIN_BALDEACAO_MIN:
                continue
            chegada = s["t_emb"] + s["veic"] * 60 + r.egresso * 60
            total = (chegada - t0) / 60
            cam = r.acesso + r.troca + r.egresso
            folga = (cam + p["espera_folga"] + p["veic_folga"]
                     + s["espera_folga"] + s["veic_folga"])
            custo = (config.PESO_CAMINHADA * cam
                     + config.PESO_ESPERA * (p["espera"] + s["espera"])
                     + p["veic"] + s["veic"])
            tr1 = self._trecho_json(r.shape_id_1, r.stop_id_b, r.stop_id_x,
                                    r.s_m_b, r.s_m_x, p)
            tr2 = self._trecho_json(r.shape_id_2, r.stop_id_y, r.stop_id_a,
                                    r.s_m_y, r.s_m_a, s)
            niveis = [tr1["confianca"], tr2["confianca"]]
            opcoes.append({
                "trechos": [tr1, tr2],
                "caminhada_inicial_min": round(r.acesso),
                "caminhada_inicial_m": round(r.dist_m_b),
                "caminhada_troca_min": round(r.troca),
                "caminhada_troca_m": round(r.dist_troca_m),
                "caminhada_final_min": round(r.egresso),
                "caminhada_final_m": round(r.dist_m_a),
                "total_min": round(total),
                "total_folga_min": round(max(folga, total)),
                "chegada_estimada": hhmm(chegada),
                # a confiança da combinação é a do trecho menos confiável
                "confianca": min(niveis, key=ORDEM_CONFIANCA.index),
                "aviso_caminhada": bool(max(r.dist_m_b, r.dist_troca_m, r.dist_m_a)
                                        > config.LIMITE_AVISO_CAMINHADA_M),
                "_custo": custo,
                "_cam": cam,
                "_faixa": ((p["faixa"][1] - p["faixa"][0])
                           + (s["faixa"][1] - s["faixa"][0])),
            })

        chave = (lambda o: tuple((t["linha"], t["sentido"]) for t in o["trechos"]))
        return _melhores(opcoes, chave)[:n]

    def _paradas_vizinhas(self, ids_x, ids_y, raio_m: float) -> pd.DataFrame:
        """Pares (stop_id_x, stop_id_y, dist_troca_m) a até raio_m.

        Usa uma grade de células do tamanho do raio: cada parada só é comparada
        com as das 9 células em volta, em vez de todas contra todas."""
        px = self.paradas.set_index("stop_id").loc[ids_x, ["lat", "lon"]]
        py = self.paradas.set_index("stop_id").loc[ids_y, ["lat", "lon"]]
        lat0 = np.radians(float(px["lat"].mean()))
        m_lat, m_lon = R_TERRA_M * np.pi / 180, R_TERRA_M * np.pi / 180 * np.cos(lat0)

        def celulas(p):
            return pd.DataFrame({
                "stop_id": p.index,
                "cx": np.floor(p["lon"].to_numpy() * m_lon / raio_m).astype(int),
                "cy": np.floor(p["lat"].to_numpy() * m_lat / raio_m).astype(int)})

        cx, cy = celulas(px), celulas(py)
        vizinhas = pd.DataFrame([(dx, dy) for dx in (-1, 0, 1) for dy in (-1, 0, 1)],
                                columns=["dx", "dy"])
        cx = cx.merge(vizinhas, how="cross")
        cx["cx"] += cx["dx"]
        cx["cy"] += cx["dy"]
        m = cx[["stop_id", "cx", "cy"]].merge(cy, on=["cx", "cy"],
                                              suffixes=("_x", "_y"))
        if m.empty:
            return pd.DataFrame(columns=["stop_id_x", "stop_id_y", "dist_troca_m"])
        d = haversine_m(px.loc[m["stop_id_x"], "lat"].to_numpy(),
                        px.loc[m["stop_id_x"], "lon"].to_numpy(),
                        py.loc[m["stop_id_y"], "lat"].to_numpy(),
                        py.loc[m["stop_id_y"], "lon"].to_numpy())
        m = m.assign(dist_troca_m=d)
        return (m[m["dist_troca_m"] <= raio_m]
                [["stop_id_x", "stop_id_y", "dist_troca_m"]]
                .reset_index(drop=True))


ORDEM_CONFIANCA = ["baixa", "media", "alta"]


def _melhores(opcoes: list[dict], chave) -> list[dict]:
    """Ordena pelo custo (empate: menos caminhada, faixa mais estreita), fica
    com a melhor opção de cada chave e tira os campos internos (com "_")."""
    opcoes = sorted(opcoes, key=lambda o: (o["_custo"], o["_cam"], o["_faixa"]))
    vistos, finais = set(), []
    for o in opcoes:
        k = chave(o)
        if k in vistos:
            continue
        vistos.add(k)
        finais.append({k2: v for k2, v in o.items() if not k2.startswith("_")})
    return finais
