import { rotaAppApk, rotaAppBaixar, rotaAppVersao } from "./app-update";
import { rotaSppoServicos } from "./coleta-prefeitura";
import { mensagemErro, respostaJson } from "./comum";
import { rotaConfig } from "./config-app";
import { rotaFontePrivada } from "./fonte-privada";
import { rotaGtfsSchedule, rotaGtfsStatus } from "./gtfs";
import { chavesLimiteCliente, redeDoCliente } from "./selection";
import { CABECALHOS_LEGADOS, rotaCompatibilidadeAntiga, rotaDiagFontes, rotaVeiculos } from "./veiculos";

export { UpstreamCoordinator } from "./upstream-coordinator";
// Reexportados para os testes, que entram pelo modulo principal.
export {
  TTL_BORDA_CONFIG
} from "./config-app";
export {
  montarRespostaVeiculos,
  type StatusFonteResposta,
  statusFonte,
  contarVeiculosPorLinha,
  sinalUsoLegado
} from "./veiculos";
export {
  AVISO_TROCA_BRT,
  fonteForaDoAr
} from "./coleta-prefeitura";

const CHAVE_RATE_LIMIT_APP_APK = "app-apk";

/**
 * O download do APK e um custo direto do R2, inclusive para HEAD, 304 e
 * downloads em partes. Use um balde estavel por IP para que trocar o hash da
 * URL ou o cabecalho do cliente nao contorne o limite da rota.
 */
export function chaveLimiteAppApk(request: Request): string {
  return `${CHAVE_RATE_LIMIT_APP_APK}:ip:${redeDoCliente(request)}`;
}

export default {
  async fetch(request, env, ctx): Promise<Response> {
    const url = new URL(request.url);
    if (request.method === "OPTIONS" && url.pathname === "/") {
      return new Response(null, { status: 204, headers: {
        Allow: "GET, OPTIONS",
        "Access-Control-Allow-Methods": "GET, OPTIONS",
        "Access-Control-Allow-Headers": "Content-Type, X-RioBus-Client",
        ...CABECALHOS_LEGADOS
      } });
    }
    // O download do APK aceita HEAD (contrato de self-update: o cliente
    // confere tamanho/ETag antes de baixar). Nenhuma outra rota expõe HEAD.
    if (url.pathname.startsWith("/app/apk/")) {
      if (request.method === "GET" || request.method === "HEAD") {
        const limite = await env.REQUEST_RATE_LIMITER.limit({ key: chaveLimiteAppApk(request) });
        if (!limite.success) {
          const resposta = respostaJson(
            { erro: "limite temporario atingido" },
            429,
            0,
            { "Retry-After": "60" }
          );
          // Preserve HEAD semantics even when the request is rejected.
          return request.method === "HEAD"
            ? new Response(null, { status: resposta.status, headers: resposta.headers })
            : resposta;
        }
        return rotaAppApk(request, url, env);
      }
      return respostaJson({ erro: "metodo nao permitido" }, 405, 0, { Allow: "GET, HEAD" });
    }

    if (request.method !== "GET") {
      return respostaJson({ erro: "metodo nao permitido" }, 405, 0, { Allow: "GET" });
    }

    if (url.pathname === "/config") return rotaConfig(ctx);

    // Autoatualização do app: o manifesto e cacheável e não acessa R2; o
    // binário imutável do APK tem um limite próprio por IP acima, antes de
    // qualquer head/get no bucket — ver README, seção "Rotas".
    if (url.pathname === "/app/versao") {
      return rotaAppVersao(env);
    }
    if (url.pathname === "/app/baixar") {
      return rotaAppBaixar(env);
    }

    const limites = await Promise.all(
      chavesLimiteCliente(request).map((key) => env.REQUEST_RATE_LIMITER.limit({ key }))
    );
    if (limites.some((limite) => !limite.success)) {
      return respostaJson({ erro: "limite temporario atingido" }, 429, 0, { "Retry-After": "60" });
    }

    if (url.pathname === "/veiculos") return rotaVeiculos(url, env, ctx);
    if (url.pathname === "/rotas/detro" || url.pathname === "/catalogo") return rotaFontePrivada();
    if (url.pathname === "/diag/fontes") return rotaDiagFontes(url, env, ctx);
    if (url.pathname === "/gtfs/schedule") return rotaGtfsSchedule(request, env);
    if (url.pathname === "/gtfs/status") return rotaGtfsStatus(env);
    if (url.pathname === "/sppo/servicos") return rotaSppoServicos(env);
    if (url.pathname === "/health") return respostaJson({ ok: true, status: "ok" });
    if (url.pathname === "/") {
      if (url.searchParams.has("linha") || url.searchParams.has("lines") || url.searchParams.has("slim")) {
        return rotaCompatibilidadeAntiga(url, env, ctx, request);
      }
      return respostaJson({
        servico: "RioBus RJ",
        rotas: [
          "/veiculos", "/diag/fontes", "/health", "/config",
          "/gtfs/schedule", "/gtfs/status", "/sppo/servicos", "/app/versao", "/app/baixar", "/app/apk/{sha256}.apk"
        ]
      });
    }
    return respostaJson({ erro: "rota nao encontrada" }, 404);
  },

  async scheduled(_controller, env, ctx): Promise<void> {
    ctx.waitUntil(atualizarTabelaAgendada(env));
  }
} satisfies ExportedHandler<Env>;

async function atualizarTabelaAgendada(env: Env): Promise<void> {
  if (env.ITS_POR_LINHA !== "ligada") return;
  try {
    await env.UPSTREAM_COORDINATOR.getByName("prefeitura/atual").atualizarTabelaRotas();
  } catch (erro) {
    console.warn(JSON.stringify({ evento: "tabela_rotas_falhou", erro: mensagemErro(erro) }));
  }
  // Em `legado` o BRT nao passa pela ITS, e a tabela route_id -> linha do recurso do GTFS-RT
  // so seria aprendida na virada. Uma leitura por hora (~1 MB da ITS e ~16 KB do GTFS-RT) a
  // deixa pronta antes.
  try {
    await env.UPSTREAM_COORDINATOR.getByName("prefeitura/atual").consultarBrtIts(null);
  } catch (erro) {
    console.warn(JSON.stringify({ evento: "brt_rotas_falhou", acao: "cron", erro: mensagemErro(erro) }));
  }
}
