package br.uva.tcconibus;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Tela 1: "Para onde você vai?".
 *
 * Fluxo: a pessoa digita o destino (e, se quiser, a origem) e toca em
 * "Buscar linhas". O app resolve sozinho o que faltar: origem vazia vira
 * "Minha localização"; texto digitado é procurado como endereço; se houver
 * mais de um resultado, pergunta qual. Só então chama a API.
 */
public class MainActivity extends AppCompatActivity {

    private static final double[] CENTRAL = {-22.9035, -43.1910};
    private static final double[] COPACABANA = {-22.9770, -43.1890};
    private static final String MINHA_LOCALIZACAO = "Minha localização";
    private static final String PONTO_NO_MAPA = "Ponto marcado no mapa";
    private static final String DICA_DESTINO = "Endereço, bairro ou lugar";

    private EditText editOrigem, editDestino;
    private TextView txtOrigem, txtDestino, txtStatus;
    private Button btnBuscar, btnEscolherHora;
    private MaterialButtonToggleGroup toggleHora;

    private double[] origem;       // {lat, lon}; null = ainda não resolvida
    private double[] destino;
    private Integer hora, minuto;  // null = sair agora
    private boolean localParaOrigem;
    private boolean preenchendo;   // texto escrito pelo próprio app (não invalida o ponto)
    private Runnable aposLocalizacao;
    /** Hora (do GPS) em que a origem foi obtida; 0 = origem não veio do GPS. */
    private long origemGpsEm;
    /** Posição do GPS vale por 2 minutos; depois disso a busca pede outra. */
    private static final long VALIDADE_GPS_MS = 2 * 60 * 1000;
    private final Handler tela = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String[]> pedirLocalizacao =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    this::aoResponderPermissao);
    private final ActivityResultLauncher<Intent> mapaOrigem =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    r -> receberDoMapa(r, true));
    private final ActivityResultLauncher<Intent> mapaDestino =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    r -> receberDoMapa(r, false));

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        setContentView(R.layout.activity_main);

        editOrigem = findViewById(R.id.editOrigem);
        editDestino = findViewById(R.id.editDestino);
        txtOrigem = findViewById(R.id.txtOrigem);
        txtDestino = findViewById(R.id.txtDestino);
        txtStatus = findViewById(R.id.txtStatus);
        btnBuscar = findViewById(R.id.btnBuscar);
        btnEscolherHora = findViewById(R.id.btnEscolherHora);
        toggleHora = findViewById(R.id.toggleHora);

        editOrigem.addTextChangedListener(observador(true));
        editDestino.addTextChangedListener(observador(false));
        editOrigem.setOnEditorActionListener((v, acao, ev) -> aoConfirmarTeclado(acao, true));
        editDestino.setOnEditorActionListener((v, acao, ev) -> aoConfirmarTeclado(acao, false));

        findViewById(R.id.btnOrigemLocal).setOnClickListener(v -> pedirMinhaLocalizacao(true, null));
        findViewById(R.id.btnOrigemMapa).setOnClickListener(v -> abrirMapa(true));
        findViewById(R.id.btnDestinoMapa).setOnClickListener(v -> abrirMapa(false));
        findViewById(R.id.btnInverter).setOnClickListener(v -> inverter());
        findViewById(R.id.btnInfo).setOnClickListener(v -> abrirConfiguracoes());
        btnEscolherHora.setOnClickListener(v -> escolherHora());
        btnBuscar.setOnClickListener(v -> buscarRotas());
        toggleHora.addOnButtonCheckedListener((grupo, id, marcado) -> {
            if (marcado && id == R.id.btnAgora && hora != null) {
                hora = null;
                minuto = null;
                atualizarHora();
            }
        });
        atualizarHora();
    }

    // ------------------------------------------------------------ campos
    private TextWatcher observador(boolean paraOrigem) {
        return new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                if (preenchendo) return;
                // A pessoa mudou o texto: o ponto antigo deixa de valer
                if (paraOrigem) origem = null; else destino = null;
                dicaPadrao(paraOrigem);
                mostrar(paraOrigem ? txtOrigem : txtDestino, null, false);
                txtStatus.setText("");
            }
        };
    }

    private boolean aoConfirmarTeclado(int acao, boolean paraOrigem) {
        if (acao == EditorInfo.IME_ACTION_SEARCH || acao == EditorInfo.IME_ACTION_DONE) {
            if (paraOrigem) {
                if (origem == null) resolver(true, null);   // já tem ponto: não refaz
            } else {
                buscarRotas();
            }
            return true;
        }
        return false;
    }

    private String texto(boolean paraOrigem) {
        return (paraOrigem ? editOrigem : editDestino).getText().toString().trim();
    }

    /** Nome do ponto para o cabeçalho dos resultados: o texto digitado ou o rótulo. */
    private String nome(boolean paraOrigem) {
        String t = texto(paraOrigem);
        if (!t.isEmpty()) return t;
        CharSequence dica = (paraOrigem ? editOrigem : editDestino).getHint();
        return dica == null ? "" : dica.toString();
    }

    private void dicaPadrao(boolean paraOrigem) {
        (paraOrigem ? editOrigem : editDestino)
                .setHint(paraOrigem ? MINHA_LOCALIZACAO : DICA_DESTINO);
    }

    /**
     * Ponto escolhido pelo app (GPS ou mapa): o rótulo vira a dica do campo
     * vazio, e não texto. Assim "Minha localização" se comporta igual antes e
     * depois da mira: some quando a pessoa digita, sem seleção nem apagar.
     */
    private void definirPorRotulo(boolean paraOrigem, double lat, double lon,
                                  String rotulo, String detalhe) {
        definir(paraOrigem, lat, lon, "", detalhe);
        (paraOrigem ? editOrigem : editDestino).setHint(rotulo);
    }

    /** Fixa o ponto; `rotulo` vai para o campo e `detalhe` para a linha de baixo. */
    private void definir(boolean paraOrigem, double lat, double lon, String rotulo, String detalhe) {
        if (paraOrigem) origem = new double[]{lat, lon}; else destino = new double[]{lat, lon};
        if (paraOrigem) origemGpsEm = 0;           // usarLocalizacao marca de novo se for GPS
        preenchendo = true;
        (paraOrigem ? editOrigem : editDestino).setText(rotulo);
        preenchendo = false;
        mostrar(paraOrigem ? txtOrigem : txtDestino, detalhe, false);
    }

    private void mostrar(TextView t, String texto, boolean erro) {
        if (texto == null || texto.isEmpty()) {
            t.setVisibility(View.GONE);
            return;
        }
        t.setText(texto);
        t.setTextColor(ContextCompat.getColor(this, erro ? R.color.poente : R.color.cinza_calcada));
        t.setVisibility(View.VISIBLE);
    }

    private void erroCampo(boolean paraOrigem, String m) {
        mostrar(paraOrigem ? txtOrigem : txtDestino, m, true);
        fimBusca();
    }

    /** Resolve o ponto de um campo e, se der certo, executa `depois`. */
    private void resolver(boolean paraOrigem, Runnable depois) {
        String q = texto(paraOrigem);
        if (q.isEmpty() || q.equalsIgnoreCase(MINHA_LOCALIZACAO)) {
            if (paraOrigem) {
                pedirMinhaLocalizacao(true, depois);
            } else {
                erroCampo(false, "Diga para onde você vai.");
            }
            return;
        }
        if (q.length() < 3) {
            erroCampo(paraOrigem, "Digite pelo menos 3 letras.");
            return;
        }
        mostrar(paraOrigem ? txtOrigem : txtDestino, "Procurando endereço...", false);
        Api.geocodificar(this, q, new Api.Retorno<List<Api.Local>>() {
            @Override public void ok(List<Api.Local> lista) {
                if (lista.isEmpty()) {
                    erroCampo(paraOrigem, "Não achamos esse endereço. Tente um lugar conhecido "
                            + "por perto ou marque no mapa.");
                } else if (lista.size() == 1) {
                    aceitar(paraOrigem, lista.get(0), depois);
                } else {
                    escolherEntre(lista, paraOrigem, depois);
                }
            }
            @Override public void erro(String m) { erroCampo(paraOrigem, m); }
        });
    }

    private void aceitar(boolean paraOrigem, Api.Local l, Runnable depois) {
        definir(paraOrigem, l.lat, l.lon, texto(paraOrigem), resumo(l.nome));
        if (depois != null) depois.run();
    }

    /** "Praça Saenz Peña, Tijuca, Rio de Janeiro, Região Sudeste, Brasil" -> "Praça Saenz Peña, Tijuca" */
    private static String resumo(String nome) {
        String[] partes = nome.split(",");
        return partes.length >= 2 ? partes[0].trim() + ", " + partes[1].trim() : nome;
    }

    private void escolherEntre(List<Api.Local> lista, boolean paraOrigem, Runnable depois) {
        ArrayAdapter<Api.Local> opcoes = new ArrayAdapter<Api.Local>(this, 0, lista) {
            @Override public View getView(int i, View v, ViewGroup pai) {
                if (v == null) {
                    v = LayoutInflater.from(getContext()).inflate(R.layout.item_endereco, pai, false);
                }
                String[] e = Texto.endereco(getItem(i).nome);
                ((TextView) v.findViewById(R.id.txtTitulo)).setText(e[0]);
                TextView det = v.findViewById(R.id.txtDetalhe);
                det.setText(e[1]);
                det.setVisibility(e[1].isEmpty() ? View.GONE : View.VISIBLE);
                ((ImageView) v.findViewById(R.id.imgPonto))
                        .setImageResource(paraOrigem ? R.drawable.ic_origem : R.drawable.ic_destino);
                v.findViewById(R.id.divisor).setVisibility(i == 0 ? View.GONE : View.VISIBLE);
                return v;
            }
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle(paraOrigem ? "De onde você sai?" : "Para onde você vai?")
                .setAdapter(opcoes, (d, i) -> aceitar(paraOrigem, lista.get(i), depois))
                .setOnCancelListener(d -> {
                    mostrar(paraOrigem ? txtOrigem : txtDestino, null, false);
                    fimBusca();
                })
                .show();
    }

    private void inverter() {
        double[] p = origem;
        origem = destino;
        destino = p;
        origemGpsEm = 0;
        String to = texto(true), td = texto(false);
        CharSequence ho = editOrigem.getHint(), hd = editDestino.getHint();
        CharSequence dOrigem = txtOrigem.getVisibility() == View.VISIBLE ? txtOrigem.getText() : null;
        CharSequence dDestino = txtDestino.getVisibility() == View.VISIBLE ? txtDestino.getText() : null;
        preenchendo = true;
        editOrigem.setText(td);
        editDestino.setText(to);
        preenchendo = false;
        // dicas trocam junto (rótulos de GPS/mapa); sem ponto, volta a dica padrão
        editOrigem.setHint(origem != null ? hd : MINHA_LOCALIZACAO);
        editDestino.setHint(destino != null ? ho : DICA_DESTINO);
        mostrar(txtOrigem, dDestino != null ? dDestino.toString() : null, false);
        mostrar(txtDestino, dOrigem != null ? dOrigem.toString() : null, false);
    }

    private void abrirMapa(boolean paraOrigem) {
        Intent i = new Intent(this, EscolherNoMapaActivity.class);
        i.putExtra("titulo", paraOrigem ? "De onde você sai?" : "Para onde você vai?");
        (paraOrigem ? mapaOrigem : mapaDestino).launch(i);
    }

    private void receberDoMapa(ActivityResult r, boolean paraOrigem) {
        if (r.getResultCode() == RESULT_OK && r.getData() != null) {
            double lat = r.getData().getDoubleExtra("lat", 0);
            double lon = r.getData().getDoubleExtra("lon", 0);
            definirPorRotulo(paraOrigem, lat, lon, PONTO_NO_MAPA, null);
        }
    }

    // ------------------------------------------------------------ localização
    private void pedirMinhaLocalizacao(boolean paraOrigem, Runnable depois) {
        localParaOrigem = paraOrigem;
        aposLocalizacao = depois;
        boolean temPermissao =
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
        if (temPermissao) {
            obterLocalizacao();
        } else {
            pedirLocalizacao.launch(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION});
        }
    }

    private void aoResponderPermissao(Map<String, Boolean> respostas) {
        if (respostas.containsValue(Boolean.TRUE)) {
            obterLocalizacao();
        } else {
            falhaLocalizacao("Sem permissão de localização. Digite um endereço ou marque no mapa.");
        }
    }

    @SuppressLint("MissingPermission")
    private void obterLocalizacao() {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        Location recente = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            if (!lm.isProviderEnabled(p)) continue;
            Location l = lm.getLastKnownLocation(p);
            if (l != null && (recente == null || l.getTime() > recente.getTime())) recente = l;
        }
        if (recente != null && System.currentTimeMillis() - recente.getTime() < VALIDADE_GPS_MS) {
            usarLocalizacao(recente);
            return;
        }
        String provedor = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                ? LocationManager.GPS_PROVIDER
                : lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                ? LocationManager.NETWORK_PROVIDER : null;
        if (provedor == null) {
            falhaLocalizacao("Ative a localização do celular, ou digite um endereço.");
            return;
        }
        mostrar(localParaOrigem ? txtOrigem : txtDestino, "Obtendo sua localização...", false);
        final boolean[] recebeu = {false};
        final Location antiga = recente;
        // Os quatro métodos são implementados porque, em Android antigo, a
        // interface não tem implementação padrão para os três últimos.
        LocationListener ouvinte = new LocationListener() {
            @Override public void onLocationChanged(Location l) {
                recebeu[0] = true;
                lm.removeUpdates(this);
                usarLocalizacao(l);
            }
            @Override public void onStatusChanged(String p, int s, Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        lm.requestLocationUpdates(provedor, 0, 0f, ouvinte, Looper.getMainLooper());
        tela.postDelayed(() -> {
            if (recebeu[0]) return;
            lm.removeUpdates(ouvinte);
            if (antiga != null) {
                usarLocalizacao(antiga);
            } else {
                falhaLocalizacao("Não foi possível obter sua localização. Digite um endereço.");
            }
        }, 15000);
    }

    private void usarLocalizacao(Location l) {
        definirPorRotulo(localParaOrigem, l.getLatitude(), l.getLongitude(), MINHA_LOCALIZACAO, null);
        if (localParaOrigem) origemGpsEm = l.getTime();
        mostrarEnderecoAproximado(localParaOrigem, l);
        Runnable r = aposLocalizacao;
        aposLocalizacao = null;
        if (r != null) r.run();
    }

    /**
     * Mostra embaixo de "Minha localização" onde o GPS colocou a pessoa, para
     * ela conferir antes de buscar ("Perto de Rua X, Bairro · precisão de 20 m").
     * Se a consulta falhar, fica só a precisão; a busca funciona do mesmo jeito.
     */
    private void mostrarEnderecoAproximado(boolean paraOrigem, Location l) {
        final double[] ponto = paraOrigem ? origem : destino;
        final TextView alvo = paraOrigem ? txtOrigem : txtDestino;
        final String precisao = l.hasAccuracy()
                ? " · precisão de " + Math.round(l.getAccuracy()) + " m" : "";
        mostrar(alvo, "Localização encontrada" + precisao, false);
        if (Api.modoDemo(this)) return;
        Api.endereco(this, l.getLatitude(), l.getLongitude(), new Api.Retorno<String>() {
            @Override public void ok(String e) {
                // a pessoa pode ter trocado o ponto enquanto a resposta vinha
                if (ponto != (paraOrigem ? origem : destino) || e.isEmpty()) return;
                mostrar(alvo, "Perto de " + e + precisao, false);
            }
            @Override public void erro(String m) { /* mantém só a precisão */ }
        });
    }

    private void falhaLocalizacao(String m) {
        aposLocalizacao = null;
        erroCampo(localParaOrigem, m);
    }

    // ------------------------------------------------------------ horário
    private void escolherHora() {
        Calendar agora = Calendar.getInstance();
        int h = hora != null ? hora : agora.get(Calendar.HOUR_OF_DAY);
        int m = minuto != null ? minuto : agora.get(Calendar.MINUTE);
        TimePickerDialog dlg = new TimePickerDialog(this, (v, hh, mm) -> {
            hora = hh;
            minuto = mm;
            atualizarHora();
        }, h, m, true);
        // Se a pessoa desistir sem escolher, volta para "Sair agora"
        dlg.setOnCancelListener(d -> atualizarHora());
        dlg.show();
    }

    private void atualizarHora() {
        if (hora == null) {
            btnEscolherHora.setText("Escolher horário");
            toggleHora.check(R.id.btnAgora);
        } else {
            btnEscolherHora.setText(String.format(Locale.US, "Sair às %02dh%02d", hora, minuto));
            toggleHora.check(R.id.btnEscolherHora);
        }
    }

    /** "AAAA-MM-DDTHH:MM" de hoje no horário escolhido, ou null para "agora". */
    private String horaIso() {
        if (hora == null) return null;
        String hoje = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        return hoje + String.format(Locale.US, "T%02d:%02d", hora, minuto);
    }

    // ------------------------------------------------------------ busca
    private void buscarRotas() {
        txtStatus.setText("");
        if (Api.modoDemo(this)) {
            // Contingência para a apresentação: resposta gravada, sem servidor
            try {
                abrirResultados(lerAsset("exemplo_resposta_rotas.json"), CENTRAL, COPACABANA,
                        "Central do Brasil", "Copacabana");
            } catch (IOException e) {
                txtStatus.setText("Não foi possível ler o exemplo gravado.");
            }
            return;
        }
        // Origem do GPS com mais de 2 minutos: a pessoa pode ter saído do lugar.
        // Descarta o ponto guardado e pede a posição atual antes de buscar.
        if (origem != null && origemGpsEm > 0
                && System.currentTimeMillis() - origemGpsEm > VALIDADE_GPS_MS) {
            origem = null;
            origemGpsEm = 0;
        }
        boolean vaiUsarGps = origem == null
                && (texto(true).isEmpty() || texto(true).equalsIgnoreCase(MINHA_LOCALIZACAO));
        btnBuscar.setEnabled(false);
        btnBuscar.setText(vaiUsarGps ? "Buscando sua localização..." : "Buscando linhas...");
        Runnable chamar = () -> {
            btnBuscar.setText("Buscando linhas...");
            chamarApi();
        };
        Runnable comDestino = () -> {
            if (destino != null) chamar.run(); else resolver(false, chamar);
        };
        if (origem != null) comDestino.run(); else resolver(true, comDestino);
    }

    private void chamarApi() {
        final double[] o = origem, d = destino;
        Api.rotas(this, o[0], o[1], d[0], d[1], horaIso(), new Api.Retorno<String>() {
            @Override public void ok(String json) {
                fimBusca();
                abrirResultados(json, o, d,
                        nome(true), nome(false));
            }
            @Override public void erro(String m) {
                fimBusca();
                txtStatus.setText(m);
            }
        });
    }

    private void fimBusca() {
        btnBuscar.setEnabled(true);
        btnBuscar.setText("Buscar linhas");
    }

    private void abrirResultados(String json, double[] o, double[] d,
                                 String nomeOrigem, String nomeDestino) {
        Intent i = new Intent(this, ResultadosActivity.class);
        i.putExtra("json", json);
        i.putExtra("olat", o[0]);
        i.putExtra("olon", o[1]);
        i.putExtra("dlat", d[0]);
        i.putExtra("dlon", d[1]);
        i.putExtra("origem_nome", nomeOrigem);
        i.putExtra("destino_nome", nomeDestino);
        startActivity(i);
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

    // ------------------------------------------------------------ configurações
    private void abrirConfiguracoes() {
        View v = getLayoutInflater().inflate(R.layout.dialog_config, null);
        EditText servidor = v.findViewById(R.id.editServidor);
        TextView status = v.findViewById(R.id.txtStatusServidor);
        CheckBox demo = v.findViewById(R.id.chkDemo);
        servidor.setText(Api.urlBase(this));
        demo.setChecked(Api.modoDemo(this));

        v.findViewById(R.id.btnTestar).setOnClickListener(b -> {
            Api.salvarUrlBase(this, servidor.getText().toString());
            servidor.setText(Api.urlBase(this));
            status.setText("Testando conexão...");
            Api.saude(this, new Api.Retorno<String>() {
                @Override public void ok(String t) { status.setText(t); }
                @Override public void erro(String m) { status.setText(m); }
            });
        });

        AlertDialog dlg = new MaterialAlertDialogBuilder(this)
                .setTitle("Sobre o Sinal")
                .setView(v)
                .setPositiveButton("Fechar", (d, w) -> {
                    Api.salvarUrlBase(this, servidor.getText().toString());
                    Api.salvarModoDemo(this, demo.isChecked());
                })
                .create();
        v.findViewById(R.id.btnExemplo).setOnClickListener(b -> {
            Api.salvarUrlBase(this, servidor.getText().toString());
            Api.salvarModoDemo(this, demo.isChecked());
            preencherExemplo();
            dlg.dismiss();
        });
        dlg.show();
    }

    private void preencherExemplo() {
        definir(true, CENTRAL[0], CENTRAL[1], "Central do Brasil", null);
        definir(false, COPACABANA[0], COPACABANA[1], "Copacabana", null);
        hora = 8;
        minuto = 0;
        atualizarHora();
    }
}
