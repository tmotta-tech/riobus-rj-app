import { describe, expect, it } from "vitest";
import { combinarMemoriaSppo, MEMORIA_SPPO_MS, type VeiculoLembrado } from "../src/sppo-memoria";
import type { Veiculo } from "../src/vehicle-parser";

/**
 * Regressao de 14/10/2026: o C47888 (380) manda as posicoes em lote a cada 1 a
 * 3 min. Entre dois lotes a resposta voltava para uma posicao mais antiga (de
 * 20:57:53 para 20:52:05) e o onibus congelava no app.
 */
const t = (hora: string) => Date.parse(`2026-10-14T${hora}Z`);

function onibus(prefixo: string, gps: string, campos: Partial<Veiculo> = {}): Veiculo {
  return {
    prefixo, latitude: -22.9, longitude: -43.2, velocidadeKmh: 30, timestampMs: t(gps),
    linhaCodigo: "380", sentido: "V", direcaoGraus: null, fonte: "SPPO", ...campos
  };
}

const lembrado = (veiculo: Veiculo, vistoEm: string): VeiculoLembrado => ({ ...veiculo, vistoEm: t(vistoEm) });

describe("memoria da SPPO", () => {
  it("nunca devolve posicao mais antiga que a ja vista", () => {
    const memoria = [lembrado(onibus("C47888", "20:57:53", { latitude: -22.89205 }), "21:02:34")];
    const fatiaAtrasada = [onibus("C47888", "20:52:05", { latitude: -22.90226 })];
    const [resultado] = combinarMemoriaSppo(memoria, fatiaAtrasada, t("21:03:04"));
    expect(resultado.timestampMs).toBe(t("20:57:53"));
    expect(resultado.latitude).toBe(-22.89205);
    expect(resultado.vistoEm).toBe(t("21:03:04"));
    expect(resultado.atrasado).toBe(true);
  });

  it("cobre o intervalo entre lotes, quando nenhuma consulta traz o onibus", () => {
    const memoria = [lembrado(onibus("C47888", "20:57:53"), "21:01:38")];
    const resultado = combinarMemoriaSppo(memoria, [], t("21:03:04"));
    expect(resultado.map((v) => v.prefixo)).toEqual(["C47888"]);
    expect(resultado[0].vistoEm).toBe(t("21:01:38"));
  });

  it("esquece quem passou do limite sem aparecer", () => {
    const memoria = [lembrado(onibus("C47888", "20:57:53"), "21:01:38")];
    const agora = t("21:01:38") + MEMORIA_SPPO_MS + 1;
    expect(combinarMemoriaSppo(memoria, [], agora)).toEqual([]);
  });

  it("prefere a posicao nova e tira a marca de atraso quando ela esta em dia", () => {
    const memoria = [lembrado(onibus("A1", "21:00:00", { atrasado: true }), "21:02:30")];
    const [resultado] = combinarMemoriaSppo(memoria, [onibus("A1", "21:02:50")], t("21:03:00"));
    expect(resultado.timestampMs).toBe(t("21:02:50"));
    expect(resultado.atrasado).toBeUndefined();
  });
});
