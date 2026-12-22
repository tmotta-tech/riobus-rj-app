/** Rota /config: chaves e avisos que o app le. */
const CONFIGURACAO_APP = Object.freeze({
  schemaVersion: 1,
  recommendedPollingSeconds: 15,
  gtfsMaxAgeDays: 30,
  sources: Object.freeze({ sppo: true, brt: true, detro: false }),
  // versionCode mínimo do app: abaixo dele o app pede para atualizar. 0 = sem mínimo.
  minVersionCode: 0,
  // Chaves para desligar uma função do app sem lançar versão (o app guarda o
  // último valor recebido). Funções que faltam aqui seguem ligadas.
  features: Object.freeze({ projecaoTracado: true }),
  message: null
});

/** Por quanto tempo a borda guarda o `/config` (o aparelho guarda 300 s pelo Cache-Control). */
export const TTL_BORDA_CONFIG = 120;

const CHAVE_CACHE_CONFIG = "https://cache.riobus.local/config";

/**
 * `/config` e pedido a cada abertura do app e fica antes do rate limit. Na borda, a mesma
 * resposta serve todos os aparelhos por [TTL_BORDA_CONFIG] s.
 *
 * `sources.detro` vai desligado: a fonte intermunicipal so existe na build privada.
 */
export async function rotaConfig(ctx: ExecutionContext): Promise<Response> {
  const cache = caches.default;
  const chave = new Request(CHAVE_CACHE_CONFIG);
  const cabecalhos = {
    "Content-Type": "application/json; charset=utf-8",
    "X-Content-Type-Options": "nosniff"
  };
  // O aparelho recebe sempre o Cache-Control de 300 s, com ou sem hit na borda.
  const paraOAparelho = (corpo: BodyInit | null) => new Response(corpo, {
    headers: { ...cabecalhos, "Cache-Control": "public, max-age=300, stale-while-revalidate=86400" }
  });
  const hit = await cache.match(chave);
  if (hit) return paraOAparelho(hit.body);
  const corpo = JSON.stringify(CONFIGURACAO_APP);
  ctx.waitUntil(cache.put(chave, new Response(corpo, {
    headers: { ...cabecalhos, "Cache-Control": `public, max-age=${TTL_BORDA_CONFIG}` }
  })));
  return paraOAparelho(corpo);
}
