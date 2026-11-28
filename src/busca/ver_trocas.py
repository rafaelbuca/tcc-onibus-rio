"""Lista as opções (diretas e com troca) que o motor acha para um trajeto,
com tempo e caminhada de cada uma. Serve para conferir por que uma linha ou
uma troca aparece ou não no app.

Uso (com a .venv ativa, na pasta do projeto):
    python src/busca/ver_trocas.py --origem -22.9095 -43.2817 --destino -22.9542 -43.1685 --hora 2026-11-30T12:00
    python src/busca/ver_trocas.py ... --linhas 247 107     (destaca essa troca)
"""
from __future__ import annotations

import argparse
import sys
from datetime import datetime
from pathlib import Path

RAIZ = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(RAIZ / "src"))
sys.path.insert(0, str(RAIZ / "src" / "busca"))
from motor import Motor  # noqa: E402


def cam_min(o: dict) -> int:
    return (o["caminhada_inicial_min"] + o.get("caminhada_troca_min", 0)
            + o["caminhada_final_min"])


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--origem", nargs=2, type=float, required=True, metavar=("LAT", "LON"))
    ap.add_argument("--destino", nargs=2, type=float, required=True, metavar=("LAT", "LON"))
    ap.add_argument("--hora", help="AAAA-MM-DDTHH:MM (padrão: agora)")
    ap.add_argument("--linhas", nargs=2, help="troca a destacar, ex.: 247 107")
    ap.add_argument("--modelo", default=str(RAIZ / "data" / "processed" / "modelo"))
    a = ap.parse_args()
    m = Motor.de_pasta(Path(a.modelo))
    quando = datetime.fromisoformat(a.hora) if a.hora else None
    r = m.rotas(*a.origem, *a.destino, quando, n=10)
    print(f"Saída {r['consulta'].get('hora')} · {r['consulta'].get('tipo_dia')}")
    if r.get("mensagem"):
        print("Mensagem:", r["mensagem"])
    print("\nDIRETAS")
    for o in r["opcoes"]:
        print(f"  {o['linha']:>6}  {o['total_min']:>4} min  a pé {cam_min(o):>3} min")
    print("\nCOM TROCA (as 10 melhores; o app mostra 5)")
    achou = False
    for o in r["opcoes_baldeacao"]:
        ls = [t["linha"] for t in o["trechos"]]
        marca = ""
        if a.linhas and ls == a.linhas:
            marca, achou = "   <== esta", True
        print(f"  {' -> '.join(ls):>14}  {o['total_min']:>4} min  a pé {cam_min(o):>3} min"
              f"  (2º ônibus: {o['trechos'][1]['tempo_veiculo_min']} min, espera "
              f"{o['trechos'][1]['espera_min']} min){marca}")
    if a.linhas and not achou:
        print(f"\nA troca {' -> '.join(a.linhas)} não está entre as 10. Mande esta saída.")


if __name__ == "__main__":
    main()
