# RioBus RJ

App Android em Kotlin e Jetpack Compose que reúne ônibus municipais (SPPO), BRT
e intermunicipais (DETRO) no mesmo mapa.

> Nesta versão pública, a integração do DETRO fica de fora. O modelo, a tela e os testes dela
> continuam aqui, mas a fonte aparece sempre como indisponível.

## Preparação

1. Instale o Android SDK 36.1 e JDK 17.
2. Copie `local.properties.example` para `local.properties`.
3. Configure `sdk.dir` e a chave de produção do Maps SDK for Android. Restrinja
   essa chave no Google Cloud ao pacote `br.com.riobusrj` e ao SHA-1 de produção.
   Para `internal`, use outra chave de teste em `MAPS_API_KEY_INTERNAL`, restrita
   a `br.com.riobusrj.internal` e ao SHA-1 do certificado debug.
4. `RIOBUS_WORKER_URL` é opcional: aponta para o seu próprio Worker. Vazio, o app lê
   ônibus municipais e BRT direto da API ITS da Prefeitura.

Validação local:

```bash
./gradlew test testDebugUnitTest lintDebug assembleInternal compileDebugAndroidTestKotlin :baselineprofile:compileNonMinifiedReleaseKotlin
```

Para produção, use exclusivamente o gate e o fluxo limpo de `assembleRelease`
e `bundleRelease` com Configuration Cache e daemon desabilitados, descrito em
[`docs/BUILDING.md`](docs/BUILDING.md). Não use o comando de validação local
como procedimento de publicação.

## Baseline Profile

O módulo `:baselineprofile` grava o percurso dos primeiros segundos — abrir o
app, ver o mapa, abrir o seletor, buscar uma linha — e gera o perfil que o ART
compila AOT. Num app de mapa com Compose é a partida que o usuário sente.

```bash
./gradlew :app:generateBaselineProfile
```

Por padrão a tarefa usa um aparelho/emulador já conectado (API 33+). Para usar
o dispositivo gerenciado pelo Gradle, rode com `-Priobus.baseline.gmd=true`.

O resultado fica em `app/src/main/generated/baselineProfiles/` e é commitado:
quem só compila o app não precisa de aparelho. Não roda no build comum — leva
minutos.

A geração precisa de um aparelho ligado no cabo ou do dispositivo gerenciado
`pixel6Api34` (imagem `google_apis`: tem root, ao contrário de
`google_apis_playstore`, **e** tem Google Play services, sem os quais o mapa não
renderiza e o perfil sai sem as classes que mais importam aqui).

O caminho do dispositivo gerenciado exige um SDK completo. Numa instalação só
com o que o Android Studio traz, a tarefa falha em `pixel6Api34Setup` com
`NoSuchFileException: .../system-images/android-34/google_apis/x86_64/devices.xml`
— nenhuma imagem instalada traz esse arquivo e não há `cmdline-tools`. Instale
`cmdline-tools;latest` pelo SDK Manager, ou simplesmente use um aparelho no cabo.
O CI não tem esse problema: `android-actions/setup-android` instala o SDK completo.

Para medir em vez de presumir, `StartupBenchmark` compara a mesma inicialização
a frio com e sem o perfil:

```bash
./gradlew :baselineprofile:connectedBenchmarkAndroidTest
```

As variantes que o plugin cria (`nonMinifiedRelease`, `benchmarkRelease`) são
ajustadas para se comportar como `internal`: assinatura de debug, chave de Maps
de teste e `applicationId` com sufixo. Sem isso elas herdariam a assinatura de
release — que vem de variáveis de ambiente e não existe fora da publicação — e
o mapa ficaria em branco, deixando de fora do perfil justamente as classes de
renderização do mapa.

## Como os dados funcionam

O caminho normal é uma chamada ao Cloudflare Worker. O app envia somente as
rotas selecionadas e recebe poucos KB já normalizados. A resposta diferencia
dados atuais, vazio válido, último snapshot e erro por fonte. Sem servidor
configurado, ou com ele fora do ar, o app consulta a API ITS da Prefeitura
diretamente, com menos linhas e em ritmo mais lento.

O catálogo intermunicipal fica sete dias no armazenamento privado do app. Uma
resposta menor que 100 linhas ou com queda superior a 5% não substitui o último
catálogo bom. A gravação é atômica, portanto encerramento no meio da escrita não
corrompe a busca offline. O cache conserva o `geradoEm` informado pelo Worker:
um snapshot servido com `catalogoVencido: true` permanece identificado como
vencido, mesmo quando a transferência HTTP acabou de acontecer.

### Linhas com mais de uma empresa

A seleção DETRO usa `código + terminais normalizados` como identidade:

- as entradas 415T de empresas diferentes são uma única rota, e todas as linhas
  internas correspondentes são consultadas;
- P135 Barra do Piraí–Barra Mansa e P135 Resende–Itatiaia permanecem duas opções;
- a ordem dos terminais e sufixos operacionais não criam duplicatas.

## Economia e resiliência

- polling para em background e dobra os intervalos selecionados (DETRO e
  municipal/BRT) em rede medida;
- no máximo dez rotas são acompanhadas na interface;
- requisições com mais de 20 linhas são divididas em lotes sequenciais;
- o botão de atualizar catálogo consulta o snapshot do Worker, sem forçar a
  origem;
- nomes, traçados, paradas e faixas de horário GTFS são lidos em streaming com
  limites de tamanho e gravados atomicamente; um catálogo compacto empacotado
  mantém a busca municipal útil antes do primeiro download;
- o app consulta uma configuração operacional versionada do Worker, mas mantém
  defaults locais seguros quando ela está ausente ou inválida;
- posições antigas permanecem visíveis durante falhas por até dez minutos, ficam
  visualmente atenuadas e não são confundidas com uma resposta vazia válida;
- a posição de um veículo só anda para frente no tempo de observação: o snapshot
  antigo que o Worker serve durante uma queda não joga o ônibus para trás no
  mapa. Durante a falha o marcador congela na última posição boa e desbota, que
  é a verdade, em vez de fingir um movimento que não aconteceu;
- snapshots municipais antigos exibem o horário observado e um aviso de fonte
  temporariamente instável.

## Interface e privacidade

Há paleta de marca estática (sem dynamic color), modo claro/escuro, suporte a animações
reduzidas, Snackbar acessível e mensagens de estado anunciadas por leitores de tela. O
mapa usa chips coloridos pela ordem de seleção, marcador direcional com rastro/disco e
folha de detalhe do veículo. Todos os marcadores das linhas rastreadas são compostos
mesmo quando estão fora da área visível; mover ou ampliar o mapa não faz um ônibus
desaparecer. A localização atual mostra um convite antes de pedir permissão, somente
quando o usuário confirma “Ativar”, e nunca é enviada ao servidor. Tema, intervalo e
opções do mapa ficam no painel do seletor de linhas.

Tocar em uma linha selecionada abre o guia por sentido com paradas e faixas de
horário. É possível ativar um aviso de aproximação baseado nos ônibus observados
enquanto o app está aberto. Linhas SPPO e BRT também podem ser compartilhadas por
links `riobusrj://linha/...`, que adicionam a linha sem remover as escolhas existentes.

A tipografia empacota três famílias sob a SIL Open Font License 1.1: Manrope para
a interface, Barlow para títulos e JetBrains Mono para métricas. Os avisos de
copyright e o texto da licença estão em `app/src/main/assets/OFL.txt` e podem ser
abertos no próprio app em **Opções → Licenças de código aberto**. Os arquivos vieram
dos projetos oficiais e não criam dependência de runtime.

Favoritos são JSON no DataStore e contêm apenas identificadores públicos de
linhas. Backup e tráfego HTTP não criptografado estão desativados.

O app envia ao Worker um identificador de instalação aleatório
(`X-RioBus-Client`), que existe para o limite de requisições por instalação, e
as linhas selecionadas. Combinados nos registros do Worker, esses dois campos
permitem saber quais linhas uma instalação acompanha ao longo do tempo — é dado
pessoal sob a LGPD e está declarado em [`../PRIVACIDADE.md`](../PRIVACIDADE.md).
A localização não é enviada ao servidor.

## Estrutura

- `core/model`: modelos e identidades compartilhados, em Kotlin/JVM puro;
- `core/network`: HTTP, parsing defensivo e identidade anônima, em Kotlin/JVM puro;
- `data/source`: parsers defensivos e normalização;
- `data/repository`: rede, catálogo, GTFS e caches;
- `ui/MainViewModel`: seleção, polling e estado;
- `ui/MapScreen*` e `ui/TelaSeletorLinhas`: interface Compose;
- `../cloudflare-worker`: agregador das fontes e seus testes.

O CI deste repositório executa testes unitários, lint, build de debug e compilação dos
testes Compose, além dos tipos e testes do Worker. A publicação do APK acontece só no
repositório privado.
