package br.uva.tcconibus;

import org.json.JSONException;
import org.json.JSONObject;

/** Ponto de embarque ou desembarque devolvido pela API. */
public class Parada {
    public final String stopId;
    public final String nome;
    public final double lat;
    public final double lon;

    public Parada(JSONObject o) throws JSONException {
        stopId = o.getString("stop_id");
        nome = Json.texto(o, "nome");
        lat = o.getDouble("lat");
        lon = o.getDouble("lon");
    }
}
