/** Posicoes de SPPO e BRT, com a troca de fonte do BRT. */
import {
  buscarGtfsRt,
  CHAVE_ROTAS_BRT,
  CHAVE_TABELA_KV,
  FROTA_DEFASADA_MS,
  GTFS_RT_BRT_URL,
  GTFS_RT_URL,
  type RotasBrt,
  rotasBrtValidas,
  type TabelaRotas,
  veiculoBrtDaPosicao,
  veiculoDaPosicao
} from "./base-nova";
import { MAX_TEXTO_COMUM, mensagemErro, respostaJson, type SegundoPlano } from "./comum";
import { decodificarGtfsRt } from "./gtfs-rt";
import { agruparGtfsRt, lerGtfsRtAgrupado } from "./gtfs-rt-agrupado";
import { type ResultadoFonte, type ServicosSppo } from "./vehicle-parser";

const BRT_URL = "https://dados.mobilidade.rio/gps/brt";
const TTL_BRT = 20;
const IDADE_MAXIMA_ANTES_DA_TROCA_MS = 2 * 60_000;
const TTL_ULTIMO_SUCESSO_BRT = 10 * 60;
// Quanto /veiculos espera por uma busca nova antes de responder com o ultimo
// sucesso guardado (a busca segue em segundo plano). O app desiste em 20 s e o
// DETRO consulta os lotes em sequencia, entao os prazos somados cabem nisso.
const PRAZO_BRT_MS = 6_000;
export const AVISO_TROCA_BRT = "BRT: fonte antiga fora do ar; usando a ITS";

/** Limite nosso nao e queda da origem; o resto e, ou so resta foto com mais de 2 min. */
export function fonteForaDoAr(resultado: ResultadoFonte, agora: number): boolean {
  if (resultado.frotaVazia) return true;
  if (resultado.falhas.length > 0) return !resultado.falhas.every((falha) => /limite upstream atingido/i.test(falha));
  return resultado.estado === "stale" && resultado.observadoEm != null && agora - resultado.observadoEm > IDADE_MAXIMA_ANTES_DA_TROCA_MS;
}

export async function colherBaseNova(codigos: string[], env: Env, segundoPlano?: SegundoPlano): Promise<ResultadoFonte> {
  const comecouEm = Date.now();
  try {
    return await env.UPSTREAM_COORDINATOR.getByName("prefeitura/atual").consultarBaseNova(codigos) as ResultadoFonte;
  } catch (erro) {
    console.warn(JSON.stringify({ evento: "base_nova_falhou", erro: mensagemErro(erro) }));
  }
  try {
    return await gtfsRtDireto(codigos, env, comecouEm, segundoPlano);
  } catch (erro) {
    return { fonte: "SPPO", veiculos: [], falhas: [`SPPO: ${mensagemErro(erro)}`], estado: "error", duracaoMs: Date.now() - comecouEm };
  }
}

/**
 * So para o objeto fora do ar (cota esgotada, erro). Decodificar o arquivo inteiro gastou
 * 21 ms de CPU na mediana em producao (06/11), contra o teto de 10 ms; passar dele por muito
 * tempo corta o app inteiro. Por isso o cache guarda a foto ja agrupada por linha: so quem
 * pega o cache vazio decodifica, uma vez a cada 30 s por data center.
 *
 * `linhas` null = todas. Lanca erro sem tabela de rotas, com a origem fora ou com a frota parada.
 */
async function fotoDireta(modo: "onibus" | "brt", linhas: Set<string> | null, lerRotas: () => Promise<Record<string, string> | null>, segundoPlano?: SegundoPlano) {
  const chave = new Request(`https://cache.riobus.local/gtfs-rt/${modo}/agrupado/v2`);
  const cache = caches.default;
  const guardado = await cache.match(chave);
  let texto: string;
  if (guardado) {
    texto = await guardado.text();
  } else {
    const rotas = await lerRotas();
    if (!rotas) throw new Error("tabela de rotas indisponivel");
    const resposta = await buscarGtfsRt(null, modo === "brt" ? GTFS_RT_BRT_URL : GTFS_RT_URL);
    if (resposta.status !== 200) throw new Error("GTFS-RT sem corpo");
    texto = agruparGtfsRt(decodificarGtfsRt(resposta.bytes), rotas, Date.now());
    const gravar = cache.put(chave, new Response(texto, { headers: { "Cache-Control": "max-age=30" } })).catch(() => undefined);
    if (segundoPlano) segundoPlano(gravar); else await gravar;
  }
  const foto = lerGtfsRtAgrupado(texto, linhas);
  // A mesma regra da base nova: o arquivo parado na origem tambem responde 200.
  if (Date.now() - foto.maisNovoMs > FROTA_DEFASADA_MS) throw new Error("GTFS-RT parado na origem");
  return foto;
}

const codigosEmMaiusculas = (codigos: string[]) => new Set(codigos.map((codigo) => codigo.trim().toUpperCase()));

export async function gtfsRtDireto(codigos: string[], env: Env, comecouEm: number, segundoPlano?: SegundoPlano): Promise<ResultadoFonte> {
  const foto = await fotoDireta("onibus", codigosEmMaiusculas(codigos), async () =>
    (await env.CATALOG_STORE.get<TabelaRotas>(CHAVE_TABELA_KV, "json"))?.rotas ?? null, segundoPlano);
  const agora = Date.now();
  const veiculos = [...foto.porLinha].flatMap(([linha, posicoes]) =>
    posicoes.flatMap((posicao) => veiculoDaPosicao(posicao, linha, false, agora) ?? []));
  return {
    fonte: "SPPO", veiculos, falhas: [], estado: "stale",
    avisos: ["SPPO: lendo o GTFS-RT direto, sem a ITS"],
    observadoEm: foto.obtidaEm, duracaoMs: agora - comecouEm
  };
}

/** O mesmo recurso para o BRT: parcial (so quem esta em viagem), com as rotas que o objeto aprendeu. */
async function gtfsRtBrtDireto(codigos: string[] | null, env: Env, comecouEm: number, segundoPlano?: SegundoPlano): Promise<ResultadoFonte> {
  const foto = await fotoDireta("brt", codigos ? codigosEmMaiusculas(codigos) : null, async () => {
    const rotas = rotasBrtValidas(await env.CATALOG_STORE.get<RotasBrt>(CHAVE_ROTAS_BRT, "json"), Date.now());
    return rotas.length > 0 ? Object.fromEntries(rotas.map(([rota, { linha }]) => [rota, linha])) : null;
  }, segundoPlano);
  const agora = Date.now();
  const veiculos = [...foto.porLinha].flatMap(([linha, posicoes]) =>
    posicoes.flatMap((posicao) => veiculoBrtDaPosicao(posicao, linha, agora) ?? []));
  return {
    fonte: "BRT", veiculos, falhas: [], estado: "stale",
    avisos: ["BRT: lendo o GTFS-RT direto, sem a ITS (parcial)"],
    observadoEm: foto.obtidaEm, duracaoMs: agora - comecouEm
  };
}

// A tabela muda quando a Prefeitura renumera linhas, nao a cada minuto. O app
// consulta poucas vezes por dia, e guarda a resposta por este tempo.
const TTL_SERVICOS_SPPO = 60 * 60;

/** Servico -> `route_id`, a partir do que a ITS informa. */
async function servicosDaTabela(env: Env): Promise<{ observadoEm: number; servicos: ServicosSppo } | null> {
  const tabela = await env.UPSTREAM_COORDINATOR.getByName("prefeitura/atual").lerTabela() as TabelaRotas | null;
  // Sem `lidaEm`, so ha pedacos da frota: melhor nao fixar por 1 h uma lista pela metade.
  if (!tabela?.lidaEm) return null;
  const servicos: ServicosSppo = {};
  for (const [rota, servico] of Object.entries(tabela.rotas).sort(([a], [b]) => a.localeCompare(b))) {
    (servicos[servico] ??= []).push(rota);
  }
  return { observadoEm: tabela.lidaEm, servicos };
}

export async function rotaSppoServicos(env: Env): Promise<Response> {
  try {
    const daTabela = await servicosDaTabela(env);
    if (daTabela) return respostaJson(daTabela, 200, TTL_SERVICOS_SPPO);
    return respostaJson({ erro: "tabela de rotas indisponivel" }, 503, 0, { "Retry-After": "300" });
  } catch (erro) {
    console.warn(JSON.stringify({ evento: "sppo_servicos_falhou", erro: mensagemErro(erro) }));
    return respostaJson({ erro: "SPPO indisponivel" }, 503, 0, { "Retry-After": "300" });
  }
}

/**
 * `FONTE_BRT`: "legado" le a `/gps/brt` e troca sozinho quando ela sai do ar; "nova" vai
 * direto a ITS. A `/gps/sppo` dos onibus saiu do ar em 11/2026 e nao tem mais caminho aqui.
 */
export async function colherBrtComTroca(codigos: string[] | null, env: Env, segundoPlano?: SegundoPlano): Promise<ResultadoFonte> {
  if (env.FONTE_BRT === "nova") return colherBrtIts(codigos, env, segundoPlano);
  const legado = await colherBrt(codigos, env);
  if (!fonteForaDoAr(legado, Date.now())) return legado;
  const nova = await colherBrtIts(codigos, env, segundoPlano);
  if (nova.falhas.length > 0) return legado;
  console.log(JSON.stringify({ evento: "fonte_trocada", fonte: "brt", erro: legado.falhas[0]?.slice(0, 120) ?? null }));
  return { ...nova, avisos: [...(nova.avisos ?? []), AVISO_TROCA_BRT] };
}

async function colherBrtIts(codigos: string[] | null, env: Env, segundoPlano?: SegundoPlano): Promise<ResultadoFonte> {
  const comecouEm = Date.now();
  try {
    return await env.UPSTREAM_COORDINATOR.getByName("prefeitura/atual").consultarBrtIts(codigos) as ResultadoFonte;
  } catch (erro) {
    console.warn(JSON.stringify({ evento: "brt_its_falhou", erro: mensagemErro(erro) }));
  }
  try {
    return await gtfsRtBrtDireto(codigos, env, comecouEm, segundoPlano);
  } catch (erro) {
    return { fonte: "BRT", veiculos: [], falhas: [`BRT: ${mensagemErro(erro)}`], estado: "error", duracaoMs: Date.now() - comecouEm };
  }
}

async function colherBrt(codigos: string[] | null, env: Env): Promise<ResultadoFonte> {
  const comecouEm = Date.now();
  try {
    const upstream = await env.UPSTREAM_COORDINATOR.getByName("brt/atual").consultarBrt({
      url: BRT_URL, limiteBytes: MAX_TEXTO_COMUM, chaveRateLimit: "veiculos:brt",
      // Sem janela: o mesmo texto vale por TTL_BRT desde a busca, como no cache antigo.
      chaveSnapshot: "brt/frota", ttlMs: TTL_BRT * 1_000,
      ttlUltimoSucessoMs: TTL_ULTIMO_SUCESSO_BRT * 1_000, prazoRespostaMs: PRAZO_BRT_MS
    }, codigos);
    if (!upstream.ok) throw new Error(upstream.erro);
    const resultado = upstream.resultado;
    return {
      ...resultado,
      estado: upstream.estado,
      observadoEm: upstream.observadoEm,
      duracaoMs: Date.now() - comecouEm,
      avisos: upstream.estado === "stale"
        ? [`BRT: usando ultimo snapshot valido (${Math.round(Math.max(0, Date.now() - upstream.observadoEm) / 1_000)}s)`]
        : []
    };
  } catch (erro) {
    return { fonte: "BRT", veiculos: [], falhas: [`BRT: ${mensagemErro(erro)}`], estado: "error", duracaoMs: Date.now() - comecouEm };
  }
}
