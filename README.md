# RioBus RJ

[![Validacao](https://github.com/tmotta-tech/riobus-rj-app/actions/workflows/ci.yml/badge.svg)](https://github.com/tmotta-tech/riobus-rj-app/actions/workflows/ci.yml)

App Android que mostra no mapa, em tempo real, os ônibus municipais e o BRT do Rio de
Janeiro, com um servidor em Cloudflare Workers que coleta, combina e entrega só o que o
app pediu.

Kotlin · Jetpack Compose · TypeScript · Cloudflare Workers · GTFS e GTFS-Realtime · 1003 testes

> **Prova de conceito.** Estudo pessoal de mobilidade urbana, feito com os dados abertos da
> Prefeitura do Rio. Projeto independente, sem fins comerciais e sem vínculo com a Prefeitura,
> com o DETRO ou com as empresas de ônibus.
>
> **A build é privada.** O APK e o servidor em produção não são distribuídos aqui. Este
> repositório tem o código da versão 2.2.4, para leitura e para rodar por conta própria.

---

## O que está aqui e o que ficou de fora

| Parte | Neste repositório |
|---|---|
| App Android ([`RioBusRJ/`](RioBusRJ/README.md)) | Sim, completo |
| Servidor ([`cloudflare-worker/`](cloudflare-worker/README.md)): ônibus, BRT, GTFS e autoatualização | Sim |
| Integração dos ônibus intermunicipais (DETRO) | **Não.** Depende de um sistema de terceiros que não é de dados abertos |
| APK, chaves, endereço do servidor em produção | Não |

O DETRO continua aparecendo no app como uma das fontes, porque o modelo de dados e a tela
foram feitos para três fontes. Aqui ele responde sempre "indisponível", e o resto segue
normal: é o mesmo caminho de quando uma fonte cai de verdade.

O CI examina todo o histórico para impedir que uma credencial ou um endereço privado entre
por engano.

## O problema

Os dados de GPS do Rio são públicos, mas difíceis de usar num celular:

- o **GTFS-Realtime** traz a frota inteira da cidade e nem sempre diz a linha do ônibus;
- a **API ITS** diz a linha, mas aceita poucas consultas por minuto;
- os horários e traçados vêm num arquivo **GTFS** de cerca de 25 MB;
- em novembro de 2026 a Prefeitura desligou a API antiga de ônibus, e tudo teve de migrar.

## Como funciona

```mermaid
flowchart LR
  A[GTFS-Realtime<br/>frota inteira] --> C[Coletor<br/>Durable Object]
  B[API ITS<br/>só as linhas pedidas] --> C
  C --> D["/veiculos<br/>poucos KB por pedido"]
  E[GTFS estático] --> F[Auditoria<br/>cobertura e validade] --> G[(R2)]
  D --> H[App Android]
  G --> H
  B -. servidor fora do ar .-> H
```

## Decisões que valem uma olhada

**Duas fontes incompletas viram uma boa.** O coletor soma o GTFS-RT com a ITS, traduz os
códigos de rota e evita que um ônibus suma e volte quando o GPS chega em lote.
[`base-nova.ts`](cloudflare-worker/src/base-nova.ts)

**Limite da origem respeitado.** As consultas à ITS têm orçamento por minuto, param sozinhas
depois de falhas seguidas e voltam testando com uma chamada só.
[`its-fonte.ts`](cloudflare-worker/src/its-fonte.ts)

**"Nenhum ônibus" não é o mesmo que "a fonte caiu".** Cada fonte informa `fresh`, `empty`,
`stale` ou `error`, e a tela mostra cada caso de um jeito. Na falha, a última posição boa
continua no mapa, mais apagada.

**Dado ruim não entra em produção.** Um GTFS novo só substitui o ativo se passar na
auditoria de cobertura e de validade. O recusado não derruba o que está no ar.
[`gtfs-audit.mjs`](cloudflare-worker/scripts/gtfs-audit.mjs)

**Contrato testado dos dois lados.** O app e o servidor leem o mesmo arquivo de exemplo nos
testes: mudar o formato em um só quebra o CI.
[`contrato-veiculos-v1.json`](cloudflare-worker/test/fixtures/contrato-veiculos-v1.json)

**Leitura do GTFS em partes.** O app lê o arquivo aos poucos, com limite de tamanho, e grava
de uma vez só. Fechar o app no meio não corrompe a busca offline.

## Rodando

O app compila e abre sem servidor nenhum. Nesse modo ele lê ônibus e BRT direto da API ITS da
Prefeitura, com limite de linhas e atualização mais lenta, e sem baixar o GTFS.

```bash
cp RioBusRJ/local.properties.example RioBusRJ/local.properties
# preencha sdk.dir e uma chave do Maps SDK for Android
cd RioBusRJ && ./gradlew testDebugUnitTest lintDebug assembleDebug
```

Restrinja a chave do Maps ao pacote e ao SHA-1 do seu certificado. Sem isso ela pode ser
extraída do APK e gerar cobrança na sua conta.

Para usar o servidor, publique o seu a partir de
[`cloudflare-worker/`](cloudflare-worker/README.md) e informe o endereço em
`RIOBUS_WORKER_URL`, no `local.properties`.

```bash
cd cloudflare-worker && npm ci && npm run check
```

## Privacidade

Sem cadastro, anúncio ou analytics. A localização é opcional, serve só para centralizar o
mapa e não sai do aparelho para o servidor. Detalhes em [PRIVACIDADE.md](PRIVACIDADE.md).

## Fontes

- Ônibus municipais: GTFS-Realtime e API ITS da Prefeitura do Rio
- BRT: API ITS da Prefeitura do Rio
- Nomes, traçados, paradas e horários: GTFS estático da SMTR, via data.rio

Dados abertos da Prefeitura do Rio, sob licença CC-BY 4.0.

Para a parte de engenharia de dados (coleta, histórico e indicadores), veja o
[RioBus Dados](https://github.com/tmotta-tech/riobus-dados).

## Licença

MIT. Veja [LICENSE](LICENSE).
