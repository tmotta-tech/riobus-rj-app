# Servidor do RioBus RJ

Cloudflare Worker que junta as fontes de ônibus municipais (GTFS-RT e API ITS) e do BRT
(API ITS) e entrega ao app só as linhas pedidas. Foi desenhado para caber no plano gratuito:
cache compartilhado, coleta coordenada por um Durable Object e nenhum pedido caro disparado
por um botão do app.

> A integração dos ônibus intermunicipais (DETRO) é privada e não está neste repositório. No
> lugar dela, [`src/fonte-privada.ts`](src/fonte-privada.ts) mantém o contrato: a fonte
> responde como indisponível, e as outras seguem normais.

## Desenvolvimento

```bash
npm ci
npm run check                    # tipos e testes
npx wrangler deploy --dry-run    # confere o pacote sem publicar
```

Os testes rodam no runtime real dos Workers. Os tipos de `Env` são gerados por
`wrangler types`; gere de novo sempre que mudar um binding.

## Configuração

O [`wrangler.jsonc`](wrangler.jsonc) declara:

| Binding | Para quê |
|---|---|
| KV `CATALOG_STORE` | Tabela de rotas e ponteiros da versão ativa do GTFS e do app. Troque o id pelo do seu namespace |
| R2 `GTFS_BUCKET` e `APP_BUCKET` | Arquivos do GTFS e do APK |
| `UPSTREAM_COORDINATOR` | Durable Object que coleta as fontes e junta pedidos iguais em uma chamada só |
| `REQUEST_RATE_LIMITER` | 60 pedidos por minuto por rota, contados por instalação e por rede |
| `UPSTREAM_RATE_LIMITER` | 60 chamadas por minuto às origens, divididas por todos |

As fontes são dados abertos: nenhum segredo é necessário.

## Rotas

- `GET /veiculos?sppo=100,457&brt=all`: posições das linhas pedidas. Cada fonte aceita no
  máximo 20 linhas; acima disso responde 400, sem cortar a lista em silêncio.
- `GET /gtfs/schedule`: ZIP do GTFS ativo, com `ETag` e resposta 304.
- `GET /gtfs/status`: versão ativa, última verificação e última recusa.
- `GET /sppo/servicos`: qual rota do GTFS cada linha está rodando. O app usa para achar linhas
  que mudaram de número.
- `GET /config`: intervalo recomendado, fontes ligadas e versão mínima do app.
- `GET /diag/fontes`: estado da coleta, sem posições.
- `GET /app/versao`, `GET /app/baixar` e `GET /app/apk/<sha256>.apk`: autoatualização por APK.
- `GET /health`: responde se o servidor está no ar.
- `GET /catalogo` e `GET /rotas/detro`: só existem na build privada; aqui respondem 501.
- `GET /?linha=415`: contrato antigo, mantido com aviso de descontinuação até 30/06/2027.

### Estado de cada fonte

Cada entrada de `statusFontes` traz `estado`, quantidade de veículos, `observadoEm` (quando a
origem foi consultada) e `dadosEm` (o GPS mais recente entre os veículos):

| Estado | Significa |
|---|---|
| `fresh` | Consulta válida, com veículos |
| `empty` | Consulta válida, sem nenhum veículo |
| `stale` | A origem falhou; vai o último dado bom |
| `error` | A origem falhou e não há dado guardado |

## Ônibus municipais e BRT

A base dos ônibus é o GTFS-RT, que traz a frota inteira, somado à API ITS, consultada só para
as linhas pedidas. Quem coleta é o objeto `prefeitura/atual`, fora do pedido do usuário. Há
orçamento de chamadas, parada automática em falha e trava diária de uso. A ITS para de
responder perto de 50 consultas por minuto; **não aumente o ritmo**.

Uma linha recém-pedida passa na frente da fila. Uma memória de 4 minutos evita que o ônibus
que manda o GPS em lote suma e volte no mapa.

O BRT vem da ITS. Se ela ficar mais de 2 minutos fora, entra o GTFS-RT do BRT, que é parcial.

## GTFS

Os scripts de [`scripts/`](scripts) baixam a fonte, auditam o arquivo e decidem se ele pode
virar a versão ativa. Os critérios ficam em [`config/`](config): cobertura mínima, linhas
críticas que não podem sumir e validade. Um arquivo recusado não derruba o ativo; aparece em
`lastRejectedCandidate`, no `/gtfs/status`.

O workflow que roda isso todo dia usa a conta de produção e não está neste repositório.
