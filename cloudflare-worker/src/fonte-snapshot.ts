import type { ConsultaUpstream, ResultadoUpstream } from "./upstream-coordinator";
import { parseBrtPayload, type ResultadoFonte } from "./vehicle-parser";

/**
 * Snapshot de uma fonte grande guardado DENTRO do Durable Object. Hoje so a `/gps/brt`,
 * reserva do BRT; a `/gps/sppo`, que motivou este arquivo, saiu do ar em 11/2026.
 *
 * Ate 21/10/2026 o texto inteiro (4,2 MB por janela da SPPO) ia do Durable
 * Object para cada requisicao de `/veiculos`, que o gravava no cache, relia,
 * decodificava e indexava: de 40 a 186 ms de CPU por consulta (medido com
 * `wrangler tail`), contra os 10 ms do plano gratuito. Das 17:20 as 17:31 de
 * 21/10 a Cloudflare cortou todas as consultas em 10 ms. O Durable Object nao
 * tem esse teto, ja baixa o texto e vive entre requisicoes; agora ele guarda o
 * texto e devolve so os onibus pedidos.
 *
 * As regras sao as mesmas de `buscarTextoComEstado` (upstream.ts): o texto vale
 * para a sua chave enquanto o TTL durar; passado o prazo de resposta, responde
 * com o ultimo sucesso e deixa a busca terminar; falha da origem recua para o
 * ultimo sucesso dentro do TTL dele.
 */
export type ConsultaSnapshot = ConsultaUpstream & {
  /** Chave do passo (ex.: `brt/frota`): texto de outra chave nao serve como fresco. */
  chaveSnapshot: string;
  ttlMs: number;
  ttlUltimoSucessoMs: number;
  /** 0 = espera a busca nova o tempo que ela levar. */
  prazoRespostaMs: number;
};

export type SnapshotObtido = {
  corpo: string;
  estado: "fresh" | "stale";
  observadoEm: number;
  falhaRecuperada?: string;
};

/** Subconjunto do `DurableObjectStorage` usado aqui; os testes passam um Map. */
export type ArmazenamentoSnapshot = {
  get<T = unknown>(chaves: string[]): Promise<Map<string, T>>;
  put(entradas: Record<string, unknown>): Promise<void>;
  delete(chaves: string[]): Promise<number>;
};

type Guardado = { corpo: string; observadoEm: number };

// O SQLite do Durable Object aceita ate 2 MB por valor; 900 mil caracteres cabem
// mesmo se o texto vier com caractere fora do Latin-1 (2 bytes cada).
const CARACTERES_POR_PARTE = 900_000;
// Copia em disco so para sobreviver a reinicio (deploy, despejo do objeto): na
// memoria o ultimo sucesso e sempre o mais novo.
export const INTERVALO_PERSISTENCIA_MS = 5 * 60_000;
const CORPO_SEM_FROTA = 64;
const CHAVE_META = "ultimo-sucesso:v1:meta";
const chaveParte = (indice: number) => `ultimo-sucesso:v1:${indice}`;

export class SnapshotsFonte {
  private atual: (Guardado & { chave: string }) | null = null;
  private ultimoSucesso: Guardado | null = null;
  private discoLido = false;
  private persistidoEm = 0;
  private partesPersistidas = 0;
  private emVoo: { chave: string; promessa: Promise<SnapshotObtido> } | null = null;

  constructor(
    private readonly buscar: (consulta: ConsultaUpstream) => Promise<ResultadoUpstream>,
    private readonly armazenamento: ArmazenamentoSnapshot | null = null
  ) {}

  async obter(consulta: ConsultaSnapshot, validar?: (corpo: string) => void): Promise<SnapshotObtido> {
    const atual = this.atual;
    if (atual && atual.chave === consulta.chaveSnapshot && Date.now() < atual.observadoEm + consulta.ttlMs) {
      return { corpo: atual.corpo, estado: "fresh", observadoEm: atual.observadoEm };
    }
    const nova = this.buscarNova(consulta, validar);
    if (consulta.prazoRespostaMs > 0) {
      // A Prefeitura chega a levar 40-50 s (23/09/2026) e o app desiste em 20 s.
      let relogio: ReturnType<typeof setTimeout> | undefined;
      const venceu = await Promise.race([
        nova.then(
          (valor) => ({ ok: true as const, valor }),
          (erro: unknown) => ({ ok: false as const, erro })
        ),
        new Promise<null>((resolver) => { relogio = setTimeout(() => resolver(null), consulta.prazoRespostaMs); })
      ]);
      clearTimeout(relogio);
      if (venceu) {
        if (venceu.ok) return venceu.valor;
        throw venceu.erro;
      }
      const anterior = await this.ultimoSucessoValido(consulta, validar);
      if (anterior) {
        // A busca segue no objeto e atualiza o snapshot para a consulta seguinte.
        nova.catch(() => undefined);
        return { ...anterior, falhaRecuperada: "upstream lento" };
      }
    }
    return nova;
  }

  private buscarNova(consulta: ConsultaSnapshot, validar?: (corpo: string) => void): Promise<SnapshotObtido> {
    if (this.emVoo?.chave === consulta.chaveSnapshot) return this.emVoo.promessa;
    const promessa = this.executarBusca(consulta, validar).finally(() => {
      if (this.emVoo?.promessa === promessa) this.emVoo = null;
    });
    this.emVoo = { chave: consulta.chaveSnapshot, promessa };
    return promessa;
  }

  private async executarBusca(consulta: ConsultaSnapshot, validar?: (corpo: string) => void): Promise<SnapshotObtido> {
    const { url, limiteBytes, chaveRateLimit } = consulta;
    const resultado = await this.buscar({ url, limiteBytes, chaveRateLimit });
    let falha = resultado.status === 200
      ? null
      : resultado.status === 429 ? "limite upstream atingido" : resultado.corpo;
    if (falha == null && validar) {
      try {
        validar(resultado.corpo);
      } catch (erro) {
        falha = `resposta upstream invalida: ${mensagem(erro).slice(0, 120)}`;
      }
    }
    if (falha != null) {
      const anterior = await this.ultimoSucessoValido(consulta, validar);
      if (anterior) return { ...anterior, falhaRecuperada: falha };
      throw new Error(falha);
    }
    const observadoEm = Date.now();
    this.atual = { corpo: resultado.corpo, observadoEm, chave: consulta.chaveSnapshot };
    this.ultimoSucesso = { corpo: resultado.corpo, observadoEm };
    if (observadoEm - this.persistidoEm >= INTERVALO_PERSISTENCIA_MS) {
      this.persistidoEm = observadoEm;
      // Falha de disco nunca derruba a resposta; a memoria segue valendo.
      this.persistir(this.ultimoSucesso).catch(() => { this.persistidoEm = 0; });
    }
    return { corpo: resultado.corpo, estado: "fresh", observadoEm };
  }

  private async ultimoSucessoValido(
    consulta: ConsultaSnapshot,
    validar?: (corpo: string) => void
  ): Promise<SnapshotObtido | null> {
    if (!this.ultimoSucesso && !this.discoLido) {
      this.discoLido = true;
      const doDisco = await this.lerDisco().catch(() => null);
      if (doDisco && !this.ultimoSucesso) {
        try {
          // Snapshot gravado por outra versao pode nao valer mais.
          validar?.(doDisco.corpo);
          this.ultimoSucesso = doDisco;
        } catch {
          // Ignora: sem ultimo sucesso, a falha aparece como hoje.
        }
      }
    }
    const anterior = this.ultimoSucesso;
    if (!anterior || Date.now() - anterior.observadoEm >= consulta.ttlUltimoSucessoMs) return null;
    return { corpo: anterior.corpo, estado: "stale", observadoEm: anterior.observadoEm };
  }

  private async persistir(guardado: Guardado): Promise<void> {
    if (!this.armazenamento) return;
    const partes = Math.max(1, Math.ceil(guardado.corpo.length / CARACTERES_POR_PARTE));
    const entradas: Record<string, unknown> = {
      [CHAVE_META]: { observadoEm: guardado.observadoEm, partes, caracteres: guardado.corpo.length }
    };
    for (let indice = 0; indice < partes; indice++) {
      entradas[chaveParte(indice)] = guardado.corpo.slice(indice * CARACTERES_POR_PARTE, (indice + 1) * CARACTERES_POR_PARTE);
    }
    await this.armazenamento.put(entradas);
    const sobras = Array.from({ length: Math.max(0, this.partesPersistidas - partes) }, (_, i) => chaveParte(partes + i));
    this.partesPersistidas = partes;
    if (sobras.length > 0) await this.armazenamento.delete(sobras);
  }

  private async lerDisco(): Promise<Guardado | null> {
    if (!this.armazenamento) return null;
    const meta = (await this.armazenamento.get<{ observadoEm?: unknown; partes?: unknown; caracteres?: unknown }>([CHAVE_META]))
      .get(CHAVE_META);
    const partes = Number(meta?.partes);
    const observadoEm = Number(meta?.observadoEm);
    if (!Number.isSafeInteger(partes) || partes < 1 || partes > 64 || !Number.isSafeInteger(observadoEm)) return null;
    this.partesPersistidas = partes;
    const chaves = Array.from({ length: partes }, (_, i) => chaveParte(i));
    const lidas = await this.armazenamento.get<string>(chaves);
    const pedacos = chaves.map((chave) => lidas.get(chave));
    if (pedacos.some((pedaco) => typeof pedaco !== "string")) return null;
    const corpo = pedacos.join("");
    // Gravacao interrompida no meio deixa partes de versoes diferentes.
    if (corpo.length !== Number(meta?.caracteres)) return null;
    return { corpo, observadoEm };
  }
}

/** Resposta das consultas por fonte; falha sem ultimo sucesso vem como `ok: false`. */
export type RespostaFonte<T> =
  | ({ ok: true } & Omit<SnapshotObtido, "corpo"> & T)
  | { ok: false; erro: string };

/** Mesma validacao que o Worker fazia antes de aceitar um texto do BRT. */
export function validarBrt(corpo: string): void {
  const validacao = parseBrtPayload(corpo, null);
  if (validacao.falhas.length > 0) throw new Error(validacao.falhas[0]);
}

/**
 * O que o Durable Object `brt/atual` responde a `/veiculos`: o mesmo parser que
 * rodava na requisicao, aplicado ao snapshot guardado.
 */
export class ConsultasFonte {
  constructor(private readonly snapshots: SnapshotsFonte) {}

  /** `codigos` null = frota BRT inteira. */
  consultarBrt(consulta: ConsultaSnapshot, codigos: string[] | null): Promise<RespostaFonte<{ resultado: ResultadoFonte }>> {
    return this.responder(consulta, validarBrt, (snapshot) => ({
      resultado: {
        ...parseBrtPayload(snapshot.corpo, codigos, snapshot.observadoEm),
        ...(snapshot.corpo.length < CORPO_SEM_FROTA ? { frotaVazia: true } : {})
      }
    }));
  }

  private async responder<T extends object>(
    consulta: ConsultaSnapshot,
    validar: ((corpo: string) => void) | undefined,
    extrair: (snapshot: SnapshotObtido) => T
  ): Promise<RespostaFonte<T>> {
    let snapshot: SnapshotObtido;
    try {
      snapshot = await this.snapshots.obter(consulta, validar);
    } catch (erro) {
      return { ok: false, erro: mensagem(erro) };
    }
    const { corpo: _corpo, ...estado } = snapshot;
    return { ok: true, ...estado, ...extrair(snapshot) };
  }
}

function mensagem(erro: unknown): string {
  return erro instanceof Error ? erro.message : String(erro);
}
