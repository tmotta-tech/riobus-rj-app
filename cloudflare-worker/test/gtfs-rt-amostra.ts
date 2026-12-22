// Codificador minimo: so o que o decodificador le, no mesmo formato do arquivo real.
function varint(valor: number): number[] {
  const saida: number[] = [];
  let resto = valor;
  while (resto >= 128) {
    saida.push((resto % 128) | 0x80);
    resto = Math.floor(resto / 128);
  }
  return [...saida, resto];
}
export const campoVarint = (numero: number, valor: number) => [...varint((numero << 3) | 0), ...varint(valor)];
export const campoBytes = (numero: number, bytes: number[]) => [...varint((numero << 3) | 2), ...varint(bytes.length), ...bytes];
export const campoTexto = (numero: number, texto: string) => campoBytes(numero, [...new TextEncoder().encode(texto)]);
function campoFloat(numero: number, valor: number): number[] {
  const buffer = new ArrayBuffer(4);
  new DataView(buffer).setFloat32(0, valor, true);
  return [...varint((numero << 3) | 5), ...new Uint8Array(buffer)];
}

export type Entrada = { id?: string; rota?: string; lat?: number; lon?: number; rumo?: number; ms?: number; ts?: number; direcao?: number };

export function entidadeGtfsRt(segundos: number, { id = "B1", rota = "R361", lat = -22.9, lon = -43.2, rumo = 90, ms = 10, ts = segundos, direcao = 0 }: Entrada): number[] {
  const viagem = [...campoTexto(1, "viagem"), ...campoTexto(2, "10:00:00"), ...campoTexto(5, rota), ...campoVarint(6, direcao)];
  const posicao = [...campoFloat(1, lat), ...campoFloat(2, lon), ...campoFloat(3, rumo), ...campoFloat(5, ms)];
  const veiculo = [...campoBytes(1, viagem), ...campoBytes(2, posicao), ...campoVarint(5, ts), ...campoBytes(8, campoTexto(1, id))];
  return campoBytes(2, [...campoTexto(1, id), ...campoBytes(4, veiculo)]);
}
export function arquivoGtfsRt(segundos: number, ...entradas: Entrada[]): Uint8Array {
  const cabecalho = campoBytes(1, [...campoTexto(1, "2.0"), ...campoVarint(3, segundos)]);
  return new Uint8Array([...cabecalho, ...entradas.flatMap((entrada) => entidadeGtfsRt(segundos, entrada))]);
}
