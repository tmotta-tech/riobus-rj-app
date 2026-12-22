import {
  LIMIAR_ATRASO_SPPO_MS,
  MAX_IDADE_GPS_SPPO_ATRASADO_MS,
  type Veiculo
} from "./vehicle-parser";

/**
 * Memoria curta da ultima posicao de cada onibus SPPO, por linha.
 *
 * Existe por causa do envio em lote: parte dos equipamentos (caso C47888, linha
 * 380, em 14/10/2026) guarda as posicoes e manda tudo junto a cada 1 a 3 min.
 * Entre dois lotes a origem para de traze-lo ou traz uma posicao MAIS ANTIGA. O
 * app recusa posicao que regride e o onibus congelava ate o lote seguinte.
 *
 * Com a memoria, a resposta traz sempre a posicao mais nova ja vista, e um
 * onibus some dela quando passa [MEMORIA_SPPO_MS] sem aparecer em consulta
 * nenhuma — o intervalo entre lotes, com folga.
 */
export const MEMORIA_SPPO_MS = 4 * 60_000;

export type VeiculoLembrado = Veiculo & { vistoEm: number };

/** Combina a memoria com o que chegou agora: posicao mais nova de cada onibus. */
export function combinarMemoriaSppo(lembrados: VeiculoLembrado[], atuais: Veiculo[], agora: number): VeiculoLembrado[] {
  const porPrefixo = new Map<string, VeiculoLembrado>();
  for (const lembrado of lembrados) {
    if (agora - lembrado.vistoEm > MEMORIA_SPPO_MS) continue;
    if (agora - lembrado.timestampMs > MAX_IDADE_GPS_SPPO_ATRASADO_MS) continue;
    porPrefixo.set(lembrado.prefixo, lembrado);
  }
  for (const atual of atuais) {
    const lembrado = porPrefixo.get(atual.prefixo);
    // Visto agora, mesmo que a consulta tenha trazido uma posicao mais velha
    // que a lembrada: o onibus segue transmitindo.
    const maisNovo = lembrado && lembrado.timestampMs > atual.timestampMs ? lembrado : atual;
    porPrefixo.set(atual.prefixo, { ...maisNovo, vistoEm: agora });
  }
  return [...porPrefixo.values()].map((veiculo) => {
    const atrasado = veiculo.timestampMs > 0 && agora - veiculo.timestampMs > LIMIAR_ATRASO_SPPO_MS;
    const { atrasado: _anterior, ...resto } = veiculo;
    return atrasado ? { ...resto, atrasado: true } : resto;
  });
}
