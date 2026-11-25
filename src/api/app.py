"""
API REST do serviço de busca (seção 8.3 do projeto).

  GET /v1/saude                  estado do serviço e data dos dados
  GET /v1/endereco               coordenada -> endereço aproximado
  GET /v1/rotas                  opções de linhas diretas entre dois pontos
  GET /v1/geocodificar?q=texto   endereço -> coordenadas (Nominatim, com cache)
  GET /docs                      página interativa para testar (gerada pelo FastAPI)

A lógica está toda em src/busca/motor.py; aqui só se recebem os parâmetros,
chama-se o motor e devolve-se JSON.

Executar (na raiz do repositório, com o modelo já publicado):
  python src/api/app.py
e abrir http://localhost:8000/docs no navegador. Para o celular alcançar o
notebook na mesma rede Wi-Fi, use o IP do notebook (comando ipconfig no
Windows), por exemplo http://192.168.0.10:8000.
"""

import json
import os
import sys
import threading
import time
import urllib.parse
import urllib.request
from datetime import datetime
from pathlib import Path

from fastapi import FastAPI, HTTPException, Query

RAIZ = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(RAIZ / "src"), str(RAIZ / "src" / "busca"),
                str(RAIZ / "src" / "tempo_real")]
from motor import FUSO, Motor  # noqa: E402
from onibus import TempoReal  # noqa: E402
from tarifas import Tarifas  # noqa: E402
from programado import Programado  # noqa: E402

# Retângulo aproximado do município do Rio, para rejeitar coordenadas trocadas
LAT_MIN, LAT_MAX, LON_MIN, LON_MAX = -23.10, -22.73, -43.80, -43.09

app = FastAPI(title="TCC Ônibus Rio",
              description="Linhas diretas e tempos estimados a partir do "
                          "histórico aberto de viagens (DATA.RIO).",
              version="0.1")
_motor: Motor | None = None


def motor() -> Motor:
    global _motor
    if _motor is None:
        pasta = Path(os.environ.get("MODELO_DIR",
                                    RAIZ / "data" / "processed" / "modelo"))
        _motor = Motor.de_pasta(pasta)
    return _motor


def usar_motor(m: Motor) -> None:
    """Troca o motor (usado nos testes e para recarregar um modelo novo)."""
    global _motor, _tempo_real
    _motor = m
    _tempo_real = None


_tempo_real: TempoReal | None = None
_tarifas: Tarifas | None = None
_programado: Programado | None = None


def pasta_gtfs() -> Path:
    return Path(os.environ.get("GTFS_DIR", RAIZ / "data" / "raw" / "gtfs_2026_09"))


def programado() -> Programado:
    """Tempo programado dos trechos (stop_times do GTFS), para o "programado × real".
    A tabela é lida em segundo plano na primeira vez (alguns segundos)."""
    global _programado
    if _programado is None:
        _programado = Programado(pasta_gtfs())
        _programado.carregar_em_segundo_plano()
    return _programado


def tarifas() -> Tarifas:
    """Preço das passagens (fare_attributes / fare_rules do GTFS do projeto)."""
    global _tarifas
    if _tarifas is None:
        _tarifas = Tarifas(pasta_gtfs())
    return _tarifas


def tempo_real() -> TempoReal:
    """Posição dos ônibus em tempo real (feed GTFS-RT da SMTR), com o GTFS do
    projeto para saber a linha e o sentido de cada ônibus."""
    global _tempo_real
    if _tempo_real is None:
        _tempo_real = TempoReal(motor(), pasta_gtfs())
    return _tempo_real


def usar_tempo_real(t: TempoReal) -> None:
    """Troca o leitor de tempo real (usado nos testes)."""
    global _tempo_real
    _tempo_real = t


def _validar(lat: float, lon: float, nome: str) -> None:
    if not (LAT_MIN <= lat <= LAT_MAX and LON_MIN <= lon <= LON_MAX):
        raise HTTPException(422, f"{nome} fora do município do Rio de Janeiro "
                                 f"(lat {lat}, lon {lon}).")


@app.get("/v1/saude")
def saude():
    mo = motor()
    m = mo.meta
    lim = getattr(mo, "_lim_var", None)
    return {"status": "ok", "dados_ate": m.get("dados_ate"),
            # quartis da largura relativa da faixa (rótulos estável / varia bastante)
            "limites_variabilidade": [round(x, 3) for x in lim] if lim else None,
            "trajetos": m.get("trajetos"), "paradas": m.get("paradas"),
            "agora": datetime.now(FUSO).isoformat(timespec="seconds")}


@app.get("/v1/rotas")
def rotas(origem_lat: float, origem_lon: float,
          destino_lat: float, destino_lon: float,
          hora: str | None = Query(None, description="ISO 8601, ex.: "
                                   "2026-11-05T08:30; padrão: agora"),
          chegar_ate: str | None = Query(None, description="chegar até (ISO 8601); "
                                         "devolve a hora de sair de cada opção"),
          n: int = Query(5, ge=1, le=10)):
    _validar(origem_lat, origem_lon, "Origem")
    _validar(destino_lat, destino_lon, "Destino")
    quando = _data_hora(hora, "hora")
    alvo = _data_hora(chegar_ate, "chegar_ate")
    if alvo is not None:
        resp = motor().chegar_ate(origem_lat, origem_lon, destino_lat, destino_lon, alvo, n)
    else:
        resp = motor().rotas(origem_lat, origem_lon, destino_lat, destino_lon, quando, n)
    resp = tarifas().aplicar(resp)          # "tarifa" em cada opção (se o GTFS tiver)
    return programado().aplicar(resp)       # "tempo_programado_min" em cada trecho


def _data_hora(texto: str | None, campo: str) -> datetime | None:
    if not texto:
        return None
    try:
        d = datetime.fromisoformat(texto)
    except ValueError:
        raise HTTPException(422, f"{campo} deve estar no formato ISO 8601, "
                                 "ex.: 2026-11-05T08:30")
    return d.astimezone(FUSO).replace(tzinfo=None) if d.tzinfo is not None else d


# ------------------------------------------------------------ geocodificação
# Nominatim (OpenStreetMap): política de uso pede no máximo 1 requisição por
# segundo e identificação da aplicação. Respostas ficam em cache na memória.
_cache: dict[str, list] = {}
_trava = threading.Lock()
_ultima = [0.0]
NOMINATIM = "https://nominatim.openstreetmap.org/search"
USER_AGENT = "tcc-onibus-rio/0.1 (trabalho academico, Universidade Veiga de Almeida)"


NOMINATIM_REVERSO = "https://nominatim.openstreetmap.org/reverse"


def _nominatim(url: str):
    """GET no Nominatim respeitando 1 requisição por segundo."""
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    with _trava:
        espera = 1.0 - (time.time() - _ultima[0])
        if espera > 0:
            time.sleep(espera)
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                return json.loads(r.read().decode("utf-8"))
        except Exception as e:  # rede, bloqueio ou serviço fora do ar
            raise HTTPException(503, f"Geocodificação indisponível: {e}")
        finally:
            _ultima[0] = time.time()


@app.get("/v1/tempo-real/proximo")
def proximo_onibus(shape_id: str = Query(..., description="trajeto (shape_id do trecho)"),
                   stop_id: str = Query(..., description="ponto de embarque do trecho"),
                   apos_min: float = Query(0, ge=0, le=180,
                                           description="minutos até a pessoa chegar ao ponto; "
                                                       "vale o 1º ônibus que chega depois"),
                   veiculo: str | None = Query(None, description="acompanhar este ônibus"),
                   caminho: bool = Query(False, description="incluir o rastro até o ponto")):
    """Próximo ônibus do trajeto até o ponto, pela posição GPS de agora (feed
    GTFS-Realtime da SMTR) e pela velocidade real do ônibus (histórico no começo).
    status: a_caminho, no_ponto, nenhum, indisponivel (feed fora do ar) e, ao
    acompanhar um ônibus (veiculo=), passou ou perdido."""
    r = tempo_real().proximo(shape_id, stop_id, apos_min, veiculo=veiculo,
                             com_caminho=caminho)
    r["fonte"] = "SMTR / Prefeitura do Rio, data.rio (CC BY 4.0)"
    return r


@app.get("/v1/geocodificar")
def geocodificar(q: str = Query(..., min_length=3)):
    chave = q.strip().lower()
    if chave in _cache:
        return {"consulta": q, "resultados": _cache[chave], "cache": True}
    params = urllib.parse.urlencode({
        "q": q, "format": "jsonv2", "limit": 5, "countrycodes": "br",
        "viewbox": f"{LON_MIN},{LAT_MAX},{LON_MAX},{LAT_MIN}", "bounded": 1})
    dados = _nominatim(f"{NOMINATIM}?{params}")
    res = [{"nome": d.get("display_name"), "lat": float(d["lat"]),
            "lon": float(d["lon"])} for d in dados]
    _cache[chave] = res
    return {"consulta": q, "resultados": res, "cache": False}


def resumo_endereco(d: dict) -> str:
    """Resposta do Nominatim reverso -> "Rua X, 123, Bairro" (o que houver)."""
    a = d.get("address") or {}
    rua = a.get("road") or a.get("pedestrian") or a.get("square")
    numero = a.get("house_number")
    bairro = (a.get("suburb") or a.get("neighbourhood") or a.get("city_district")
              or a.get("quarter"))
    partes = [p for p in (rua, numero if rua else None, bairro) if p]
    if partes:
        return ", ".join(partes)
    nome = d.get("display_name") or ""
    return ", ".join(x.strip() for x in nome.split(",")[:2])


@app.get("/v1/endereco")
def endereco(lat: float, lon: float):
    """Coordenada -> endereço aproximado (para mostrar 'Perto de ...' no app)."""
    chave = f"rev:{lat:.4f},{lon:.4f}"      # ~10 m: evita repetir a consulta
    if chave not in _cache:
        params = urllib.parse.urlencode({
            "lat": lat, "lon": lon, "format": "jsonv2", "zoom": 18,
            "addressdetails": 1})
        _cache[chave] = resumo_endereco(_nominatim(f"{NOMINATIM_REVERSO}?{params}"))
    return {"lat": lat, "lon": lon, "endereco": _cache[chave]}


if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=int(os.environ.get("PORTA", 8000)))
