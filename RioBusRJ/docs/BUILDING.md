# Builds Android

## Build interno

O variante `internal` destina-se exclusivamente a sideload e testes. Nao o use
para publicacao em loja ou como substituto de uma distribuicao assinada de
producao.

No Windows, o Gradle requer Java 17 ou versao compativel com `java` no `PATH` e
as inspecoes do APK requerem `ANDROID_HOME`. Defina ambos antes de montar. O JBR
incluido no Android Studio e uma opcao valida; nesta maquina, o JBR validado e
OpenJDK 21.0.10. Os comandos abaixo definem variaveis apenas para a janela atual
do PowerShell:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
java -version
```

Confirme a pasta de build-tools instalada e use a versao exibida nos comandos
de verificacao. Nesta maquina, o caminho validado foi
`C:\Users\thiag\AppData\Local\Android\Sdk\build-tools\36.0.0`:

```powershell
Get-ChildItem "$env:ANDROID_HOME\build-tools" -Directory | Select-Object -ExpandProperty Name
$buildTools = Join-Path $env:ANDROID_HOME "build-tools\36.0.0"
Test-Path "$buildTools\apksigner.bat"
Test-Path "$buildTools\aapt.exe"
```

Se `36.0.0` nao estiver instalado, instale-o pelo SDK Manager ou substitua
`36.0.0` pelo diretorio de build-tools realmente instalado, inclusive nos
comandos de assinatura e `aapt` abaixo.

Com os pre-requisitos configurados:

```powershell
Set-Location RioBusRJ
.\gradlew.bat assembleInternal
```

O APK gerado fica em:

```text
app\build\outputs\apk\internal\app-internal.apk
```

Ele possui o package `br.com.riobusrj.internal` e a versao `1.2.0-internal`,
portanto pode coexistir com o aplicativo de producao. Para conferir a
assinatura, identidade e hash no Windows:

```powershell
& "$buildTools\apksigner.bat" verify --print-certs app\build\outputs\apk\internal\app-internal.apk
& "$buildTools\aapt.exe" dump badging app\build\outputs\apk\internal\app-internal.apk | Select-String "package:"
Get-FileHash app\build\outputs\apk\internal\app-internal.apk -Algorithm SHA256
```

Instale apenas em dispositivos de teste nos quais o sideload tenha sido
autorizado. O APK `internal` usa a assinatura de debug e nao e um artefato de
producao.

O build `internal` usa exclusivamente `MAPS_API_KEY_INTERNAL`, que deve ser uma
chave de teste restrita no Google Cloud a `br.com.riobusrj.internal` e ao SHA-1
do certificado debug. Consulte o SHA-1 com `./gradlew signingReport`; nao amplie
nem reutilize a chave de producao. A variavel pode ficar vazia e o APK ainda
compila, mas o mapa nao autentica sem uma chave externa valida. Nenhuma validacao
funcional em dispositivo ou emulador esta sendo alegada por este procedimento.

## Release de producao

A assinatura de producao nao e criada pelo projeto. O responsavel pela
publicacao deve disponibilizar somente no ambiente da sessao as quatro
variaveis `RIOBUS_KEYSTORE_FILE`, `RIOBUS_KEYSTORE_PASSWORD`,
`RIOBUS_KEY_ALIAS` e `RIOBUS_KEY_PASSWORD`; o arquivo indicado pela primeira
deve existir. Nao registre valores dessas variaveis, senhas ou o keystore em
arquivos locais.

Com a assinatura previamente provisionada, gere e confira as evidencias:

```powershell
.\gradlew.bat clean verifyReleaseSigningConfigured assembleRelease bundleRelease --no-configuration-cache --no-daemon
& "$env:ANDROID_HOME\build-tools\36.0.0\apksigner.bat" verify --print-certs app\build\outputs\apk\release\app-release.apk
Get-FileHash app\build\outputs\apk\release\app-release.apk -Algorithm SHA256
Get-Item app\build\outputs\bundle\release\app-release.aab | Select-Object FullName, Length
Get-FileHash app\build\outputs\bundle\release\app-release.aab -Algorithm SHA256
```

O gate falha antes da publicacao quando a assinatura estiver incompleta ou o
arquivo nao existir. Em CI, o keystore e decodificado apenas no diretorio
temporario do runner e removido ao final da execucao. A publicacao desabilita
o Configuration Cache e o daemon para que segredos de assinatura nao sejam
persistidos entre execucoes.

No GitHub, configure o environment `production` com required reviewers e sem
permitir que o iniciador aprove a propria execucao. Cadastre nele, e nao como
secrets gerais usados por push ou pull request, `RIOBUS_KEYSTORE_BASE64`,
`RIOBUS_KEYSTORE_PASSWORD`, `RIOBUS_KEY_ALIAS` e `RIOBUS_KEY_PASSWORD`. O release
somente e elegivel em `workflow_dispatch`, com `publish_release=true`, na branch
principal; o environment libera os secrets apenas depois da aprovacao.

O validador estatico e suas fixtures sao controles de regressao do workflow,
nao uma fronteira contra codigo malicioso e nao protege contra um PR que altere
o workflow e o proprio validador/hash em conjunto. A barreira de seguranca
continua sendo externa ao repositorio: protecao da branch principal e aprovacao
obrigatoria por required reviewers no environment `production` antes de liberar
secrets; a revisao deve abranger conjuntamente workflow, validador e hashes.
