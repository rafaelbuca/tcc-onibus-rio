package br.uva.tcconibus;

import org.json.JSONObject;

/** Pequenos auxiliares para ler o JSON da API. */
final class Json {
    private Json() { }

    /** Texto do campo, ou "" se ele não existir ou for null.
     *  (No Android, optString devolve a palavra "null" para valores nulos.) */
    static String texto(JSONObject o, String campo) {
        return o.isNull(campo) ? "" : o.optString(campo, "");
    }
}
