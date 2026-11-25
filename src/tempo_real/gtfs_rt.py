"""Leitura do feed GTFS-Realtime (VehiclePositions) sem pacote extra.

O formato é protobuf. Em vez de depender de gtfs-realtime-bindings, as poucas
mensagens que usamos são declaradas aqui com os mesmos números de campo da
especificação (https://gtfs.org/realtime/), e o protobuf, que já vem com as
bibliotecas do Google Cloud, faz a leitura. Campos que não declaramos são
simplesmente ignorados. Enums são lidos como inteiros (mesma codificação).
"""
from __future__ import annotations

from google.protobuf import descriptor_pb2, descriptor_pool, message_factory

_T = descriptor_pb2.FieldDescriptorProto


def _arquivo() -> descriptor_pb2.FileDescriptorProto:
    f = descriptor_pb2.FileDescriptorProto(name="sinal_gtfs_rt.proto",
                                           package="sinal_rt", syntax="proto2")

    def msg(nome, campos):
        m = f.message_type.add(name=nome)
        for n, num, tipo, *rest in campos:
            c = m.field.add(name=n, number=num, type=tipo,
                            label=_T.LABEL_REPEATED if "rep" in rest else _T.LABEL_OPTIONAL)
            if tipo == _T.TYPE_MESSAGE:
                c.type_name = ".sinal_rt." + rest[0]

    msg("FeedHeader", [("gtfs_realtime_version", 1, _T.TYPE_STRING),
                       ("incrementality", 2, _T.TYPE_INT32),
                       ("timestamp", 3, _T.TYPE_UINT64)])
    msg("TripDescriptor", [("trip_id", 1, _T.TYPE_STRING),
                           ("start_time", 2, _T.TYPE_STRING),
                           ("start_date", 3, _T.TYPE_STRING),
                           ("schedule_relationship", 4, _T.TYPE_INT32),
                           ("route_id", 5, _T.TYPE_STRING),
                           ("direction_id", 6, _T.TYPE_UINT32)])
    msg("VehicleDescriptor", [("id", 1, _T.TYPE_STRING),
                              ("label", 2, _T.TYPE_STRING),
                              ("license_plate", 3, _T.TYPE_STRING)])
    msg("Position", [("latitude", 1, _T.TYPE_FLOAT),
                     ("longitude", 2, _T.TYPE_FLOAT),
                     ("bearing", 3, _T.TYPE_FLOAT),
                     ("odometer", 4, _T.TYPE_DOUBLE),
                     ("speed", 5, _T.TYPE_FLOAT)])
    msg("VehiclePosition", [("trip", 1, _T.TYPE_MESSAGE, "TripDescriptor"),
                            ("position", 2, _T.TYPE_MESSAGE, "Position"),
                            ("current_stop_sequence", 3, _T.TYPE_UINT32),
                            ("current_status", 4, _T.TYPE_INT32),
                            ("timestamp", 5, _T.TYPE_UINT64),
                            ("congestion_level", 6, _T.TYPE_INT32),
                            ("stop_id", 7, _T.TYPE_STRING),
                            ("vehicle", 8, _T.TYPE_MESSAGE, "VehicleDescriptor")])
    msg("FeedEntity", [("id", 1, _T.TYPE_STRING),
                       ("is_deleted", 2, _T.TYPE_BOOL),
                       ("vehicle", 4, _T.TYPE_MESSAGE, "VehiclePosition")])
    msg("FeedMessage", [("header", 1, _T.TYPE_MESSAGE, "FeedHeader"),
                        ("entity", 2, _T.TYPE_MESSAGE, "FeedEntity", "rep")])
    return f


_pool = descriptor_pool.DescriptorPool()
_pool.Add(_arquivo())


def _classe(nome: str):
    d = _pool.FindMessageTypeByName("sinal_rt." + nome)
    if hasattr(message_factory, "GetMessageClass"):          # protobuf >= 4.21
        return message_factory.GetMessageClass(d)
    return message_factory.MessageFactory(_pool).GetPrototype(d)


FeedMessage = _classe("FeedMessage")


def posicoes(conteudo: bytes) -> tuple[int, list[dict]]:
    """(horário do feed em epoch, lista de ônibus com posição)."""
    feed = FeedMessage()
    feed.ParseFromString(conteudo)
    out = []
    for e in feed.entity:
        if not e.HasField("vehicle") or not e.vehicle.HasField("position"):
            continue
        v = e.vehicle
        out.append({
            "veiculo": v.vehicle.id or v.vehicle.label or e.id,
            "route_id": v.trip.route_id,
            "trip_id": v.trip.trip_id,
            "direction_id": v.trip.direction_id if v.trip.HasField("direction_id") else None,
            "lat": float(v.position.latitude),
            "lon": float(v.position.longitude),
            "timestamp": int(v.timestamp) or int(feed.header.timestamp),
        })
    return int(feed.header.timestamp), out
