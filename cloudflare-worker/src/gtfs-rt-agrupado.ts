import type { PosicaoGtfsRt } from "./gtfs-rt";

const FUTURO_TOLERAVEL_MS = 2 * 60_000;

/**
 * Foto do GTFS-RT ja agrupada por linha, para o recurso de emergencia guardar no Cache API.
 * Decodificar o arquivo inteiro custou 21 ms de CPU na mediana em producao (06/11), contra o
 * teto de 10 ms; ler daqui custa menos de 1 ms. Formato: uma linha de cabecalho em JSON com o
 * indice `linha -> [inicio, fim]` e, depois dela, as fatias de cada linha, para so as linhas
 * pedidas passarem por `JSON.parse`.
 */
type Compacta = [prefixo: string, latitude: number, longitude: number, velocidadeKmh: number | null, rumo: number | null, timestampMs: number, direcao: number | null];

export function agruparGtfsRt(posicoes: Iterable<PosicaoGtfsRt>, rotas: Record<string, string>, obtidaEm: number): string {
  const porLinha = new Map<string, Compacta[]>();
  // Da frota inteira, traduzida ou nao: diz se a origem ainda anda. Relogio adiantado nao conta.
  let maisNovoMs = 0;
  for (const p of posicoes) {
    if (p.timestampMs <= obtidaEm + FUTURO_TOLERAVEL_MS) maisNovoMs = Math.max(maisNovoMs, p.timestampMs);
    const linha = rotas[p.routeId];
    if (!linha) continue;
    let lista = porLinha.get(linha);
    if (!lista) porLinha.set(linha, lista = []);
    lista.push([p.prefixo, p.latitude, p.longitude, p.velocidadeKmh, p.rumo, p.timestampMs, p.direcao]);
  }
  const indice: Record<string, [number, number]> = {};
  let corpo = "";
  for (const [linha, lista] of porLinha) {
    const fatia = JSON.stringify(lista);
    indice[linha] = [corpo.length, corpo.length + fatia.length];
    corpo += fatia;
  }
  return `${JSON.stringify({ v: 1, obtidaEm, maisNovoMs, indice })}\n${corpo}`;
}

/** `linhas` null = todas. */
export function lerGtfsRtAgrupado(texto: string, linhas: Iterable<string> | null): { obtidaEm: number; maisNovoMs: number; porLinha: Map<string, PosicaoGtfsRt[]> } {
  const quebra = texto.indexOf("\n");
  if (quebra < 0) throw new Error("GTFS-RT agrupado invalido");
  const cabecalho = JSON.parse(texto.slice(0, quebra)) as { v: number; obtidaEm: number; maisNovoMs: number; indice: Record<string, [number, number]> };
  if (cabecalho.v !== 1) throw new Error("GTFS-RT agrupado com versao desconhecida");
  const corpo = quebra + 1;
  const porLinha = new Map<string, PosicaoGtfsRt[]>();
  for (const linha of linhas ?? Object.keys(cabecalho.indice)) {
    const faixa = Object.hasOwn(cabecalho.indice, linha) ? cabecalho.indice[linha] : undefined;
    if (!faixa) continue;
    const lista = JSON.parse(texto.slice(corpo + faixa[0], corpo + faixa[1])) as Compacta[];
    porLinha.set(linha, lista.map(([prefixo, latitude, longitude, velocidadeKmh, rumo, timestampMs, direcao]) =>
      ({ prefixo, routeId: "", latitude, longitude, velocidadeKmh, rumo, timestampMs, direcao })));
  }
  return { obtidaEm: cabecalho.obtidaEm, maisNovoMs: cabecalho.maisNovoMs, porLinha };
}
