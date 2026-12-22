import { lerTextoLimitado } from "./bounded-body";
import { parseItsPayload, type Veiculo } from "./vehicle-parser";

/**
 * Complemento do GTFS-RT dos onibus pela API ITS, linha a linha, no objeto `prefeitura/atual`.
 *
 * Medido em 04/11/2026, ainda com a `/gps/sppo` no ar: somar a ITS reduziu de 17,6% para
 * 9,1% os onibus com 1 min ou mais sem posicao nova. A busca fica fora da requisicao porque,
 * dentro dela, a ITS gastou de 36 a 83 ms de CPU (teto de 10 ms) e fazia a resposta
 * esperar 6 s quando falhava.
 *
 * A carga e limitada de proposito: a ITS parou de responder a ~300 linhas/min em
 * 04/11, e o objeto so pode rodar enquanto houver demanda, porque cada hora ativa
 * custa 450 GB-s de uma cota de 13 mil por dia.
 */
const ITS_URL = "https://its.mobilidade.rio/v1/geolocalizacao/veiculos";
const PRAZO_ITS_MS = 10_000;
const MAX_TEXTO_ITS = 2 * 1024 * 1024;

// Limite documentado: 5 req/s. A rampa de 04/11 falhou em 74% das linhas acima disso.
const ORCAMENTO_POR_MINUTO = 60;
const INTERVALO_ENTRE_CHAMADAS_MS = 500;
const MAX_SIMULTANEAS = 3;
// 12 linhas custam 48 chamadas por minuto; sobram 12 para o BRT (3), a tabela de rotas e as
// linhas recem-abertas. Com 14 (56 chamadas) o BRT disputava as 4 ultimas.
const LINHAS_POR_MARCA = 12;
const MAX_LINHAS_PEDIDAS = 200;

// Nos segundos 0 a 19 corrente e anterior voltam quase vazios (39 rodadas em 04/11).
const MARCAS = [20, 35, 50];
const DEMANDA_MS = 2 * 60_000;
// Posicao que a ITS parou de trazer sai daqui; a memoria da SPPO cobre o resto.
const VISTO_MS = 2 * 60_000;
const ESPERA_LINHA_NOVA_MS = 1_500;
const FOLGA_DA_MARCA_MS = 2_000;
// Corte do plano depois da virada (era 6 mil com as fontes antigas rodando junto). Os outros
// objetos (DETRO, catalogo) ficam com os 4 mil que sobram do teto de 13 mil por dia.
const TRAVA_GBS = 9_000;
const GB_DO_OBJETO = 0.125;
const USO_MAXIMO_POR_PASSO_MS = 5 * 60_000;
// Sem linha pedida nada segura o objeto: uma consulta avulsa (BRT) custa a propria duracao
// mais os ~10 s que ele leva para hibernar.
const USO_AVULSO_MS = 15_000;
// Um despejo perde no maximo 1 min de contagem. Ate 1.440 gravacoes por dia, de 100 mil.
const PERSISTIR_USO_MS = 60_000;

const FALHAS_SEGUIDAS = 3;
const JANELA_FALHAS = 10;
// Em 04/11 a ITS levou ~4 min para voltar; insistir a cada minuto so atrapalharia.
const PARADAS_MS = [60_000, 120_000, 240_000, 480_000, 600_000];
const MAX_RETRY_AFTER_MS = 30 * 60_000;

export class ErroIts extends Error {
  constructor(readonly status: number, readonly retryAfterMs: number | null = null) {
    super(`ITS HTTP ${status}`);
  }
}

/** Corpo que nao e JSON ou nao tem o formato esperado. */
class ErroFormatoIts extends Error {}

/** Categoria fixa para log e contagem: nunca a mensagem, que pode trazer a URL. */
export function motivoFalhaIts(erro: unknown): string {
  if (erro instanceof ErroIts) return `http_${erro.status}`;
  if (erro instanceof ErroFormatoIts || erro instanceof SyntaxError) return "json_invalido";
  if (erro instanceof Error) {
    if (erro.name === "TimeoutError" || erro.name === "AbortError") return "timeout";
    if (erro.message === "resposta externa excede o limite") return "tamanho";
  }
  return "rede";
}

export type UsoIts = { dia: number; ms: number };

export type DependenciasIts = {
  agora(): number;
  buscar(url: string, prazoMs?: number, limiteBytes?: number): Promise<string>;
  agendar(quando: number): Promise<void>;
  /** Segura o objeto na memoria ate a proxima marca: dormindo, ele perde as posicoes. */
  manterVivo(ms: number): void;
  dormir(ms: number): Promise<void>;
  /** Quanto a resposta espera por uma linha nova. */
  prazoDaResposta(ms: number): Promise<void>;
  /** Segunda barreira de carga, fora da conta do objeto. */
  permitido(): Promise<boolean>;
  lerUso(): Promise<UsoIts | undefined>;
  gravarUso(uso: UsoIts): Promise<void>;
  registrar(evento: Record<string, unknown>): void;
};

export function urlIts(linha: string, minutoMs: number): string {
  const minuto = new Date(Math.floor(minutoMs / 60_000) * 60_000).toISOString().replace(".000Z", "Z");
  const parametros = new URLSearchParams({ minuto_utc: minuto, modo: "onibus", servico: linha, limit: "5000" });
  return `${ITS_URL}?${parametros}`;
}

/** Frota inteira de um minuto, pagina a pagina. Sem `servico`, nao ha filtro no servidor. */
export function urlFrotaIts(minutoMs: number, cursor: string | null): string {
  const minuto = new Date(Math.floor(minutoMs / 60_000) * 60_000).toISOString().replace(".000Z", "Z");
  const parametros = new URLSearchParams({ minuto_utc: minuto, modo: "onibus", limit: "5000" });
  if (cursor) parametros.set("cursor", cursor);
  return `${ITS_URL}?${parametros}`;
}

/**
 * BRT inteiro, 1 chamada, sempre do minuto corrente. Em 12/11/2026, no segundo 15, ele ja trazia
 * os 863 carros com GPS mediano de 24 s, contra 38 s no anterior; recuar antes do segundo 20 fazia
 * uma leitura em cada duas sair ~1 min mais velha. O que o minuto ainda nao trouxe vem da foto
 * anterior (`BaseBrtIts`).
 */
export function urlBrtIts(agora: number): string {
  const minuto = new Date(Math.floor(agora / 60_000) * 60_000).toISOString().replace(".000Z", "Z");
  return `${ITS_URL}?${new URLSearchParams({ minuto_utc: minuto, modo: "brt", limit: "5000" })}`;
}

export function proximaMarca(agora: number): number {
  const minuto = Math.floor(agora / 60_000) * 60_000;
  for (const marca of MARCAS) {
    if (minuto + marca * 1_000 > agora) return minuto + marca * 1_000;
  }
  return minuto + 60_000 + MARCAS[0] * 1_000;
}

function marcaDe(agora: number): number | null {
  const segundo = new Date(agora).getUTCSeconds();
  return [...MARCAS].reverse().find((marca) => segundo >= marca) ?? null;
}

/** Posicao mais nova de cada onibus; no empate, fica a que ja estava na resposta. */
export function juntarIts(veiculos: Veiculo[], its: Veiculo[]): { veiculos: Veiculo[]; maisNovos: number; novos: number } {
  const porPrefixo = new Map(veiculos.map((veiculo) => [veiculo.prefixo, veiculo]));
  let maisNovos = 0;
  let novos = 0;
  for (const veiculo of its) {
    const atual = porPrefixo.get(veiculo.prefixo);
    if (!atual) novos++;
    else if (veiculo.timestampMs > atual.timestampMs) maisNovos++;
    else continue;
    porPrefixo.set(veiculo.prefixo, veiculo);
  }
  return { veiculos: [...porPrefixo.values()], maisNovos, novos };
}

type Entrada = "normal" | "teste";

/** Para a ITS depois de falhas e, na volta, testa com uma chamada so. */
class ParadaIts {
  private seguidas = 0;
  private ultimas: boolean[] = [];
  private nivel = 0;
  private paradaAte = 0;
  private testando = false;

  constructor(private readonly aoParar: (ms: number) => void) {}

  get parada(): boolean {
    return this.paradaAte > 0;
  }

  /** Com a ITS parada so entra o teste, um por vez; `null` quando a chamada nao pode sair. */
  pode(agora: number): Entrada | null {
    if (this.paradaAte === 0) return "normal";
    if (agora < this.paradaAte || this.testando) return null;
    this.testando = true;
    return "teste";
  }

  /** Para quem esperou na fila: a ITS pode ter parado nesse meio tempo. O teste sai mesmo assim. */
  segue(entrada: Entrada): boolean {
    return entrada === "teste" || this.paradaAte === 0;
  }

  /** A chamada reservada nao chegou a sair. */
  liberar(entrada: Entrada): void {
    if (entrada === "teste") this.testando = false;
  }

  private sucesso(): void {
    this.seguidas = 0;
    this.ultimas = [];
    this.nivel = 0;
    this.paradaAte = 0;
    this.testando = false;
  }

  falha(agora: number, erro: unknown, entrada: Entrada): void {
    const retryAfter = erro instanceof ErroIts ? erro.retryAfterMs : null;
    const limite = erro instanceof ErroIts && erro.status === 429;
    if (entrada === "teste") {
      this.testando = false;
      this.parar(agora, retryAfter);
      return;
    }
    if (this.paradaAte > 0) return;
    this.seguidas++;
    this.ultimas = [...this.ultimas, false].slice(-JANELA_FALHAS);
    const metade = this.ultimas.length === JANELA_FALHAS && this.ultimas.filter((ok) => !ok).length >= JANELA_FALHAS / 2;
    if (limite || this.seguidas >= FALHAS_SEGUIDAS || metade) this.parar(agora, retryAfter);
  }

  acerto(entrada: Entrada): void {
    if (entrada === "teste") {
      this.sucesso();
      return;
    }
    this.seguidas = 0;
    this.ultimas = [...this.ultimas, true].slice(-JANELA_FALHAS);
  }

  private parar(agora: number, retryAfter: number | null): void {
    const espera = Math.max(PARADAS_MS[Math.min(this.nivel, PARADAS_MS.length - 1)], retryAfter ?? 0);
    this.nivel++;
    this.paradaAte = agora + espera;
    this.seguidas = 0;
    this.ultimas = [];
    this.aoParar(espera);
  }
}

type EstadoLinha = {
  pedidaEm: number;
  tentadaEm: number;
  lidaEm: number;
  voando: Promise<unknown> | null;
  /** So a ITS mostra esta linha: entra antes das outras no rodizio. */
  prioritaria: boolean;
  /** Fornecedores que faltaram na ultima leitura; vazio e coleta completa. */
  fornecedoresFora: string[];
  onibus: Map<string, { veiculo: Veiculo; vistoEm: number }>;
};

/** Le a ITS so para as linhas pedidas, sem a resposta esperar por ela. */
export class ColetorIts {
  private readonly linhas = new Map<string, EstadoLinha>();
  private readonly parada: ParadaIts;
  private alarmeAtivo = false;
  private emCiclo = false;
  private minutoOrcamento = 0;
  private chamadasNoMinuto = 0;
  private ativas = 0;
  private readonly fila: Array<() => void> = [];
  private readonly filaAvulsa: Array<() => void> = [];
  private proximaSaida = 0;
  private uso: UsoIts = { dia: 0, ms: 0 };
  private usoLido: Promise<void> | null = null;
  private usoEm = 0;
  private usoGravadoEm = 0;
  private travaAvisadaNoDia = 0;
  private contagem = contagemVazia(0);

  constructor(private readonly deps: DependenciasIts) {
    this.parada = new ParadaIts((ms) => this.deps.registrar({ evento: "its_parada", esperaMs: ms }));
    // Cada um destes com demanda ativa e uma releitura de todas as linhas.
    this.deps.registrar({ evento: "its_objeto_iniciado" });
  }

  /** Nunca espera mais que `ESPERA_LINHA_NOVA_MS`, e so por linha nunca lida. */
  async consultar(codigos: string[]): Promise<Veiculo[]> {
    const agora = this.deps.agora();
    this.virarMinuto(agora);
    await this.contarUso(agora);
    const pedidas = [...new Set(codigos.map((codigo) => codigo.trim().toUpperCase()).filter(Boolean))];
    for (const linha of pedidas) {
      const estado = this.linhas.get(linha);
      if (estado) estado.pedidaEm = agora;
      else if (this.linhas.size < MAX_LINHAS_PEDIDAS) this.linhas.set(linha, { pedidaEm: agora, tentadaEm: 0, lidaEm: 0, voando: null, prioritaria: false, fornecedoresFora: [], onibus: new Map() });
    }
    if (!this.travado(agora)) {
      const novas = pedidas.flatMap((linha) => {
        const estado = this.linhas.get(linha);
        return estado && estado.tentadaEm === 0 ? [this.lerLinhaNova(linha, estado, agora)] : [];
      });
      this.agendarProxima();
      if (novas.length > 0) await Promise.race([Promise.all(novas), this.deps.prazoDaResposta(ESPERA_LINHA_NOVA_MS)]);
    }
    return this.veiculosDe(pedidas);
  }

  /** Para `/diag/fontes`: so contagens, nunca linha ou onibus. */
  estado() {
    const parciais = [...this.linhas.values()].filter((linha) => linha.fornecedoresFora.length > 0);
    return {
      parada: this.parada.parada, linhas: this.linhas.size, gbsHoje: Math.round(this.gbs()), chamadasNoMinuto: this.chamadasNoMinuto,
      motivosFalha: { ...this.contagem.motivos },
      linhasParciais: parciais.length,
      fornecedoresFora: [...new Set(parciais.flatMap((linha) => linha.fornecedoresFora))].sort()
    };
  }

  /** Consulta que usa o objeto sem pedir linha (BRT): tambem gasta da cota diaria. */
  async contarDemandaAvulsa(): Promise<void> {
    const agora = this.deps.agora();
    this.virarMinuto(agora);
    await this.contarUso(agora);
  }

  /**
   * Entre as `pedidas`, quais entram antes das outras no rodizio. So mexe nas pedidas: a
   * consulta de um usuario nao tira a vez da linha de outro. A marca some com a linha,
   * depois de `DEMANDA_MS` sem ninguem pedir.
   */
  priorizar(pedidas: string[], prioritarias: string[]): void {
    const naFrente = new Set(prioritarias);
    for (const linha of pedidas) {
      const estado = this.linhas.get(linha);
      if (estado) estado.prioritaria = naFrente.has(linha);
    }
  }

  /**
   * Chamada fora do rodizio (tabela de rotas, BRT), com o mesmo orcamento e parada das
   * linhas, mas na frente delas na fila. `interpretar` devolve `null` para formato
   * desconhecido, que conta como falha. `null` quando nao pode sair ou falha.
   */
  chamadaAvulsa(url: string, prazoMs: number, limiteBytes: number): Promise<string | null>;
  chamadaAvulsa<T>(url: string, prazoMs: number, limiteBytes: number, interpretar: (corpo: string) => T | null): Promise<T | null>;
  chamadaAvulsa(url: string, prazoMs: number, limiteBytes: number, interpretar: (corpo: string) => unknown = (corpo) => corpo): Promise<unknown> {
    this.virarMinuto(this.deps.agora());
    return this.chamar(url, { avulsa: true, prazoMs, limiteBytes, interpretar });
  }

  /** Roda no alarme. Sem demanda, nao agenda o proximo e o objeto pode dormir. */
  async ciclo(): Promise<void> {
    this.alarmeAtivo = false;
    this.emCiclo = true;
    try {
      const agora = this.deps.agora();
      this.virarMinuto(agora);
      await this.contarUso(agora);
      for (const [linha, estado] of this.linhas) {
        if (agora - estado.pedidaEm > DEMANDA_MS) this.linhas.delete(linha);
      }
      if (this.linhas.size === 0 || this.travado(agora)) return;
      const marca = marcaDe(agora);
      if (marca != null) await this.colher(marca, agora);
    } catch (erro) {
      this.deps.registrar({ evento: "its_ciclo_falhou", erro: erro instanceof Error ? erro.message.slice(0, 120) : "erro" });
    } finally {
      this.emCiclo = false;
      this.agendarProxima();
    }
  }

  private async colher(marca: number, agora: number): Promise<void> {
    const ordem = [...this.linhas.entries()].sort((a, b) =>
      Number(b[1].prioritaria) - Number(a[1].prioritaria) || a[1].lidaEm - b[1].lidaEm);
    const escolhidas = ordem.slice(0, LINHAS_POR_MARCA);
    this.contagem.foraDoOrcamento = Math.max(this.contagem.foraDoOrcamento, ordem.length - escolhidas.length);
    this.contagem.pedidas = Math.max(this.contagem.pedidas, ordem.length);
    const minutos = marca === MARCAS[0] ? [agora - 60_000, agora] : [agora];
    await Promise.all(escolhidas.flatMap(([linha, estado]) =>
      minutos.map((minuto) => this.lerMinuto(linha, estado, minuto))));
  }

  private lerLinhaNova(linha: string, estado: EstadoLinha, agora: number): Promise<unknown> {
    estado.tentadaEm = agora;
    // O minuto anterior so enche a partir do segundo 20; antes disso, o de 2 min atras.
    const recuoMs = new Date(agora).getUTCSeconds() >= MARCAS[0] ? 60_000 : 120_000;
    estado.voando = this.lerMinuto(linha, estado, agora - recuoMs).finally(() => { estado.voando = null; });
    return estado.voando;
  }

  private async lerMinuto(linha: string, estado: EstadoLinha, minuto: number): Promise<void> {
    const leitura = await this.chamar(urlIts(linha, minuto), {
      interpretar: (corpo) => parseItsPayload([corpo], [linha], this.deps.agora()),
      aoSair: () => { this.contagem.linhasLidas.add(linha); }
    });
    if (!leitura) return;
    const agora = this.deps.agora();
    estado.lidaEm = agora;
    // Leitura parcial tambem vale: quem faltou segue com a posicao anterior ate `VISTO_MS`.
    estado.fornecedoresFora = leitura.fornecedoresFora;
    if (leitura.fornecedoresFora.length > 0) this.contagem.parciais++;
    for (const fornecedor of leitura.fornecedoresFora) somarUm(this.contagem.fornecedoresFora, fornecedor);
    for (const veiculo of leitura.veiculos) {
      const atual = estado.onibus.get(veiculo.prefixo)?.veiculo;
      estado.onibus.set(veiculo.prefixo, { veiculo: atual && atual.timestampMs > veiculo.timestampMs ? atual : veiculo, vistoEm: agora });
    }
  }

  /** Toda chamada a ITS passa por aqui: parada, orcamento, fila e contagem. */
  private async chamar<T>(url: string, opcoes: {
    interpretar: (corpo: string) => T | null;
    avulsa?: boolean;
    prazoMs?: number;
    limiteBytes?: number;
    aoSair?: () => void;
  }): Promise<T | null> {
    const entrada = this.parada.pode(this.deps.agora());
    if (!entrada) return null;
    const minuto = this.reservarOrcamento();
    if (minuto == null) {
      this.parada.liberar(entrada);
      this.contagem.semOrcamento++;
      return null;
    }
    await this.entrarNaFila(opcoes.avulsa === true || entrada === "teste");
    try {
      // Conferido antes e depois do intervalo: com a ITS parada a fila esvazia na hora, sem
      // gastar os 500 ms de cada chamada que nao vai sair.
      if (this.parada.segue(entrada)) await this.esperarSaida();
      if (!this.parada.segue(entrada)) {
        this.devolverOrcamento(minuto);
        this.contagem.canceladas++;
        return null;
      }
      if (!await this.deps.permitido()) {
        this.parada.liberar(entrada);
        this.contagem.semOrcamento++;
        return null;
      }
      this.contagem.chamadas++;
      opcoes.aoSair?.();
      const resultado = opcoes.interpretar(await this.deps.buscar(url, opcoes.prazoMs, opcoes.limiteBytes));
      if (resultado == null) throw new ErroFormatoIts("formato desconhecido");
      this.parada.acerto(entrada);
      return resultado;
    } catch (erro) {
      this.contagem.falhas++;
      somarUm(this.contagem.motivos, motivoFalhaIts(erro));
      this.parada.falha(this.deps.agora(), erro, entrada);
      return null;
    } finally {
      this.sairDaFila();
    }
  }

  /** Devolve o minuto em que reservou, ou `null` sem orcamento. */
  private reservarOrcamento(): number | null {
    const minuto = Math.floor(this.deps.agora() / 60_000);
    if (minuto !== this.minutoOrcamento) {
      this.minutoOrcamento = minuto;
      this.chamadasNoMinuto = 0;
    }
    if (this.chamadasNoMinuto >= ORCAMENTO_POR_MINUTO) return null;
    this.chamadasNoMinuto++;
    return minuto;
  }

  private devolverOrcamento(minuto: number): void {
    if (minuto === this.minutoOrcamento) this.chamadasNoMinuto--;
  }

  private async entrarNaFila(prioridade: boolean): Promise<void> {
    if (this.ativas >= MAX_SIMULTANEAS) await new Promise<void>((seguir) => (prioridade ? this.filaAvulsa : this.fila).push(seguir));
    else this.ativas++;
  }

  private async esperarSaida(): Promise<void> {
    const agora = this.deps.agora();
    const saida = Math.max(agora, this.proximaSaida);
    this.proximaSaida = saida + INTERVALO_ENTRE_CHAMADAS_MS;
    if (saida > agora) await this.deps.dormir(saida - agora);
  }

  /** A vaga passa direto para quem espera, sem abrir brecha acima do limite. */
  private sairDaFila(): void {
    const proximo = this.filaAvulsa.shift() ?? this.fila.shift();
    if (proximo) proximo();
    else this.ativas--;
  }

  private veiculosDe(pedidas: string[]): Veiculo[] {
    const agora = this.deps.agora();
    return pedidas.flatMap((linha) => {
      const estado = this.linhas.get(linha);
      if (!estado) return [];
      const veiculos: Veiculo[] = [];
      for (const [prefixo, { veiculo, vistoEm }] of estado.onibus) {
        if (agora - vistoEm > VISTO_MS) estado.onibus.delete(prefixo);
        else veiculos.push(veiculo);
      }
      return veiculos;
    });
  }

  private agendarProxima(): void {
    if (this.alarmeAtivo || this.emCiclo || this.linhas.size === 0 || this.travado(this.deps.agora())) return;
    this.alarmeAtivo = true;
    const marca = proximaMarca(this.deps.agora());
    this.deps.manterVivo(marca - this.deps.agora() + FOLGA_DA_MARCA_MS);
    this.deps.agendar(marca).catch(() => { this.alarmeAtivo = false; });
  }

  /** Conta como cobrado todo o tempo com demanda, o pior caso da documentacao. */
  private async contarUso(agora: number): Promise<void> {
    // Uma leitura so, e todos esperam por ela: BRT e linhas chegam juntos no objeto frio, e
    // quem passasse na frente gravaria zero por cima do uso do dia.
    await (this.usoLido ??= this.deps.lerUso().catch(() => undefined).then((uso) => { this.uso = uso ?? this.uso; }));
    const dia = Math.floor(agora / 86_400_000);
    if (dia !== this.uso.dia) this.uso = { dia, ms: 0 };
    if (this.usoEm > 0) {
      this.uso.ms += Math.min(Math.max(0, agora - this.usoEm), this.linhas.size > 0 ? USO_MAXIMO_POR_PASSO_MS : USO_AVULSO_MS);
    }
    this.usoEm = Math.max(agora, this.usoEm);
    if (agora - this.usoGravadoEm >= PERSISTIR_USO_MS) {
      this.usoGravadoEm = agora;
      await this.deps.gravarUso({ ...this.uso }).catch(() => undefined);
    }
  }

  private gbs(): number {
    return (this.uso.ms / 1_000) * GB_DO_OBJETO;
  }

  private travado(agora: number): boolean {
    const dia = Math.floor(agora / 86_400_000);
    if (dia !== this.uso.dia || this.gbs() < TRAVA_GBS) return false;
    if (this.travaAvisadaNoDia !== dia) {
      this.travaAvisadaNoDia = dia;
      this.deps.registrar({ evento: "its_trava", gbs: Math.round(this.gbs()) });
    }
    return true;
  }

  /**
   * Um relatorio por minuto com atividade. Pela virada do minuto, e nao por uma marca do
   * alarme, para o BRT sozinho (sem linha, sem alarme) tambem aparecer.
   */
  private virarMinuto(agora: number): void {
    const minuto = Math.floor(agora / 60_000);
    if (minuto === this.contagem.minuto) return;
    this.relatar();
    this.contagem = contagemVazia(minuto);
  }

  /** So contagens: nunca linha, onibus ou posicao. */
  private relatar(): void {
    const { pedidas, foraDoOrcamento, chamadas, falhas, semOrcamento, canceladas, linhasLidas, motivos, parciais, fornecedoresFora } = this.contagem;
    if (chamadas === 0 && pedidas === 0) return;
    this.deps.registrar({
      evento: "its_demanda", linhasPedidas: pedidas, linhasComIts: linhasLidas.size, linhasForaOrcamento: foraDoOrcamento,
      chamadas, falhas, motivos, semOrcamento, canceladas, parciais, fornecedoresFora, parada: this.parada.parada, gbs: Math.round(this.gbs())
    });
  }
}

function contagemVazia(minuto: number) {
  return {
    minuto, pedidas: 0, foraDoOrcamento: 0, chamadas: 0, falhas: 0, semOrcamento: 0, canceladas: 0, parciais: 0,
    linhasLidas: new Set<string>(), motivos: {} as Record<string, number>, fornecedoresFora: {} as Record<string, number>
  };
}

function somarUm(contagens: Record<string, number>, chave: string): void {
  contagens[chave] = (contagens[chave] ?? 0) + 1;
}

/** A busca real, com os limites que a ITS exige. */
export async function buscarIts(url: string, prazoMs = PRAZO_ITS_MS, limiteBytes = MAX_TEXTO_ITS): Promise<string> {
  const resposta = await fetch(url, {
    headers: { "User-Agent": "RioBusRJ-Worker/2.0", Accept: "application/json" },
    redirect: "manual",
    signal: AbortSignal.timeout(prazoMs)
  });
  if (!resposta.ok) {
    await resposta.body?.cancel();
    const segundos = Number(resposta.headers.get("Retry-After"));
    throw new ErroIts(resposta.status, Number.isFinite(segundos) && segundos > 0 ? Math.min(segundos * 1_000, MAX_RETRY_AFTER_MS) : null);
  }
  return lerTextoLimitado(resposta, limiteBytes);
}
