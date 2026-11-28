package br.uva.tcconibus;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.DatePickerDialog;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONException;
import org.json.JSONObject;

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
    /** true: a hora escolhida é a de CHEGAR (busca "chegar até"). */
    private boolean chegar;
    /** Dia escolhido (meia-noite), ou null = hoje. Só vale com hora != null. */
    private Calendar dia;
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
        findViewById(R.id.btnLugares).setOnClickListener(v -> abrirLugares());
        findViewById(R.id.btnSinalzinho).setOnClickListener(v ->
                startActivity(new Intent(this, SinalzinhoActivity.class)));
        findViewById(R.id.btnFecharRotina).setOnClickListener(v -> fecharRotina());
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
        i.putExtra("origem", paraOrigem);
        double[] atual = paraOrigem ? origem : destino;       // abre já no ponto escolhido
        if (atual != null) {
            i.putExtra("lat", atual[0]);
            i.putExtra("lon", atual[1]);
        }
        (paraOrigem ? mapaOrigem : mapaDestino).launch(i);
    }

    private void receberDoMapa(ActivityResult r, boolean paraOrigem) {
        if (r.getResultCode() == RESULT_OK && r.getData() != null) {
            double lat = r.getData().getDoubleExtra("lat", 0);
            double lon = r.getData().getDoubleExtra("lon", 0);
            definirPorRotulo(paraOrigem, lat, lon, PONTO_NO_MAPA, null);
            mostrarEnderecoDoPonto(paraOrigem);
        }
    }

    /**
     * Embaixo de "Ponto marcado no mapa", o endereço aproximado do ponto
     * ("Perto de Rua X, Bairro"), pelo mesmo serviço do "Minha localização".
     * Se a consulta falhar, fica só o rótulo; a busca funciona igual.
     */
    private void mostrarEnderecoDoPonto(boolean paraOrigem) {
        final double[] ponto = paraOrigem ? origem : destino;
        final TextView alvo = paraOrigem ? txtOrigem : txtDestino;
        if (ponto == null || Api.modoDemo(this)) return;
        Api.endereco(this, ponto[0], ponto[1], new Api.Retorno<String>() {
            @Override public void ok(String e) {
                // a pessoa pode ter trocado o ponto enquanto a resposta vinha
                if (ponto != (paraOrigem ? origem : destino) || e.isEmpty()) return;
                mostrar(alvo, "Perto de " + e, false);
            }
            @Override public void erro(String m) { /* mantém só o rótulo */ }
        });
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
    /**
     * "Escolher horário" pede o dia e depois a hora. O dia vem com atalhos
     * (Hoje / Amanhã / Outro dia...); "Outro dia" abre o calendário. Nada muda
     * até a hora ser escolhida: desistir no meio mantém o que estava antes.
     * O dia importa porque a estimativa depende do tipo de dia (útil, sábado,
     * domingo ou feriado): às 8h de domingo passam outras linhas que às 8h de
     * segunda.
     */
    private void escolherHora() {
        String[] atalhos = {"Sair hoje", "Sair amanhã", "Sair outro dia...",
                "Chegar até... (hoje)", "Chegar até... (amanhã)"};
        new MaterialAlertDialogBuilder(this)
                .setTitle("Quando?")
                .setItems(atalhos, (d, i) -> {
                    if (i == 2) {
                        escolherOutroDia();
                    } else {
                        Calendar c = Texto.diaDeHoje();
                        c.add(Calendar.DAY_OF_MONTH, i == 1 || i == 4 ? 1 : 0);
                        escolherHoraDoDia(c, i >= 3);
                    }
                })
                .setOnCancelListener(d -> atualizarHora())
                .show();
    }

    private void escolherOutroDia() {
        Calendar base = dia != null ? dia : Texto.diaDeHoje();
        DatePickerDialog dlg = new DatePickerDialog(this, (v, a, m, dd) -> {
            Calendar c = Texto.diaDeHoje();
            c.set(a, m, dd);
            escolherHoraDoDia(c, false);
        }, base.get(Calendar.YEAR), base.get(Calendar.MONTH), base.get(Calendar.DAY_OF_MONTH));
        dlg.getDatePicker().setMinDate(Texto.diaDeHoje().getTimeInMillis());
        dlg.setOnCancelListener(d -> atualizarHora());
        dlg.show();
    }

    private void escolherHoraDoDia(Calendar escolhido, boolean paraChegar) {
        Calendar agora = Calendar.getInstance();
        int h = hora != null ? hora : agora.get(Calendar.HOUR_OF_DAY);
        int m = minuto != null ? minuto : agora.get(Calendar.MINUTE);
        TimePickerDialog dlg = new TimePickerDialog(this, (v, hh, mm) -> {
            hora = hh;
            minuto = mm;
            chegar = paraChegar;
            dia = Texto.ehHoje(escolhido) ? null : escolhido;
            atualizarHora();
        }, h, m, true);
        // Se a pessoa desistir sem escolher, fica como estava
        dlg.setOnCancelListener(d -> atualizarHora());
        dlg.show();
    }

    private void atualizarHora() {
        // um dia que já passou (app aberto de um dia para o outro) volta a ser hoje
        if (dia != null && dia.before(Texto.diaDeHoje())) dia = null;
        if (hora == null) {
            chegar = false;
            btnEscolherHora.setText("Escolher horário");
            toggleHora.check(R.id.btnAgora);
        } else {
            btnEscolherHora.setText(chegar ? Texto.botaoChegada(dia, hora, minuto)
                    : Texto.botaoSaida(dia, hora, minuto));
            toggleHora.check(R.id.btnEscolherHora);
        }
    }

    /** "AAAA-MM-DDTHH:MM" do dia e horário escolhidos, ou null para "agora". */
    private String horaIso() {
        if (hora == null) return null;
        Date d = (dia != null ? dia : Texto.diaDeHoje()).getTime();
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(d)
                + String.format(Locale.US, "T%02d:%02d", hora, minuto);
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
        // Para o histórico: com a localização atual, guarda só que foi "aqui"
        final Lugares.Busca busca = new Lugares.Busca(
                origemGpsEm > 0 ? null
                        : new Lugares.Lugar(nome(true), visivel(txtOrigem), o[0], o[1]),
                new Lugares.Lugar(nome(false), visivel(txtDestino), d[0], d[1]));
        // "chegar até": a hora escolhida vai como chegar_ate e a saída fica com a API
        String iso = horaIso();
        Api.rotas(this, o[0], o[1], d[0], d[1], chegar ? null : iso, chegar ? iso : null,
                new Api.Retorno<String>() {
            @Override public void ok(String json) {
                fimBusca();
                Lugares.registrarBusca(MainActivity.this, busca);
                abrirResultados(json, o, d,
                        nome(true), nome(false));
            }
            @Override public void erro(String m) {
                fimBusca();
                txtStatus.setText(m);
            }
        });
    }

    // ------------------------------------------------------------ lugares
    /** Folha com os lugares salvos e as últimas buscas. */
    private void abrirLugares() {
        BottomSheetDialog folha = new BottomSheetDialog(this);
        View v = getLayoutInflater().inflate(R.layout.dialog_lugares, null);
        preencherLugares(folha, v);
        folha.setContentView(v);
        folha.show();
    }

    private void preencherLugares(BottomSheetDialog folha, View v) {
        LinearLayout fav = v.findViewById(R.id.listaFavoritos);
        fav.removeAllViews();
        List<Lugares.Lugar> favoritos = Lugares.favoritos(this);
        for (int i = 0; i < favoritos.size(); i++) {
            Lugares.Lugar l = favoritos.get(i);
            View linha = linhaLugar(fav, R.drawable.ic_estrela, l.nome, l.detalhe, i == 0);
            linha.setOnClickListener(x -> {
                definir(false, l.lat, l.lon, l.nome, l.detalhe);
                txtStatus.setText("");
                folha.dismiss();
            });
            linha.setOnLongClickListener(x -> {
                confirmarRemocao(folha, v, l);
                return true;
            });
            fav.addView(linha);
        }
        v.findViewById(R.id.txtSemFavoritos)
                .setVisibility(favoritos.isEmpty() ? View.VISIBLE : View.GONE);

        TextView salvar = v.findViewById(R.id.btnSalvarDestino);
        if (destino != null) {
            salvar.setText("Salvar o destino atual (" + curto(nome(false)) + ")");
            salvar.setOnClickListener(x -> escolherNomeFavorito(folha, v));
            salvar.setVisibility(View.VISIBLE);
        } else {
            salvar.setVisibility(View.GONE);
        }

        LinearLayout rec = v.findViewById(R.id.listaRecentes);
        rec.removeAllViews();
        List<Lugares.Busca> recentes = Lugares.recentes(this);
        for (int i = 0; i < recentes.size(); i++) {
            Lugares.Busca b = recentes.get(i);
            String de = b.origemGps() ? MINHA_LOCALIZACAO : b.origem.nome;
            View linha = linhaLugar(rec, R.drawable.ic_relogio, de + " → " + b.destino.nome,
                    "", i == 0);
            linha.setOnClickListener(x -> {
                repetirBusca(b);
                folha.dismiss();
            });
            rec.addView(linha);
        }
        v.findViewById(R.id.txtSemRecentes)
                .setVisibility(recentes.isEmpty() ? View.VISIBLE : View.GONE);
        View limpar = v.findViewById(R.id.btnLimparRecentes);
        limpar.setVisibility(recentes.isEmpty() ? View.GONE : View.VISIBLE);
        limpar.setOnClickListener(x -> {
            Lugares.limparRecentes(this);
            preencherLugares(folha, v);
        });
    }

    /** Uma linha da folha, no mesmo visual da lista de endereços. */
    private View linhaLugar(LinearLayout pai, int icone, String titulo, String detalhe,
                            boolean primeira) {
        View v = getLayoutInflater().inflate(R.layout.item_endereco, pai, false);
        ((TextView) v.findViewById(R.id.txtTitulo)).setText(titulo);
        TextView det = v.findViewById(R.id.txtDetalhe);
        det.setText(detalhe);
        det.setVisibility(detalhe.isEmpty() ? View.GONE : View.VISIBLE);
        ImageView img = v.findViewById(R.id.imgPonto);
        img.setImageResource(icone);
        if (icone == R.drawable.ic_relogio) {
            img.setColorFilter(ContextCompat.getColor(this, R.color.cinza_calcada));
        }
        v.findViewById(R.id.divisor).setVisibility(primeira ? View.GONE : View.VISIBLE);
        return v;
    }

    private void escolherNomeFavorito(BottomSheetDialog folha, View v) {
        String[] nomes = {"Casa", "Trabalho", "Faculdade", "Outro nome…"};
        new MaterialAlertDialogBuilder(this)
                .setTitle("Salvar como")
                .setItems(nomes, (d, i) -> {
                    if (i < 3) salvarFavorito(nomes[i], folha, v); else pedirNome(folha, v);
                })
                .show();
    }

    private void pedirNome(BottomSheetDialog folha, View v) {
        EditText campo = new EditText(this);
        campo.setSingleLine(true);
        campo.setText(nome(false));
        campo.setSelectAllOnFocus(true);
        FrameLayout moldura = new FrameLayout(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        moldura.setPadding(pad, pad / 2, pad, 0);
        moldura.addView(campo);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Nome do lugar")
                .setView(moldura)
                .setPositiveButton("Salvar", (d, w) -> {
                    String n = campo.getText().toString().trim();
                    if (!n.isEmpty()) salvarFavorito(n, folha, v);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    private void salvarFavorito(String nomeFavorito, BottomSheetDialog folha, View v) {
        if (destino == null) return;
        String det = visivel(txtDestino);
        if (det.isEmpty() && !nome(false).equalsIgnoreCase(nomeFavorito)) det = nome(false);
        Lugares.salvarFavorito(this, new Lugares.Lugar(nomeFavorito, det, destino[0], destino[1]));
        preencherLugares(folha, v);
    }

    private void confirmarRemocao(BottomSheetDialog folha, View v, Lugares.Lugar l) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Apagar \u201c" + l.nome + "\u201d dos lugares salvos?")
                .setPositiveButton("Apagar", (d, w) -> {
                    Lugares.removerFavorito(this, l.nome);
                    preencherLugares(folha, v);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    /** Preenche origem e destino de uma busca recente (sem buscar sozinho). */
    private void repetirBusca(Lugares.Busca b) {
        if (b.origemGps()) {
            origem = null;
            origemGpsEm = 0;
            preenchendo = true;
            editOrigem.setText("");
            preenchendo = false;
            editOrigem.setHint(MINHA_LOCALIZACAO);
            mostrar(txtOrigem, null, false);
        } else {
            definir(true, b.origem.lat, b.origem.lon, b.origem.nome, b.origem.detalhe);
        }
        definir(false, b.destino.lat, b.destino.lon, b.destino.nome, b.destino.detalhe);
        txtStatus.setText("");
    }

    /** Texto da linha de detalhe, se estiver aparecendo. */
    private static String visivel(TextView t) {
        return t.getVisibility() == View.VISIBLE ? t.getText().toString() : "";
    }

    private static String curto(String s) {
        return s.length() > 28 ? s.substring(0, 27) + "…" : s;
    }

    private void fimBusca() {
        btnBuscar.setEnabled(true);
        btnBuscar.setText("Buscar linhas");
    }

    // ------------------------------------------------------------ rotina
    /** Destino da rotina mostrada agora (para não repetir o aviso fechado hoje). */
    private String rotinaChave;

    @Override
    protected void onResume() {
        super.onResume();
        mostrarRotina();
    }

    /**
     * Aviso discreto quando o histórico mostra um costume para esta hora:
     * "Indo para Casa? O 457 chega ao seu ponto em ~5 min." Tocar preenche o
     * destino e busca; o X esconde o aviso até amanhã.
     */
    private void mostrarRotina() {
        View cartao = findViewById(R.id.cartaoRotina);
        TextView txt = findViewById(R.id.txtRotina);
        boolean demo = Api.modoDemo(this);
        List<Viagem> vs;
        try {
            vs = demo ? Historico.exemplo(lerAsset("exemplo_resposta_rotas.json"), CENTRAL, COPACABANA)
                    : Historico.viagens(this);
        } catch (IOException e) {
            vs = new java.util.ArrayList<>();
        }
        List<Sinalzinho.Salvo> salvos = new java.util.ArrayList<>();
        for (Lugares.Lugar l : Lugares.favoritos(this)) salvos.add(new Sinalzinho.Salvo(l.nome, l.lat, l.lon));
        Viagem v = Sinalzinho.rotina(vs, Calendar.getInstance(), salvos, demo ? -1 : 60);
        String nome = v == null ? null : Sinalzinho.nomeDestino(v, salvos);
        rotinaChave = nome == null ? null : hojeChave() + "|" + Sinalzinho.normalizar(nome);
        if (v == null || rotinaChave.equals(getSharedPreferences("config", MODE_PRIVATE)
                .getString("rotina_fechada", ""))) {
            cartao.setVisibility(View.GONE);
            return;
        }
        String base = "Indo para " + nome + "? ";
        txt.setText(base + "Toque para ver as opções.");
        cartao.setVisibility(View.VISIBLE);
        cartao.setOnClickListener(x -> {
            definir(false, v.dlat, v.dlon, nome, v.destinoNome.equals(nome) ? "" : v.destinoNome);
            buscarRotas();
        });
        if (demo || v.opcaoJson == null) return;
        // tempo real do 1º ônibus da viagem de costume
        try {
            Trecho t = Opcao.deJson(v.opcaoJson).primeiro();
            Api.proximoOnibus(this, t.shapeId, t.embarque.stopId, 0, null, false,
                    new Api.Retorno<JSONObject>() {
                        @Override public void ok(JSONObject r) {
                            String st = r.optString("status");
                            int min = r.optInt("minutos");
                            if ("no_ponto".equals(st) || ("a_caminho".equals(st) && min <= 1)) {
                                txt.setText(base + "O " + t.linha + " está chegando ao "
                                        + Texto.ponto(t.embarque.nome) + ".");
                            } else if ("a_caminho".equals(st)) {
                                txt.setText(base + "O " + t.linha + " chega ao "
                                        + Texto.ponto(t.embarque.nome) + " em ~" + min + " min.");
                            }
                        }

                        @Override public void erro(String m) {
                            // sem tempo real: o aviso continua só com o destino
                        }
                    });
        } catch (JSONException ignorado) {
            // viagem sem a opção guardada
        }
    }

    private void fecharRotina() {
        findViewById(R.id.cartaoRotina).setVisibility(View.GONE);
        if (rotinaChave != null) {
            getSharedPreferences("config", MODE_PRIVATE).edit()
                    .putString("rotina_fechada", rotinaChave).apply();
        }
    }

    private static String hojeChave() {
        return new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date());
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
        RadioGroup tema = v.findViewById(R.id.grupoTema);
        servidor.setText(Api.urlBase(this));
        demo.setChecked(Api.modoDemo(this));
        String atual = Aparencia.escolhido(this);
        tema.check(Aparencia.CLARO.equals(atual) ? R.id.temaClaro
                : Aparencia.ESCURO.equals(atual) ? R.id.temaEscuro : R.id.temaSistema);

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
        // O tema muda ao fechar a janela: trocar com ela aberta recriaria a tela
        // por baixo da janela.
        dlg.setOnDismissListener(d -> {
            int id = tema.getCheckedRadioButtonId();
            String novo = id == R.id.temaClaro ? Aparencia.CLARO
                    : id == R.id.temaEscuro ? Aparencia.ESCURO : Aparencia.SISTEMA;
            if (!novo.equals(atual)) Aparencia.escolher(this, novo);
        });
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
        dia = null;
        atualizarHora();
    }
}
