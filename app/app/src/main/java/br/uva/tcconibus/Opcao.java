package br.uva.tcconibus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Uma opção de viagem devolvida por /v1/rotas: uma linha direta (um trecho de
 * ônibus, em "opcoes") ou uma combinação com uma troca de ônibus (dois
 * trechos, em "opcoes_baldeacao").
 */
public class Opcao {
    /** Um trecho (linha direta) ou dois (baldeação), na ordem da viagem. */
    public final List<Trecho> trechos;
    public final int caminhadaInicialMin;
    public final int caminhadaInicialM;
    /** Caminhada entre o ponto onde se desce e o próximo ponto (0 se direta ou mesmo ponto). */
    public final int caminhadaTrocaMin;
    public final int caminhadaTrocaM;
    public final int caminhadaFinalMin;
    public final int caminhadaFinalM;
    public final int totalMin;
    public final String chegadaEstimada;
    public final String confianca;
    public final boolean avisoCaminhada;
    /** Passagem (do GTFS); tarifaTotal < 0 quando a API não mandou. */
    public final double tarifaTotal;
    public final double tarifaSemIntegracao;
    public final boolean tarifaIntegracao;
    public final boolean tarifaExecutiva;
    public final List<Double> tarifaPorTrecho;
    /** Total num dia ruim (espera e trânsito no percentil 90); -1 sem o dado. */
    public final int totalFolgaMin;
    /** Só na busca "chegar até": hora de sair com folga / num dia típico ("HH:MM"), ou "". */
    public final String sairComFolga, sairTipico;
    /** JSON original, para passar a opção de uma tela para outra. */
    public final String json;

    public Opcao(JSONObject o) throws JSONException {
        json = o.toString();
        JSONArray lista = o.optJSONArray("trechos");
        List<Trecho> t = new ArrayList<>();
        if (lista == null) {
            t.add(new Trecho(o));                 // linha direta: campos no próprio objeto
        } else {
            for (int i = 0; i < lista.length(); i++) t.add(new Trecho(lista.getJSONObject(i)));
        }
        trechos = Collections.unmodifiableList(t);
        caminhadaInicialMin = o.getInt("caminhada_inicial_min");
        caminhadaInicialM = o.optInt("caminhada_inicial_m", 0);
        caminhadaTrocaMin = o.optInt("caminhada_troca_min", 0);
        caminhadaTrocaM = o.optInt("caminhada_troca_m", 0);
        caminhadaFinalMin = o.getInt("caminhada_final_min");
        caminhadaFinalM = o.optInt("caminhada_final_m", 0);
        totalMin = o.getInt("total_min");
        chegadaEstimada = Json.texto(o, "chegada_estimada");
        confianca = Json.texto(o, "confianca");
        avisoCaminhada = o.optBoolean("aviso_caminhada", false);
        totalFolgaMin = o.optInt("total_folga_min", -1);
        sairComFolga = Json.texto(o, "sair_com_folga");
        sairTipico = Json.texto(o, "sair_tipico");
        JSONObject tf = o.optJSONObject("tarifa");
        List<Double> pt = new ArrayList<>();
        if (tf != null) {
            tarifaTotal = tf.optDouble("total", -1);
            tarifaSemIntegracao = tf.optDouble("sem_integracao", tarifaTotal);
            tarifaIntegracao = tf.optBoolean("integracao", false);
            tarifaExecutiva = tf.optBoolean("executiva", false);
            JSONArray p = tf.optJSONArray("por_trecho");
            if (p != null) for (int i = 0; i < p.length(); i++) pt.add(p.optDouble(i));
        } else {
            tarifaTotal = -1;
            tarifaSemIntegracao = -1;
            tarifaIntegracao = false;
            tarifaExecutiva = false;
        }
        tarifaPorTrecho = Collections.unmodifiableList(pt);
    }

    public static Opcao deJson(String json) throws JSONException {
        return new Opcao(new JSONObject(json));
    }

    /** Veio de uma busca "chegar até" (tem a hora de sair). */
    public boolean chegarAte() {
        return !sairComFolga.isEmpty();
    }

    public boolean baldeacao() {
        return trechos.size() > 1;
    }

    public Trecho primeiro() {
        return trechos.get(0);
    }

    public Trecho ultimo() {
        return trechos.get(trechos.size() - 1);
    }

    /** Caminhada somada (para ordenar por "Menos caminhada"). */
    public int caminhadaTotalMin() {
        return caminhadaInicialMin + caminhadaTrocaMin + caminhadaFinalMin;
    }
}
