# Aplicativo Android (Java)

Versão **funcional**: as telas são simples de propósito. O visual definitivo
entra depois trocando os layouts (`app/src/main/res/layout/`) sem mexer na
lógica.

## Como o código está organizado

| Arquivo | Papel |
|---|---|
| `Api.java` | Conversa com a API do notebook (`/v1/rotas`, `/v1/saude`, `/v1/geocodificar`). Guarda o endereço do servidor. |
| `Resposta.java`, `Opcao.java`, `Parada.java`, `Json.java` | Leem o JSON da API e o transformam em objetos Java. |
| `Texto.java` | Monta as frases mostradas ao usuário. |
| `MainActivity.java` | Tela 1: origem, destino, horário e busca. |
| `ResultadosActivity.java`, `OpcaoAdapter.java` | Tela 2: lista de opções. |
| `DetalheActivity.java` | Tela 3: mapa (caminhada tracejada, ônibus em azul) e passo a passo. |
| `EscolherNoMapaActivity.java` | Escolher origem ou destino tocando no mapa. |
| `Mapa.java` | Configuração do mapa (osmdroid, OpenStreetMap). |
| `assets/exemplo_resposta_rotas.json` | Resposta gravada para o **modo demonstração**. |

Bibliotecas: só `androidx.appcompat` e `osmdroid`. Rede com `HttpURLConnection`
e JSON com `org.json`, que já vêm no Android.

## Abrir no Android Studio

1. `git pull` na pasta `tcc-onibus`.
2. Android Studio → **File → Open** → escolha a pasta **`tcc-onibus\app`**
   (a pasta `app` que contém `settings.gradle.kts`, não a raiz do repositório
   nem a `app\app` de dentro). Se perguntar "Trust and Open Project?", escolha
   **Trust Project**.
3. Aguarde o **Gradle Sync** (a primeira vez baixa as bibliotecas e pode
   demorar alguns minutos). Se o Android Studio pedir para instalar o
   "Android SDK Platform 35", aceite.
4. Se aparecer sugestão de **atualizar o Android Gradle Plugin**, pode recusar
   por enquanto ("Don't ask for this project" / "Remind me later").
5. Se o sync falhar com **"Incompatible Gradle JVM version"** (o Gradle 8.10.2
   do projeto aceita Java de 8 a 23, e versões novas do Android Studio usam o
   Java 25): **File → Settings → Build, Execution, Deployment → Build Tools →
   Gradle → Gradle JDK** → escolha um JDK **21** (ou 17). Se não houver,
   **Download JDK...** → Version 21, Vendor JetBrains Runtime ou Eclipse
   Temurin. Depois, **File → Sync Project with Gradle Files** (Ctrl+Shift+O).
6. Se aparecer **"Task 'prepareKotlinBuildScriptModel' not found in project
   ':app'"** ou o aviso **"'gradle-wrapper.properties' not found"**, o Android
   Studio ficou apontando para a pasta de dentro (`app\app`). Feche-o, apague as
   pastas `app\.idea`, `app\app\.idea` e `app\.gradle` e abra de novo a pasta
   `tcc-onibus\app`.

## Rodar no celular

1. No celular: **Configurações → Sobre o telefone →** toque 7 vezes em
   **Número da versão** para ativar as opções de desenvolvedor. Depois,
   **Opções do desenvolvedor → Depuração USB** ligada.
2. Ligue o celular ao notebook pelo cabo USB e aceite "Permitir depuração".
3. No Android Studio, escolha o celular na lista de dispositivos e clique em
   **Run ▶**.

## Ligar o app à API

1. No notebook: `python src/api/app.py` (o modelo precisa estar publicado).
2. Notebook e celular **na mesma rede Wi-Fi**.
3. No notebook, `ipconfig` → anote o **Endereço IPv4** (ex.: `192.168.0.15`).
4. No app, campo **Servidor**: `http://192.168.0.15:8000` → **Testar**. Deve
   aparecer "Conectado. Dados até 2026-10-23...".

Se não conectar: confira o IP, se o firewall do Windows liberou o Python em
redes privadas e se a rede não isola os aparelhos (redes de faculdade e de
visitantes costumam isolar; um roteador do celular funciona).

## Roteiro de teste

1. **Modo demonstração** marcado → **Buscar rotas**: abre a lista sem servidor.
2. Desmarque, toque em **Preencher exemplo** → **Buscar rotas**: primeira opção
   deve ser a linha 100 (Central do Brasil, cerca de 57 min).
3. Toque numa opção: o mapa mostra caminhada tracejada, ônibus em azul e os
   marcadores de origem, embarque, desembarque e destino.
4. **Buscar endereço** (ex.: "Praça Saens Peña"): exige internet no notebook.
5. **No mapa**: toque num ponto e confirme.
6. **Minha localização**: fora do Rio a API recusa (422), o que é esperado.
7. Mude o horário para 03:00: as esperas passam a vir da grade de horários.
