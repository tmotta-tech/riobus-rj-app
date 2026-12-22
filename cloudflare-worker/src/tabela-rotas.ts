import { acumularTabela, MontadorTabela, tabelaMudou, type TabelaRotas } from "./base-nova";
import { fornecedoresForaIts } from "./vehicle-parser";

/** Uma leitura que falhou ou veio parcial volta a ser tentada depois disto, se houver demanda. */
export const REPETIR_TABELA_MS = 5 * 60_000;
/** Fornecedor fora por horas: o prazo dobra a cada leitura parcial, ate este teto. */
const REPETIR_PARCIAL_MAXIMO_MS = 60 * 60_000;
/** O cron roda de hora em hora; passado isso, ele falhou ou o objeto reiniciou. */
const TABELA_VENCIDA_MS = 70 * 60_000;
const MAX_PAGINAS_FROTA = 8;

export type PaginaFrota = { proximo: string | null; fornecedoresFora: string[] };

export type DependenciasTabela = {
  agora(): number;
  /** `comecouEm` e o mesmo em todas as paginas. `null` quando a chamada nao pode sair, falhou ou `interpretar` recusou o corpo. */
  lerPagina(comecouEm: number, cursor: string | null, interpretar: (corpo: string) => PaginaFrota | null): Promise<PaginaFrota | null>;
  lerDisco(): Promise<TabelaRotas | undefined>;
  gravarDisco(tabela: TabelaRotas): Promise<void>;
  /** Copia fora do objeto, para quando o proprio objeto estiver fora do ar. */
  espelhar(tabela: TabelaRotas): Promise<void>;
  segundoPlano(tarefa: Promise<unknown>): void;
  registrar(evento: Record<string, unknown>): void;
};

/** `route_id` -> servico dos onibus, lida da frota da ITS e acumulada por 7 dias. */
export class TabelaSppo {
  private tabela: TabelaRotas | null = null;
  private disco: Promise<void> | null = null;
  private emVoo: Promise<TabelaRotas | null> | null = null;
  private tentadaEm = -Infinity;
  private falhou = false;
  private parciaisSeguidas = 0;
  private espelhoPendente = false;

  constructor(private readonly deps: DependenciasTabela) {}

  /** De memoria ou disco, sem esperar a ITS. Vencida ou incompleta, rele em segundo plano. */
  async ler(): Promise<TabelaRotas | null> {
    await this.carregar();
    if (this.precisaRepetir()) this.deps.segundoPlano(this.atualizar().catch(() => null));
    return this.tabela;
  }

  /** Para o diagnostico: nunca chama a ITS. */
  async guardada(): Promise<TabelaRotas | null> {
    await this.carregar();
    return this.tabela;
  }

  atualizar(): Promise<TabelaRotas | null> {
    return this.emVoo ??= this.lerDaIts().finally(() => { this.emVoo = null; });
  }

  private carregar(): Promise<void> {
    return this.disco ??= this.deps.lerDisco()
      .then((guardada) => { this.tabela ??= guardada ?? null; })
      // Disco fora por um instante nao pode valer pela vida inteira do objeto.
      .catch(() => { this.disco = null; });
  }

  private precisaRepetir(): boolean {
    const agora = this.deps.agora();
    const vencida = !this.tabela || agora - this.tabela.lidaEm > TABELA_VENCIDA_MS;
    if (!vencida && !this.falhou && this.parciaisSeguidas === 0) return false;
    const espera = this.falhou || this.parciaisSeguidas === 0
      ? REPETIR_TABELA_MS
      : Math.min(REPETIR_TABELA_MS * 2 ** (this.parciaisSeguidas - 1), REPETIR_PARCIAL_MAXIMO_MS);
    return agora - this.tentadaEm >= espera;
  }

  private async lerDaIts(): Promise<TabelaRotas | null> {
    this.tentadaEm = this.deps.agora();
    await this.carregar();
    const montador = new MontadorTabela();
    const fora = new Set<string>();
    let cursor: string | null = null;
    let paginas = 0;
    let inteira = false;
    while (paginas < MAX_PAGINAS_FROTA) {
      const pagina: PaginaFrota | null = await this.deps.lerPagina(this.tentadaEm, cursor, (corpo) => {
        const dados = JSON.parse(corpo) as { next_cursor?: string | null };
        return montador.somar(dados) ? { proximo: dados.next_cursor ?? null, fornecedoresFora: fornecedoresForaIts(dados) } : null;
      });
      if (!pagina) break;
      paginas++;
      for (const fornecedor of pagina.fornecedoresFora) fora.add(fornecedor);
      cursor = pagina.proximo;
      if (!cursor) { inteira = true; break; }
    }
    const agora = this.deps.agora();
    const anterior = this.tabela;
    const lida = montador.concluir(agora);
    const rotasLidas = Object.keys(lida.rotas).length;
    this.falhou = !inteira || rotasLidas === 0;
    this.parciaisSeguidas = fora.size > 0 ? this.parciaisSeguidas + 1 : this.falhou ? this.parciaisSeguidas : 0;
    if (this.falhou || fora.size > 0) {
      this.deps.registrar({ evento: "tabela_rotas_parcial", paginas, inteira, rotasLidas, fornecedoresFora: [...fora].sort() });
    }
    if (rotasLidas === 0) return anterior;
    const nova = acumularTabela(anterior, {
      ...lida,
      fornecedoresFora: [...fora].sort(),
      // Faltou pagina: os mapeamentos lidos valem, mas quem anda e a hora seguem os da ultima inteira.
      ...(inteira ? {} : { lidaEm: anterior?.lidaEm ?? 0, andando: anterior?.andando ?? lida.andando })
    }, agora);
    this.tabela = nova;
    if (tabelaMudou(anterior, nova)) this.espelhoPendente = true;
    // O disco vai sempre, para `lidaEm` e `vistas` sobreviverem ao reinicio; o KV, so com mudanca.
    await this.gravar("disco", () => this.deps.gravarDisco(nova));
    if (this.espelhoPendente && await this.gravar("kv", () => this.deps.espelhar(nova))) this.espelhoPendente = false;
    return nova;
  }

  private async gravar(onde: string, tarefa: () => Promise<void>): Promise<boolean> {
    try {
      await tarefa();
      return true;
    } catch (erro) {
      this.deps.registrar({ evento: "tabela_rotas_falhou", acao: `gravar ${onde}`, erro: erro instanceof Error ? erro.message.slice(0, 120) : "erro" });
      return false;
    }
  }
}
