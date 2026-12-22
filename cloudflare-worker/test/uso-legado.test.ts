import { describe, expect, it } from "vitest";
import { sinalUsoLegado } from "../src/index";

/**
 * O `Sunset: 30/06/2027` do contrato legado está declarado desde sempre, mas a
 * rota nunca registrou nada — então a decisão de removê-lo seria palpite. Estes
 * testes fixam o que o sinal responde, e o que ele deliberadamente NÃO coleta.
 */
describe("sinal de uso do contrato legado", () => {
  const pedido = (query: string, cabecalhos: Record<string, string> = {}) =>
    new Request(`https://worker/?${query}`, { headers: cabecalhos });

  it("distingue a forma do parametro usada pelo cliente", () => {
    expect(sinalUsoLegado(new URL("https://worker/?lines=100,483"), null, 2).parametro).toBe("lines");
    expect(sinalUsoLegado(new URL("https://worker/?linha=100"), null, 1).parametro).toBe("linha");
    // `?slim=1` sozinho cai na rota legada sem pedir linha nenhuma.
    expect(sinalUsoLegado(new URL("https://worker/?slim=1"), null, 0).parametro).toBe("nenhum");
  });

  it("separa APK novo de antigo pela PRESENCA do cabecalho, nunca pelo valor", () => {
    const novo = sinalUsoLegado(
      new URL("https://worker/?linha=100"),
      pedido("linha=100", { "X-RioBus-Client": "123e4567-e89b-42d3-a456-426614174000" }),
      1
    );
    const antigo = sinalUsoLegado(new URL("https://worker/?linha=100"), pedido("linha=100"), 1);

    expect(novo.clienteNovo).toBe(true);
    expect(antigo.clienteNovo).toBe(false);
    // Nenhum identificador pode vazar para o log.
    expect(JSON.stringify(novo)).not.toContain("123e4567");
  });

  it("registra slim e quantidade de linhas, que dizem o custo de manter a rota", () => {
    const sinal = sinalUsoLegado(new URL("https://worker/?lines=100,483,415&slim=1"), null, 3);
    expect(sinal).toMatchObject({ evento: "legado_consultado", slim: true, linhas: 3 });
  });
});
