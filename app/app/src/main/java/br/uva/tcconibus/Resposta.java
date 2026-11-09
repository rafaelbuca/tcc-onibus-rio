package br.uva.tcconibus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Resposta completa de /v1/rotas. */
public class Resposta {
    public final String dadosAte;
    public final String tipoDia;
    public final String horaConsulta;
    public final int aPeMin;
    /** Mensagem quando não há opções (ex.: sem linha direta); "" se houver. */
    public final String mensagem;
    public final List<Opcao> opcoes = new ArrayList<>();

    public Resposta(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        dadosAte = Json.texto(o, "dados_ate");
        JSONObject c = o.optJSONObject("consulta");
        tipoDia = c != null ? Json.texto(c, "tipo_dia") : "";
        horaConsulta = c != null ? Json.texto(c, "hora") : "";
        aPeMin = o.optInt("a_pe_min", 0);
        mensagem = Json.texto(o, "mensagem");
        JSONArray lista = o.getJSONArray("opcoes");
        for (int i = 0; i < lista.length(); i++) opcoes.add(new Opcao(lista.getJSONObject(i)));
    }
}
