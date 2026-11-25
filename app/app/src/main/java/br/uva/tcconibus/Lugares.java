package br.uva.tcconibus;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lugares salvos ("Casa", "Trabalho"...) e as últimas buscas, guardados só no
 * celular (SharedPreferences, em JSON). Sem conta e sem nuvem. Se a origem da
 * busca foi a localização atual, guarda só isso, e não as coordenadas: ao
 * repetir, o app pede a posição de novo.
 */
final class Lugares {

    private static final String PREFS = "lugares";
    private static final String FAVORITOS = "favoritos";
    private static final String RECENTES = "recentes";
    static final int MAX_RECENTES = 5;
    static final int MAX_FAVORITOS = 10;

    private Lugares() {
    }

    static final class Lugar {
        final String nome, detalhe;
        final double lat, lon;

        Lugar(String nome, String detalhe, double lat, double lon) {
            this.nome = nome;
            this.detalhe = detalhe == null ? "" : detalhe;
            this.lat = lat;
            this.lon = lon;
        }

        JSONObject json() throws JSONException {
            return new JSONObject().put("nome", nome).put("detalhe", detalhe)
                    .put("lat", lat).put("lon", lon);
        }

        static Lugar de(JSONObject o) throws JSONException {
            return new Lugar(o.getString("nome"), Json.texto(o, "detalhe"),
                    o.getDouble("lat"), o.getDouble("lon"));
        }
    }

    static final class Busca {
        /** Origem; null quando foi a localização atual. */
        final Lugar origem;
        final Lugar destino;

        Busca(Lugar origem, Lugar destino) {
            this.origem = origem;
            this.destino = destino;
        }

        boolean origemGps() {
            return origem == null;
        }

        /** Mesma busca (para não repetir na lista): mesmos nomes e pontos próximos. */
        String chave() {
            return (origem == null ? "gps" : chave(origem)) + "|" + chave(destino);
        }

        private static String chave(Lugar l) {
            return l.nome.toLowerCase(Locale.ROOT) + String.format(Locale.ROOT,
                    "@%.3f,%.3f", l.lat, l.lon);
        }

        JSONObject json() throws JSONException {
            JSONObject o = new JSONObject().put("destino", destino.json());
            if (origem != null) o.put("origem", origem.json());
            return o;
        }

        static Busca de(JSONObject o) throws JSONException {
            JSONObject or = o.optJSONObject("origem");
            return new Busca(or == null ? null : Lugar.de(or), Lugar.de(o.getJSONObject("destino")));
        }
    }

    // ------------------------------------------------------------ favoritos
    static List<Lugar> favoritos(Context c) {
        List<Lugar> r = new ArrayList<>();
        JSONArray a = ler(c, FAVORITOS);
        for (int i = 0; i < a.length(); i++) {
            try {
                r.add(Lugar.de(a.getJSONObject(i)));
            } catch (JSONException ignorado) {
                // item corrompido: pula
            }
        }
        return r;
    }

    /** Salva (ou substitui, se já houver um com o mesmo nome) no topo da lista. */
    static void salvarFavorito(Context c, Lugar novo) {
        List<Lugar> lista = favoritos(c);
        for (int i = lista.size() - 1; i >= 0; i--) {
            if (lista.get(i).nome.equalsIgnoreCase(novo.nome)) lista.remove(i);
        }
        lista.add(0, novo);
        while (lista.size() > MAX_FAVORITOS) lista.remove(lista.size() - 1);
        JSONArray a = new JSONArray();
        try {
            for (Lugar l : lista) a.put(l.json());
        } catch (JSONException e) {
            return;
        }
        gravar(c, FAVORITOS, a);
    }

    static void removerFavorito(Context c, String nome) {
        JSONArray a = new JSONArray();
        try {
            for (Lugar l : favoritos(c)) if (!l.nome.equalsIgnoreCase(nome)) a.put(l.json());
        } catch (JSONException e) {
            return;
        }
        gravar(c, FAVORITOS, a);
    }

    // ------------------------------------------------------------ recentes
    static List<Busca> recentes(Context c) {
        List<Busca> r = new ArrayList<>();
        JSONArray a = ler(c, RECENTES);
        for (int i = 0; i < a.length(); i++) {
            try {
                r.add(Busca.de(a.getJSONObject(i)));
            } catch (JSONException ignorado) {
                // item corrompido: pula
            }
        }
        return r;
    }

    /** Põe a busca no topo; tira repetida e mantém só as últimas MAX_RECENTES. */
    static void registrarBusca(Context c, Busca b) {
        List<Busca> lista = recentes(c);
        String k = b.chave();
        for (int i = lista.size() - 1; i >= 0; i--) {
            if (lista.get(i).chave().equals(k)) lista.remove(i);
        }
        lista.add(0, b);
        JSONArray a = new JSONArray();
        try {
            for (int i = 0; i < Math.min(MAX_RECENTES, lista.size()); i++) a.put(lista.get(i).json());
        } catch (JSONException e) {
            return;
        }
        gravar(c, RECENTES, a);
    }

    static void limparRecentes(Context c) {
        gravar(c, RECENTES, new JSONArray());
    }

    // ------------------------------------------------------------ armazenamento
    private static JSONArray ler(Context c, String chave) {
        try {
            return new JSONArray(prefs(c).getString(chave, "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    private static void gravar(Context c, String chave, JSONArray a) {
        prefs(c).edit().putString(chave, a.toString()).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
