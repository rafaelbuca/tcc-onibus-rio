package br.uva.tcconibus;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Um trecho de ônibus: de um ponto de embarque a um ponto de desembarque. */
public class Trecho {
    public final String linha;
    /** Trajeto (shape_id), para o tempo real; "" em respostas antigas. */
    public final String shapeId;
    public final String sentido;
    public final String nomeLinha;
    public final String destinoLinha;
    public final Parada embarque;
    public final Parada desembarque;
    public final int esperaMin;
    /** "estimada" (linha frequente) ou "horario" (próxima saída da grade). */
    public final String metodoEspera;
    public final String horarioEmbarque;
    public final int veiculoMin;
    public final int veiculoMinFaixa;
    /** Tempo no ônibus pela tabela da Prefeitura (GTFS); -1 sem o dado. */
    public final int tempoProgramadoMin;
    public final int veiculoMaxFaixa;
    /** Hora estimada de chegada ao ponto de desembarque ("" em respostas antigas). */
    public final String chegadaPonto;
    public final List<String> proximasSaidas = new ArrayList<>();
    public final String confianca;
    /** Tempo no ônibus comparado ao resto da rede: "estavel", "alta", "normal" ou "". */
    public final String variabilidade;
    /** Pontos [lat, lon] do trecho de ônibus, do embarque ao desembarque. */
    public final List<double[]> geometria = new ArrayList<>();
    /** Padrão da linha (pode faltar em respostas antigas ou no exemplo gravado). */
    public final String regularidade;      // "regular", "pouco_regular", "irregular" ou ""
    public final int intervaloMin;         // 0 se desconhecido
    public final int[] onibusPorHora;      // 24 valores, ou null sem dados
    /** Hora (0-23) a que a regularidade se refere: saída do início da linha
     *  dos ônibus que passam no ponto na hora da viagem; -1 se não veio. */
    public final int horaPadrao;
    /** Minutos no ônibus neste trecho por hora (0 = sem dados), ou null. */
    public final int[] tempoPorHora;

    public Trecho(JSONObject o) throws JSONException {
        linha = Json.texto(o, "linha");
        shapeId = Json.texto(o, "shape_id");
        sentido = Json.texto(o, "sentido");
        nomeLinha = Json.texto(o, "nome_linha");
        destinoLinha = Json.texto(o, "destino_linha");
        embarque = new Parada(o.getJSONObject("embarque"));
        desembarque = new Parada(o.getJSONObject("desembarque"));
        esperaMin = o.getInt("espera_min");
        metodoEspera = Json.texto(o, "metodo_espera");
        horarioEmbarque = Json.texto(o, "horario_embarque");
        veiculoMin = o.getInt("tempo_veiculo_min");
        JSONArray faixa = o.getJSONArray("tempo_veiculo_faixa_min");
        veiculoMinFaixa = faixa.getInt(0);
        veiculoMaxFaixa = faixa.getInt(1);
        tempoProgramadoMin = o.optInt("tempo_programado_min", -1);
        chegadaPonto = Json.texto(o, "chegada_ponto");
        JSONArray prox = o.optJSONArray("proximas_saidas");
        if (prox != null) {
            for (int i = 0; i < prox.length(); i++) proximasSaidas.add(prox.getString(i));
        }
        confianca = Json.texto(o, "confianca");
        variabilidade = Json.texto(o, "variabilidade");
        JSONObject pl = o.optJSONObject("padrao_linha");
        JSONArray ph = pl == null ? null : pl.optJSONArray("onibus_por_hora");
        if (ph != null && ph.length() == 24) {
            regularidade = Json.texto(pl, "regularidade");
            horaPadrao = pl.isNull("hora") ? -1 : pl.optInt("hora", -1);
            intervaloMin = pl.isNull("intervalo_min") ? 0 : pl.optInt("intervalo_min", 0);
            onibusPorHora = new int[24];
            for (int i = 0; i < 24; i++) onibusPorHora[i] = ph.optInt(i, 0);
            JSONArray tp = pl.optJSONArray("tempo_por_hora");
            if (tp != null && tp.length() == 24) {
                tempoPorHora = new int[24];
                for (int i = 0; i < 24; i++) tempoPorHora[i] = tp.isNull(i) ? 0 : tp.optInt(i, 0);
            } else {
                tempoPorHora = null;
            }
        } else {
            regularidade = "";
            horaPadrao = -1;
            tempoPorHora = null;
            intervaloMin = 0;
            onibusPorHora = null;
        }
        JSONArray geo = o.optJSONArray("geometria");
        if (geo != null) {
            for (int i = 0; i < geo.length(); i++) {
                JSONArray p = geo.getJSONArray(i);
                geometria.add(new double[]{p.getDouble(0), p.getDouble(1)});
            }
        }
    }

    /** A espera estimada vale para linhas frequentes; senão é o horário da grade. */
    public boolean frequente() {
        return "estimada".equals(metodoEspera);
    }
}
