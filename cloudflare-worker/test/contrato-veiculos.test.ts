import { describe, expect, it } from "vitest";
import { montarRespostaVeiculos } from "../src/index";
import type { ResultadoFonte, Veiculo } from "../src/vehicle-parser";
import contrato from "./fixtures/contrato-veiculos-v1.json";

// O app Android lê este mesmo arquivo em WorkerContratoTest. Se este teste falhar,
// o formato de /veiculos mudou: atualize a fixture E confira o WorkerParser do app.
const OBSERVADO_EM = 1_790_000_000_000;

function resultadosDeReferencia(): ResultadoFonte[] {
  const sppo: Veiculo = {
    prefixo: "A71600",
    latitude: -22.91078,
    longitude: -43.17154,
    velocidadeKmh: 21,
    timestampMs: 1_789_999_990_000,
    linhaCodigo: "100",
    direcaoGraus: 92.5,
    fonte: "SPPO"
  };
  const brt: Veiculo = {
    prefixo: "901008",
    latitude: -23.003937,
    longitude: -43.322601,
    velocidadeKmh: 0.8,
    timestampMs: 1_789_999_980_000,
    linhaCodigo: "22",
    linhaNome: "22 - ALVORADA X JARDIM OCEANICO (PARADOR) [IDA]",
    sentido: "ida",
    direcaoGraus: null,
    fonte: "BRT"
  };
  const detroBase = { linhaCodigo: "100D", rotaId: 161010000, sentido: "volta", fonte: "DETRO" } as const;
  const detro: Veiculo[] = [
    { ...detroBase, prefixo: "RJ185124", latitude: -22.86776, longitude: -43.19778, velocidadeKmh: 32, timestampMs: 1_789_995_600_000 },
    { ...detroBase, prefixo: "RJ185125", latitude: -22.87, longitude: -43.2, velocidadeKmh: 40, timestampMs: 1_789_995_605_000 }
  ];

  return [
    { fonte: "SPPO", veiculos: [sppo], falhas: [], estado: "fresh", observadoEm: OBSERVADO_EM },
    { fonte: "BRT", veiculos: [brt], falhas: [], estado: "stale", observadoEm: OBSERVADO_EM },
    { fonte: "DETRO", veiculos: detro, falhas: [], observadoEm: OBSERVADO_EM }
  ];
}

describe("contrato de /veiculos com o app", () => {
  it("a resposta montada pelo Worker é idêntica à fixture compartilhada", () => {
    const corpo = montarRespostaVeiculos(resultadosDeReferencia(), OBSERVADO_EM + 1_000);

    expect(JSON.parse(JSON.stringify(corpo))).toEqual(contrato);
  });
});
