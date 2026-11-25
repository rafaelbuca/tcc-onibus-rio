"""Testa o feed de posição dos ônibus em tempo real (GTFS-Realtime da SMTR).

Passo 0 da melhoria "ônibus no mapa": confere se o feed responde no seu PC,
quantos ônibus ele traz, quão recentes são as posições e se os códigos de linha
e de viagem batem com o GTFS que o projeto usa.

Uso (com a .venv ativa):
    python src/tempo_real/testar_feed.py --gtfs data/raw/gtfs_2026_09

Fonte: SMTR / Prefeitura do Rio de Janeiro, data.rio (CC BY 4.0). O feed é
beta; as APIs antigas em JSON (/gps/sppo etc.) estão sendo desligadas.
"""
from __future__ import annotations

import argparse
import statistics
import sys
import time
from pathlib import Path

import httpx

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gtfs_rt  # noqa: E402  (lê o feed com o protobuf já instalado)

URL = "https://dados.mobilidade.rio/gtfs/realtime/onibus/vehicle-positions"


def baixar(url: str = URL):
    r = httpx.get(url, timeout=30, follow_redirects=True)
    print(f"HTTP {r.status_code} · {len(r.content) / 1024:.0f} KB")
    r.raise_for_status()
    feed = gtfs_rt.FeedMessage()
    feed.ParseFromString(r.content)
    return feed


def resumo(feed, gtfs: Path | None) -> None:
    agora = time.time()
    veics = [e.vehicle for e in feed.entity if e.HasField("vehicle")]
    print(f"Horário do feed: {time.strftime('%d/%m %H:%M:%S', time.localtime(feed.header.timestamp))}")
    print(f"Ônibus no feed: {len(veics)}")
    if not veics:
        return
    idades = [agora - v.timestamp for v in veics if v.timestamp]
    if idades:
        print(f"Idade das posições: mediana {statistics.median(idades):.0f} s, "
              f"90% até {sorted(idades)[int(0.9 * len(idades))]:.0f} s")
    com_route = sum(1 for v in veics if v.trip.route_id)
    com_trip = sum(1 for v in veics if v.trip.trip_id)
    print(f"Com route_id: {com_route} · com trip_id: {com_trip}")

    print("\nExemplos:")
    for v in veics[:5]:
        print(f"  ônibus {v.vehicle.id or v.vehicle.label!s:>8} | route_id {v.trip.route_id or '-':>12}"
              f" | trip_id {v.trip.trip_id[:12] or '-':>12} | sentido {v.trip.direction_id}"
              f" | {v.position.latitude:.5f},{v.position.longitude:.5f}"
              f" | {v.position.speed:.0f} | há {agora - v.timestamp:.0f} s")

    if gtfs:
        import pandas as pd
        rotas = set(pd.read_csv(gtfs / "routes.txt", dtype=str)["route_id"])
        viagens = set(pd.read_csv(gtfs / "trips.txt", dtype=str)["trip_id"])
        r_ok = sum(1 for v in veics if v.trip.route_id in rotas)
        t_ok = sum(1 for v in veics if v.trip.trip_id in viagens)
        print(f"\nBatem com o GTFS do projeto ({gtfs.name}): "
              f"route_id {r_ok}/{com_route} · trip_id {t_ok}/{com_trip}")
        # O sentido (direction_id) do feed é o mesmo do GTFS? Conferido nas
        # viagens cujo trip_id existe no GTFS do projeto.
        tr = pd.read_csv(gtfs / "trips.txt", dtype=str, usecols=["trip_id", "direction_id"])
        sentido = dict(zip(tr["trip_id"], tr["direction_id"]))
        pares = [(str(v.trip.direction_id), sentido[v.trip.trip_id]) for v in veics
                 if v.trip.trip_id in sentido]
        iguais = sum(1 for a, b in pares if a == b)
        print(f"Sentido igual ao do GTFS: {iguais}/{len(pares)}")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--gtfs", type=Path, help="pasta do GTFS (ex.: data/raw/gtfs_2026_09)")
    ap.add_argument("--url", default=URL)
    a = ap.parse_args()
    resumo(baixar(a.url), a.gtfs)


if __name__ == "__main__":
    main()
