package br.uva.tcconibus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Uma opção de viagem (uma linha direta) devolvida por /v1/rotas. */
public class Opcao {
    public final String linha;
    public final String sentido;
    public final String nomeLinha;
    public final String destinoLinha;
    public final Parada embarque;
    public final Parada desembarque;
    public final int caminhadaInicialMin;
    public final int caminhadaInicialM;
    public final int esperaMin;
    /** "estimada" (linha frequente) ou "horario" (próxima saída da grade). */
    public final String metodoEspera;
    public final String horarioEmbarque;
    public final int veiculoMin;
    public final int veiculoMinFaixa;
    public final int veiculoMaxFaixa;
    public final int caminhadaFinalMin;
    public final int caminhadaFinalM;
    public final int totalMin;
    public final String chegadaEstimada;
    public final List<String> proximasSaidas = new ArrayList<>();
    public final String confianca;
    public final boolean avisoCaminhada;
    /** Pontos [lat, lon] do trecho de ônibus, do embarque ao desembarque. */
    public final List<double[]> geometria = new ArrayList<>();
    /** JSON original, para passar a opção de uma tela para outra. */
    public final String json;

    public Opcao(JSONObject o) throws JSONException {
        json = o.toString();
        linha = Json.texto(o, "linha");
        sentido = Json.texto(o, "sentido");
        nomeLinha = Json.texto(o, "nome_linha");
        destinoLinha = Json.texto(o, "destino_linha");
        embarque = new Parada(o.getJSONObject("embarque"));
        desembarque = new Parada(o.getJSONObject("desembarque"));
        caminhadaInicialMin = o.getInt("caminhada_inicial_min");
        caminhadaInicialM = o.optInt("caminhada_inicial_m", 0);
        esperaMin = o.getInt("espera_min");
        metodoEspera = Json.texto(o, "metodo_espera");
        horarioEmbarque = Json.texto(o, "horario_embarque");
        veiculoMin = o.getInt("tempo_veiculo_min");
        JSONArray faixa = o.getJSONArray("tempo_veiculo_faixa_min");
        veiculoMinFaixa = faixa.getInt(0);
        veiculoMaxFaixa = faixa.getInt(1);
        caminhadaFinalMin = o.getInt("caminhada_final_min");
        caminhadaFinalM = o.optInt("caminhada_final_m", 0);
        totalMin = o.getInt("total_min");
        chegadaEstimada = Json.texto(o, "chegada_estimada");
        JSONArray prox = o.optJSONArray("proximas_saidas");
        if (prox != null) {
            for (int i = 0; i < prox.length(); i++) proximasSaidas.add(prox.getString(i));
        }
        confianca = Json.texto(o, "confianca");
        avisoCaminhada = o.optBoolean("aviso_caminhada", false);
        JSONArray geo = o.optJSONArray("geometria");
        if (geo != null) {
            for (int i = 0; i < geo.length(); i++) {
                JSONArray p = geo.getJSONArray(i);
                geometria.add(new double[]{p.getDouble(0), p.getDouble(1)});
            }
        }
    }

    public static Opcao deJson(String json) throws JSONException {
        return new Opcao(new JSONObject(json));
    }
}
