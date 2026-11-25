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
    /** Busca "chegar até": a hora de chegada pedida (ISO), ou "". */
    public final String chegarAte;
    public final int aPeMin;
    /** Mensagem quando não há linha direta (ex.: "Nenhuma linha direta..."); "" se houver. */
    public final String mensagem;
    /** Linhas diretas. */
    public final List<Opcao> opcoes = new ArrayList<>();
    /** Combinações com uma troca de ônibus (a API calcula sempre). */
    public final List<Opcao> baldeacoes = new ArrayList<>();
    /** 1500 quando nada foi achado perto e a busca ampliou o raio; 0 nos outros casos. */
    public final int raioAmpliadoM;

    public Resposta(String json) throws JSONException {
        JSONObject o = new JSONObject(json);
        dadosAte = Json.texto(o, "dados_ate");
        JSONObject c = o.optJSONObject("consulta");
        tipoDia = c != null ? Json.texto(c, "tipo_dia") : "";
        horaConsulta = c != null ? Json.texto(c, "hora") : "";
        chegarAte = c != null ? Json.texto(c, "chegar_ate") : "";
        aPeMin = o.optInt("a_pe_min", 0);
        mensagem = Json.texto(o, "mensagem");
        raioAmpliadoM = o.optInt("raio_ampliado_m", 0);
        JSONArray lista = o.getJSONArray("opcoes");
        for (int i = 0; i < lista.length(); i++) opcoes.add(new Opcao(lista.getJSONObject(i)));
        // Ausente em respostas de versões antigas da API
        JSONArray bald = o.optJSONArray("opcoes_baldeacao");
        if (bald != null) {
            for (int i = 0; i < bald.length(); i++) baldeacoes.add(new Opcao(bald.getJSONObject(i)));
        }
    }
}
