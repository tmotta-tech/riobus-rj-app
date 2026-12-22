import { describe, expect, it } from "vitest";
import { parseBrtPayload } from "../src/vehicle-parser";

/** Medido em 24/09/2026: carro parado ou desligado repete o ultimo sinal por horas. */
const AGORA = Date.parse("2026-09-25T02:24:10Z"); // 23:24:10 no Rio

describe("BRT", () => {
  const brt = (extra: Record<string, unknown>) => ({
    codigo: "901008", linha: "50", latitude: -22.965324, longitude: -43.39126,
    dataHora: AGORA - 20_000, velocidade: 30, sentido: "ida", ignicao: 1, ...extra
  });

  it("descarta sinal com mais de 10 min", () => {
    const raw = JSON.stringify({ veiculos: [brt({ dataHora: AGORA - 11 * 60_000 }), brt({ codigo: "N", dataHora: AGORA - 9 * 60_000 })] });
    expect(parseBrtPayload(raw, null, AGORA).veiculos.map((v) => v.prefixo)).toEqual(["N"]);
  });

  it("descarta onibus com ignicao desligada e parado, mas nao o que anda", () => {
    const raw = JSON.stringify({ veiculos: [
      brt({ codigo: "DESLIGADO", ignicao: 0, velocidade: 1.8 }),
      brt({ codigo: "LIGADO-PARADO", ignicao: 1, velocidade: 0 }),
      brt({ codigo: "SEM-CAMPO", ignicao: undefined, velocidade: 0 })
    ] });
    expect(parseBrtPayload(raw, null, AGORA).veiculos.map((v) => v.prefixo).sort()).toEqual(["LIGADO-PARADO", "SEM-CAMPO"]);
  });

  describe("relogio adiantado", () => {
    const TRES_HORAS = 3 * 60 * 60_000;

    it("mantem o carro rodando e usa o instante da leitura", () => {
      const raw = JSON.stringify({ veiculos: [brt({ dataHora: AGORA + TRES_HORAS })] });
      const [veiculo] = parseBrtPayload(raw, null, AGORA).veiculos;
      expect(veiculo.prefixo).toBe("901008");
      expect(veiculo.timestampMs).toBe(AGORA);
    });

    it("nao mexe em desvio de ate 2 min", () => {
      const raw = JSON.stringify({ veiculos: [brt({ dataHora: AGORA + 2 * 60_000 })] });
      expect(parseBrtPayload(raw, null, AGORA).veiculos[0].timestampMs).toBe(AGORA + 2 * 60_000);
    });

    it("continua descartando o carro desligado e parado", () => {
      const raw = JSON.stringify({ veiculos: [brt({ dataHora: AGORA + TRES_HORAS, ignicao: 0, velocidade: 0 })] });
      expect(parseBrtPayload(raw, null, AGORA).veiculos).toEqual([]);
    });

    it("carro que parou de transmitir ligado segue no mapa enquanto o relogio estiver adiantado", () => {
      // Limite conhecido da correcao: sem hora confiavel, ele parece recente ate
      // o carimbo deixar de estar no futuro; depois os 10 min de idade o derrubam.
      const carimbo = AGORA + TRES_HORAS;
      const raw = JSON.stringify({ veiculos: [brt({ dataHora: carimbo })] });
      expect(parseBrtPayload(raw, null, AGORA + 60 * 60_000).veiculos[0].timestampMs).toBe(AGORA + 60 * 60_000);
      expect(parseBrtPayload(raw, null, carimbo + 11 * 60_000).veiculos).toEqual([]);
    });
  });
});
