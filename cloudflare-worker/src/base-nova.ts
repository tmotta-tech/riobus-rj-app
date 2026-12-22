import { decodificarGtfsRt, type PosicaoGtfsRt } from "./gtfs-rt";
import { juntarIts } from "./its-fonte";
import { combinarMemoriaSppo, MEMORIA_SPPO_MS, type VeiculoLembrado } from "./sppo-memoria";
import {
  coordenadaValida,
  deduplicarBrtPorPrefixo,
  LIMIAR_ATRASO_SPPO_MS,
  MAX_IDADE_GPS_BRT_MS,
  parseBrtIts,
  type LeituraIts,
  MAX_IDADE_GPS_SPPO_ATRASADO_MS,
  rumoBrt,
  type ResultadoFonte,
  type Veiculo
} from "./vehicle-parser";

/**
 * Base dos onibus desde que a Prefeitura desligou a `/gps/sppo` (11/2026): GTFS-RT
 * com a ITS por linha por cima. O GTFS-RT nao traz o numero da linha, so `route_id`, e
 * a traducao vem de `TabelaRotas`.
 */
export const TTL_GTFS_RT_MS = 30_000;
/** A origem grava um arquivo novo a cada ~30 s; 1 s de folga para ele estar publicado. */
export const CICLO_GTFS_RT_MS = 31_000;
/** Entre duas tentativas na mesma fonte, com ou sem sucesso: 1 pedido por consulta seria martelar. */
export const RECUO_MINIMO_MS = 5_000;
/** Depois disso, a base conta como fora do ar: uma foto velha nao finge frota viva. */
export const ULTIMO_SUCESSO_GTFS_RT_MS = 10 * 60_000;
/** O 304 nao prova que a frota anda: arquivo parado na origem tambem responde 304. */
export const FROTA_DEFASADA_MS = 5 * 60_000;
const ESPERA_GTFS_RT_MS = 1_500;
/** Sem foto nenhuma. Depois disso a resposta sai com o que a ITS trouxe e a busca continua. */
const ESPERA_GTFS_RT_FRIO_MS = 5_000;
const FUTURO_TOLERAVEL_MS = 2 * 60_000;
const LINHA_DA_ITS_MS = 10 * 60_000;
const MAX_ROTAS = 4_000;
const MAX_ROTAS_NO_DIAG = 20;

export const CHAVE_TABELA_KV = "base-nova:rotas:v1";

/** Uma rota some da tabela so depois de 7 dias sem ser vista na ITS. */
export const ROTA_VALE_MS = 7 * 24 * 60 * 60_000;

/**
 * `route_id` -> servico, lida da ITS, com quem tem onibus andando. `rotas` acumula 7 dias de
 * leituras; `andando` e so da ultima. Os campos opcionais faltam nas tabelas gravadas antes.
 */
export type TabelaRotas = {
  rotas: Record<string, string>;
  andando: string[];
  /** Ultima leitura que chegou a ultima pagina; 0 se nenhuma chegou. */
  lidaEm: number;
  /** Quando cada `route_id` foi visto por ultimo. Sem registro, vale `lidaEm`. */
  vistas?: Record<string, number>;
  /** Fornecedores que faltaram na ultima leitura: os mapeamentos deles sao os anteriores. */
  fornecedoresFora?: string[];
};

// Mesma regra de `servicosSppo`: rotulos como GARAGEM, TREINO e "2305 - A" nao sao linha.
const CODIGO_SERVICO = /^(?=.*\d)[A-Z0-9._/-]{1,24}$/;
const ROUTE_ID = /^[A-Za-z0-9_-]{1,32}$/;

/** Junta as paginas da frota da ITS uma a uma, sem guardar os 11 MB na memoria. */
export class MontadorTabela {
  private readonly rotas = new Map<string, string>();
  private readonly andando = new Set<string>();

  /** `false` se a pagina nao tem o formato esperado. */
  somar(pagina: unknown): boolean {
    const dados = (pagina as { data?: unknown } | null)?.data;
    if (!Array.isArray(dados)) return false;
    for (const item of dados as Array<Record<string, unknown>>) {
      const servico = String(item?.servico ?? "").trim().toUpperCase();
      const rota = String(item?.route_id ?? "").trim();
      if (!CODIGO_SERVICO.test(servico) || !ROUTE_ID.test(rota)) continue;
      if (this.rotas.size < MAX_ROTAS || this.rotas.has(rota)) this.rotas.set(rota, servico);
      if (Number(item.velocidade) > 3) this.andando.add(servico);
    }
    return true;
  }

  concluir(lidaEm: number): TabelaRotas {
    return { rotas: Object.fromEntries(this.rotas), andando: [...this.andando].sort(), lidaEm };
  }
}

/**
 * Soma a leitura nova aos mapeamentos anteriores. Um fornecedor fora do ar (ou uma linha que
 * so roda de manha) tirava da tabela as rotas dele, e os onibus do GTFS-RT sumiam ate a hora
 * seguinte. So o mapeamento dura: a posicao dos onibus nunca sai daqui.
 */
export function acumularTabela(anterior: TabelaRotas | null | undefined, nova: TabelaRotas, agora: number): TabelaRotas {
  const vistas = new Map<string, number>();
  const rotas = new Map<string, string>();
  for (const [rota, servico] of Object.entries(nova.rotas)) {
    rotas.set(rota, servico);
    vistas.set(rota, agora);
  }
  const antigas = Object.entries(anterior?.rotas ?? {})
    .map(([rota, servico]) => ({ rota, servico, vistaEm: anterior?.vistas?.[rota] ?? anterior?.lidaEm ?? 0 }))
    .filter(({ rota, vistaEm }) => !rotas.has(rota) && agora - vistaEm <= ROTA_VALE_MS)
    .sort((a, b) => b.vistaEm - a.vistaEm);
  for (const { rota, servico, vistaEm } of antigas) {
    if (rotas.size >= MAX_ROTAS) break;
    rotas.set(rota, servico);
    vistas.set(rota, vistaEm);
  }
  return { ...nova, rotas: Object.fromEntries(rotas), vistas: Object.fromEntries(vistas) };
}

/** Mudou o que importa? O horario da leitura sozinho nao justifica gravar. */
export function tabelaMudou(anterior: TabelaRotas | null | undefined, nova: TabelaRotas): boolean {
  if (!anterior) return true;
  const chaves = Object.keys(nova.rotas);
  return chaves.length !== Object.keys(anterior.rotas).length ||
    chaves.some((rota) => anterior.rotas[rota] !== nova.rotas[rota]) ||
    nova.andando.join() !== anterior.andando.join();
}

export type RespostaGtfsRt =
  | { status: 304; modificadoEm?: number | null }
  | { status: 200; bytes: Uint8Array; etag: string | null; modificadoEm?: number | null };

export type DependenciasBase = {
  agora(): number;
  /** Lanca erro em falha de rede ou HTTP. */
  buscarGtfsRt(etag: string | null): Promise<RespostaGtfsRt>;
  esperar(ms: number): Promise<void>;
  tabela(): Promise<TabelaRotas | null>;
  /** `null` com a ITS desligada ou fora do ar: a base segue sozinha. */
  consultarIts(codigos: string[]): Promise<Veiculo[] | null>;
  /** Entre as `pedidas`, as que so a ITS pode mostrar entram antes no rodizio. */
  priorizar(pedidas: string[], prioritarias: string[]): void;
  registrar(evento: Record<string, unknown>): void;
  /** Memoria gravada no objeto, para sobreviver a deploy e a despejo. Sem isso, so em RAM. */
  lerMemoria?(): Promise<MemoriaBaseNova | undefined>;
  gravarMemoria?(memoria: MemoriaBaseNova): Promise<void>;
};

export const CHAVE_MEMORIA_BASE_NOVA = "base-nova:memoria:v1";
/** No maximo uma gravacao a cada 30 s: ate 2.880 linhas por dia, contra 100 mil do plano gratis. */
export const PERSISTIR_MEMORIA_MS = 30_000;

/**
 * O que a base precisa lembrar para nao andar para tras depois de um reinicio. Em 06/11 o
 * deploy das 16h06 UTC apagou a memoria em RAM e a comparacao contou 77 recuos: a posicao da
 * ITS ja vista foi trocada pela do GTFS-RT, mais velha. No pico, 10 recuos num minuto so, sem
 * deploy. A linha da ITS vai junto: sem ela o onibus volta para a linha da tabela, cuja
 * memoria nao tem a posicao mais nova.
 */
export type MemoriaBaseNova = {
  v: 1;
  gravadaEm: number;
  linhas: Record<string, VeiculoLembrado[]>;
  linhaDaIts: Record<string, { linha: string; em: number }>;
  circulares: string[];
};

type Foto = {
  posicoes: PosicaoGtfsRt[];
  obtidaEm: number;
  etag: string | null;
  /** `Last-Modified` da origem, nunca no futuro; `null` se ela nao informou. */
  modificadoEm: number | null;
  maisNovoMs: number;
};

/** GPS mais novo da frota, sem contar relogio adiantado. */
export function gpsMaisNovo(posicoes: PosicaoGtfsRt[], agora: number): number {
  return posicoes.reduce((maior, { timestampMs }) => (timestampMs <= agora + FUTURO_TOLERAVEL_MS ? Math.max(maior, timestampMs) : maior), 0);
}

/** A ultima foto de um arquivo GTFS-RT e a regra de quando pedir a proxima. */
class LeitorGtfsRt {
  foto: Foto | null = null;
  private emVoo: Promise<void> | null = null;
  private tentadaEm = -Infinity;

  constructor(
    private readonly deps: { agora(): number; esperar(ms: number): Promise<void>; registrar(evento: Record<string, unknown>): void },
    private readonly buscar: (etag: string | null) => Promise<RespostaGtfsRt>,
    private readonly eventoFalha: string
  ) {}

  /** Espera a origem por pouco tempo; depois quem chamou segue com a foto que houver. */
  async atualizar(esperaFriaMs: number): Promise<void> {
    if (!this.emVoo) {
      if (this.deps.agora() < this.proximaEm()) return;
      this.tentadaEm = this.deps.agora();
      this.emVoo = this.ler().finally(() => { this.emVoo = null; });
    }
    await Promise.race([this.emVoo, this.deps.esperar(this.foto ? ESPERA_GTFS_RT_MS : esperaFriaMs)]);
  }

  /**
   * Alinhada ao relogio da origem: pedir a cada 30 s contados da nossa leitura pegava cada
   * arquivo com ate 30 s de atraso a mais. Sem o cabecalho, vale o prazo contado da leitura.
   */
  private proximaEm(): number {
    const recuo = this.tentadaEm + RECUO_MINIMO_MS;
    if (!this.foto) return recuo;
    const { modificadoEm, obtidaEm } = this.foto;
    return Math.max(recuo, modificadoEm != null ? modificadoEm + CICLO_GTFS_RT_MS : obtidaEm + TTL_GTFS_RT_MS);
  }

  private async ler(): Promise<void> {
    try {
      const resposta = await this.buscar(this.foto?.etag ?? null);
      const agora = this.deps.agora();
      // Relogio da origem adiantado nao pode empurrar a proxima leitura.
      const modificadoEm = resposta.modificadoEm == null ? null : Math.min(resposta.modificadoEm, agora);
      if (resposta.status === 304) {
        if (this.foto) this.foto = { ...this.foto, obtidaEm: agora, modificadoEm: modificadoEm ?? this.foto.modificadoEm };
        return;
      }
      const posicoes = decodificarGtfsRt(resposta.bytes);
      // Arquivo vazio: a origem esta com problema, e a foto anterior vale mais.
      if (posicoes.length === 0) throw new Error("GTFS-RT sem veiculos");
      this.foto = { posicoes, obtidaEm: agora, etag: resposta.etag, modificadoEm, maisNovoMs: gpsMaisNovo(posicoes, agora) };
    } catch (erro) {
      this.deps.registrar({ evento: this.eventoFalha, erro: erro instanceof Error ? erro.message.slice(0, 120) : "erro" });
    }
  }
}

/**
 * Converte uma posicao. A linha que a ITS informou para o onibus vence a da tabela: o
 * GTFS-RT erra a linha em 1,2% das leituras (2336 -> 2307, SV483 -> 483).
 */
export function veiculoDaPosicao(posicao: PosicaoGtfsRt, linha: string, circular: boolean, agora: number): Veiculo | null {
  if (!coordenadaValida(posicao.latitude, posicao.longitude)) return null;
  if (posicao.timestampMs > agora + FUTURO_TOLERAVEL_MS) return null;
  const idade = agora - posicao.timestampMs;
  if (idade > MAX_IDADE_GPS_SPPO_ATRASADO_MS) return null;
  // Circular vem como 0 no GTFS-RT, igual a ida; quem sabe que e circular e a ITS.
  const sentido = circular ? "C" : posicao.direcao === 1 ? "V" : posicao.direcao === 0 ? "I" : null;
  return {
    prefixo: posicao.prefixo,
    latitude: posicao.latitude,
    longitude: posicao.longitude,
    velocidadeKmh: posicao.velocidadeKmh,
    timestampMs: posicao.timestampMs,
    linhaCodigo: linha,
    sentido,
    direcaoGraus: rumoBrt(posicao.rumo),
    fonte: "SPPO",
    ...(idade > LIMIAR_ATRASO_SPPO_MS ? { atrasado: true } : {})
  };
}

/** Vive no objeto `prefeitura/atual`. So le a origem quando alguem pergunta. */
export class BaseNova {
  private readonly leitor: LeitorGtfsRt;
  private tabela: TabelaRotas | null = null;
  private readonly memoria = new Map<string, VeiculoLembrado[]>();
  private readonly linhaDaIts = new Map<string, { linha: string; em: number }>();
  private readonly circulares = new Set<string>();
  private memoriaCarregada: Promise<void> | null = null;
  private memoriaGravadaEm = 0;

  constructor(private readonly deps: DependenciasBase) {
    this.leitor = new LeitorGtfsRt(deps, (etag) => deps.buscarGtfsRt(etag), "gtfs_rt_falhou");
  }

  /** Nome da fonte no resultado continua SPPO: e o que o app conhece. */
  async consultar(codigos: string[]): Promise<ResultadoFonte> {
    const comecouEm = this.deps.agora();
    const pedidas = [...new Set(codigos.map((codigo) => codigo.trim().toUpperCase()).filter(Boolean))];
    const [, tabela, itsInicial] = await Promise.all([
      this.leitor.atualizar(ESPERA_GTFS_RT_FRIO_MS),
      this.deps.tabela().catch(() => null),
      this.deps.consultarIts(pedidas).catch(() => null),
      this.memoriaCarregada ??= this.carregarMemoria()
    ]);
    // Sem foto, a resposta e so a ITS: enquanto o GTFS-RT demorava, mais linhas chegaram.
    const its = this.leitor.foto || !itsInicial ? itsInicial : await this.deps.consultarIts(pedidas).catch(() => itsInicial);
    this.tabela = tabela ?? this.tabela;
    const agora = this.deps.agora();
    for (const veiculo of its ?? []) {
      this.linhaDaIts.set(veiculo.prefixo, { linha: veiculo.linhaCodigo.toUpperCase(), em: agora });
      if (veiculo.sentido === "C") this.circulares.add(veiculo.linhaCodigo.toUpperCase());
    }
    const ultima = this.leitor.foto;
    const foto = ultima && agora - ultima.obtidaEm <= ULTIMO_SUCESSO_GTFS_RT_MS && agora - ultima.maisNovoMs <= FROTA_DEFASADA_MS ? ultima : null;
    if (!foto && !its?.length && !this.temMemoria(pedidas, agora)) {
      return { fonte: "SPPO", veiculos: [], falhas: ["SPPO: GTFS-RT e ITS indisponiveis"], estado: "error", duracaoMs: agora - comecouEm };
    }
    if (foto && tabela) {
      const andando = new Set(tabela.andando);
      this.deps.priorizar(pedidas, this.linhasSemBase(pedidas, tabela).filter((linha) => andando.has(linha)));
    }
    const base = foto && tabela ? this.veiculosDaFoto(foto, tabela, new Set(pedidas), agora) : [];
    const juntos = juntarIts(base, its ?? []);
    if (its) {
      this.deps.registrar({ evento: "its_resultado", veiculos: its.length, maisNovos: juntos.maisNovos, novos: juntos.novos });
    }
    const veiculos = this.lembrar(pedidas, juntos.veiculos, agora);
    await this.gravarMemoria(agora);
    const defasada = !!foto && agora - foto.obtidaEm > 2 * TTL_GTFS_RT_MS;
    const avisos = !foto ? ["SPPO: GTFS-RT fora do ar, so com a ITS"]
      : !tabela ? ["SPPO: tabela de rotas indisponivel, so com a ITS"]
      : [];
    return {
      fonte: "SPPO",
      veiculos,
      falhas: [],
      avisos,
      ...(defasada || avisos.length > 0 ? { estado: "stale" as const } : {}),
      observadoEm: foto?.obtidaEm ?? agora,
      duracaoMs: this.deps.agora() - comecouEm
    };
  }

  /**
   * Para `/diag/fontes`: carimbos e contagens da ultima foto. `semTraducao` conta os onibus que
   * nem a tabela nem a ITS ligam a uma linha, e que por isso nao aparecem no mapa.
   */
  estado(): { obtidaEm: number; modificadoEm: number | null; maisNovoMs: number; onibus: number; semTraducao: number | null; rotasSemTraducao: string[] } | null {
    const foto = this.leitor.foto;
    if (!foto) return null;
    const { tabela } = this;
    const agora = this.deps.agora();
    const semLinha = tabela ? foto.posicoes.filter((posicao) => !this.linhaDe(posicao, tabela, agora)) : null;
    return {
      obtidaEm: foto.obtidaEm, modificadoEm: foto.modificadoEm, maisNovoMs: foto.maisNovoMs, onibus: foto.posicoes.length,
      semTraducao: semLinha?.length ?? null,
      rotasSemTraducao: [...new Set((semLinha ?? []).map(({ routeId }) => routeId))].sort().slice(0, MAX_ROTAS_NO_DIAG)
    };
  }

  /** A linha que a ITS informou ha pouco; na falta dela, a da tabela. */
  private linhaDe(posicao: PosicaoGtfsRt, tabela: TabelaRotas, agora: number): string | undefined {
    const daIts = this.linhaDaIts.get(posicao.prefixo);
    if (daIts && agora - daIts.em <= LINHA_DA_ITS_MS) return daIts.linha;
    return Object.hasOwn(tabela.rotas, posicao.routeId) ? tabela.rotas[posicao.routeId] : undefined;
  }

  /** Linhas pedidas sem nenhum onibus na foto: as que so a ITS pode mostrar. */
  private linhasSemBase(codigos: string[], tabela: TabelaRotas): string[] {
    const foto = this.leitor.foto;
    if (!foto) return [];
    const presentes = new Set<string>();
    for (const posicao of foto.posicoes) {
      const servico = tabela.rotas[posicao.routeId];
      if (servico) presentes.add(servico);
    }
    return codigos.filter((codigo) => !presentes.has(codigo));
  }

  /** Uma vez por vida do objeto. Nao sobrescreve o que ja entrou em RAM enquanto lia. */
  private async carregarMemoria(): Promise<void> {
    if (!this.deps.lerMemoria) return;
    try {
      const guardada = await this.deps.lerMemoria();
      const agora = this.deps.agora();
      if (!guardada || guardada.v !== 1 || agora - guardada.gravadaEm > MEMORIA_SPPO_MS) return;
      for (const [linha, lembrados] of Object.entries(guardada.linhas)) {
        if (!this.memoria.has(linha) && Array.isArray(lembrados)) this.memoria.set(linha, lembrados);
      }
      for (const [prefixo, daIts] of Object.entries(guardada.linhaDaIts)) {
        if (!this.linhaDaIts.has(prefixo) && agora - daIts.em <= LINHA_DA_ITS_MS) this.linhaDaIts.set(prefixo, daIts);
      }
      for (const linha of guardada.circulares) this.circulares.add(linha);
      this.memoriaGravadaEm = guardada.gravadaEm;
    } catch (erro) {
      this.deps.registrar({ evento: "base_nova_memoria_falhou", acao: "ler", erro: erro instanceof Error ? erro.message.slice(0, 120) : "erro" });
    }
  }

  private async gravarMemoria(agora: number): Promise<void> {
    if (!this.deps.gravarMemoria || this.memoria.size === 0 || agora - this.memoriaGravadaEm < PERSISTIR_MEMORIA_MS) return;
    this.memoriaGravadaEm = agora;
    const linhaDaIts: MemoriaBaseNova["linhaDaIts"] = {};
    for (const [prefixo, daIts] of this.linhaDaIts) {
      if (agora - daIts.em <= LINHA_DA_ITS_MS) linhaDaIts[prefixo] = daIts;
      else this.linhaDaIts.delete(prefixo);
    }
    try {
      await this.deps.gravarMemoria({
        v: 1, gravadaEm: agora, linhas: Object.fromEntries(this.memoria), linhaDaIts, circulares: [...this.circulares]
      });
    } catch (erro) {
      this.deps.registrar({ evento: "base_nova_memoria_falhou", acao: "gravar", erro: erro instanceof Error ? erro.message.slice(0, 120) : "erro" });
    }
  }

  private temMemoria(pedidas: string[], agora: number): boolean {
    return pedidas.some((linha) => this.memoria.get(linha)?.some((veiculo) => agora - veiculo.vistoEm <= MEMORIA_SPPO_MS));
  }

  private veiculosDaFoto(foto: Foto, tabela: TabelaRotas, pedidas: Set<string>, agora: number): Veiculo[] {
    const veiculos: Veiculo[] = [];
    for (const posicao of foto.posicoes) {
      const linha = this.linhaDe(posicao, tabela, agora);
      if (!linha || !pedidas.has(linha)) continue;
      const veiculo = veiculoDaPosicao(posicao, linha, this.circulares.has(linha), agora);
      if (veiculo) veiculos.push(veiculo);
    }
    return veiculos;
  }

  /** Memoria curta por linha, no proprio objeto; ver src/sppo-memoria.ts. */
  private lembrar(pedidas: string[], veiculos: Veiculo[], agora: number): Veiculo[] {
    const porLinha = new Map<string, Veiculo[]>();
    for (const veiculo of veiculos) {
      const linha = veiculo.linhaCodigo.toUpperCase();
      porLinha.set(linha, [...(porLinha.get(linha) ?? []), veiculo]);
    }
    for (const [linha, lembrados] of this.memoria) {
      if (!lembrados.some((veiculo) => agora - veiculo.vistoEm <= MEMORIA_SPPO_MS)) this.memoria.delete(linha);
    }
    // Onibus que trocou de linha: a posicao mais nova ja esta em `veiculos`.
    const novaLinha = new Map(veiculos.map((veiculo) => [veiculo.prefixo, veiculo.linhaCodigo.toUpperCase()]));
    return pedidas.flatMap((linha) => {
      const lembrados = (this.memoria.get(linha) ?? []).filter((veiculo) => (novaLinha.get(veiculo.prefixo) ?? linha) === linha);
      const resultado = combinarMemoriaSppo(lembrados, porLinha.get(linha) ?? [], agora);
      this.memoria.set(linha, resultado);
      return resultado.map(({ vistoEm: _vistoEm, ...veiculo }) => veiculo);
    });
  }
}

const TTL_BRT_ITS_MS = 20_000;
/** Com ou sem foto anterior. Somada a do recurso, a resposta do BRT sai em ate 6 s. */
const ESPERA_BRT_ITS_MS = 5_000;
const ESPERA_RECURSO_BRT_MS = 1_000;
const ULTIMO_SUCESSO_BRT_ITS_MS = 10 * 60_000;
/** Carro que o minuto novo nao trouxe segue com a posicao da foto anterior ate esta idade. */
export const MANTER_CARRO_BRT_MS = 2 * 60_000;
/** Sem coleta completa da ITS ha mais que isso: o GTFS-RT do BRT entra junto, com as posicoes mais novas. */
export const RECURSO_BRT_APOS_MS = 2 * 60_000;
/** Com a ITS no ar, revisa a tabela no maximo a cada 10 min: uma leitura de ~16 KB. */
const APRENDER_ROTAS_BRT_MS = 10 * 60_000;
/** Sem mudanca, grava uma vez por dia so para renovar a validade. */
const RENOVAR_ROTAS_BRT_MS = 24 * 60 * 60_000;
const MAX_ROTAS_BRT = 500;

export const CHAVE_ROTAS_BRT = "brt:rotas:v1";

/** `route_id` do GTFS-RT do BRT -> linha, aprendido pelo prefixo do carro na ITS. */
export type RotasBrt = { v: 1; rotas: Record<string, { linha: string; em: number }> };

/** As rotas ainda dentro da validade, para o objeto e para o recurso sem ele. */
export function rotasBrtValidas(guardadas: RotasBrt | null | undefined, agora: number): Array<[string, { linha: string; em: number }]> {
  if (!guardadas || guardadas.v !== 1) return [];
  return Object.entries(guardadas.rotas).filter(([, valor]) => !!valor?.linha && agora - valor.em <= ROTA_VALE_MS);
}

export type DependenciasBrtIts = {
  agora(): number;
  /** Corpo da ITS ja interpretado, ou `null` se a chamada nao pode sair ou falhou. */
  ler(agora: number, interpretar: (corpo: string) => LeituraIts | null): Promise<LeituraIts | null>;
  esperar(ms: number): Promise<void>;
  registrar(evento: Record<string, unknown>): void;
  /** GTFS-RT do BRT; lanca erro em falha de rede ou HTTP. Sem isso, nao ha recurso. */
  buscarGtfsRtBrt?(etag: string | null): Promise<RespostaGtfsRt>;
  lerRotas?(): Promise<RotasBrt | undefined>;
  gravarRotas?(rotas: RotasBrt): Promise<void>;
};

/**
 * Aprende a linha de cada `route_id` pelos carros que estao nas duas fontes. Medido em
 * 07/11/2026: os 126 carros do GTFS-RT estavam na ITS com o mesmo prefixo, e cada
 * `route_id` deu uma linha so (20000511110 -> 51, 20000EXEC1110 -> ESP01). Por isso a
 * linha nao e deduzida do texto do `route_id`.
 */
export function aprenderRotasBrt(posicoes: PosicaoGtfsRt[], frota: Veiculo[], agora: number): Record<string, { linha: string; em: number }> {
  const linhaDoCarro = new Map(frota.map((veiculo) => [veiculo.prefixo, veiculo.linhaCodigo.toUpperCase()]));
  const votos = new Map<string, Map<string, number>>();
  for (const posicao of posicoes) {
    const linha = linhaDoCarro.get(posicao.prefixo);
    if (!linha) continue;
    const daRota = votos.get(posicao.routeId) ?? new Map<string, number>();
    daRota.set(linha, (daRota.get(linha) ?? 0) + 1);
    votos.set(posicao.routeId, daRota);
  }
  const aprendidas: Record<string, { linha: string; em: number }> = {};
  for (const [rota, porLinha] of votos) {
    const [linha] = [...porLinha].sort((a, b) => b[1] - a[1])[0];
    aprendidas[rota] = { linha, em: agora };
  }
  return aprendidas;
}

/** Medido em 07/11: `direction_id` 0 era "ida" em 66 de 66 carros, e 1 era "volta" em 60 de 60. */
export function veiculoBrtDaPosicao(posicao: PosicaoGtfsRt, linha: string, agora: number): Veiculo | null {
  if (!coordenadaValida(posicao.latitude, posicao.longitude)) return null;
  if (posicao.timestampMs > agora + FUTURO_TOLERAVEL_MS) return null;
  if (agora - posicao.timestampMs > MAX_IDADE_GPS_BRT_MS) return null;
  return {
    prefixo: posicao.prefixo,
    latitude: posicao.latitude,
    longitude: posicao.longitude,
    velocidadeKmh: posicao.velocidadeKmh,
    timestampMs: posicao.timestampMs,
    linhaCodigo: linha,
    linhaNome: null,
    sentido: posicao.direcao === 0 ? "ida" : posicao.direcao === 1 ? "volta" : null,
    direcaoGraus: rumoBrt(posicao.rumo),
    fonte: "BRT"
  };
}

/**
 * BRT quando a `/gps/brt` acabar. Medido em 04/11/2026 contra ela: mesmos carros e
 * linhas, mas sem ganho de rastreio (idade p90 de 29 a 93 s, contra 20 a 29 s). A troca e
 * por prazo, nao por qualidade.
 *
 * Com a ITS fora, o GTFS-RT do BRT entra como recurso. E parcial: so publica quem esta em
 * viagem (~126 a ~160 carros contra ~350 ativos) e nao traz o numero da linha, que vem da
 * tabela aprendida enquanto a ITS estava no ar, guardada no disco do objeto.
 */
export class BaseBrtIts {
  /** `completaEm`: a ultima leitura com todos os fornecedores; 0 se nenhuma ainda. */
  private frota: { veiculos: Veiculo[]; obtidaEm: number; completaEm: number; fornecedoresFora: string[] } | null = null;
  private emVoo: Promise<void> | null = null;
  private recuarAte = 0;
  private readonly leitorRt: LeitorGtfsRt | null;
  private readonly rotas = new Map<string, { linha: string; em: number }>();
  private rotasCarregadas: Promise<void> | null = null;
  private aprendidoEm = 0;
  private rotasGravadasEm = 0;

  constructor(private readonly deps: DependenciasBrtIts) {
    const { buscarGtfsRtBrt } = deps;
    this.leitorRt = buscarGtfsRtBrt ? new LeitorGtfsRt(deps, (etag) => buscarGtfsRtBrt(etag), "gtfs_rt_brt_falhou") : null;
  }

  /** `codigos` null = frota inteira. */
  async consultar(codigos: string[] | null): Promise<ResultadoFonte> {
    const comecouEm = this.deps.agora();
    if (!this.frota || comecouEm - this.frota.obtidaEm >= TTL_BRT_ITS_MS) {
      if (!this.emVoo && comecouEm >= this.recuarAte) this.emVoo = this.buscar().finally(() => { this.emVoo = null; });
      // Objeto frio: o GTFS-RT ja vai sendo lido, para estar pronto se a ITS nao responder. A
      // primeira leitura da ITS precisaria dele de qualquer forma, para aprender as rotas.
      if (!this.frota) void this.leitorRt?.atualizar(ESPERA_RECURSO_BRT_MS);
      if (this.emVoo) await Promise.race([this.emVoo, this.deps.esperar(ESPERA_BRT_ITS_MS)]);
    }
    let agora = this.deps.agora();
    const frota = this.frota && agora - this.frota.obtidaEm <= ULTIMO_SUCESSO_BRT_ITS_MS ? this.frota : null;
    const selecionadas = codigos ? new Set(codigos.map((codigo) => codigo.trim().toUpperCase())) : null;
    const filtrar = (veiculos: Veiculo[]) => selecionadas ? veiculos.filter((veiculo) => selecionadas.has(veiculo.linhaCodigo.toUpperCase())) : veiculos;

    if (!frota || agora - frota.completaEm > RECURSO_BRT_APOS_MS) {
      const recurso = await this.recurso(agora);
      agora = this.deps.agora();
      if (recurso) {
        // A foto velha da ITS traz quem o GTFS-RT nao publica; por carro, vale a posicao mais nova.
        const veiculos = deduplicarBrtPorPrefixo([...(frota?.veiculos ?? []), ...recurso.veiculos]);
        this.deps.registrar({
          evento: "brt_recurso_gtfs_rt", veiculos: recurso.veiculos.length,
          fornecedoresFora: frota?.fornecedoresFora ?? [],
          itsIdadeS: frota ? Math.round((agora - frota.obtidaEm) / 1_000) : null
        });
        return {
          fonte: "BRT",
          veiculos: filtrar(veiculos),
          falhas: [],
          avisos: [frota && agora - frota.obtidaEm <= RECURSO_BRT_APOS_MS ? AVISO_PARCIAL_BRT : AVISO_RECURSO_BRT],
          estado: "stale",
          observadoEm: recurso.obtidaEm,
          duracaoMs: agora - comecouEm
        };
      }
    }
    if (!frota) return { fonte: "BRT", veiculos: [], falhas: ["BRT: ITS indisponivel"], estado: "error", duracaoMs: agora - comecouEm };
    const antiga = agora - frota.obtidaEm > 2 * TTL_BRT_ITS_MS;
    return {
      fonte: "BRT",
      veiculos: filtrar(frota.veiculos),
      falhas: [],
      avisos: antiga ? [`BRT: usando ultimo snapshot valido (${Math.round((agora - frota.obtidaEm) / 1_000)}s)`]
        : frota.fornecedoresFora.length > 0 ? [`BRT: ITS parcial, sem ${frota.fornecedoresFora.join(", ")}`]
        : [],
      ...(antiga ? { estado: "stale" as const } : {}),
      observadoEm: frota.obtidaEm,
      duracaoMs: agora - comecouEm
    };
  }

  /** Para `/diag/fontes` e o monitor. */
  estado() {
    const foto = this.leitorRt?.foto ?? null;
    return {
      itsObtidaEm: this.frota?.obtidaEm ?? null,
      itsCompletaEm: this.frota?.completaEm || null,
      fornecedoresFora: this.frota?.fornecedoresFora ?? [],
      gtfsRtObtidoEm: foto?.obtidaEm ?? null,
      semTraducao: foto ? foto.posicoes.filter(({ routeId }) => !this.rotas.has(routeId)).length : null,
      rotas: this.rotas.size
    };
  }

  private async buscar(): Promise<void> {
    const leitura = await this.deps.ler(this.deps.agora(), (corpo) => {
      const lida = parseBrtIts(corpo, this.deps.agora());
      if (!lida) this.deps.registrar({ evento: "brt_its_invalido", veiculos: null });
      return lida;
    });
    const agora = this.deps.agora();
    if (leitura && leitura.veiculos.length === 0) {
      // Vazio: a foto anterior vale mais, ate vencer. Nao conta como falha da ITS, porque o
      // minuto que acabou de virar ainda nao tem nada.
      this.deps.registrar({ evento: "brt_its_invalido", veiculos: 0, fornecedoresFora: leitura.fornecedoresFora });
    }
    if (!leitura || leitura.veiculos.length === 0) {
      this.recuarAte = agora + RECUO_MINIMO_MS;
      return;
    }
    const { veiculos, fornecedoresFora } = leitura;
    if (fornecedoresFora.length > 0) this.deps.registrar({ evento: "brt_its_parcial", veiculos: veiculos.length, fornecedoresFora });
    // O minuto corrente pode vir parcial: por carro, vale a posicao mais nova das duas fotos.
    const anteriores = (this.frota?.veiculos ?? []).filter((veiculo) => agora - veiculo.timestampMs <= MANTER_CARRO_BRT_MS);
    this.frota = {
      veiculos: deduplicarBrtPorPrefixo([...anteriores, ...veiculos]),
      obtidaEm: agora,
      completaEm: fornecedoresFora.length === 0 ? agora : this.frota?.completaEm ?? 0,
      fornecedoresFora
    };
    if (this.leitorRt && agora - this.aprendidoEm >= APRENDER_ROTAS_BRT_MS) await this.aprender(veiculos, this.leitorRt);
  }

  /** Com a ITS no ar: revisa a tabela pelos carros que estao nas duas fontes. */
  private async aprender(frota: Veiculo[], leitor: LeitorGtfsRt): Promise<void> {
    await Promise.all([leitor.atualizar(ESPERA_GTFS_RT_MS), this.rotasCarregadas ??= this.carregarRotas()]);
    // Sem a foto, tenta de novo na proxima leitura da ITS.
    if (!leitor.foto) return;
    const agora = this.deps.agora();
    this.aprendidoEm = agora;
    let mudou = false;
    for (const [rota, nova] of Object.entries(aprenderRotasBrt(leitor.foto.posicoes, frota, agora))) {
      if (this.rotas.get(rota)?.linha !== nova.linha) mudou = true;
      this.rotas.set(rota, nova);
    }
    for (const [rota, { em }] of this.rotas) {
      if (agora - em > ROTA_VALE_MS) { this.rotas.delete(rota); mudou = true; }
    }
    while (this.rotas.size > MAX_ROTAS_BRT) {
      const [maisVelha] = [...this.rotas].reduce((a, b) => (a[1].em <= b[1].em ? a : b));
      this.rotas.delete(maisVelha);
    }
    if (!this.deps.gravarRotas || (!mudou && agora - this.rotasGravadasEm < RENOVAR_ROTAS_BRT_MS)) return;
    this.rotasGravadasEm = agora;
    try {
      await this.deps.gravarRotas({ v: 1, rotas: Object.fromEntries(this.rotas) });
    } catch (erro) {
      // A proxima revisao grava de novo, mesmo sem mudanca.
      this.rotasGravadasEm = 0;
      this.deps.registrar({ evento: "brt_rotas_falhou", acao: "gravar", erro: erro instanceof Error ? erro.message.slice(0, 120) : "erro" });
    }
  }

  private async recurso(agora: number): Promise<{ veiculos: Veiculo[]; obtidaEm: number } | null> {
    if (!this.leitorRt) return null;
    await Promise.all([this.leitorRt.atualizar(ESPERA_RECURSO_BRT_MS), this.rotasCarregadas ??= this.carregarRotas()]);
    const { foto } = this.leitorRt;
    if (!foto || agora - foto.obtidaEm > ULTIMO_SUCESSO_BRT_ITS_MS || this.rotas.size === 0) return null;
    const veiculos: Veiculo[] = [];
    for (const posicao of foto.posicoes) {
      const linha = this.rotas.get(posicao.routeId)?.linha;
      if (!linha) continue;
      const veiculo = veiculoBrtDaPosicao(posicao, linha, agora);
      if (veiculo) veiculos.push(veiculo);
    }
    return veiculos.length > 0 ? { veiculos, obtidaEm: foto.obtidaEm } : null;
  }

  /** Uma vez por vida do objeto; nao sobrescreve o que ja foi aprendido em RAM. */
  private async carregarRotas(): Promise<void> {
    if (!this.deps.lerRotas) return;
    try {
      const guardadas = await this.deps.lerRotas();
      for (const [rota, valor] of rotasBrtValidas(guardadas, this.deps.agora())) {
        if (!this.rotas.has(rota)) this.rotas.set(rota, valor);
      }
    } catch (erro) {
      this.deps.registrar({ evento: "brt_rotas_falhou", acao: "ler", erro: erro instanceof Error ? erro.message.slice(0, 120) : "erro" });
    }
  }
}

/** O monitor e o bot leem `avisos`; o app ignora. */
export const AVISO_RECURSO_BRT = "BRT: ITS fora do ar, lendo o GTFS-RT do BRT (parcial)";
/** A ITS responde, mas sem fornecedor do BRT ha mais de 2 min. */
export const AVISO_PARCIAL_BRT = "BRT: ITS parcial, completada com o GTFS-RT do BRT";

export const GTFS_RT_URL = "https://dados.mobilidade.rio/gtfs/realtime/onibus/vehicle-positions";
export const GTFS_RT_BRT_URL = "https://dados.mobilidade.rio/gtfs/realtime/brt/vehicle-positions";
const PRAZO_GTFS_RT_MS = 15_000;
const MAX_BYTES_GTFS_RT = 4 * 1024 * 1024;

/** A busca real. O 304 economiza os ~300 KB: o arquivo so muda a cada 30 s. */
export async function buscarGtfsRt(etag: string | null, url: string = GTFS_RT_URL): Promise<RespostaGtfsRt> {
  const resposta = await fetch(url, {
    headers: { "User-Agent": "RioBusRJ-Worker/2.0", ...(etag ? { "If-None-Match": etag } : {}) },
    redirect: "manual",
    signal: AbortSignal.timeout(PRAZO_GTFS_RT_MS)
  });
  const data = Date.parse(resposta.headers.get("Last-Modified") ?? "");
  const modificadoEm = Number.isFinite(data) ? data : null;
  if (resposta.status === 304) return { status: 304, modificadoEm };
  if (!resposta.ok) {
    await resposta.body?.cancel();
    throw new Error(`GTFS-RT HTTP ${resposta.status}`);
  }
  const bytes = new Uint8Array(await resposta.arrayBuffer());
  if (bytes.length > MAX_BYTES_GTFS_RT) throw new Error("GTFS-RT acima do limite");
  return { status: 200, bytes, etag: resposta.headers.get("ETag"), modificadoEm };
}
