package br.uva.tcconibus;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Cliente da API de busca (src/api/app.py).
 *
 * As chamadas de rede rodam numa thread separada (o Android proíbe rede na
 * thread da tela) e o resultado volta para a thread da tela pelo Retorno.
 * Usa só bibliotecas padrão do Android: HttpURLConnection e org.json.
 */
public final class Api {
    private Api() { }

    public interface Retorno<T> {
        void ok(T valor);
        void erro(String mensagem);
    }

    /** Lugar encontrado pela geocodificação. */
    public static class Local {
        public final String nome;
        public final double lat;
        public final double lon;

        Local(String nome, double lat, double lon) {
            this.nome = nome;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private static final ExecutorService REDE = Executors.newSingleThreadExecutor();
    private static final Handler TELA = new Handler(Looper.getMainLooper());
    private static final String PREFS = "config";
    private static final String CHAVE_URL = "url_base";
    private static final String URL_PADRAO = "http://192.168.0.10:8000";
    private static final String CHAVE_DEMO = "modo_demo";

    // ------------------------------------------------------------ endereço da API
    /** Endereço do notebook com a API, ex.: http://192.168.0.10:8000 */
    public static String urlBase(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.getString(CHAVE_URL, URL_PADRAO);
    }

    public static void salvarUrlBase(Context c, String url) {
        String u = url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(CHAVE_URL, u).apply();
    }

    /** Modo demonstração: usa a resposta gravada no app, sem servidor. */
    public static boolean modoDemo(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(CHAVE_DEMO, false);
    }

    public static void salvarModoDemo(Context c, boolean ligado) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(CHAVE_DEMO, ligado).apply();
    }

    // ------------------------------------------------------------ chamadas
    /** GET /v1/saude: devolve um texto curto com o estado do serviço. */
    public static void saude(Context c, Retorno<String> r) {
        String url = urlBase(c) + "/v1/saude";
        executar(r, () -> {
            JSONObject o = new JSONObject(get(url));
            return "Conectado. Dados até " + Json.texto(o, "dados_ate")
                    + ", " + o.optInt("trajetos") + " trajetos.";
        });
    }

    /** GET /v1/rotas: devolve o JSON da resposta (texto), para ser lido por Resposta.
     *  @param hora "AAAA-MM-DDTHH:MM" ou null para "agora" */
    public static void rotas(Context c, double oLat, double oLon, double dLat, double dLon,
                             String hora, Retorno<String> r) {
        rotas(c, oLat, oLon, dLat, dLon, hora, null, r);
    }

    /** Igual, com "chegar até" ("AAAA-MM-DDTHH:MM"): cada opção traz a hora de sair. */
    public static void rotas(Context c, double oLat, double oLon, double dLat, double dLon,
                             String hora, String chegarAte, Retorno<String> r) {
        // Locale.US: ponto como separador decimal (em pt-BR seria vírgula)
        String url = String.format(Locale.US,
                "%s/v1/rotas?origem_lat=%.6f&origem_lon=%.6f&destino_lat=%.6f&destino_lon=%.6f&n=5",
                urlBase(c), oLat, oLon, dLat, dLon);
        if (hora != null) url += "&hora=" + codificar(hora);
        if (chegarAte != null) url += "&chegar_ate=" + codificar(chegarAte);
        final String u = url;
        executar(r, () -> get(u));
    }

    /** GET /v1/tempo-real/proximo: próximo ônibus do trajeto até o ponto, pelo GPS de agora. */
    public static void proximoOnibus(Context c, String shapeId, String stopId, int aposMin,
                                     String veiculo, boolean caminho, Retorno<JSONObject> r) {
        String url = urlBase(c) + "/v1/tempo-real/proximo?shape_id=" + codificar(shapeId)
                + "&stop_id=" + codificar(stopId) + "&apos_min=" + aposMin
                + (veiculo != null ? "&veiculo=" + codificar(veiculo) : "")
                + (caminho ? "&caminho=true" : "");
        executar(r, () -> new JSONObject(get(url)));
    }

    /** GET /v1/endereco: coordenada -> endereço aproximado ("Rua X, Bairro"). */
    public static void endereco(Context c, double lat, double lon, Retorno<String> r) {
        String url = String.format(Locale.US, "%s/v1/endereco?lat=%.6f&lon=%.6f",
                urlBase(c), lat, lon);
        executar(r, () -> new JSONObject(get(url)).optString("endereco", ""));
    }

    /** GET /v1/geocodificar: endereço em texto -> lista de lugares. */
    public static void geocodificar(Context c, String texto, Retorno<List<Local>> r) {
        String url = urlBase(c) + "/v1/geocodificar?q=" + codificar(texto);
        executar(r, () -> {
            JSONArray res = new JSONObject(get(url)).getJSONArray("resultados");
            List<Local> lista = new ArrayList<>();
            for (int i = 0; i < res.length(); i++) {
                JSONObject o = res.getJSONObject(i);
                lista.add(new Local(Json.texto(o, "nome"), o.getDouble("lat"), o.getDouble("lon")));
            }
            return lista;
        });
    }

    // ------------------------------------------------------------ internos
    private interface Tarefa<T> {
        T rodar() throws Exception;
    }

    private static <T> void executar(Retorno<T> r, Tarefa<T> t) {
        REDE.execute(() -> {
            try {
                T valor = t.rodar();
                TELA.post(() -> r.ok(valor));
            } catch (java.net.SocketTimeoutException e) {
                TELA.post(() -> r.erro("O servidor não respondeu a tempo. Confira o endereço, "
                        + "se a API está ligada no notebook e se o celular está na mesma "
                        + "rede Wi-Fi."));
            } catch (java.net.ConnectException | java.net.UnknownHostException
                     | java.net.NoRouteToHostException e) {
                TELA.post(() -> r.erro("Não foi possível conectar ao servidor. Confira o "
                        + "endereço, se a API está ligada no notebook e se o celular está "
                        + "na mesma rede Wi-Fi."));
            } catch (Exception e) {
                String m = e.getMessage() != null ? e.getMessage() : e.toString();
                TELA.post(() -> r.erro(m));
            }
        });
    }

    private static String get(String url) throws IOException {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(5000);
        con.setReadTimeout(20000);
        try {
            int codigo = con.getResponseCode();
            InputStream in = codigo >= 400 ? con.getErrorStream() : con.getInputStream();
            String corpo = in != null ? ler(in) : "";
            if (codigo >= 400) throw new IOException(mensagemDeErro(codigo, corpo));
            return corpo;
        } finally {
            con.disconnect();
        }
    }

    /** O FastAPI devolve {"detail": "..."} ou {"detail": [ {...,"msg": "..."} ]}. */
    private static String mensagemDeErro(int codigo, String corpo) {
        try {
            Object d = new JSONObject(corpo).opt("detail");
            if (d instanceof String) return (String) d;
            if (d instanceof JSONArray && ((JSONArray) d).length() > 0) {
                return "Parâmetro inválido: " + ((JSONArray) d).getJSONObject(0).optString("msg");
            }
        } catch (Exception ignorado) {
            // corpo não é JSON
        }
        return "Erro " + codigo + " do servidor.";
    }

    private static String ler(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        in.close();
        return out.toString("UTF-8");
    }

    private static String codificar(String s) {
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name());
        } catch (java.io.UnsupportedEncodingException e) {
            return s;
        }
    }
}
