import { describe, expect, it } from "vitest";
import { contarVeiculosPorLinha, statusFonte } from "../src/index";

describe("estado explícito das fontes", () => {
  it("diferencia vazio válido, stale utilizável e erro sem dados", () => {
    expect(statusFonte({ fonte: "SPPO", veiculos: [], falhas: [] })).toEqual({
      ok: true,
      estado: "empty",
      veiculos: 0,
      falhas: 0,
      observadoEm: null,
      dadosEm: null
    });
    expect(statusFonte({
      fonte: "SPPO",
      veiculos: [],
      falhas: [],
      estado: "stale",
      observadoEm: 1234
    })).toEqual({
      ok: true,
      estado: "stale",
      veiculos: 0,
      falhas: 0,
      observadoEm: 1234,
      dadosEm: null
    });
    expect(statusFonte({ fonte: "SPPO", veiculos: [], falhas: ["SPPO: timeout"] })).toEqual({
      ok: false,
      estado: "error",
      veiculos: 0,
      falhas: 1,
      observadoEm: null,
      dadosEm: null
    });
});
  it("expõe separadamente o timestamp GPS mais recente", () => {
    expect(statusFonte({
      fonte: "DETRO",
      veiculos: [{
        prefixo: "RJ-123",
        latitude: -22.9,
        longitude: -43.2,
        velocidadeKmh: 10,
        timestampMs: 1_700,
        linhaCodigo: "415T",
        fonte: "DETRO"
      }, {
        prefixo: "RJ-456",
        latitude: -22.91,
        longitude: -43.21,
        velocidadeKmh: 12,
        timestampMs: 2_000,
        linhaCodigo: "415T",
        fonte: "DETRO"
      }],
      falhas: [],
      observadoEm: 3_000
    })).toMatchObject({ observadoEm: 3_000, dadosEm: 2_000 });
  });
  it("registra zero para linha selecionada omitida pelo feed", () => {
    expect(contarVeiculosPorLinha([{
      prefixo: "C47527",
      latitude: -22.9,
      longitude: -43.2,
      velocidadeKmh: 0,
      timestampMs: 1234,
      linhaCodigo: "380",
      fonte: "SPPO"
    }], ["338", "380"])).toEqual({ "338": 0, "380": 1 });
  });
});
