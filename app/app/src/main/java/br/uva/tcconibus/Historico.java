package br.uva.tcconibus;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

/**
 * Histórico de viagens, só no celular (arquivo historico.json na pasta
 * privada do app). É o que o Sinalzinho usa para responder "quantas viagens
 * fiz em setembro?" e parecidas.
 *
 * Uma "viagem" é a opção em que a pessoa tocou "Estou no ônibus" no detalhe
 * (só olhar opções não conta). Se ela marcar outra opção para o mesmo destino
 * em até 60 min (pegou outro ônibus, marcou errado), a nova SUBSTITUI a
 * anterior, para não contar a mesma ida duas vezes.
 */
final class Historico {

    private static final String ARQUIVO = "historico.json";
    /** Limite de viagens guardadas (cada uma tem uns 3 KB, com o desenho do trajeto). */
    static final int MAX_VIAGENS = 400;
    /** Marcações para o mesmo destino nesse intervalo contam como uma viagem só. */
    static final long JANELA_MESMA_BUSCA_MS = 60 * 60_000L;

    private Historico() {
    }

    /** Chamado pelo botão "Estou no ônibus" da tela de detalhe. */
    static void registrar(Context c, Intent i, Opcao o) {
        try {
            double dlat = i.getDoubleExtra("dlat", Double.NaN);
            double dlon = i.getDoubleExtra("dlon", Double.NaN);
            if (Double.isNaN(dlat) || Double.isNaN(dlon)) return;
            JSONObject busca = new JSONObject()
                    .put("dados_ate", texto(i, "dados_ate"))
                    .put("tipo_dia", texto(i, "tipo_dia"))
                    .put("hora_consulta", texto(i, "hora_consulta"))
                    .put("origem_nome", texto(i, "origem_nome"))
                    .put("destino_nome", texto(i, "destino_nome"));
            for (String k : new String[]{"olat", "olon", "dlat", "dlon"}) {
                double v = i.getDoubleExtra(k, Double.NaN);
                if (!Double.isNaN(v)) busca.put(k, v);
            }
            JSONArray linhas = new JSONArray();
            int espera = 0;
            for (Trecho t : o.trechos) {
                linhas.put(t.linha);
                espera += t.esperaMin;
            }
            JSONObject v = new JSONObject()
                    .put("em", System.currentTimeMillis())
                    .put("origem_nome", texto(i, "origem_nome"))
                    .put("destino_nome", texto(i, "destino_nome"))
                    .put("dlat", dlat).put("dlon", dlon)
                    .put("linhas", linhas)
                    .put("total_min", o.totalMin)
                    .put("espera_min", espera)
                    .put("caminhada_min", o.caminhadaTotalMin())
                    .put("tarifa", o.tarifaTotal)
                    .put("opcao", new JSONObject(o.json))
                    .put("busca", busca);

            JSONArray todas = ler(c);
            int ultima = todas.length() - 1;
            if (ultima >= 0) {
                JSONObject a = todas.getJSONObject(ultima);
                boolean recente = System.currentTimeMillis() - a.optLong("em") < JANELA_MESMA_BUSCA_MS;
                boolean mesmoDestino = Viagem.distanciaM(a.optDouble("dlat"), a.optDouble("dlon"),
                        dlat, dlon) <= Sinalzinho.RAIO_LUGAR_M;
                if (recente && mesmoDestino) todas.remove(ultima);
            }
            todas.put(v);
            while (todas.length() > MAX_VIAGENS) todas.remove(0);
            gravar(c, todas);
        } catch (JSONException | RuntimeException ignorado) {
            // histórico é um extra: se falhar, o app segue normal
        }
    }

    static List<Viagem> viagens(Context c) {
        return deJson(ler(c));
    }

    static void limpar(Context c) {
        new File(c.getFilesDir(), ARQUIVO).delete();
    }

    static List<Viagem> deJson(JSONArray a) {
        List<Viagem> r = new ArrayList<>();
        for (int k = 0; k < a.length(); k++) {
            try {
                JSONObject v = a.getJSONObject(k);
                JSONArray la = v.getJSONArray("linhas");
                List<String> linhas = new ArrayList<>();
                for (int j = 0; j < la.length(); j++) linhas.add(la.getString(j));
                JSONObject op = v.optJSONObject("opcao");
                JSONObject bu = v.optJSONObject("busca");
                r.add(new Viagem(v.getLong("em"), Json.texto(v, "origem_nome"),
                        Json.texto(v, "destino_nome"), v.getDouble("dlat"), v.getDouble("dlon"),
                        linhas, v.getInt("total_min"), v.optInt("espera_min"),
                        v.optInt("caminhada_min"), v.optDouble("tarifa", -1),
                        op == null ? null : op.toString(), bu == null ? null : bu.toString()));
            } catch (JSONException ignorado) {
                // item corrompido: pula
            }
        }
        return r;
    }

    /**
     * Histórico de EXEMPLO para o modo demonstração (nada é gravado): as
     * opções da resposta gravada Central → Copacabana, espalhadas de setembro
     * até hoje, para o Sinalzinho ter o que responder na apresentação.
     */
    static List<Viagem> exemplo(String respostaJson, double[] origem, double[] destino) {
        List<Viagem> r = new ArrayList<>();
        try {
            Resposta resp = new Resposta(respostaJson);
            List<Opcao> ops = new ArrayList<>(resp.opcoes);
            ops.addAll(resp.baldeacoes);
            if (ops.isEmpty()) return r;
            JSONObject busca = new JSONObject()
                    .put("dados_ate", resp.dadosAte).put("tipo_dia", resp.tipoDia)
                    .put("hora_consulta", resp.horaConsulta)
                    .put("origem_nome", "Central do Brasil").put("destino_nome", "Copacabana")
                    .put("olat", origem[0]).put("olon", origem[1])
                    .put("dlat", destino[0]).put("dlon", destino[1]);
            Calendar c = Calendar.getInstance();
            c.add(Calendar.DAY_OF_MONTH, -80);
            c.set(Calendar.HOUR_OF_DAY, 8);
            c.set(Calendar.MINUTE, 0);
            // padrão fixo (não aleatório): a resposta é a mesma a cada apresentação
            int[] escolha = {0, 0, 1, 0, 2, 0, 1, 0, 0, 3, 0, 1, 0, 2, 0, 0};
            for (int k = 0; k < escolha.length; k++) {
                Opcao o = ops.get(escolha[k] % ops.size());
                List<String> linhas = new ArrayList<>();
                int espera = 0;
                for (Trecho t : o.trechos) {
                    linhas.add(t.linha);
                    espera += t.esperaMin;
                }
                r.add(new Viagem(c.getTimeInMillis(), "Central do Brasil", "Copacabana",
                        destino[0], destino[1], linhas, o.totalMin, espera, o.caminhadaTotalMin(),
                        o.tarifaTotal >= 0 ? o.tarifaTotal : 5.0, o.json, busca.toString()));
                c.add(Calendar.DAY_OF_MONTH, 5);
            }
        } catch (JSONException ignorado) {
            // sem exemplo
        }
        return r;
    }

    // ------------------------------------------------------------ arquivo
    private static JSONArray ler(Context c) {
        File f = new File(c.getFilesDir(), ARQUIVO);
        if (!f.exists()) return new JSONArray();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int lidos = 0;
            while (lidos < b.length) {
                int n = in.read(b, lidos, b.length - lidos);
                if (n < 0) break;
                lidos += n;
            }
            return new JSONArray(new String(b, 0, lidos, StandardCharsets.UTF_8));
        } catch (IOException | JSONException e) {
            return new JSONArray();
        }
    }

    private static void gravar(Context c, JSONArray a) {
        // grava num temporário e troca: se o app fechar no meio, o arquivo antigo fica inteiro
        File tmp = new File(c.getFilesDir(), ARQUIVO + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            return;
        }
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(new File(c.getFilesDir(), ARQUIVO));
    }

    private static String texto(Intent i, String k) {
        String s = i.getStringExtra(k);
        return s == null ? "" : s;
    }
}
