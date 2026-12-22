/**
 * Decodificador de `vehicle-positions` do GTFS-RT, so com os campos usados e sem
 * dependencias. Medido em 04/11/2026: ~3 ms a frio e ~0,5 ms a quente para 2.293 onibus.
 * Numeros de campo: https://gtfs.org/documentation/realtime/proto/
 */
export type PosicaoGtfsRt = {
  prefixo: string;
  routeId: string;
  latitude: number;
  longitude: number;
  /** A origem manda m/s; aqui ja vai em km/h. */
  velocidadeKmh: number | null;
  /** Rumo como veio: quem usa decide se passa por `rumoBrt`. */
  rumo: number | null;
  timestampMs: number;
  /** `direction_id`: 0 ou 1. */
  direcao: number | null;
};

const textoUtf8 = new TextDecoder();

class Leitor {
  private readonly vista: DataView;

  constructor(readonly bytes: Uint8Array, public pos = 0, readonly fim = bytes.length) {
    this.vista = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
  }

  get temMais(): boolean {
    return this.pos < this.fim;
  }

  /** Numero, nao BigInt: os valores usados (tag, tamanho, epoch) cabem em 53 bits. */
  varint(): number {
    let valor = 0;
    let escala = 1;
    for (let lidos = 0; lidos < 10; lidos++) {
      if (this.pos >= this.fim) throw new Error("GTFS-RT truncado");
      const byte = this.bytes[this.pos++];
      valor += (byte & 0x7f) * escala;
      if (byte < 0x80) return valor;
      escala *= 128;
    }
    throw new Error("GTFS-RT com varint invalido");
  }

  float32(): number {
    if (this.pos + 4 > this.fim) throw new Error("GTFS-RT truncado");
    const valor = this.vista.getFloat32(this.pos, true);
    this.pos += 4;
    return valor;
  }

  /** Avanca o tamanho do campo e devolve um leitor so dele. */
  submensagem(): Leitor {
    const tamanho = this.varint();
    const fim = this.pos + tamanho;
    if (fim > this.fim) throw new Error("GTFS-RT truncado");
    const sub = new Leitor(this.bytes, this.pos, fim);
    this.pos = fim;
    return sub;
  }

  texto(): string {
    const sub = this.submensagem();
    return textoUtf8.decode(this.bytes.subarray(sub.pos, sub.fim));
  }

  pular(tipo: number): void {
    if (tipo === 0) this.varint();
    else if (tipo === 1) this.pos += 8;
    else if (tipo === 2) this.submensagem();
    else if (tipo === 5) this.pos += 4;
    else throw new Error(`GTFS-RT com tipo de campo ${tipo}`);
    if (this.pos > this.fim) throw new Error("GTFS-RT truncado");
  }
}

function lerViagem(leitor: Leitor, saida: { routeId: string; direcao: number | null }): void {
  while (leitor.temMais) {
    const tag = leitor.varint();
    if (tag === 42) saida.routeId = leitor.texto(); // route_id = 5
    else if (tag === 48) saida.direcao = leitor.varint(); // direction_id = 6
    else leitor.pular(tag & 7);
  }
}

function lerPosicao(leitor: Leitor, saida: { latitude: number; longitude: number; rumo: number | null; velocidadeMs: number | null }): void {
  while (leitor.temMais) {
    const tag = leitor.varint();
    if (tag === 13) saida.latitude = leitor.float32();
    else if (tag === 21) saida.longitude = leitor.float32();
    else if (tag === 29) saida.rumo = leitor.float32();
    else if (tag === 45) saida.velocidadeMs = leitor.float32();
    else leitor.pular(tag & 7);
  }
}

function lerVeiculo(leitor: Leitor): PosicaoGtfsRt | null {
  const viagem = { routeId: "", direcao: null as number | null };
  const posicao = { latitude: NaN, longitude: NaN, rumo: null as number | null, velocidadeMs: null as number | null };
  let prefixo = "";
  let segundos = 0;
  while (leitor.temMais) {
    const tag = leitor.varint();
    if (tag === 10) lerViagem(leitor.submensagem(), viagem); // trip = 1
    else if (tag === 18) lerPosicao(leitor.submensagem(), posicao); // position = 2
    else if (tag === 40) segundos = leitor.varint(); // timestamp = 5
    else if (tag === 66) { // vehicle = 8
      const descritor = leitor.submensagem();
      while (descritor.temMais) {
        const interna = descritor.varint();
        if (interna === 10) prefixo = descritor.texto(); // id = 1
        else descritor.pular(interna & 7);
      }
    } else leitor.pular(tag & 7);
  }
  if (!prefixo || !viagem.routeId || !(segundos > 0) || Number.isNaN(posicao.latitude) || Number.isNaN(posicao.longitude)) return null;
  return {
    prefixo,
    routeId: viagem.routeId,
    latitude: posicao.latitude,
    longitude: posicao.longitude,
    velocidadeKmh: posicao.velocidadeMs == null ? null : posicao.velocidadeMs * 3.6,
    rumo: posicao.rumo,
    timestampMs: segundos * 1_000,
    direcao: viagem.direcao
  };
}

/** Lanca erro em arquivo truncado: melhor manter o ultimo bom que publicar meia frota. */
export function decodificarGtfsRt(bytes: Uint8Array): PosicaoGtfsRt[] {
  const leitor = new Leitor(bytes);
  const posicoes: PosicaoGtfsRt[] = [];
  while (leitor.temMais) {
    const tag = leitor.varint();
    if (tag !== 18) { // entity = 2
      leitor.pular(tag & 7);
      continue;
    }
    const entidade = leitor.submensagem();
    while (entidade.temMais) {
      const interna = entidade.varint();
      if (interna !== 34) { // vehicle = 4
        entidade.pular(interna & 7);
        continue;
      }
      const posicao = lerVeiculo(entidade.submensagem());
      if (posicao) posicoes.push(posicao);
    }
  }
  return posicoes;
}
