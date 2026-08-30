# RioBus RJ

[![Validacao](https://github.com/tmotta-tech/riobus-rj-app/actions/workflows/ci.yml/badge.svg)](https://github.com/tmotta-tech/riobus-rj-app/actions/workflows/ci.yml)

App Android que mostra, em tempo real, a posição dos ônibus municipais e do BRT
do Rio de Janeiro — direto dos feeds abertos da Prefeitura, sem intermediário.

Kotlin · Jetpack Compose · Coroutines · Google Maps · 124 testes unitários

---

## Escopo público

Esta versão de portfólio usa somente os feeds abertos de SPPO, BRT e GTFS. Integrações
privadas, infraestrutura operacional e artefatos instaláveis ficam fora deste
repositório. O CI verifica todo o histórico para impedir que essa fronteira seja
rompida por engano.

---

## O problema

Os dados de GPS do Rio são públicos, mas vêm de um jeito difícil de usar num
celular: o feed municipal devolve **a frota inteira da cidade** por janela de
tempo, com números em formatos inconsistentes, timestamps em campos que mudam
de nome entre versões, e às vezes um preâmbulo de HTML antes do JSON.

Este app resolve isso no cliente, gastando o mínimo de dados móveis possível.

## Decisões que valem uma olhada

**Parsers defensivos, guiados por payloads reais.**
`ParseUtils` extrai o primeiro bloco JSON balanceado de uma resposta que pode vir
com lixo antes — e distingue um `[]` legítimo de "não veio JSON nenhum". Vírgula
decimal, epoch em string e coordenadas fora do Rio são normalizados ou descartados
no parser, para que o resto do app trabalhe com um modelo já limpo.

**Expiração por quando o dado chegou, não pelo horário do GPS.**
O feed do BRT devolve `dataHora` defasado em horas para veículos parados na
garagem. Expirar por esse campo apagava a frota inteira na chegada; o app usa
`recebidoEmMs`. É o tipo de detalhe que só aparece observando dados de produção.

**Estado explícito por fonte.**
Cada feed reporta `fresh`, `empty`, `stale` ou `error`. "Nenhum ônibus na rua"
(fora do horário de operação) é um estado **diferente** de "a fonte caiu", e a
interface mostra os dois de formas distintas — posições antigas ficam visíveis e
atenuadas em vez de sumirem sem explicação.

**Polling que dorme o que falta.**
`PollingPolicy` calcula o próximo intervalo a partir do tempo restante, dobra em
rede medida e para em background. Um `SharedFlow` acorda o laço quando algo muda
o ritmo, para o intervalo longo não atrasar a reação.

**GTFS estático em streaming.**
O feed oficial tem ~25 MB. É lido em duas passagens com limites de tamanho, e
persistido em gerações com escrita atômica e um manifesto — encerrar o app no meio
da gravação não corrompe a busca offline.

**Mensagem como dado, não como texto.**
O ViewModel devolve `MensagemUi.CatalogoAtualizado(n)`; a camada Compose decide
como isso se lê. O estado não carrega redação.

## Privacidade

Nenhum cadastro, nenhum SDK de analytics ou publicidade, nenhum identificador
de usuário. A localização é opcional, usada só para centrar o mapa, e **nunca
sai do aparelho**. Backup na nuvem e tráfego não criptografado estão desativados;
o app confia apenas nas CAs do sistema. Detalhes em [PRIVACIDADE.md](PRIVACIDADE.md).

## Rodando

```bash
cp RioBusRJ/local.properties.example RioBusRJ/local.properties
# preencha sdk.dir e uma chave do Maps SDK for Android
cd RioBusRJ && ./gradlew testDebugUnitTest lintDebug assembleDebug
```

Restrinja a chave do Maps ao pacote e ao SHA-1 do seu certificado — sem isso ela
pode ser extraída do APK e gerar cobrança na sua conta.

## Fontes

- Ônibus municipais: `dados.mobilidade.rio/gps/sppo`
- BRT: `dados.mobilidade.rio/gps/brt`
- Nomes, traçados, paradas e horários: GTFS estático da SMTR, via data.rio

## Licença

MIT — veja [LICENSE](LICENSE).
