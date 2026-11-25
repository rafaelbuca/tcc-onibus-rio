package br.uva.tcconibus;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Conversa com o Sinalzinho, o assistente do app feito por regras.
 *
 * - Perguntas de ROTA ("como chego mais rápido em casa?"): acha o lugar
 *   (lugar salvo ou busca de endereço), usa a localização atual como origem
 *   (ou a origem dita: "de Botafogo para..."), chama a MESMA busca do app
 *   (/v1/rotas) e mostra o cartão da opção pedida dentro da conversa.
 * - Perguntas sobre as VIAGENS ("quantas viagens fiz em setembro?"):
 *   respondidas pelo histórico guardado no celular (classe Historico).
 *
 * As regras de entender e responder ficam em Sinalzinho.java (sem Android).
 */
public class SinalzinhoActivity extends AppCompatActivity {

    private static final double[] CENTRAL = {-22.9035, -43.1910};
    private static final double[] COPACABANA = {-22.9770, -43.1890};
    private static final long VALIDADE_GPS_MS = 2 * 60 * 1000;
    private static final int MAX_CARTOES = 3;

    private LinearLayout conversa;
    private ScrollView rolagem;
    private EditText campo;
    private final Handler tela = new Handler(Looper.getMainLooper());

    /** Opções mostradas na última resposta de rota (para "quanto falta pro meu ônibus?"). */
    private final List<Opcao> ultimasOpcoes = new ArrayList<>();

    /** Viagem de rotina para agora (ou null): base do "quanto falta pro meu ônibus?". */
    private Viagem rotina;

    /** Pergunta de rota esperando a resposta de "para onde?". */
    private Sinalzinho.Pergunta pendente;
    /** O que fazer quando a permissão de localização for respondida. */
    private Pronto<double[]> aposPermissao;
    private Runnable semPermissao;

    private interface Pronto<T> {
        void ok(T valor);
    }

    private final ActivityResultLauncher<String[]> pedirLocalizacao =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), r -> {
                Pronto<double[]> depois = aposPermissao;
                Runnable falha = semPermissao;
                aposPermissao = null;
                semPermissao = null;
                if (r.containsValue(Boolean.TRUE) && depois != null) obterLocalizacao(depois, falha);
                else if (falha != null) falha.run();
            });

    /** Reconhecimento de voz do próprio Android: devolve o texto falado. */
    private final ActivityResultLauncher<Intent> ouvir =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), r -> {
                if (r.getResultCode() != RESULT_OK || r.getData() == null) return;
                ArrayList<String> ditos = r.getData()
                        .getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (ditos != null && !ditos.isEmpty()) {
                    perguntar(ditos.get(0));
                }
            });

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        setContentView(R.layout.activity_sinalzinho);
        conversa = findViewById(R.id.conversaSinal);
        rolagem = findViewById(R.id.rolagemSinal);
        campo = findViewById(R.id.campoSinal);

        findViewById(R.id.btnVoltarSinal).setOnClickListener(v -> finish());
        findViewById(R.id.btnPerguntasSinal).setOnClickListener(v ->
                perguntar(Sinalzinho.PERGUNTA_AJUDA));
        findViewById(R.id.btnEnviarSinal).setOnClickListener(v -> enviarDoCampo());
        findViewById(R.id.btnVozSinal).setOnClickListener(v -> falar());
        campo.setOnEditorActionListener((v, acao, ev) -> {
            boolean enter = ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && ev.getAction() == KeyEvent.ACTION_DOWN;
            if (acao == EditorInfo.IME_ACTION_SEND || enter) {
                enviarDoCampo();
                return true;
            }
            return false;
        });

        boasVindas();
        balaoSinal("Oi! Eu sou o Sinalzinho, o assistente do Sinal. Eu respondo por regras, "
                + "só com os dados do próprio app: rotas e as viagens que você fez.");
        boolean demo = Api.modoDemo(this);
        if (demo) {
            balaoSinal("Modo demonstração ligado: para rotas eu uso a busca gravada Central → "
                    + "Copacabana, e para suas viagens, um histórico de exemplo.");
        }
        // Rotina: no mesmo tipo de dia e perto desta hora, para onde a pessoa costuma ir
        rotina = Sinalzinho.rotina(viagens(), Calendar.getInstance(), salvos(), demo ? -1 : 60);
        if (rotina != null) {
            balaoSinal("Você costuma ir para " + Sinalzinho.nomeDestino(rotina, salvos())
                    + (demo ? "" : " a esta hora") + ", com a linha " + rotina.linhasTexto()
                    + ". Quer saber quanto falta pro ônibus?");
            sugestoes("Quanto falta pro meu ônibus?", Sinalzinho.PERGUNTA_AJUDA);
        } else {
            sugestoes(Sinalzinho.PERGUNTA_AJUDA);
        }
    }

    // ================================================================ boas-vindas

    /** Sinalzinho de corpo inteiro no topo: entra com um pulinho e acena. */
    private void boasVindas() {
        View v = getLayoutInflater().inflate(R.layout.item_boas_vindas_sinal, conversa, false);
        ImageView img = v.findViewById(R.id.imgSinalzinho);
        conversa.addView(v);
        img.setOnClickListener(x -> acenar(img));
        img.setAlpha(0f);
        img.setTranslationY(dp(28));
        img.animate().alpha(1f).translationY(0f).setDuration(450)
                .setInterpolator(new OvershootInterpolator(2f))
                .withEndAction(() -> acenar(img))
                .start();
    }

    /** Toca a animação do aceno (e a piscada) do zero. */
    private static void acenar(ImageView img) {
        Drawable d = img.getDrawable();
        if (d instanceof Animatable) {
            Animatable a = (Animatable) d;
            a.stop();
            a.start();
        }
    }

    // ================================================================ conversa

    private void enviarDoCampo() {
        String t = campo.getText().toString().trim();
        if (t.isEmpty()) return;
        campo.setText("");
        perguntar(t);
    }

    private void perguntar(String texto) {
        balaoEu(texto);
        Sinalzinho.Pergunta p = Sinalzinho.entender(texto, Calendar.getInstance());

        // Resposta a "para onde?": a frase é o próprio lugar
        if (pendente != null) {
            Sinalzinho.Pergunta antes = pendente;
            pendente = null;
            if (p.tipo == Sinalzinho.Tipo.NAO_ENTENDI
                    || (p.tipo == Sinalzinho.Tipo.ROTA && p.destino == null)) {
                String d = Sinalzinho.comoDestino(texto);
                if (d != null) p = antes.comDestino(d);
            }
        }

        switch (p.tipo) {
            case ROTA:
                if (p.destino == null) {
                    pendente = p;
                    balaoSinal("Para onde você quer ir? Pode ser um bairro, um endereço ou um "
                            + "lugar salvo, como \"casa\".");
                } else {
                    rota(p);
                }
                break;
            case NAO_ENTENDI:
                balaoSinal(Sinalzinho.responder(p, Collections.emptyList(), salvos()).texto);
                sugestoes(Sinalzinho.PERGUNTA_AJUDA);
                break;
            case AJUDA:
                balaoSinal(Sinalzinho.responder(p, Collections.emptyList(), salvos()).texto);
                mostrarPerguntas();
                break;
            case APAGAR:
                apagarHistorico();
                break;
            case TEMPO_REAL:
                tempoReal(p);
                break;
            default: {
                Sinalzinho.Resposta r = Sinalzinho.responder(p, viagens(), salvos());
                balaoSinal(r.texto);
                if (r.cartao != null) cartaoViagem(r.cartao);
                if (r.resumo != null) cartaoResumo(r.resumo);
            }
        }
        rolarParaFim();
    }

    private void apagarHistorico() {
        if (Api.modoDemo(this)) {
            balaoSinal("No modo demonstração o histórico é só de exemplo; não há nada seu "
                    + "para apagar.");
            return;
        }
        int n = Historico.viagens(this).size();
        if (n == 0) {
            balaoSinal("Seu histórico já está vazio.");
            return;
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle("Apagar histórico?")
                .setMessage("Isso apaga as " + Sinalzinho.plural(n, "viagem", "viagens")
                        + " guardadas neste celular. Lugares salvos continuam.")
                .setPositiveButton("Apagar", (d, w) -> {
                    Historico.limpar(this);
                    balaoSinal("Pronto, apaguei seu histórico de viagens.");
                    rolarParaFim();
                })
                .setNegativeButton("Cancelar", (d, w) -> {
                    balaoSinal("Tudo bem, não apaguei nada.");
                    rolarParaFim();
                })
                .show();
    }

    private List<Viagem> viagens() {
        if (Api.modoDemo(this)) {
            try {
                return Historico.exemplo(lerAsset("exemplo_resposta_rotas.json"), CENTRAL, COPACABANA);
            } catch (IOException e) {
                return Collections.emptyList();
            }
        }
        return Historico.viagens(this);
    }

    private List<Sinalzinho.Salvo> salvos() {
        List<Sinalzinho.Salvo> r = new ArrayList<>();
        for (Lugares.Lugar l : Lugares.favoritos(this)) r.add(new Sinalzinho.Salvo(l.nome, l.lat, l.lon));
        return r;
    }

    // ================================================================ rotas

    private void rota(Sinalzinho.Pergunta p) {
        boolean chegar = p.criterio == Sinalzinho.Criterio.CHEGAR;
        if (chegar && p.hora < 0) {
            balaoSinal("Para que horas você precisa chegar? Diga, por exemplo: \"preciso chegar "
                    + "em " + Sinalzinho.titulo(p.destino) + " às 8h\".");
            return;
        }
        if (Api.modoDemo(this)) {
            try {
                mostrarRota(p, lerAsset("exemplo_resposta_rotas.json"), "Central do Brasil",
                        "Copacabana", CENTRAL, COPACABANA, chegar ? horaIso(p) : null);
            } catch (IOException e) {
                balaoSinal("Não consegui ler a busca gravada do modo demonstração.");
            }
            return;
        }
        TextView pensando = balaoProcurando("Procurando ônibus…");
        Pronto<String> erro = m -> {
            pararCorrida(pensando);
            pensando.setText(m);
            rolarParaFim();
        };
        acharLugar(p.destino, erro, destino ->
                acharOrigem(p.origem, erro, origem -> {
                    if (Viagem.distanciaM(origem.lat, origem.lon, destino.lat, destino.lon)
                            <= Sinalzinho.RAIO_LUGAR_M) {
                        erro.ok("Você já está pertinho de " + destino.nome + " 🙂 Não precisa de "
                                + "ônibus. Se quiser sair de outro lugar, diga: \"de Botafogo para "
                                + destino.nome + "\".");
                        return;
                    }
                    String hora = horaIso(p);
                    // "preciso chegar às 8h": a hora vai como chegar_ate (a API acha a saída)
                    Api.rotas(this, origem.lat, origem.lon, destino.lat, destino.lon,
                            chegar ? null : hora, chegar ? hora : null,
                            new Api.Retorno<String>() {
                                @Override public void ok(String json) {
                                    conversa.removeView((View) pensando.getParent());
                                    mostrarRota(p, json, origem.nome, destino.nome,
                                            new double[]{origem.lat, origem.lon},
                                            new double[]{destino.lat, destino.lon}, hora);
                                }

                                @Override public void erro(String m) {
                                    erro.ok("Não consegui buscar agora: " + m);
                                }
                            });
                }));
    }

    /** Lugar salvo pelo nome, ou o 1º resultado da busca de endereço. */
    private void acharLugar(String nome, Pronto<String> erro, Pronto<Api.Local> depois) {
        Sinalzinho.Salvo s = Sinalzinho.salvo(nome, salvos());
        if (s != null) {
            depois.ok(new Api.Local(s.nome, s.lat, s.lon));
            return;
        }
        if (Sinalzinho.precisaSalvar(nome)) {
            erro.ok("Para eu saber onde fica \"" + Sinalzinho.titulo(nome) + "\", salve esse lugar "
                    + "em ★ Lugares salvos, na tela inicial.");
            return;
        }
        // "rua x 100 em botafogo" -> "rua x 100, botafogo" ajuda a busca de endereço
        String consulta = nome.replace(" em ", ", ").replace(" no ", ", ").replace(" na ", ", ");
        Api.geocodificar(this, consulta, new Api.Retorno<List<Api.Local>>() {
            @Override public void ok(List<Api.Local> lista) {
                if (lista.isEmpty()) {
                    erro.ok("Não achei \"" + Sinalzinho.titulo(nome) + "\" no Rio. Tente com o "
                            + "bairro, por exemplo: \"Rua X, Tijuca\".");
                } else {
                    Api.Local l = lista.get(0);
                    depois.ok(new Api.Local(nomeCurto(l.nome), l.lat, l.lon));
                }
            }

            @Override public void erro(String m) {
                erro.ok("Não consegui procurar o lugar: " + m);
            }
        });
    }

    private void acharOrigem(String nome, Pronto<String> erro, Pronto<Api.Local> depois) {
        if (nome != null) {
            acharLugar(nome, erro, depois);
            return;
        }
        Runnable falha = () -> erro.ok("Não consegui sua localização. Diga de onde você sai, "
                + "por exemplo: \"de Botafogo para o Centro\".");
        Pronto<double[]> ok = c -> depois.ok(new Api.Local("sua localização", c[0], c[1]));
        if (temPermissao()) {
            obterLocalizacao(ok, falha);
        } else {
            aposPermissao = ok;
            semPermissao = falha;
            pedirLocalizacao.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION});
        }
    }

    /** null = agora; senão "AAAA-MM-DDTHH:MM" (hoje, ou amanhã se a hora já passou). */
    private static String horaIso(Sinalzinho.Pergunta p) {
        if (p.hora < 0 && !p.amanha) return null;
        Calendar c = Calendar.getInstance();
        if (p.amanha) c.add(Calendar.DAY_OF_MONTH, 1);
        if (p.hora >= 0) {
            c.set(Calendar.HOUR_OF_DAY, p.hora);
            c.set(Calendar.MINUTE, p.minuto);
            if (!p.amanha && c.getTimeInMillis() < System.currentTimeMillis() - 5 * 60_000L) {
                c.add(Calendar.DAY_OF_MONTH, 1);
            }
        }
        return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).format(c.getTime());
    }

    /** Escolhe a(s) opção(ões) pelo critério da pergunta e responde com texto + cartões. */
    private void mostrarRota(Sinalzinho.Pergunta p, String json, String origemNome,
                             String destinoNome, double[] o, double[] d, String horaPedida) {
        Resposta r;
        try {
            r = new Resposta(json);
        } catch (JSONException e) {
            balaoSinal("A busca voltou num formato que não entendi.");
            return;
        }
        List<Opcao> todas = new ArrayList<>(r.opcoes);
        todas.addAll(r.baldeacoes);
        String saindo = (origemNome.equals("sua localização") ? "saindo de onde você está"
                : "saindo de " + origemNome)
                + (horaPedida == null ? "" : ", " + quando(horaPedida));
        if (todas.isEmpty()) {
            balaoSinal(r.mensagem.isEmpty()
                    ? "Não encontrei ônibus para " + destinoNome + " " + saindo + "."
                    : r.mensagem);
            return;
        }
        Comparator<Opcao> porTempo = (a, b) -> a.totalMin != b.totalMin ? a.totalMin - b.totalMin
                : a.caminhadaTotalMin() - b.caminhadaTotalMin();
        Opcao rapida = Collections.min(todas, porTempo);
        String para = " para " + destinoNome;
        List<Opcao> mostrar = new ArrayList<>();
        String txt;
        switch (p.criterio) {
            case RAPIDA:
                mostrar.add(rapida);
                txt = "A opção mais rápida" + para + ", " + saindo + ", é " + linhas(rapida)
                        + ": chega por volta das " + Texto.hora(rapida.chegadaEstimada) + " ("
                        + rapida.totalMin + " min no total).";
                break;
            case MENOS_CAMINHADA: {
                Opcao a = Collections.min(todas, (x, y) -> x.caminhadaTotalMin() != y.caminhadaTotalMin()
                        ? x.caminhadaTotalMin() - y.caminhadaTotalMin() : x.totalMin - y.totalMin);
                mostrar.add(a);
                txt = "A que menos anda" + para + " é " + linhas(a) + ": " + a.caminhadaTotalMin()
                        + " min a pé no total, " + a.totalMin + " min de viagem.";
                if (a != rapida) {
                    txt += " A mais rápida (" + linhas(rapida) + ") leva " + rapida.totalMin
                            + " min, mas anda " + rapida.caminhadaTotalMin() + " min.";
                }
                break;
            }
            case DEMORADA: {
                Opcao a = Collections.max(todas, porTempo);
                mostrar.add(a);
                txt = "Entre as opções que encontrei" + para + ", a mais demorada é " + linhas(a)
                        + ": " + a.totalMin + " min no total.";
                if (a != rapida) {
                    txt += " Se quiser chegar antes, a mais rápida é " + linhas(rapida) + ", com "
                            + rapida.totalMin + " min.";
                }
                break;
            }
            case MAIOR_ESPERA:
            case MENOR_ESPERA: {
                boolean maior = p.criterio == Sinalzinho.Criterio.MAIOR_ESPERA;
                Comparator<Opcao> porEspera = (x, y) -> espera(x) - espera(y);
                Opcao a = maior ? Collections.max(todas, porEspera) : Collections.min(todas, porEspera);
                mostrar.add(a);
                txt = (maior ? "A maior espera no ponto" : "A menor espera no ponto") + para
                        + " é com " + linhas(a) + ": cerca de " + espera(a) + " min esperando o "
                        + "ônibus (" + a.totalMin + " min de viagem no total).";
                break;
            }
            case CHEGAR: {
                Opcao a = Collections.min(todas, (x, y) -> folgaDe(x) - folgaDe(y));
                mostrar.add(a);
                boolean comFolga = a.totalFolgaMin > 0;
                String sairF = a.chegarAte() ? a.sairComFolga : menos(horaPedida, folgaDe(a));
                String sairT = a.chegarAte() ? a.sairTipico : menos(horaPedida, a.totalMin);
                long agora = System.currentTimeMillis();
                String alvo = quando(horaPedida);
                if (!comFolga) {
                    txt = "Para chegar em " + destinoNome + " " + alvo + ", saia até as "
                            + Texto.hora(sairT) + " e pegue " + linhas(a) + ".";
                } else if (instante(horaPedida, sairF) >= agora) {
                    txt = "Para chegar em " + destinoNome + " " + alvo + " com folga (mesmo num dia "
                            + "ruim de trânsito e espera), saia até as " + Texto.hora(sairF)
                            + " e pegue " + linhas(a) + ". Num dia típico, saindo até as "
                            + Texto.hora(sairT) + " você chega na hora.";
                } else if (instante(horaPedida, sairT) >= agora) {
                    txt = "Com folga já não dá: o ideal era sair às " + Texto.hora(sairF) + ". Saindo "
                            + "agora, num dia típico você ainda chega a tempo com " + linhas(a)
                            + " (limite: " + Texto.hora(sairT) + ").";
                } else {
                    txt = "Já não dá para chegar " + alvo + ", nem num dia típico: o ideal era sair às "
                            + Texto.hora(sairF) + ". Para ver a opção mais rápida saindo agora, "
                            + "pergunte \"como chego mais rápido em " + destinoNome + "?\".";
                }
                break;
            }
            case CONFIAVEL: {
                Opcao a = Collections.min(todas, (x, y) -> {
                    int c = Float.compare(incerteza(x), incerteza(y));
                    return c != 0 ? c : x.totalMin - y.totalMin;
                });
                mostrar.add(a);
                txt = "A opção mais previsível" + para + " é " + linhas(a) + ": "
                        + comoSeComporta(a.primeiro()) + ".";
                if (a.baldeacao()) {
                    txt += " No 2º ônibus, " + comoSeComporta(a.ultimo()) + ".";
                }
                if (a != rapida) {
                    txt += " A mais rápida (" + linhas(rapida) + ") leva " + rapida.totalMin
                            + " min, mas é menos previsível.";
                }
                break;
            }
            case PROGRAMADO: {
                mostrar.add(rapida);
                StringBuilder b = new StringBuilder();
                for (Trecho t : rapida.trechos) {
                    if (t.tempoProgramadoMin <= 0) continue;
                    int dif = t.veiculoMin - t.tempoProgramadoMin;
                    b.append(b.length() == 0 ? "" : " ").append("Na linha ").append(t.linha)
                            .append(", a tabela da Prefeitura diz ").append(t.tempoProgramadoMin)
                            .append(" min dentro do ônibus; pelo histórico de viagens reais, leva "
                                    + "cerca de ").append(t.veiculoMin).append(" min")
                            .append(Math.abs(dif) < 3 ? " (parecido)." : " (" + Math.abs(dif)
                                    + " min a " + (dif > 0 ? "mais" : "menos") + ").");
                }
                txt = b.length() == 0
                        ? "Não achei o tempo programado dessa linha na tabela da Prefeitura. Se o "
                        + "servidor acabou de ligar, tente de novo em alguns segundos."
                        : "Pela opção mais rápida" + para + ": " + b;
                break;
            }
            case MELHOR_HORA: {
                mostrar.add(rapida);
                Trecho t = rapida.primeiro();
                if (t.tempoPorHora == null || Texto.horasComTempo(t) < 3) {
                    txt = "Não tenho dados de horário suficientes para a linha " + t.linha
                            + ". Esta é a opção mais rápida" + para + " agora:";
                    break;
                }
                int[] v = t.tempoPorHora;
                int melhor = -1, pior = -1;
                for (int h = 0; h < 24; h++) {
                    if (v[h] <= 0) continue;
                    if (melhor < 0 || v[h] < v[melhor]) melhor = h;
                    if (pior < 0 || v[h] > v[pior]) pior = h;
                }
                txt = "Para " + destinoNome + ", pela " + linhas(rapida).replace("a linha", "linha")
                        .replace("as linhas", "linhas") + ", o tempo dentro do ônibus"
                        + (rapida.baldeacao() ? " (no 1º ônibus)" : "") + " muda ao longo do dia:\n"
                        + "• Manhã: " + Texto.melhorHora(t, 6, 11) + "\n"
                        + "• Tarde: " + Texto.melhorHora(t, 12, 17) + "\n"
                        + "• Noite: " + Texto.melhorHora(t, 18, 23) + "\n";
                txt += v[pior] - v[melhor] < 3
                        ? "O tempo quase não muda: pode ir na hora que preferir."
                        : "O melhor horário costuma ser às " + melhor + "h (" + v[melhor]
                        + " min); o pior, às " + pior + "h (" + v[pior] + " min).";
                break;
            }
            case PRECO: {
                mostrar.add(rapida);
                if (rapida.tarifaTotal < 0) {
                    txt = "Não tenho o preço dessa viagem" + para + ".";
                    break;
                }
                txt = "Pela opção mais rápida" + para + " (" + linhas(rapida) + "), a passagem fica "
                        + "em " + Texto.reais(rapida.tarifaTotal)
                        + (rapida.baldeacao() && rapida.tarifaIntegracao
                        ? " com o Bilhete Único, que vale para os dois ônibus." : ".");
                Opcao barata = null;
                for (Opcao x : todas) {
                    if (x.tarifaTotal >= 0 && (barata == null || x.tarifaTotal < barata.tarifaTotal
                            || (x.tarifaTotal == barata.tarifaTotal && x.totalMin < barata.totalMin))) {
                        barata = x;
                    }
                }
                if (barata != null && barata.tarifaTotal < rapida.tarifaTotal) {
                    mostrar.add(barata);
                    txt += " A mais barata é " + linhas(barata) + ": " + Texto.reais(barata.tarifaTotal)
                            + ", com " + barata.totalMin + " min de viagem.";
                }
                break;
            }
            default: {
                List<Opcao> ord = new ArrayList<>(todas);
                Collections.sort(ord, porTempo);
                mostrar.addAll(ord.subList(0, Math.min(MAX_CARTOES, ord.size())));
                txt = (mostrar.size() == 1 ? "Encontrei esta opção" : "Estas são as opções")
                        + para + ", " + saindo + (mostrar.size() > 1
                        ? ", da que chega antes para a que chega depois:" : ":");
            }
        }
        if (p.criterio != Sinalzinho.Criterio.GERAL && p.criterio != Sinalzinho.Criterio.MELHOR_HORA
                && p.criterio != Sinalzinho.Criterio.CHEGAR && horaPedida != null) {
            txt += " (Saída " + quando(horaPedida) + ".)";
        }
        balaoSinal(txt);
        JSONObject busca = new JSONObject();
        try {
            busca.put("dados_ate", r.dadosAte).put("tipo_dia", r.tipoDia)
                    .put("hora_consulta", r.horaConsulta)
                    .put("origem_nome", origemNome.equals("sua localização") ? "Minha localização"
                            : origemNome)
                    .put("destino_nome", destinoNome)
                    .put("olat", o[0]).put("olon", o[1]).put("dlat", d[0]).put("dlon", d[1]);
        } catch (JSONException ignorado) {
            // sem os extras o detalhe ainda abre
        }
        ultimasOpcoes.clear();
        ultimasOpcoes.addAll(mostrar);
        OpcaoAdapter ad = new OpcaoAdapter(this, mostrar);
        ad.definirEtiquetas(Etiquetas.calcular(r.opcoes, r.baldeacoes));
        for (int i = 0; i < mostrar.size(); i++) {
            Opcao op = mostrar.get(i);
            View v = ad.getView(i, null, conversa);
            adicionarCartao(v, null, () -> abrirDetalhe(op.json, busca.toString(), false));
        }
        balaoDica("Toque no cartão para ver o passo a passo e o mapa.");
    }

    // ================================================================ tempo real

    /**
     * "Quanto falta pro meu ônibus?": usa a rota mostrada por último nesta
     * conversa ou, se não houver, a viagem mais recente do histórico (com a
     * linha citada, se a pessoa disse uma). Consulta o GPS da Prefeitura pela
     * API (/v1/tempo-real/proximo) e oferece abrir o mapa de acompanhamento.
     */
    private void tempoReal(Sinalzinho.Pergunta p) {
        if (Api.modoDemo(this)) {
            balaoSinal("O tempo real precisa do servidor (o modo demonstração está ligado).");
            return;
        }
        Trecho escolhido = null;
        String contexto = null;
        for (Opcao o : ultimasOpcoes) {
            for (Trecho t : o.trechos) {
                if (escolhido == null && (p.linha == null || mesmaLinha(t.linha, p.linha))) {
                    escolhido = t;
                    contexto = "Pela rota que você pediu agora há pouco";
                }
            }
        }
        if (escolhido == null && rotina != null && rotina.opcaoJson != null) {
            try {
                for (Trecho t : Opcao.deJson(rotina.opcaoJson).trechos) {
                    if (escolhido == null && (p.linha == null || mesmaLinha(t.linha, p.linha))) {
                        escolhido = t;
                        contexto = "Pela sua rotina (" + Sinalzinho.nomeDestino(rotina, salvos()) + ")";
                    }
                }
            } catch (JSONException ignorado) {
                // sem a opção guardada
            }
        }
        if (escolhido == null) {
            List<Viagem> vs = new ArrayList<>(viagens());
            Collections.sort(vs, (a, b) -> Long.compare(b.em, a.em));      // mais recente primeiro
            for (Viagem v : vs) {
                if (escolhido != null || v.opcaoJson == null) continue;
                try {
                    for (Trecho t : Opcao.deJson(v.opcaoJson).trechos) {
                        if (escolhido == null && (p.linha == null || mesmaLinha(t.linha, p.linha))) {
                            escolhido = t;
                            contexto = "Pela sua viagem de " + Sinalzinho.data(v.em) + " para "
                                    + Sinalzinho.nomeDestino(v, salvos());
                        }
                    }
                } catch (JSONException ignorado) {
                    // viagem sem a opção guardada: pula
                }
            }
        }
        if (escolhido == null) {
            balaoSinal(p.linha != null
                    ? "Não sei de qual ponto você pegaria o " + p.linha.toUpperCase(Locale.ROOT)
                    + ". Me pergunte primeiro a rota (por exemplo, \"como chego em casa?\") e "
                    + "depois pergunte de novo."
                    : "De qual ônibus? Me pergunte primeiro uma rota (por exemplo, \"como chego "
                    + "em casa?\") e depois \"quanto falta pro meu ônibus?\".");
            return;
        }
        final Trecho t = escolhido;
        final String ctx = contexto;
        TextView pensando = balaoProcurando("Procurando o " + t.linha + " no GPS…");
        Api.proximoOnibus(this, t.shapeId, t.embarque.stopId, 0, null, false,
                new Api.Retorno<JSONObject>() {
                    @Override public void ok(JSONObject r) {
                        String status = r.optString("status");
                        String ponto = Texto.ponto(t.embarque.nome);
                        int min = r.optInt("minutos");
                        String txt;
                        boolean achou = true;
                        if ("no_ponto".equals(status)) {
                            txt = "o " + t.linha + " está no " + ponto + " agora!";
                        } else if ("a_caminho".equals(status)) {
                            txt = min <= 1 ? "o " + t.linha + " está chegando ao " + ponto + "!"
                                    : "o " + t.linha + " chega ao " + ponto + " em cerca de " + min
                                    + " min (faltam " + distancia(r.optInt("falta_m"))
                                    + " pelo trajeto).";
                        } else if ("nenhum".equals(status)) {
                            achou = false;
                            txt = "não achei nenhum " + t.linha + " a caminho do " + ponto + " agora. "
                                    + "Pode ser que ele não esteja circulando neste horário.";
                        } else {
                            achou = false;
                            txt = "o GPS dos ônibus não está disponível agora.";
                        }
                        pararCorrida(pensando);
                        pensando.setText(ctx + ", " + txt);
                        if (achou) {
                            balaoDica(Texto.tempoRealFonte(r));
                            sugestoes();
                            botaoAcompanhar(t);
                        }
                        rolarParaFim();
                    }

                    @Override public void erro(String m) {
                        pararCorrida(pensando);
                        pensando.setText("O tempo real não respondeu agora: " + m);
                        rolarParaFim();
                    }
                });
    }

    /** Botão "Acompanhar no mapa", no estilo das sugestões. */
    private void botaoAcompanhar(Trecho t) {
        View ultimo = conversa.getChildAt(conversa.getChildCount() - 1);
        LinearLayout caixa = (LinearLayout) ultimo;
        TextView b = (TextView) getLayoutInflater().inflate(R.layout.item_sugestao, caixa, false);
        b.setText("Acompanhar o " + t.linha + " no mapa ›");
        b.setOnClickListener(x -> startActivity(new Intent(this, AcompanharActivity.class)
                .putExtra("shape_id", t.shapeId)
                .putExtra("stop_id", t.embarque.stopId)
                .putExtra("linha", t.linha)
                .putExtra("sentido", Texto.sentido(t))
                .putExtra("apos_min", 0)
                .putExtra("ponto_troca", false)
                .putExtra("ponto_nome", t.embarque.nome)
                .putExtra("ponto_lat", t.embarque.lat)
                .putExtra("ponto_lon", t.embarque.lon)));
        caixa.addView(b);
    }

    private static boolean mesmaLinha(String a, String b) {
        return Sinalzinho.normalizar(a).replace(" ", "").equals(Sinalzinho.normalizar(b).replace(" ", ""));
    }

    private static String distancia(int m) {
        return m < 1000 ? m + " m" : String.format(Locale.forLanguageTag("pt-BR"), "%.1f km", m / 1000.0);
    }

    // ================================================================ resumo e voz

    private void cartaoResumo(Sinalzinho.Resumo r) {
        View v = getLayoutInflater().inflate(R.layout.item_resumo_sinal, conversa, false);
        ((TextView) v.findViewById(R.id.txtResumoTitulo)).setText(r.titulo);
        ((TextView) v.findViewById(R.id.txtResumoViagens)).setText(String.valueOf(r.viagens));
        int h = r.minutos / 60, m = r.minutos % 60;
        ((TextView) v.findViewById(R.id.txtResumoTempo))
                .setText(h == 0 ? m + " min" : h + " h" + (m > 0 ? " " + m : ""));
        ((TextView) v.findViewById(R.id.txtResumoGasto))
                .setText(r.gasto < 0 ? "—" : Texto.reais(r.gasto));
        ((TextView) v.findViewById(R.id.txtResumoMedia)).setText(r.mediaMin + " min");
        ((TextView) v.findViewById(R.id.txtResumoLinha)).setText("🚌 Linha que você mais pega: "
                + r.linha + " (" + Sinalzinho.plural(r.vezesLinha, "viagem", "viagens") + ")");
        ((TextView) v.findViewById(R.id.txtResumoDestino)).setText("📍 Para onde mais vai: "
                + r.destino + " (" + Sinalzinho.plural(r.vezesDestino, "viagem", "viagens") + ")");
        conversa.addView(v);
    }

    /** Abre o reconhecimento de voz do Android (português do Brasil). */
    private void falar() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "Pergunte ao Sinalzinho");
        try {
            ouvir.launch(i);
        } catch (ActivityNotFoundException e) {
            balaoSinal("Este celular não tem o reconhecimento de voz disponível. Pode digitar a "
                    + "pergunta que eu respondo.");
            rolarParaFim();
        }
    }

    /** Tempo total num dia ruim (ou o típico, se a API não mandou). */
    private static int folgaDe(Opcao o) {
        return o.totalFolgaMin > 0 ? o.totalFolgaMin : o.totalMin;
    }

    /** "HH:MM" que fica `min` minutos antes da hora de "AAAA-MM-DDTHH:MM". */
    private static String menos(String iso, int min) {
        int t = iso.indexOf('T');
        int h = Integer.parseInt(iso.substring(t + 1, t + 3));
        int m = Integer.parseInt(iso.substring(t + 4, t + 6));
        int x = ((h * 60 + m - min) % 1440 + 1440) % 1440;
        return String.format(Locale.US, "%02d:%02d", x / 60, x % 60);
    }

    /** Instante (ms) de um "HH:MM" no dia de `iso`, antes ou igual à hora de `iso`. */
    private static long instante(String iso, String hhmm) {
        try {
            Calendar alvo = Calendar.getInstance();
            alvo.setTime(new SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(iso));
            Calendar c = (Calendar) alvo.clone();
            c.set(Calendar.HOUR_OF_DAY, Integer.parseInt(hhmm.substring(0, 2)));
            c.set(Calendar.MINUTE, Integer.parseInt(hhmm.substring(3, 5)));
            if (c.after(alvo)) c.add(Calendar.DAY_OF_MONTH, -1);      // saída na véspera
            return c.getTimeInMillis();
        } catch (java.text.ParseException | RuntimeException e) {
            return Long.MAX_VALUE;
        }
    }

    /**
     * Quanto a opção é imprevisível: regularidade dos ônibus (regular 0,
     * pouco regular 1, irregular 2, desconhecida 1), variação do tempo no
     * ônibus (estável 0, normal 1, alta 2) e largura da faixa típica; a troca
     * soma os dois trechos e mais 1 (é mais um ônibus para esperar).
     */
    private static float incerteza(Opcao o) {
        float s = o.baldeacao() ? 1 : 0;
        for (Trecho t : o.trechos) {
            s += "regular".equals(t.regularidade) ? 0 : "irregular".equals(t.regularidade) ? 2 : 1;
            s += "estavel".equals(t.variabilidade) ? 0 : "alta".equals(t.variabilidade) ? 2 : 1;
            s += (t.veiculoMaxFaixa - t.veiculoMinFaixa) / 10f;
        }
        return s;
    }

    /** "os ônibus passam com regularidade (a cada ~8 min) e o tempo no ônibus varia pouco (22 a 26 min)". */
    private static String comoSeComporta(Trecho t) {
        String passa = "regular".equals(t.regularidade)
                ? "os ônibus passam com regularidade" + (t.intervaloMin > 0 ? " (a cada ~" + t.intervaloMin + " min)" : "")
                : "pouco_regular".equals(t.regularidade) ? "os ônibus passam com alguma irregularidade"
                : "irregular".equals(t.regularidade) ? "os intervalos entre os ônibus são irregulares"
                : t.frequente() ? "os ônibus passam com frequência"
                : "passa em horários definidos";
        String tempo = "estavel".equals(t.variabilidade) ? "o tempo no ônibus varia pouco"
                : "alta".equals(t.variabilidade) ? "o tempo no ônibus varia bastante"
                : "o tempo no ônibus fica";
        return passa + " e " + tempo + " (entre " + t.veiculoMinFaixa + " e " + t.veiculoMaxFaixa + " min)";
    }

    private static int espera(Opcao o) {
        int e = 0;
        for (Trecho t : o.trechos) e += t.esperaMin;
        return e;
    }

    private static String linhas(Opcao o) {
        if (!o.baldeacao()) return "a linha " + o.primeiro().linha;
        return "as linhas " + o.primeiro().linha + " e " + o.ultimo().linha;
    }

    /** "2026-11-25T07:00" -> "amanhã às 07h00" / "às 18h30". */
    private static String quando(String iso) {
        int t = iso.indexOf('T');
        String hora = Texto.hora(iso.substring(t + 1));
        String hoje = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new java.util.Date());
        return (iso.startsWith(hoje) ? "" : "amanhã ") + "às " + hora;
    }

    /** Nome curto do lugar achado: "Copacabana, Rio de Janeiro, ..." -> "Copacabana". */
    private static String nomeCurto(String nome) {
        String[] p = nome.split(",");
        String a = p[0].trim();
        if (p.length > 1 && a.matches("\\d+.*")) a = p[1].trim() + ", " + a;   // "100, Rua X" -> "Rua X, 100"
        return a;
    }

    // ================================================================ cartões de viagem

    private void cartaoViagem(Viagem v) {
        if (v.opcaoJson == null) return;
        try {
            Opcao o = Opcao.deJson(v.opcaoJson);
            OpcaoAdapter ad = new OpcaoAdapter(this, Collections.singletonList(o));
            View card = ad.getView(0, null, conversa);
            adicionarCartao(card, "Viagem de " + Sinalzinho.dataHora(v.em),
                    () -> abrirDetalhe(v.opcaoJson, v.buscaJson, true));
        } catch (JSONException ignorado) {
            // sem cartão
        }
    }

    private void adicionarCartao(View card, String rotulo, Runnable aoTocar) {
        LinearLayout caixa = new LinearLayout(this);
        caixa.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(36));
        caixa.setLayoutParams(lp);
        if (rotulo != null) {
            TextView t = new TextView(this);
            t.setText(rotulo);
            t.setTextSize(13);
            t.setTextColor(ContextCompat.getColor(this, R.color.cinza_calcada));
            t.setPadding(dp(4), 0, 0, dp(4));
            caixa.addView(t);
        }
        card.setOnClickListener(x -> aoTocar.run());
        caixa.addView(card);
        conversa.addView(caixa);
    }

    private void abrirDetalhe(String opcaoJson, String buscaJson, boolean doHistorico) {
        Intent i = new Intent(this, DetalheActivity.class);
        i.putExtra("opcao", opcaoJson);
        i.putExtra("do_historico", doHistorico);
        if (buscaJson != null) {
            try {
                JSONObject b = new JSONObject(buscaJson);
                for (String k : new String[]{"dados_ate", "tipo_dia", "hora_consulta",
                        "origem_nome", "destino_nome"}) {
                    i.putExtra(k, Json.texto(b, k));
                }
                for (String k : new String[]{"olat", "olon", "dlat", "dlon"}) {
                    i.putExtra(k, b.optDouble(k, Double.NaN));
                }
            } catch (JSONException ignorado) {
                // abre só com a opção
            }
        }
        startActivity(i);
    }

    // ================================================================ balões e sugestões

    private TextView balaoSinal(String texto) {
        View v = getLayoutInflater().inflate(R.layout.item_balao_sinal, conversa, false);
        TextView t = v.findViewById(R.id.txtBalao);
        t.setText(texto);
        conversa.addView(v);
        return t;
    }

    private void balaoEu(String texto) {
        View v = getLayoutInflater().inflate(R.layout.item_balao_eu, conversa, false);
        ((TextView) v.findViewById(R.id.txtBalao)).setText(texto);
        conversa.addView(v);
    }

    /** Balão "procurando…" com o Sinalzinho correndo no lugar da cabeça. */
    private TextView balaoProcurando(String texto) {
        TextView t = balaoSinal(texto);
        ImageView av = ((View) t.getParent()).findViewById(R.id.imgAvatar);
        av.setImageResource(R.drawable.sinalzinho_procurando);
        av.getLayoutParams().width = dp(40);
        av.getLayoutParams().height = dp(40);
        av.setTranslationY(-dp(5));
        Drawable d = av.getDrawable();
        if (d instanceof Animatable) ((Animatable) d).start();
        return t;
    }

    /** A resposta chegou: para de correr e volta a ser só a cabeça. */
    private void pararCorrida(TextView balao) {
        ImageView av = ((View) balao.getParent()).findViewById(R.id.imgAvatar);
        Drawable d = av.getDrawable();
        if (d instanceof Animatable) ((Animatable) d).stop();
        av.setImageResource(R.drawable.sinalzinho_cabeca);
        av.getLayoutParams().width = dp(30);
        av.getLayoutParams().height = dp(30);
        av.setTranslationY(0f);
        av.requestLayout();
    }

    /** Dica pequena, sem balão, alinhada com os balões do Sinalzinho. */
    private void balaoDica(String texto) {
        TextView t = new TextView(this);
        t.setText(texto);
        t.setTextSize(13);
        t.setTextColor(ContextCompat.getColor(this, R.color.cinza_calcada));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(40));
        lp.bottomMargin = dp(12);
        t.setLayoutParams(lp);
        conversa.addView(t);
    }

    /** Seção "Perguntas para o Sinalzinho", com as sugestões tocáveis. */
    private void mostrarPerguntas() {
        View v = getLayoutInflater().inflate(R.layout.item_perguntas_sinal, conversa, false);
        LinearLayout rotas = v.findViewById(R.id.grupoRotas);
        LinearLayout minhas = v.findViewById(R.id.grupoViagens);
        for (String s : Sinalzinho.SUGESTOES_ROTA) rotas.addView(sugestao(rotas, s));
        for (String s : Sinalzinho.SUGESTOES_HISTORICO) minhas.addView(sugestao(minhas, s));
        conversa.addView(v);
    }

    private void sugestoes(String... perguntas) {
        LinearLayout caixa = new LinearLayout(this);
        caixa.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(dp(36));
        lp.bottomMargin = dp(12);
        caixa.setLayoutParams(lp);
        for (String s : perguntas) caixa.addView(sugestao(caixa, s));
        conversa.addView(caixa);
    }

    private View sugestao(LinearLayout pai, String pergunta) {
        TextView t = (TextView) getLayoutInflater().inflate(R.layout.item_sugestao, pai, false);
        t.setText(pergunta);
        t.setOnClickListener(x -> perguntar(pergunta));
        return t;
    }

    private void rolarParaFim() {
        rolagem.post(() -> rolagem.fullScroll(View.FOCUS_DOWN));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ================================================================ localização

    private boolean temPermissao() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    /** Última posição recente ou uma nova (até 12 s). */
    @SuppressLint("MissingPermission")
    private void obterLocalizacao(Pronto<double[]> depois, Runnable falha) {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        Location recente = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            if (!lm.isProviderEnabled(p)) continue;
            Location l = lm.getLastKnownLocation(p);
            if (l != null && (recente == null || l.getTime() > recente.getTime())) recente = l;
        }
        if (recente != null && System.currentTimeMillis() - recente.getTime() < VALIDADE_GPS_MS) {
            depois.ok(new double[]{recente.getLatitude(), recente.getLongitude()});
            return;
        }
        String provedor = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                ? LocationManager.GPS_PROVIDER
                : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                ? LocationManager.NETWORK_PROVIDER : null;
        if (provedor == null) {
            if (falha != null) falha.run();
            return;
        }
        final boolean[] recebeu = {false};
        final Location antiga = recente;
        LocationListener ouvinte = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                if (recebeu[0]) return;
                recebeu[0] = true;
                lm.removeUpdates(this);
                depois.ok(new double[]{l.getLatitude(), l.getLongitude()});
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        lm.requestLocationUpdates(provedor, 0, 0f, ouvinte, Looper.getMainLooper());
        tela.postDelayed(() -> {
            if (recebeu[0]) return;
            recebeu[0] = true;
            lm.removeUpdates(ouvinte);
            // sem posição nova: usa a última conhecida, mesmo antiga, se houver
            if (antiga != null) depois.ok(new double[]{antiga.getLatitude(), antiga.getLongitude()});
            else if (falha != null) falha.run();
        }, 12000);
    }

    private String lerAsset(String nome) throws IOException {
        try (InputStream in = getAssets().open(nome)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
