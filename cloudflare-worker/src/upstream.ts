import type { UpstreamCoordinator } from "./upstream-coordinator";
import { lerTextoLimitado } from "./bounded-body";

export type BuscarTextoOpcoes = {
  limiteBytes: number;
  ttl: number;
  ignorarCache: boolean;
  chavePublica: string;
  chaveCoordenacao?: string;
  chaveUltimoSucesso?: string;
  ttlUltimoSucesso?: number;
  coordenador: DurableObjectNamespace<UpstreamCoordinator>;
  chaveRateLimit: string;
  validarCorpo?: (corpo: string) => void;
  /**
   * Quanto esperar pela busca nova antes de responder com o ultimo sucesso.
   * Exige `chaveUltimoSucesso` e `segundoPlano`: a busca continua depois da
   * resposta e atualiza o cache para a proxima consulta.
   */
  prazoRespostaMs?: number;
  segundoPlano?: (tarefa: Promise<unknown>) => void;
};

export type EstadoTextoUpstream = "fresh" | "stale";

export type ResultadoTextoUpstream = {
  corpo: string;
  estado: EstadoTextoUpstream;
  observadoEm: number;
  falhaRecuperada?: string;
};

const CABECALHO_OBSERVADO_EM = "X-RioBus-Observed-At";

/**
 * Ultimos textos ja decodificados, por chave publica, enquanto o TTL valer.
 *
 * Consultas repetidas dentro do TTL leem o MESMO texto; decodificar o
 * corpo do cache a cada uma pesa na CPU (10 ms no plano gratuito). O isolate
 * costuma ser reaproveitado entre requisicoes; quando nao e, cai no cache.
 */
const memoTexto = new Map<string, { resultado: ResultadoTextoUpstream; expiraEm: number }>();
const MAX_MEMO_TEXTO = 4;

function lerMemo(chavePublica: string, agora: number): ResultadoTextoUpstream | null {
  const memo = memoTexto.get(chavePublica);
  if (!memo) return null;
  if (agora >= memo.expiraEm) {
    memoTexto.delete(chavePublica);
    return null;
  }
  return memo.resultado;
}

function guardarMemo(chavePublica: string, resultado: ResultadoTextoUpstream, ttl: number): void {
  if (resultado.estado !== "fresh" || ttl <= 0) return;
  memoTexto.delete(chavePublica);
  memoTexto.set(chavePublica, { resultado, expiraEm: resultado.observadoEm + ttl * 1_000 });
  while (memoTexto.size > MAX_MEMO_TEXTO) {
    const maisAntiga = memoTexto.keys().next().value;
    if (maisAntiga === undefined) break;
    memoTexto.delete(maisAntiga);
  }
}

/** So para testes: o memo vive no isolate e vazaria entre casos. */
export function limparMemoTexto(): void {
  memoTexto.clear();
}

function chaveCache(chavePublica: string): Request {
  return new Request(`https://cache.riobus.local/upstream/${chavePublica}`);
}

function observadoEm(resposta: Response, agora: number): number {
  const valor = Number(resposta.headers.get(CABECALHO_OBSERVADO_EM));
  return Number.isSafeInteger(valor) && valor > 0 ? valor : agora;
}

async function lerCache(
  cache: Cache,
  chave: Request,
  limiteBytes: number,
  estado: EstadoTextoUpstream
): Promise<ResultadoTextoUpstream | null> {
  const hit = await cache.match(chave);
  if (!hit) return null;
  return {
    corpo: await lerTextoLimitado(hit, limiteBytes),
    estado,
    observadoEm: observadoEm(hit, Date.now())
  };
}

function respostaCache(corpo: string, ttl: number, observado: number): Response {
  return new Response(corpo, { headers: {
    "Cache-Control": `public, max-age=${ttl}`,
    "Content-Type": "application/json",
    [CABECALHO_OBSERVADO_EM]: String(observado)
  } });
}

export async function buscarTexto(url: string, opcoes: BuscarTextoOpcoes): Promise<string> {
  return (await buscarTextoComEstado(url, opcoes)).corpo;
}

export async function buscarTextoComEstado(
  url: string,
  opcoes: BuscarTextoOpcoes
): Promise<ResultadoTextoUpstream> {
  const {
    limiteBytes, ignorarCache, chavePublica, chaveCoordenacao = chavePublica,
    chaveUltimoSucesso, prazoRespostaMs, segundoPlano, validarCorpo
  } = opcoes;
  const cache = caches.default;
  const chave = chaveCache(chavePublica);
  if (!ignorarCache) {
    const memo = lerMemo(chavePublica, Date.now());
    if (memo) return memo;
    const hit = await lerCache(cache, chave, limiteBytes, "fresh");
    if (hit) {
      guardarMemo(chavePublica, hit, opcoes.ttl);
      return hit;
    }
  }
  const buscaNova = buscarECachear(url, opcoes, cache, chave, chaveCoordenacao)
    .then((resultado) => {
      guardarMemo(chavePublica, resultado, opcoes.ttl);
      return resultado;
    });
  if (prazoRespostaMs && prazoRespostaMs > 0 && chaveUltimoSucesso && segundoPlano) {
    // A Prefeitura chega a levar 40-50 s para responder a borda (medido em
    // 23/09/2026). Esperar isso deixava o app sem nenhum onibus: ele desiste
    // em 20 s. Com um snapshot bom guardado, responde com ele e deixa a busca
    // terminar em segundo plano.
    const venceu = await Promise.race([
      buscaNova.then(
        (valor) => ({ ok: true as const, valor }),
        (erro: unknown) => ({ ok: false as const, erro })
      ),
      new Promise<null>((resolver) => setTimeout(() => resolver(null), prazoRespostaMs))
    ]);
    if (venceu) {
      if (venceu.ok) return venceu.valor;
      throw venceu.erro;
    }
    const anterior = await lerUltimoSucessoValido(cache, chaveUltimoSucesso, limiteBytes, validarCorpo);
    if (anterior) {
      segundoPlano(buscaNova.catch(() => undefined));
      return { ...anterior, falhaRecuperada: "upstream lento" };
    }
  }
  return buscaNova;
}

/**
 * So o que ja esta guardado, sem ir a origem: o memo do isolate (de graca) ou
 * o ultimo sucesso no cache (uma subrequest). O ultimo sucesso e gravado junto
 * com o cache fresco e com o mesmo corpo, entao e sempre o dado mais novo.
 * Estado "fresh" quando ainda esta dentro de `ttl`.
 */
export async function lerTextoGuardado(opcoes: {
  chavePublica: string;
  chaveUltimoSucesso: string;
  limiteBytes: number;
  ttl: number;
  validarCorpo?: (corpo: string) => void;
}): Promise<ResultadoTextoUpstream | null> {
  const agora = Date.now();
  const memo = lerMemo(opcoes.chavePublica, agora);
  if (memo) return memo;
  const anterior = await lerUltimoSucessoValido(
    caches.default, opcoes.chaveUltimoSucesso, opcoes.limiteBytes, opcoes.validarCorpo
  );
  if (!anterior) return null;
  return { ...anterior, estado: agora - anterior.observadoEm < opcoes.ttl * 1_000 ? "fresh" : "stale" };
}

async function lerUltimoSucessoValido(
  cache: Cache,
  chaveUltimoSucesso: string,
  limiteBytes: number,
  validarCorpo?: (corpo: string) => void
): Promise<ResultadoTextoUpstream | null> {
  const anterior = await lerCache(cache, chaveCache(chaveUltimoSucesso), limiteBytes, "stale");
  if (!anterior) return null;
  try {
    validarCorpo?.(anterior.corpo);
    return anterior;
  } catch {
    // Um snapshot legado ou corrompido nao pode virar fallback valido.
    return null;
  }
}

async function buscarECachear(
  url: string,
  opcoes: BuscarTextoOpcoes,
  cache: Cache,
  chave: Request,
  chaveCoordenacao: string
): Promise<ResultadoTextoUpstream> {
  const { limiteBytes, ttl, chaveUltimoSucesso, ttlUltimoSucesso, coordenador, chaveRateLimit, validarCorpo } = opcoes;
  const resultado = await coordenador.getByName(chaveCoordenacao).buscar({ url, limiteBytes, chaveRateLimit });
  let falha = resultado.status === 200
    ? null
    : resultado.status === 429 ? "limite upstream atingido" : resultado.corpo;
  if (falha == null && validarCorpo) {
    try {
      validarCorpo(resultado.corpo);
    } catch (erro) {
      falha = `resposta upstream invalida: ${mensagemValidacao(erro)}`;
    }
  }
  if (falha != null) {
    if (chaveUltimoSucesso) {
      const anterior = await lerUltimoSucessoValido(cache, chaveUltimoSucesso, limiteBytes, validarCorpo);
      if (anterior) return { ...anterior, falhaRecuperada: falha };
    }
    throw new Error(falha);
  }
  const agora = Date.now();
  const escritas = [cache.put(chave, respostaCache(resultado.corpo, ttl, agora))];
  if (chaveUltimoSucesso && ttlUltimoSucesso && ttlUltimoSucesso > 0) {
    escritas.push(cache.put(
      chaveCache(chaveUltimoSucesso),
      respostaCache(resultado.corpo, ttlUltimoSucesso, agora)
    ));
  }
  await Promise.allSettled(escritas);
  return { corpo: resultado.corpo, estado: "fresh", observadoEm: agora };
}

function mensagemValidacao(erro: unknown): string {
  return (erro instanceof Error ? erro.message : String(erro)).slice(0, 120);
}
