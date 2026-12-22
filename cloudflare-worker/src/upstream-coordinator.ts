import { DurableObject } from "cloudflare:workers";
import { lerTextoLimitado } from "./bounded-body";
import {
  ConsultasFonte,
  SnapshotsFonte,
  type ArmazenamentoSnapshot,
  type ConsultaSnapshot
} from "./fonte-snapshot";
import {
  BaseBrtIts, BaseNova, buscarGtfsRt, CHAVE_MEMORIA_BASE_NOVA, CHAVE_ROTAS_BRT, GTFS_RT_BRT_URL, CHAVE_TABELA_KV,
  type MemoriaBaseNova, type RotasBrt, type TabelaRotas
} from "./base-nova";
import { buscarIts, ColetorIts, urlBrtIts, urlFrotaIts, type UsoIts } from "./its-fonte";
import { TabelaSppo } from "./tabela-rotas";

export type ConsultaUpstream = {
  url: string;
  limiteBytes: number;
  chaveRateLimit: string;
};

export type ResultadoUpstream = {
  status: number;
  corpo: string;
};

const HOSTS_PERMITIDOS = new Set([
  "dados.mobilidade.rio"
]);

export const UPSTREAM_TIMEOUT_MS = 30_000;

const CHAVE_USO_ITS = "its:uso:v1";
const CHAVE_TABELA = "rotas:v1";
const PRAZO_FROTA_ITS_MS = 30_000;
const MAX_TEXTO_FROTA_ITS = 8 * 1024 * 1024;
const PRAZO_BRT_ITS_MS = 30_000;
const MAX_TEXTO_BRT_ITS = 3 * 1024 * 1024;
// O minuto fechado mais recente que ja esta inteiro na ITS.
const RECUO_FROTA_MS = 3 * 60_000;

/** Coordena uma única consulta por chave em uma instância Durable Object nomeada. */
export class UpstreamCoordinator extends DurableObject<Env> {
  private emVoo: Promise<ResultadoUpstream> | null = null;
  private ultimoResultado: ResultadoUpstream | null = null;
  private ultimoResultadoEm = 0;
  private consultas: ConsultasFonte | null = null;
  private coletorIts: ColetorIts | null = null;
  private relogioIts: ReturnType<typeof setTimeout> | undefined;
  private baseNova: BaseNova | null = null;
  private baseBrt: BaseBrtIts | null = null;
  private tabelaSppo: TabelaSppo | null = null;

  // As fontes grandes ficam neste objeto; ver src/fonte-snapshot.ts.
  private get fontes(): ConsultasFonte {
    return this.consultas ??= new ConsultasFonte(new SnapshotsFonte(
      (busca) => this.buscar(busca),
      this.ctx.storage as unknown as ArmazenamentoSnapshot
    ));
  }

  consultarBrt(consulta: ConsultaSnapshot, codigos: string[] | null) {
    return this.fontes.consultarBrt(consulta, codigos);
  }

  // A ITS nao passa por `buscar`: ele reaproveita o resultado por 5 s sem olhar a
  // URL, e cada linha precisa da sua resposta. Ver src/its-fonte.ts.
  private get its(): ColetorIts {
    return this.coletorIts ??= new ColetorIts({
      agora: () => Date.now(),
      buscar: buscarIts,
      agendar: (quando) => this.ctx.storage.setAlarm(quando),
      manterVivo: (ms) => {
        clearTimeout(this.relogioIts);
        this.relogioIts = setTimeout(() => undefined, ms);
      },
      dormir: (ms) => new Promise((seguir) => setTimeout(seguir, ms)),
      prazoDaResposta: (ms) => new Promise((seguir) => setTimeout(seguir, ms)),
      permitido: async () => (await this.env.UPSTREAM_RATE_LIMITER.limit({ key: "its" })).success,
      lerUso: () => this.ctx.storage.get<UsoIts>(CHAVE_USO_ITS),
      gravarUso: (uso) => this.ctx.storage.put(CHAVE_USO_ITS, uso),
      registrar: (evento) => console.log(JSON.stringify(evento))
    });
  }

  private get base(): BaseNova {
    return this.baseNova ??= new BaseNova({
      agora: () => Date.now(),
      buscarGtfsRt,
      esperar: (ms) => new Promise((seguir) => setTimeout(seguir, ms)),
      tabela: () => this.lerTabela(),
      consultarIts: async (codigos) => this.env.ITS_POR_LINHA === "ligada" ? this.its.consultar(codigos) : null,
      priorizar: (pedidas, prioritarias) => this.its.priorizar(pedidas, prioritarias),
      registrar: (evento) => console.log(JSON.stringify(evento)),
      lerMemoria: () => this.ctx.storage.get<MemoriaBaseNova>(CHAVE_MEMORIA_BASE_NOVA),
      gravarMemoria: (memoria) => this.ctx.storage.put(CHAVE_MEMORIA_BASE_NOVA, memoria)
    });
  }

  consultarBaseNova(codigos: string[]) {
    return this.base.consultar(codigos);
  }

  /** Para `/diag/fontes` e o monitor. Le a tabela de memoria ou disco, sem chamar a ITS. */
  async estadoFontes() {
    const tabela = await this.tabela.guardada();
    return {
      gtfsRt: this.base.estado(),
      tabela: tabela ? {
        lidaEm: tabela.lidaEm, rotas: Object.keys(tabela.rotas).length, andando: tabela.andando.length,
        fornecedoresFora: tabela.fornecedoresFora ?? []
      } : null,
      its: this.env.ITS_POR_LINHA === "ligada" ? this.its.estado() : null,
      brt: this.baseBrt?.estado() ?? null
    };
  }

  // No mesmo objeto das linhas, para dividir a fila e o orcamento da ITS (ate 3 chamadas/min).
  async consultarBrtIts(codigos: string[] | null) {
    this.baseBrt ??= new BaseBrtIts({
      agora: () => Date.now(),
      ler: (agora, interpretar) => this.its.chamadaAvulsa(urlBrtIts(agora), PRAZO_BRT_ITS_MS, MAX_TEXTO_BRT_ITS, interpretar),
      esperar: (ms) => new Promise((seguir) => setTimeout(seguir, ms)),
      registrar: (evento) => console.log(JSON.stringify(evento)),
      buscarGtfsRtBrt: (etag) => buscarGtfsRt(etag, GTFS_RT_BRT_URL),
      lerRotas: () => this.ctx.storage.get<RotasBrt>(CHAVE_ROTAS_BRT),
      gravarRotas: async (rotas) => {
        await this.ctx.storage.put(CHAVE_ROTAS_BRT, rotas);
        // No KV porque o disco do objeto nao ajuda quando o proprio objeto esta fora.
        await this.env.CATALOG_STORE.put(CHAVE_ROTAS_BRT, JSON.stringify(rotas));
      }
    });
    await this.its.contarDemandaAvulsa();
    return this.baseBrt.consultar(codigos);
  }

  private get tabela(): TabelaSppo {
    return this.tabelaSppo ??= new TabelaSppo({
      agora: () => Date.now(),
      lerPagina: (comecouEm, cursor, interpretar) => this.its.chamadaAvulsa(
        urlFrotaIts(comecouEm - RECUO_FROTA_MS, cursor), PRAZO_FROTA_ITS_MS, MAX_TEXTO_FROTA_ITS, interpretar),
      lerDisco: () => this.ctx.storage.get<TabelaRotas>(CHAVE_TABELA),
      gravarDisco: (tabela) => this.ctx.storage.put(CHAVE_TABELA, tabela),
      espelhar: (tabela) => this.env.CATALOG_STORE.put(CHAVE_TABELA_KV, JSON.stringify(tabela)),
      segundoPlano: (tarefa) => this.ctx.waitUntil(tarefa),
      registrar: (evento) => console.log(JSON.stringify(evento))
    });
  }

  /** `route_id` -> servico, de memoria ou disco. Ver src/tabela-rotas.ts. */
  lerTabela(): Promise<TabelaRotas | null> {
    return this.tabela.ler();
  }

  /** Roda no cron de hora em hora, para estar pronta quando a troca de fonte precisar. */
  atualizarTabelaRotas(): Promise<TabelaRotas | null> {
    return this.tabela.atualizar();
  }

  // So a coleta da ITS agenda alarme neste objeto.
  async alarm(): Promise<void> {
    await this.its.ciclo();
  }

  async buscar(consulta: ConsultaUpstream): Promise<ResultadoUpstream> {
    if (this.ultimoResultado && Date.now() - this.ultimoResultadoEm < 5_000) {
      return this.ultimoResultado;
    }
    if (this.emVoo) return this.emVoo;
    this.emVoo = this.executar(consulta).then((resultado) => {
      if (resultado.status === 200) {
        this.ultimoResultado = resultado;
        this.ultimoResultadoEm = Date.now();
      }
      return resultado;
    }).finally(() => { this.emVoo = null; });
    return this.emVoo;
  }

  private async executar(consulta: ConsultaUpstream): Promise<ResultadoUpstream> {
    const url = new URL(consulta.url);
    if (url.protocol !== "https:" || !HOSTS_PERMITIDOS.has(url.hostname)) {
      return { status: 400, corpo: "upstream nao permitido" };
    }
    const limite = await this.env.UPSTREAM_RATE_LIMITER.limit({ key: consulta.chaveRateLimit });
    if (!limite.success) return { status: 429, corpo: "limite upstream atingido" };
    try {
      const resposta = await fetch(url, {
        headers: { "User-Agent": "RioBusRJ-Worker/2.0", Accept: "application/json" },
        // "manual", nunca "error": o runtime de Workers rejeita "error" com TypeError
        // antes de sair da borda (derrubou todas as fontes em 21/09/2026). Com
        // "manual" o 3xx volta sem ser seguido e é tratado como falha logo abaixo.
        redirect: "manual",
        signal: AbortSignal.timeout(UPSTREAM_TIMEOUT_MS)
      });
      if (resposta.status >= 300 && resposta.status < 400) {
        await resposta.body?.cancel();
        return { status: 502, corpo: "upstream redirecionou" };
      }
      if (!resposta.ok) return { status: resposta.status, corpo: `upstream HTTP ${resposta.status}` };
      return { status: 200, corpo: await lerTextoLimitado(resposta, consulta.limiteBytes) };
    } catch (erro) {
      // Mensagens de fetch podem incluir a URL completa. So devolvemos categorias
      // controladas para nunca propagar um parametro sensivel a logs ou respostas.
      const corpo = erro instanceof Error && erro.message === "resposta externa excede o limite"
        ? erro.message
        : erro instanceof Error && (erro.name === "TimeoutError" || erro.name === "AbortError")
          ? "timeout do upstream"
          : "falha ao consultar upstream";
      return { status: 502, corpo };
    }
  }
}
